# AI 审核部署指南

目标：所有成员运行相同的后端审核逻辑，文字提交经 Java 后端调用算法服务，AI 允许后才入库。
拉取代码会获得审核功能，不会获得任何人的模型密钥。密钥由部署负责人配置在服务端。

## 1. 先确定连接哪套后端

| 使用方式 | 谁配置 AI 密钥 | 其他成员需要做什么 |
|---|---|---|
| 共用团队后端（推荐联调使用） | 后端负责人在团队服务器配置一次 | 小程序连接负责人提供的 HTTPS 地址，所有人使用同一数据库 |
| 各自部署完整系统 | 每位部署者在自己的后端配置有效密钥 | 按下文启动；每套环境拥有自己的数据库 |

独立部署可使用个人 API key，也可由负责人私下配置专用团队 key；费用归 key 所属账号。
共用后端时不需要把 key 分发给前端成员。禁止把 key 写入小程序、管理端、镜像、GitHub 或截图。

## 2. 标准部署：配置根目录 `.env`

需要 Python 3.11+、Docker Engine / Docker Desktop 和 Compose v2。以下命令均在仓库根目录执行。
首次拉取选择 `develop`；已有工作目录先保留自己的修改，再更新到目标版本。

```text
git clone --branch develop https://github.com/tao452/ouc-tongpin.git
cd ouc-tongpin
python scripts/deploy/run.py init
```

`init` 从 `.env.example` 创建被 Git 忽略的 `.env`，随机生成数据库、Redis、JWT 和匿名化密钥；
已有 `.env` 会原样保留，不会覆盖数据库密码。不要用 CI 的测试配置代替这里的部署配置。

用本机编辑器打开 `.env`，填写以下三项；下面的占位文字必须替换为真实值：

```dotenv
MODERATION_AI_BASE_URL=https://api.deepseek.com
MODERATION_AI_MODEL=deepseek-v4-flash
MODERATION_AI_API_KEY=在服务端填写你的有效API密钥
```

