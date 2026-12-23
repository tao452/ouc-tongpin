# 学生邮箱认证

## 一次性配置

先按 README 初始化环境文件，再在仓库根目录运行以下命令之一。脚本需要 Python 3.9+，会替换对应环境文件中的发信设置。授权码隐藏输入，测试收件人留空时允许向各自的海大学生邮箱投递。填写测试地址只会限制可投递的范围，不会将他人的验证码转发到该地址。

- 标准服务器运行 `python scripts/local/configure_mail.py --standard`，然后按下文启动标准服务。
- 本机真发信运行 `python scripts/local/configure_mail.py`，然后运行 `python scripts/local/run.py start`。仅更新已运行环境的 API 可使用 `python scripts/local/run.py start --services api`。

## 团队共用后端

由维护者部署一套标准 API，其他同学在小程序连接同一个 HTTPS API，无需持有 QQ 授权码。GitHub 临时测试环境会在任务结束后回收，不能作为共用后端。

1. 按根目录 README 准备标准 Compose 环境。发件人和登录账号由维护者显式选择，CAMPUS_MAIL_FROM 和 CAMPUS_MAIL_USERNAME 填相同的 QQ 邮箱地址，服务器为 smtp.qq.com，端口 465，使用 TLS。维护者在部署平台的密钥管理中设置 `CAMPUS_MAIL_PASSWORD`，或写入服务器私有的 `.env`，值为 QQ 邮箱 SMTP 授权码。不要提交授权码、写入小程序或分享 Compose 完整配置输出。
2. 新库会自动建表。已有数据库请先备份，再用有建表权限的账号在业务库执行 [迁移脚本](db/migrations/20261223-campus-email.sql)。若从好友功能上线前的版本升级，还需按版本执行一次[搭子关系迁移](db/migrations/20261223-add-buddy-relation.sql)。保留原有 ANON_ID_SECRET，避免改变已绑定邮箱的标识。
3. 在仓库根目录运行 `docker compose --env-file .env -f infra/docker-compose.yml up -d --build --wait`。共享服务必须关闭模拟登录，配置真实微信登录、HTTPS 和小程序合法域名。不要公开本机演示服务或 Mailpit。
4. 统一发布小程序配置，将 `apps/miniprogram/config.js` 中的 baseURL 指向该 HTTPS 网关，localDemo 设为 false。只使用邮箱认证时无需配置学校统一登录。未登记学校回调时请勿将门户首页当作认证结果。
5. 在“我的 → 去认证”输入本人可接收校外邮件的学生邮箱别名，点击“获取验证码”。检查收件箱和垃圾邮件，输入 6 位验证码，看到“认证成功”后返回复查。验证码 5 分钟有效，重发间隔 60 秒。SMTP 接受邮件不代表最终送达。

## 答辩演示

本地用未认证体验账号在“我的”选择“去认证”，输入测试别名，打开本机 Mailpit 获取验证码。成功后再展示发布或申请。若仅演示已认证后的互动，可直接切换至已认证体验账号。以上流程不连接学校，不再模拟学校登录成功。真发信仅证明学生邮箱归属。学校统一登录是独立入口，须提前登记回调并配置 OUC_CALLBACK_BASE、OUC_VALIDATE_URL，由后端校验票据后才会显示成功。

## 独立本机部署

通过 `python scripts/local/run.py start` 启动的模拟环境默认只投递至 [本机收件箱](http://127.0.0.1:18025)，可使用测试别名走完流程。此环境的认证状态仅供本地测试。

如需在独立开发机真发信，使用自己的发信账号，在私有 `.env.local-buddy` 中设置 CAMPUS_MAIL_HOST、CAMPUS_MAIL_PORT、CAMPUS_MAIL_USERNAME、CAMPUS_MAIL_FROM 和 CAMPUS_MAIL_PASSWORD 后重新创建 API 容器。标准部署若缺少授权码会报告发信服务未配置。独立部署不会继承其他机器的授权码。
