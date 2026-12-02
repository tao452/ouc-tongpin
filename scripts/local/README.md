# 搭子新版启动与迁移说明

本版本包含五页小程序、搭子运营后台、Java API、Python AI 审核、数据库结构、自动化用例和本地启动脚本。
旧模块中仍可复用的代码保留；实际小程序入口以 `apps/miniprogram/app.json` 为准。

## 首次启动

需要 Python 3.11+、Docker Engine / Docker Desktop 和 Compose v2。首次构建由 Docker 内的 Java / Node / Python 工具链完成，不要求宿主机预先编译。

从仓库根目录执行：

```text
python scripts/local/run.py init
```

脚本创建被 Git 忽略的 `.env.local-buddy`，随机生成数据库、Redis、JWT 等本机密钥，不覆盖已有值。
在该文件中填写 `MODERATION_AI_API_KEY`，确认 `MODERATION_AI_BASE_URL` 和 `MODERATION_AI_MODEL` 与自己的 DeepSeek 账号一致。
已有配置采用 `https://api.deepseek.com` / `deepseek-flash`；如账号的模型不同，填写实际可用模型名。
真实 API 请求消耗该账号的额度。没有密钥时，涉及文字审核的写入不会放行，也不会退回旧词库。
若团队决定共用负责人的 key，可私下配置到服务端，或共用一套已配置 key 的后端；key 不需要分发给小程序用户。
标准 Compose 也会检查 key 是否配置，部署与共享方式见 [基础设施说明](../../infra/README.md)。

```text
python scripts/local/run.py start
python scripts/local/seed.py
```

确认使用真实大模型：在仓库根目录执行
`docker compose --project-name ouc-tongpin-local --env-file .env.local-buddy -f infra/docker-compose.local.yml exec -T algo python -m app.verify_moderation`。
该检查使用一条固定普通文本，不创建业务数据，真实调用会使用少量模型额度。使用专用 WSL daemon 时，在该 daemon 所在环境运行同一命令。

`seed.py` 用于全新的隔离本地库。先创建管理员 ID 1，再写入六个合成同学、画像、需求、临时状态、申请和一组聊天。
这些不是其他队友的真实账号；认证标识也是本地夹具。初始化通过真实 AI 审核，必要时会产生 API 费用。
重复执行不会重置聊天或信用，但会更新演示画像和状态。不要在真实用户库或团队已有库执行。

- 后台：`http://127.0.0.1:18080`，点击本地体验账号登录。
- 微信开发者工具：导入 `apps/miniprogram`，AppID 使用团队有权限的配置。当前 `config.js` 为 `localDemo: true`，请求本机 18080。
- 本地 HTTP 调试需要由开发者在工具中按需启用本地调试设置。该设置不提交给其他成员。
- 小程序“我的”底部可切换 A/B/C 合成账号，验证双方申请、沟通、到场与互评。
- 停止：`python scripts/local/run.py stop`，保留数据库卷；状态：`python scripts/local/run.py status`。

Windows 优先使用 PATH 中的 Docker Desktop 客户端；未找到时调用默认 WSL 发行版中的 Docker。
如确需特定 WSL 或独立 daemon，可在私有环境文件中设置 `LOCAL_DOCKER_DISTRO` 和 `LOCAL_DOCKER_HOST`。
默认不依赖作者机器上的发行版或 socket。

`start --cached` 仅供已有 `ouc-tongpin-demo-*` 基础镜像与本机 jar / dist 的开发环境使用，首次拉取请使用普通 `start`。
`start --services api web` 可仅更新指定应用服务，保留其他服务与数据库。

## 合并到已有数据库

新建空卷时会自动执行 `infra/db/init/01-schema.sql`。已有数据库不会重新执行初始化文件；先备份，再手动执行
`infra/db/migrations/20261201-companion-loop.sql`，最后启动新版服务。此迁移使用 `CREATE TABLE IF NOT EXISTS`，新增九张表，不删除旧数据。

本地规则：信用初始 80，范围 0～100；双方到场各加 2；评价 1/2 星减 1，3 星不变，4/5 星加 1；每天正向加分最多 5。
同一对账号每个方向终身互评一次。重复请求通过事务、锁和唯一键防止重复计分。核实失约可扣 5 分，同一对的该失约事件只扣一次。
这是一版已实现的规则，组内若调整为“每活动一次”，需要同时增加活动实例及迁移，不能只改按钮。

后台角色来自 `ADMIN_USER_IDS`，应填写实际管理员数据库 ID，不要照搬本地 ID 1。
主 Compose 文件从 `.env` 读取配置；本地脚本从 `.env.local-buddy` 读取配置，二者不要混用。
回滚代码时保留新增表与数据，恢复前一版本；不要以删除数据库卷代替回滚。

## 真人联调与范围

真机无法访问开发者电脑的 `127.0.0.1`。真人联调需公共 HTTPS 后端、微信合法域名、团队 AppID 与服务端 WX_SECRET，
关闭小程序 `localDemo` 与服务端 `WX_MOCK_ENABLED`，并将 `baseURL` 改为实际地址。
当前有真实 `wx.login` 接口适配，但尚未完成真实微信平台与学校认证验收；学校认证流程仍需团队对接。
不要给真人直接写入演示学号来冒充完成认证。

消息为持久化文字消息，按页面刷新读取；未实现 WebSocket 推送或微信订阅通知。状态 24 小时到期即不可见，定时清理，不进入匹配算法。
AI 不可用、不确定或返回格式错误时，提交返回失败供用户重试；不会自动生成一个不存在的人工审核队列。

## 开发检查

- 小程序：在 `apps/miniprogram` 执行 `npm ci && npm run lint && npm test && npm run check:project`。
- 后台：在 `apps/admin-web` 执行 `npm ci && npm run lint && npm run test -- --run && npm run build`。
- Java：在 `services/api-server` 执行 `mvn -B verify`，要求 Java 17。
- Python：在 `services/algo` 安装 `requirements-dev.txt` 后执行 `ruff check app tests scripts` 和 `pytest`。
- 集成验收：隔离本地环境已初始化后执行 `python scripts/local/acceptance.py`，只清理本轮创建的合成账号；报告写入被忽略的 `qa-private/local-buddy/`。

GitHub 流水线通过 `infra/docker-compose.ci.yml` 加载合成 Chat Completions 服务，验证真实容器之间的 AI 协议和失败阻断；
此服务不使用付费密钥、不评估 DeepSeek 准确率，部署时不要加载该 CI 覆盖文件。旧词库的纯函数回归保留用于旧模块复用，在线审核入口使用 `AiModerationService`。

微信界面与真人流程由项目成员在开发者工具 / 真机验收，自动化通过不等于完成这部分验收。