- 在 [DeepSeek 开放平台](https://platform.deepseek.com/) 创建 API key，确认账号具备调用额度。
- 地址与模型默认值依据 [DeepSeek 官方接入文档](https://api-docs.deepseek.com/)。更换提供商时填写其实际支持的模型，必须兼容 Chat Completions 与 JSON 输出。
- `BASE_URL` 是 API 根路径，不要在末尾加 `/chat/completions`。除本机调试外须使用 HTTPS。
- 项目读取的是 `MODERATION_AI_API_KEY`；仅设置 `DEEPSEEK_API_KEY` 不会自动生效。
- 标准环境还需填写团队的 `WX_APPID`、`WX_SECRET`，保持 `WX_MOCK_ENABLED=false`；`ADMIN_USER_IDS` 填实际管理员用户 ID。

如果已在终端或部署平台设置同名环境变量，它可能覆盖 `.env`；排查时仅确认是否设置，不打印密钥。
优先级见 [Docker Compose 官方说明](https://docs.docker.com/compose/how-tos/environment-variables/envvars-precedence/)。

## 3. 启动并确认真的能调用 AI

```text
python scripts/deploy/run.py start
```

入口会检查 Compose 配置、构建并等待服务启动，随后在实际算法容器内执行一次 AI 检查。
缺 key 时配置检查失败；无效 key、额度耗尽、网络故障或返回格式错误会使最终检查失败，命令以非零状态退出。
检查失败会保留运行容器和数据库以便排查，不会自动删除数据，也不能将本次部署视为已就绪。

成功时能看到类似结果：

```json
{"engine":"ai","provider":"api.deepseek.com","model":"deepseek-v4-flash","status":"PASS"}
```

检查只发送一条固定的普通校园文本，不创建业务数据、不输出密钥，会消耗少量模型额度。
PASS 证明当时能调用模型，不能代表所有内容判定准确或今后永不故障；`/health` 只检查进程存活。
真实业务中，AI 要求补充语境返回 422；提供商故障返回 503 并阻止写入，不回退到词库或直接放行。

后续单独检查、查看状态和停止（保留数据库）：

```text
python scripts/deploy/run.py verify
python scripts/deploy/run.py status
python scripts/deploy/run.py stop
```

修改 `.env` 的 AI 配置后，重新创建算法容器加载新值，再检查；只执行 `restart` 不会加载新环境变量：

```text
docker compose --env-file .env -f infra/docker-compose.yml up -d --force-recreate algo
python scripts/deploy/run.py verify
```

## 4. 让其他成员连接团队后端

负责人完成上面的启动和 PASS 检查后，提供团队后端 HTTPS 地址。默认 Compose 仅监听服务器本机的
`127.0.0.1:8080`；还需在已有服务器配置域名、证书和 HTTPS 反向代理。本仓库不会自动申请服务器或域名。

公网入口只转发业务 API 和管理端；在外层反向代理中禁止 `/api/moderation/` 与 `/internal/`，
算法服务只供 Java 后端在 Docker 内网调用。内层本地网关保留审核测试路由，不能原样暴露到公网。
例如在外层 Nginx 的 HTTPS `server` 中设置以下规则，并把其他请求代理到 `http://127.0.0.1:8080`：

```nginx
location ^~ /api/moderation/ { return 404; }
location ^~ /internal/ { return 404; }
location / { proxy_pass http://127.0.0.1:8080; }
```

成员在 `apps/miniprogram/config.js` 设置负责人给出的实际地址，关闭演示模式：

```javascript
module.exports = { baseURL: 'https://替换为团队后端域名', localDemo: false };
```

在微信平台配置对应 AppID 的 request 合法域名，服务端使用同一 AppID/Secret，并保持模拟登录关闭。
真机上的 `127.0.0.1` 指向手机自身，不能用它连接团队服务器。管理端使用同一 HTTPS 地址。
成员通过正常登录发布一条普通搭子需求，确认审核通过并保存；不要向前端添加模型 key。

## 5. 使用 18080 隔离本地版本的成员

该入口使用 `.env.local-buddy` 和独立数据库，与标准入口的 `.env` 不通用。执行：

```text
python scripts/local/run.py init
```

在 `.env.local-buddy` 填写上文三项 AI 配置，再执行 `python scripts/local/run.py start`。
启动成功后同样自动检查 AI；单独复查用 `python scripts/local/run.py verify`，自动沿用所选 Docker / WSL daemon。
更换 AI 配置后可执行 `python scripts/local/run.py start --services algo`，重新创建服务并检查。
完整说明见 [本地启动文档](../scripts/local/README.md)。不要对团队已有数据库运行演示数据初始化。

## 6. 常见失败怎么处理

| 现象或检查结果 | 处理 |
|---|---|
| `Configuration check failed` / 缺少 `MODERATION_AI_API_KEY` | 确认 Docker Compose 可用，并检查所用入口对应的环境文件和必填值；不要混用两份环境文件 |
| `AI_NOT_CONFIGURED` | 检查三项配置是否完整，URL 是否为允许的地址，再创建算法容器 |
| `AI_AUTH_FAILED` | 检查 key 是否有效、已撤销或属于其他提供商 |
| `AI_QUOTA_EXHAUSTED` / `AI_RATE_LIMITED` | 检查额度、账户限制和并发，恢复后重试 |
| `AI_TIMEOUT` / `AI_NETWORK_ERROR` | 检查算法容器到模型服务的网络、DNS、代理和防火墙 |
| `AI_INVALID_RESPONSE` / `AI_UNAVAILABLE` | 核对模型与接口兼容性、服务商状态；查看固定错误码，不公开原始内容和密钥 |
| `AI_REVIEW_REQUIRED` / `SYNTHETIC_TEXT_BLOCKED` | 检查未通过；核对模型行为后重试，不绕过审核；业务内容可修改或补充语境 |
| 修改 key 后仍失败 | 在正确 Docker daemon 重新创建 `algo`，再执行对应入口的 `verify` |

CI 使用合成提供商验证协议和失败阻断，不证明真实模型可用。团队部署不要叠加 `infra/docker-compose.ci.yml`。
