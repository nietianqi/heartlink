#!/usr/bin/env bash
# 把一份备份恢复到新的数据库和新的目录里，不会动正在使用的数据。检查没有问题以后，再改 app.env 切换过去。
# 用法：restore.sh 20261229-033000            恢复到数据库 heartlink_20261229_033000 和目录 STORAGE_DIR-20261229-033000
# 每个月试一次，确认备份真的能用。
set -euo pipefail
umask 077
# shellcheck source=/dev/null
source "${BACKUP_ENV:-/etc/heartlink/backup.env}"
stamp=${1:-}
if [[ ! $stamp =~ ^[0-9]{8}-[0-9]{6}$ ]]; then
  echo "用法：restore.sh 备份时间。现有的备份：" >&2
  find "$BACKUP_DIR" -maxdepth 1 -name 'heartlink-*.sha256' 2>/dev/null | sed -E 's/.*heartlink-(.*)\.sha256/  \1/' | sort >&2
  exit 1
fi
name="${DB_NAME}_${stamp/-/_}" dir="${STORAGE_DIR%/}-$stamp"
unlock() { openssl enc -d -aes-256-cbc -pbkdf2 -iter 600000 -pass "file:$BACKUP_KEY_FILE"; }
sql() { mysql --defaults-extra-file=<(printf '[client]\nuser="%s"\npassword="%s"\n' "$DB_USER" "$DB_PASSWORD") -h "$DB_HOST" -P "$DB_PORT" --protocol=tcp --default-character-set=utf8mb4 -N "$@"; }

(cd "$BACKUP_DIR" && sha256sum --quiet -c "heartlink-$stamp.sha256")
if [ -e "$dir" ]; then echo "目录已经存在：$dir" >&2; exit 1; fi
if [ -n "$(sql -e "show databases like '${name//_/\\_}'")" ]; then echo "数据库已经存在：$name" >&2; exit 1; fi

sql -e "create database \`$name\` character set utf8mb4 collate utf8mb4_0900_ai_ci"
unlock < "$BACKUP_DIR/heartlink-$stamp.sql.gz.enc" | gunzip | sql "$name"
mkdir -p "$dir"
unlock < "$BACKUP_DIR/heartlink-$stamp.files.tar.enc" | tar -C "$dir" -xf -
if [ "$(id -u)" = 0 ] && [ -d "$STORAGE_DIR" ]; then chown -R --reference="$STORAGE_DIR" "$dir"; fi

sql "$name" -e "select concat('会员 ', (select count(*) from users), '，消息 ', (select count(*) from messages), '，订单 ', (select count(*) from orders), '，触发器 ', (select count(*) from information_schema.triggers where trigger_schema='$name'))"
echo "照片文件 $(find "$dir" -type f | wc -l)"
cat <<T
已恢复到数据库 $name 和目录 $dir。
要切换过去：停止服务，把 app.env 的 DB_URL 和 STORAGE_DIR、backup.env 的 DB_NAME 和 STORAGE_DIR 改成上面的名字，再启动。
切换以后要做的事见 README“恢复以后”。
T
