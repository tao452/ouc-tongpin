# OUC同频 · 后端运维手册

> 对应 M5 后端交付物清单：`docs/ops/` 运维手册（W12）。
> 面向 api-server 的部署、配置、监控与故障处理；不含生产密钥与账号。

## 1. 服务构成

| 服务 | 镜像 / 构建 | 端口 | 健康检查 |
| --- | --- | --- | --- |
| mysql | `mysql:8.0` | 宿主 `3307` → 容器 `3306` | `SELECT 1` |
| redis | `redis:7-alpine` | `6379` | `redis-cli ping` |
| api | `services/api-server` | `8080` | `GET /internal/health` |
| algo | `services/algo` | `8000` | `GET /health` |
| web | `infra/Dockerfile.web` | `8080` | 依赖 api/algo 健康 |

编排文件：`infra/docker-compose.yml`（另有 `.local.yml` / `.ci.yml`）。

## 2. 启动与停止

```bash
cd infra
docker compose up -d          # 一键起全套，依赖按 healthcheck 顺序就绪
docker compose ps             # 查看各服务健康状态
docker compose logs -f api    # 跟踪 api 日志
docker compose down           # 停止（数据卷保留）
```

## 3. 环境变量

以下变量在 `infra/docker-compose.yml` 中注入，服务端必填项需在部署环境显式设置：

| 变量 | 用途 |
| --- | --- |
| `MYSQL_ROOT_PASSWORD` / `MYSQL_PASSWORD` | 数据库口令（必填） |
| `REDIS_PASSWORD` | Redis 口令（必填） |
| `ANON_ID_SECRET` | 匿名 ID 派生密钥，≥ 32 字节（必填） |
| `JWT_SECRET` | JWT 签名密钥，≥ 32 字节（必填） |
| `WX_APPID` / `WX_SECRET` / `WX_MOCK_ENABLED` | 微信小程序登录，演示可置 mock=true |
| `OUC_LOGIN_URL` / `OUC_VALIDATE_URL` / `OUC_CALLBACK_BASE` | 校内 CAS 认证端点 |
| `OUC_MOCK_ENABLED` | 仅本地/CI 演示可 true，**生产必须 false** |
| `ADMIN_USER_IDS` | 管理端白名单用户 ID，逗号分隔；留空 = 无人可访问 |
| `MODERATION_AI_API_KEY` / `MODERATION_AI_MODEL` | 内容审核大模型 |

> 管理角色只从服务端 `ADMIN_USER_IDS` 下发，不接受客户端提交的 `userId` 或 JWT 中的 roles 声明。

## 4. 初始化与迁移

- 首次启动：`infra/db/init/01-schema.sql`（幂等 `IF NOT EXISTS`）与 `02-runtime-permissions.sh` 由 MySQL 容器自动执行。
- 增量变更：按时间顺序执行 `infra/db/migrations/*.sql`，脚本均设计为可重放（先查索引/列是否存在）。
- 迁移清单：`20261109-checkin-unique`、`20261115-auth-identity-unique`、`20261115-treehole-identity-separation`、`20261118-user-profile`、`20261130-team-space`、`20261201-companion-loop`、`20261201-match-application`、`20261202-us11-time-filter`、`20261205-add-auth-verified`、`20261205-us41-application-dedupe`、`20261213-crisis-alert`。

## 5. 统一返回与错误码

接口统一返回 `Result<T>`：`{ "code": 0, "message": "success", "data": ... }`，`code = 0` 为成功；非 0 见 `message`。业务异常由全局异常处理器拦截，不向前端暴露堆栈。

## 6. 监控指标与日志红线

- 关注指标：QPS、接口 P95、错误率、慢 SQL、缓存命中率、各服务 healthcheck 状态。
- 日志脱敏红线：**禁止打印手机号、学号、openid、JWT 密钥**；匿名内容通过 `treehole_identity` 私有映射剥离真实 `user_id`。
- 备份与回滚操作见 `docs/ops/backup_drill.md`。

## 7. 常见故障处理

| 现象 | 排查方向 |
| --- | --- |
| api 起不来 | 看 `docker compose logs api`；确认 `JWT_SECRET`/`ANON_ID_SECRET` 长度、MySQL/Redis 是否 healthy |
| 管理端接口 403 | 检查 `ADMIN_USER_IDS` 是否包含当前用户 ID |
| 校内认证回调失败 | 核对 `OUC_LOGIN_URL`/`OUC_VALIDATE_URL`/`OUC_CALLBACK_BASE`；一次性 state 有效期 300s |
| 审核服务不可用 | algo 返回 503 时主流程有降级，检查 `MODERATION_AI_API_KEY` 与超时配置 |
| 数据库连接失败 | 核对 `DB_URL` 端口（宿主 3307 / 容器内 3306）与口令 |

## 8. 安全红线

- 不直推 `develop` / `main`，不 force push 共享分支；feature 分支从 develop 拉出。
- 不提交 `.env`、`.pem`、`.key`、密钥与测试账号（CI guard 会拦截）。
- 涉及表结构或权限的变更须两人评审，CI 全绿后合并。
