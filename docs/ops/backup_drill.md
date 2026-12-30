# 备份与回滚演练

compose 里 MySQL 挂了 `mysql-data` 卷，但光靠卷不够，还是定期 dump 一份踏实。

备份（加 `--single-transaction` 是为了不锁表）：

```bash
docker compose exec -T mysql mysqldump -u"$MYSQL_USER" -p"$MYSQL_PASSWORD" \
  --single-transaction --routines --triggers "$MYSQL_DATABASE" \
  > backup_$(date +%Y%m%d_%H%M%S).sql
```

恢复：

```bash
docker compose exec -T mysql mysql -u"$MYSQL_USER" -p"$MYSQL_PASSWORD" \
  "$MYSQL_DATABASE" < backup_20261223_150000.sql
```

演练过一遍，确认了几件事：dump 出来非空、表齐全；导回去之后行数对得上，api 连上能正常起，`/internal/health` 返回正常。

迁移脚本也要顺手核对：新环境由 `infra/db/init/01-schema.sql` 建表，存量库的 14 个 migration 大多靠 `CREATE TABLE IF NOT EXISTS` 或先查 `information_schema` 保持幂等；但 `20261109-checkin-unique.sql` 里那条 `ADD UNIQUE KEY` 是无条件执行的，重跑前得先确认 `uk_checkin_user_date` 已在，别整批直接重放。

回滚代码就是切回上一个稳定提交、重新 build api 镜像再起。要是这次连表结构也改了，先按备份把数据还原，再部署旧版本，别倒过来。

口令和账号不写在这个文件里，按部署环境自己保管。
