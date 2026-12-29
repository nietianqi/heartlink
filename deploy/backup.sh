#!/usr/bin/env bash
# 备份数据库和会员照片，加密后放到 BACKUP_DIR，并删除过期的备份。由 heartlink-backup.timer 每天运行，也可以手动运行。
# 证件图像、自拍和证明文件（STORAGE_DIR/ids）不备份：隐私政策写明审核后按期删除，留在备份里就做不到了。
# 需要 MySQL 8 的 mysqldump、openssl、gzip、tar。
set -euo pipefail
umask 077
# shellcheck source=/dev/null
source "${BACKUP_ENV:-/etc/heartlink/backup.env}"
stamp=$(date +%Y%m%d-%H%M%S)
db="$BACKUP_DIR/heartlink-$stamp.sql.gz.enc" files="$BACKUP_DIR/heartlink-$stamp.files.tar.enc"

alert() {
  echo "$1" >&2
  if [ -n "${ALERT_CMD:-}" ]; then bash -c "$ALERT_CMD" || true; fi
  exit 1
}
failed() {
  rm -f "$db" "$files" "$BACKUP_DIR/heartlink-$stamp.sha256"
  alert "备份失败"
}
trap failed ERR

lock() { openssl enc -aes-256-cbc -pbkdf2 -iter 600000 -salt -pass "file:$BACKUP_KEY_FILE"; }
unlock() { openssl enc -d -aes-256-cbc -pbkdf2 -iter 600000 -pass "file:$BACKUP_KEY_FILE"; }

mkdir -p "$BACKUP_DIR"
[ -s "$BACKUP_KEY_FILE" ]
[ -d "$STORAGE_DIR" ]

# 先数据库后照片：备份期间新传的照片只会多，不会少。密码不出现在进程列表里。
# 去掉触发器的 DEFINER，这样用别的数据库账号也能恢复。
mysqldump --defaults-extra-file=<(printf '[client]\nuser="%s"\npassword="%s"\n' "$DB_USER" "$DB_PASSWORD") \
  -h "$DB_HOST" -P "$DB_PORT" --protocol=tcp --single-transaction --triggers --no-tablespaces --set-gtid-purged=OFF --default-character-set=utf8mb4 "$DB_NAME" \
  | sed -E '/^\/\*!50003 CREATE\*\//s/DEFINER=`[^`]*`@`[^`]*`//' | gzip | lock > "$db"
tar -C "$STORAGE_DIR" --exclude=./ids --exclude='*.tmp' --warning=no-file-changed -cf - . | lock > "$files"

# 重新解密读一遍，确认能打开、内容完整
[ "$(unlock < "$db" | gunzip | tail -n 1 | grep -c 'Dump completed')" = 1 ]
unlock < "$files" | tar -tf - > /dev/null
(cd "$BACKUP_DIR" && sha256sum "heartlink-$stamp.sql.gz.enc" "heartlink-$stamp.files.tar.enc" > "heartlink-$stamp.sha256")

# 新的备份成功以后才删旧的
find "$BACKUP_DIR" -maxdepth 1 -type f -name 'heartlink-*' -mtime "+$((KEEP_DAYS - 1))" -delete
trap - ERR
echo "备份完成：heartlink-$stamp（数据库 $(du -h "$db" | cut -f1)，照片 $(du -h "$files" | cut -f1)）"
# 本机的备份已经做好，另存失败时保留它，只发通知
if [ -n "${OFFSITE_CMD:-}" ] && ! bash -c "$OFFSITE_CMD"; then alert "备份没有存到别的地方，本机的备份正常"; fi
