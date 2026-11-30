#!/bin/sh
# Run by the MySQL entrypoint as administrator, after the schema exists.
# Password travels via environment, never SQL or command-line arguments.
set -eu
case "$MYSQL_USER" in ''|root|*[!A-Za-z0-9_]*) exit 1;; esac
case "$MYSQL_DATABASE" in ''|*[!A-Za-z0-9_]*) exit 1;; esac
# Match the official entrypoint's literal database grant (underscore is a SQL wildcard).
database_grant=$(printf '%s' "$MYSQL_DATABASE" | sed 's/_/\\_/g')
MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -u root "$MYSQL_DATABASE" <<SQL
REVOKE ALL PRIVILEGES ON \`$database_grant\`.* FROM '$MYSQL_USER'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE ON \`$database_grant\`.* TO '$MYSQL_USER'@'%';
SQL
