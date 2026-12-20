# 搭子版本的 CI 回归与复验

在 PR 的 **CI → Companion delivery evidence** 下载 `companion-delivery-evidence`。
报告中的 `source_revision` 对应 Actions 实际检出的提交。PR 运行时它可能是 GitHub 生成的合并测试提交。
`quality` 要求临时环境和汇总都成功。任一执行失败、缺证据或结果不一致都会拦截。

## 如何定位失败

| 现象 | 打开哪个文件 | 检查什么 |
| --- | --- | --- |
| 搭子主流程、隐私或审核失败 | `catalogue-stack-evidence/companion-regression.json` | 46 个场景，查看最先出现的 FAIL 和错误类型。M6-07 检查响应、日志和私有字段阳性对照 |
| 登录、认证、接口或权限失败 | `catalogue-stack-evidence/companion-contracts.json` | 34 项按 ID 记录，查看 HTTP 状态、数据库权限和 `failures`。清理异常也会失败 |
| 只读压测失败 | 同一文件的 `load` | 查看 `statuses`、每条路由的 `errors` 和 `p95_ms`。预检失败时查看 `failures.execution` |
| 汇总失败 | 查看汇总任务日志及本轮上传的各份原始报告 | 核对提交、输入文件校验值、唯一用例、隐私对照、请求序号和按路由重算的分位数 |

部署前置步骤失败时可能没有生成后续文件。此时先检查失败步骤，勿用上一次运行的文件补齐。
路径过滤允许 Java 或算法任务跳过，汇总通过 `skipped_by_path_filter` 明示跳过项。
选中 Java 时检查实际 JUnit 结果和 7 项隐私用例。选中算法时核对 62 条合成 PII 样本，包括已知检测盲区。
PII 报告必须来自干净的检出目录。Git 忽略测试生成的 `services/algo/pytest-junit.xml`，Actions 仍会把它上传到测试附件。
`automated_checks_passed` 只代表本轮自动化结果，`business_acceptance` 始终为 `false`。

## 五个旧入口的去向

原脚本及历史证据保留在仓库中。下线接口的 404 和已删除数据库角色均不计作通过。

| 历史入口 | 当前 CI 的做法 |
| --- | --- |
| `run_existing_api_regression.py` | 用真实学号绑定接口核验未登录 401、输入错误 400、绑定 200 和重复绑定 409。保留 S1-047～054、4 个需求补充用例和 S1-064～068。审核拦截使用模拟服务定义的 `CI_PROVIDER_BLOCK`，核对 422 且无新增记录 |
| `run_w3_api_regression.py` | 复用 W3-AUTH-01～06 检查模拟微信登录。已下线的 14 项打卡和 10 项树洞检查只在历史版本复查 |
| `run_w3_load.py` | 复用 `scripts/deploy/load.py`。登录预检后 10 并发轮询个人页、信用、会话列表，依次为 67、67、66 次。共 200 次，要求零错误、响应结构正确、每条路由 P95 ≤ 2,000 毫秒 |
| `run_us25_security.py` | 从搭子私聊、互评、信用记录、状态写入、认证归属、并发隔离和停用账号验证权限。通过应用账号的 `SHOW GRANTS` 核对仅当前数据库的 SELECT、INSERT、UPDATE、DELETE，拒绝全局权限、额外角色及转授权 |
| `report_w3_delivery.py` | 由 `report_companion_delivery.py` 汇总当前提交的证据。原 W3 校验器仍可核查对应历史版本的报告 |

34 项由 6 项模拟登录、6 项校内认证、5 项权限与隐私、12 项需求和 5 项审核边界组成。
46 项搭子场景和 34 项契约检查分开统计，不能据此推断早期 S1 目录已全部验收。
旧词库的 300 条合成样本仍在算法任务中单独运行。模拟 AI 仅验证调用和失败处理。

## 校内认证的对照组

| 合成账号状态 | 个人页和认证状态 | 允许发布状态 | 可作为推荐候选人 |
| --- | --- | --- | --- |
| 无认证标记、无学号 | 未认证 | 否 | 否 |
| 仅有旧学号 | 已认证 | 是 | 是 |
| 仅有统一登录成功标记 | 已认证 | 是 | 是 |

推荐仍要求有效账号、已填画像、非本人且双方尚无搭子关系。契合度公式和排序规则未变。
测试调用学号绑定接口并核对 JWT 所属用户。统一登录对照仅在本轮合成账号上写入 `verified=1`，
验证认证结果在后端的使用。没有向学校发起请求，也没有验证真实登录回调、微信授权或真机网络。
真机与独立人工复核保持待验。#10 和 #37 的 S3 灰度、回滚及危机演练仍只在手动运行 Deploy test environment 时执行。

## 本地复验

使用全新、干净的临时检出目录，需要 Python 3.11、Java 17、Maven、Docker Compose 和 Git。
只在临时环境中执行，确保回环端口可用。不要复用演示库、真实账号或模型密钥。
以下命令使用 Bash，生成的配置和报告仅留在临时检出中。重跑时使用新的目录，避免覆盖已有证据。

```bash
set -euo pipefail
export COMPOSE_PROJECT_NAME="ouc-ci-$(date +%s)-$$"
python scripts/ci/create-test-env.py
stack=(docker compose --env-file .env -f infra/docker-compose.yml -f infra/docker-compose.ci.yml)
trap '"${stack[@]}" down -v --remove-orphans' EXIT
"${stack[@]}" up -d --build --wait --wait-timeout 240
python scripts/qa/run_companion_regression.py --output qa-private/companion-regression.json
python scripts/qa/run_companion_contracts.py --output qa-private/companion-contracts.json
mvn -B -f services/api-server/pom.xml verify
python scripts/qa/collect_java_evidence.py --reports services/api-server/target/surefire-reports \
  --output qa-private/regression-java.json
python scripts/qa/run_pii_baseline.py --output qa-private/pii-baseline.json
python scripts/qa/report_companion_delivery.py --input-dir qa-private \
  --output qa-private/companion-delivery.json
```

提交或分享结果前只使用脱敏报告。不要上传整个 `qa-private` 目录、原始 HTTP 响应、容器日志或环境文件。
