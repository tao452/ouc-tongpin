# M6 W8 证据索引

主报告：[GitHub Issue 验收报告](../../2026-12-13-M6-W8-Issue验收报告.md)。候选代码 `8279aeaa78009c7fe509b1961da6ba11e86f67ac`。

- `issues.json`：六个 M6 Issue 状态与组长评论快照。
- `local-verification.json` / `local-java.json`：本机测试、跳过原因、日志及 JUnit 哈希。
- `moderation.json`：旧词库 300 条合成回归，与真实 AI 效果分开。
- `pii.json`：62 条 PII 合成基线。
- `workflows.json`：同一提交的 CI（含 Deploy test environment）、Nightly、Release candidate 全部通过；保留步骤结果。
- `companion-regression.json`：43/43 真实容器场景，其中 W8-01～05 为本周新增；M6-07 记录运行隐私扫描。
- `http-examples.json`：W8-05 实际请求/响应摘录，信用 80→82→83 与 80→75；合成账号，无令牌。
- `ai-moderation-http.json`：部署后的合成 AI 协议与失败处理结果，不代表模型准确率。
- `cloud-python.json`：云端 322 项通过，JUnit 与覆盖率 XML 哈希。
- `candidate-manifest.json` / `candidate-verification.json`：候选包三文件的版本、大小、SHA256，与下载结果逐一核对，未发布版本。
- [BLOCKED.md](BLOCKED.md)：人工复核和团队环境的缺项、责任与解除条件。

复现方式：在本分支手动运行 `ci.yml`（全模块与被调用容器栈）、`nightly.yml`、`release.yml`（`publish=false`）。下载对应 Actions artifact，核对 `source_commit`，然后检查容器回归 `status=PASS`、`expected_cases=43`、全部场景通过。不要在共享或生产库直接执行合成回归脚本。

所有保存的接口数据来自本轮合成账号；令牌、真实身份和原始数据库凭据不进入证据目录。独立人工复核尚未完成。

运行与原始 artifact：[CI #48995856834](https://github.com/tao452/ouc-tongpin/actions/runs/48995856834)、[Nightly #48995863449](https://github.com/tao452/ouc-tongpin/actions/runs/48995863449)、[Release #48995870031](https://github.com/tao452/ouc-tongpin/actions/runs/48995870031)。GitHub artifact 按仓库保留策略过期；此目录保存脱敏报告和哈希，不提交大体积候选压缩包或私有日志。
