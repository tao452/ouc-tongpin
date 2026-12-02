# AI 内容审核服务

2026-12-01 按本地改版要求，运行接口改为调用 AI 做语义审核，不再读取词库或数据库敏感词表。Python 3.11 起，FastAPI + 服务端 Chat Completions 接口。

配置服务端环境变量 `MODERATION_AI_BASE_URL`、`MODERATION_AI_API_KEY`、`MODERATION_AI_MODEL`。API 根路径不带 `/chat/completions`；密钥只放在忽略提交的环境文件中，不能放进小程序。Docker Compose 已传入这三个变量。

AI 必须返回严格 JSON 决策，按语境允许普通校园交流、拒绝实际违规。返回 REVIEW 时使用 422 与 `AI_REVIEW_REQUIRED`，提示修改或补充说明；这不是服务故障。超时、欠费、缺少配置、截断、格式错误或矛盾决策返回 503，调用方不写入内容，不退回旧词库。当前无独立人工复核队列，不能宣传成“已进入人工队列”。响应里的 `normalized` 为兼容字段，保留输入原文；`hits.word` 为风险类别代码。

失败日志仅记录固定诊断码和上游 HTTP 状态，不记录用户正文、密钥或提供商错误正文。`AI_TIMEOUT` 为超时，`AI_AUTH_FAILED` 为鉴权失败，`AI_QUOTA_EXHAUSTED` 为余额不足，`AI_RATE_LIMITED` 为限流，`AI_INVALID_RESPONSE` 为格式或决策不合法；业务端仅转成预先定义的安全提示。

AI 超时默认 15 秒，Java 等待 20 秒，网关 25 秒，小程序写请求 30 秒。画像各栏合并为一次审核，避免逐标签调用。`GET /health` 仅检查进程存活，不代表提供商凭据可用。

2026-12-01 本地已接入 DeepSeek：`https://api.deepseek.com`、`deepseek-v4-flash`。用户已在忽略提交的环境文件配置密钥，旧审核容器已替换，完成一次真实正常文本连接检查。审核请求显式关闭 DeepSeek 默认思考模式，保留短 JSON 决策；其他兼容提供商不发送该扩展字段。参考 [思考模式开关](https://api-docs.deepseek.com/guides/thinking_mode/)。

修改配置或源码后，从仓库根目录执行 `python scripts/local/run.py start --cached --services algo`。此命令构建当前源码，不直接复用旧算法镜像。真实语义准确率与界面效果由用户验收，连接检查不代表完整业务验收。

## 本地运行

在本目录执行（先创建并激活独立虚拟环境）：

```powershell
python -m pip install -r requirements-dev.txt
python -m uvicorn app.main:app --host 127.0.0.1 --port 8000 --no-access-log
```

健康检查 `GET /health`。接口与根目录 `packages/contract/openapi.yaml` 对齐：

```http
POST /api/moderation/check
Content-Type: application/json

{"text":"一起去图书馆"}
```

返回 `passed`、`normalized`、`hits`；每项命中包含 `word` 与 `level`。
AI BLOCK 转成 HIGH 拦截（passed=false），ALLOW 返回空 hits。
空白、非字符串、超出 2000 字符或未知字段返回 422，
不回显提交内容。网关和服务自身均限制请求体 16 KiB，包括直连、分块和伪造长度头。
服务部署在内网，不直接对公网提供访问。
Uvicorn 必须关闭访问日志，避免 URL 查询参数泄露信息；不应记录输入正文。

## 历史词库与规则（保留复用，运行接口已停用）

以下为旧实现的说明及历史验收口径，不代表当前 AI 模型的准确率或延迟。

默认词表位于 `app/data/words.json`，目前只有 **5 个示例词**，供规则和接口联调使用。
通过 `MODERATION_DICTIONARY_PATH` 可以完整替换词表；启动时严格校验字段与冲突。
M1 已在 [PR #49](https://github.com/tao452/ouc-tongpin/pull/49#pullrequestreview-5733159309)确认 S1 阶段使用 HIGH 阻断、MEDIUM/LOW 放行的处理方式，并将正式词库、词条等级和独立样本评估留到后续验收。
支持 NFKC、英文大小写、OpenCC 繁简转换、移除符号/空白/不可见分隔、指定谐音别名。
拼音保留拉丁字母段边界，支持连续/分隔拼音、拉丁声调和句中重复词；不匹配英文单词子串，
不使用拼音首字母缩写，也不对所有汉字做同音归并。
词条可配置 `allow_phrases`（例如“去死海”）：只豁免同一词条中被完整正常短语包住的那次命中，
同条内容中的其他攻击仍会被拦截；禁止把整个敏感词直接设成豁免项。
这样仍可能漏掉变体，且词汇上下文可能造成误判，需要标注语料评估。
当前 LOW/MEDIUM 命中返回 hits 并放行，调用方按等级处理提示；危机识别和人工复核按后续迭代安排接入。

## 验证

`tests/test_ai_moderation.py` 验证提供商请求、严格响应解析、异常与禁止回退；`tests/test_api.py` 使用明确标识的提供商桩验证 HTTP 契约，不会调用付费模型。这些检查不能证明真实模型判断准确，真实模型需在配置后由用户验收。旧词库的纯函数测试保留。

```powershell
python -m ruff check app tests scripts
python -m pytest -q
python scripts/evaluate.py
```

测试覆盖正常内容、符号/拼音/繁体变体、等级与去重、错误词表、长度边界、异常请求和契约字段。
W2 将语句与分支合计覆盖率门槛提高至 90%，CI 归档覆盖率、JUnit 和效果报告。
`scripts/evaluate.py` 使用 16 条开发回归示例，并测量单进程热身后的函数耗时。
W2 新增 300 条公开合成回归样本，要求允许类 ≥200、拦截类 ≥100、召回 ≥95%、误杀严格 <2%；
CI 在函数和实际构建的容器 HTTP 中分别执行。样本来源、定义和复现命令见 `docs/qa/data/README.md`。
当前结果用于开发回归和函数耗时检查；业务召回率、误杀率及并发 HTTP 延迟待独立测试。
正式业务效果按 #25 的后续安排，用正式词库和独立标注样本检查召回 ≥95%、误杀 <2%、耗时 <30ms。

## 后端交接

M5 可使用 Java `ModerationClient.requireAllowed(text)`，在树洞、搭子入库前调用。
Compose 已将客户端地址设为 `http://algo:8000`；本机默认 `http://localhost:8000`。
遇到不可达、超时或非 200 时应阻止本次发布并返回可重试错误，不能静默放行。
W2 已在 `TreeholeService.createPost` 的 MySQL/Redis 写入前接入真实客户端，
全局异常处理保留 422/503，防止异常被吞成 HTTP 200。CI 用隔离 MySQL/Redis 验证放行、
HIGH 拒绝以及算法容器停止时拒绝发布；搭子发布接口待业务实现后复用。

独立语料评估、PII 扫描和 80 条用例初稿的操作说明见 `docs/qa/工具与验收用法.md`。
