# M6 W7 本次验证证据

验证日期：2026-12-05。基础版本 `develop@eaaf76da3ad633b6c86123212924dbff1cbbcfba`。

验证版本：`1183afa9df1d8aae8820119f97c1343d9f6f699f`。当前结论：**本周自动化交付通过；人工验收未完成**。后续只归档证据和文档，不改变本版本的可执行代码。

| 文件 | 内容 |
|---|---|
| [local-verification.json](local-verification.json) | Java 208、Python 318/4 跳过、小程序 31、管理端 4、PII 62、词库 300；本机 JUnit/日志 SHA256 与 287 个源码文件校验 |
| [companion-regression.json](companion-regression.json) | GitHub 隔离 MySQL/Redis 搭子全流程 **38/38 PASS**，逐场景 HTTP/数据库/PII 摘要 |
| [ai-moderation-http.json](ai-moderation-http.json) | 部署后的 AI 传输冒烟；合成提供商，不评估模型准确率 |
| [cloud-python.json](cloud-python.json) | GitHub Linux/Python 3.11 的实际 JUnit 计数，单独记录本机跳过差异 |
| [workflows.json](workflows.json) | 同一提交的 CI、被调用的部署、夜间、候选构建结果及每步状态、artifact digest |
| [candidate-manifest.json](candidate-manifest.json) | 候选源码、API JAR、管理端包的大小与 SHA256；下载后核对外层 ZIP 和三个载荷 |
| [issues.json](issues.json) | #10/#21/#22/#25/#26/#37 的只读状态、标签及组长最新要求 |

工作流：[CI](https://github.com/tao452/ouc-tongpin/actions/runs/47379156003)、[Nightly](https://github.com/tao452/ouc-tongpin/actions/runs/47379065005)、[Release candidate](https://github.com/tao452/ouc-tongpin/actions/runs/47379170578)。Deploy test environment 由 CI 调用；Release 发布任务跳过，没有发布版本。

PII 证据覆盖 12 行公开响应和 55 行应用日志，无规则候选；受限身份表的 2 行阳性对照检出预期字段，未保存原始值。扫描不覆盖任意姓名/地址，也不等于合规结论。

本地原始日志和下载包在忽略目录 `qa-private/m6-week7-20261205/`，不上传密钥、原始身份或完整日志。`local-verification.json` 明确记录测试在提交前执行、之后与提交源码核对的事实；GitHub 容器和候选报告直接绑定该提交。

人工条件见 [交接报告](../../2026-12-05-M6-W7验收与W8交接.md)：页面截图/录屏、非提交者独立复核、真实微信及校内身份条件。Issue 保持 open，不代签；12/10 联调、12/11 封版需对最终候选版本重新验证。
