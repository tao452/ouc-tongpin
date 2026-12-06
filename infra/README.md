# 本地全栈环境

对应 US-32（#33），在 M5 的 MySQL/Redis 与后端骨架上补容器化、网关及自动验收。
开发机需 Docker Desktop（Linux 容器）与 Docker Compose v2，端口 8080/3307/6379 空闲。
微信小程序使用微信开发者工具运行，小程序业务功能另行联调与验收。

## 启动

首次使用建议按 [AI 审核部署指南](AI审核部署指南.md) 执行 `python scripts/deploy/run.py init`，
填写私有配置后运行 `python scripts/deploy/run.py start`。入口会随机生成基础设施密钥，保留已有 `.env`，
并将真实 AI 调用检查作为启动的最后一步；失败返回非零，保留服务和数据。

以下为等价的手动 Compose 操作，创建 `.env` 仅限首次初始化，不要覆盖已有配置：

在仓库根目录执行：

```powershell
Copy-Item .env.example .env
# 修改数据库/缓存密码，填写 ANON_ID_SECRET、JWT_SECRET 与服务端 MODERATION_AI_API_KEY
docker compose --env-file .env -f infra/docker-compose.yml config -q
docker compose --env-file .env -f infra/docker-compose.yml up -d --build --wait --wait-timeout 240
docker compose --env-file .env -f infra/docker-compose.yml exec -T algo python -m app.verify_moderation
```

环境变量从根 `.env` 显式读取，不上传此文件。不要使用示例 change-me 密码对外部署。
仅供一次性自动测试时，可用 `python scripts/ci/create-test-env.py` 生成随机测试配置，并加载
`infra/docker-compose.ci.yml`；测试配置和合成提供商不得用于团队部署。生成脚本拒绝覆盖已有 `.env`，输出不显示密钥。

## 部署后继续使用大模型审核

配置项填写示例、共用团队后端、小程序连接和错误码处理见 [AI 审核部署指南](AI审核部署指南.md)。

在线审核固定使用 `AiModerationService`。每套服务端都从私有环境变量读取 API 地址、模型和 key；源码推送不会携带 key。
`.env.example` 已填写 DeepSeek 的地址和模型默认值。缺少 `MODERATION_AI_API_KEY` 时 Compose 会直接指出缺少配置，
不会启动一套没有可用审核配置的环境，也不会切回旧词库。

可以由负责人把自己的 key 配置在一套团队后端中，所有小程序连接这套后端，其他成员不需要获得 key。
若每位成员独立部署，也可以由负责人通过私下渠道在这些后端配置同一个 key；费用仍计入这个 key 所属账号，
取得 key 的人也拥有调用权限。不要把包含 key 的环境文件提交到 GitHub、打进镜像或放进小程序配置。

上面的 `app.verify_moderation` 命令会验证容器实际使用的是 AI 审核实例，并发送一次固定的普通活动文本。
输出只包含引擎、提供商主机、模型和检查结果，不包含 key 或用户内容；真实检查会消耗少量 API 额度。
`/health` 只证明进程存活，不能替代这项检查。修改 key 后需重新创建算法容器才能加载：

```powershell
docker compose --env-file .env -f infra/docker-compose.yml up -d --force-recreate algo
docker compose --env-file .env -f infra/docker-compose.yml exec -T algo python -m app.verify_moderation
```

当前 Compose 仍只监听本机；多人或真机连接需要另行配置可访问的后端地址、HTTPS、微信合法域名和用户认证。
对外部署时应限制直接访问算法服务与 `/api/moderation/check`，只允许后端业务审核调用，避免匿名消耗负责人额度。

管理端及统一 API 入口 `http://127.0.0.1:8080`，MySQL 使用 `127.0.0.1:3307`。
本机单独启动 Java 时需自行将 `.env` 中的值导入进程环境（Spring 不自动读取 `.env`）。
服务通过容器内 mysql/redis/algo/api 名称访问；MySQL、Redis、Java 和算法的健康检查通过后才启动网关。
容器里的 Java `/internal/health` 仅检查进程响应，数据库/缓存由各自的认证健康检查验证。
网关不开放该内部健康地址，不记录访问日志，限制请求体 16 KiB。

```powershell
docker compose --env-file .env -f infra/docker-compose.yml ps
docker compose --env-file .env -f infra/docker-compose.yml down
```

MySQL 使用具名持久卷。正常停止不删除卷；如需清理一次性测试数据，先确认没有需要保留的数据。
本配置只绑定本机回环地址，没有域名、HTTPS、生产机部署或灰度回滚能力。

## CI 与验收边界

PR 的 CI 执行原有 guard、模块检查，以及 Docker 全栈构建与真实 HTTP 冒烟测试。
算法修改执行 Ruff、Pytest 和 ≥90% 覆盖率门槛；Java 的隐私测试并入 Maven verify。
`quality` 汇总所有结果，可由管理员审核后设为分支保护的必过检查；本 PR 不修改仓库保护配置。
管理端执行真实 ESLint、Vitest 和构建；小程序执行 lint、请求测试与项目配置检查。
nightly 已完成首次手动验证；deploy-test 临时部署和 release 候选包构建已实跑。
长期环境部署、tag 发布入口及回滚步骤见 `发布候选包与回滚.md`。
现有接口回归在一次性容器内执行，并上传逐条证据；完整范围见 `docs/qa/现有接口与高优先级回归-2026-11-09.md`。
已有数据库升级的唯一索引脚本位于 `db/migrations/20261109-checkin-unique.sql`，先检查重复数据与现有索引。
