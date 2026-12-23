# api-server 部署备忘

服务都在 `infra/docker-compose.yml`，本地一条命令起全套：

```bash
cd infra && docker compose up -d
```

五个容器：mysql（宿主 3307 → 容器 3306）、redis（6379）、api（8080）、algo（8000）、web（8080）。api 和 web 都等各自依赖 healthcheck 通过才起，所以哪次起不来，先 `docker compose ps` 看谁没 healthy，再 `docker compose logs -f <服务名>` 追日志。

第一次部署最容易漏的是 `JWT_SECRET` 和 `ANON_ID_SECRET`，两个都要求至少 32 字节，短了直接起不来。另外 `MYSQL_ROOT_PASSWORD`、`MYSQL_PASSWORD`、`REDIS_PASSWORD`、`MODERATION_AI_API_KEY` 也得给。完整变量在 `application.yml` 和 compose 里，常用的几个：

- `WX_APPID` / `WX_SECRET` / `WX_MOCK_ENABLED`：微信登录，本地没小程序密钥就开 `WX_MOCK_ENABLED=true`
- `OUC_LOGIN_URL` / `OUC_VALIDATE_URL` / `OUC_CALLBACK_BASE`：校内 CAS 那几个地址，按 my.ouc.edu.cn 实际暴露的配；`OUC_MOCK_ENABLED` 演示可以 true，上线前一定改回 false
- `ADMIN_USER_IDS`：管理端白名单，逗号分隔的用户 id。管理权限只认这个，不看前端传什么；留空就谁都进不去，调试时记得先把自己 id 填进去
- `JWT_EXPIRE_MINUTES`：默认 120

数据库首次启动会跑 `infra/db/init/` 下的 `01-schema.sql`、`02-runtime-permissions.sh`、`03-crisis.sql`。后面改表走 `infra/db/migrations/`，目前 11 个脚本，都是先查存不存在再改，重复跑没问题。

接口契约在 `packages/contract/openapi.yaml`，统一返回 `{code, message, data}`，`code=0` 是成功。大致几块：`/api/auth` 登录和校内认证、`/api/match` 需求广场和匹配申请、`/api/companion` 搭子会话和信用、`/api/admin` 运营统计和危机预警、`/api/moderation` 内容审核。

后端测试在 `services/api-server/src/test/java`，26 个类。CI 按改动目录触发对应模块检查，只动 docs 不会跑这些；`guard` 每次都查 commit 格式、敏感文件（.env/.pem/.key）和超过 5MB 的文件。

两个坑记一下：
- 管理端 403，八成是 `ADMIN_USER_IDS` 没加自己
- 跑全量测试时 `BuddySquareMappingTest` 会报 lambda cache 找不到，是测试没起 Spring 上下文导致的，不是业务代码的问题
