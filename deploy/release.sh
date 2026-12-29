#!/usr/bin/env bash
# 更新程序：先备份，换成新版本，启动不了就自动换回旧版本。
# 用法：release.sh heartlink.tar.gz（打包方法见 README“上线”）
# 数据库的改动不会退回。旧版本能在改过的数据库上启动；万一数据有问题，用刚才那份备份恢复。
set -euo pipefail
root=${HEARTLINK_ROOT:-/opt/heartlink} health=${HEALTH_URL:-http://127.0.0.1:8180/api/health}
pack=${1:?用法：release.sh heartlink.tar.gz}
new="$root/releases/$(date +%Y%m%d-%H%M%S)" old=$(readlink -f "$root/current" 2>/dev/null || true)
healthy() { for _ in $(seq 60); do sleep 2; if curl -fs -o /dev/null "$health"; then return 0; fi; done; return 1; }

mkdir -p "$new"
tar -C "$new" -xzf "$pack"
for f in server/target/heartlink-server.jar web/dist/index.html admin/dist/index.html deploy/backup.sh; do
  if [ ! -f "$new/$f" ]; then echo "压缩包里没有 $f" >&2; rm -rf "$new"; exit 1; fi
done
chmod -R u=rwX,go=rX "$new"
if [ -d "$old" ]; then bash "$old/deploy/backup.sh"; fi

ln -sfn "$new" "$root/current"
systemctl restart heartlink
if healthy; then
  echo "已更新：$new"
  # 只留最近 5 个版本
  find "$root/releases" -mindepth 1 -maxdepth 1 -type d | sort -r | tail -n +6 | while read -r d; do if [ "$d" != "$old" ]; then rm -rf "$d"; fi; done
  exit 0
fi
echo "新版本没有启动成功，日志：journalctl -u heartlink -n 100" >&2
if [ -d "$old" ]; then
  ln -sfn "$old" "$root/current"
  systemctl restart heartlink
  if healthy; then echo "已换回旧版本：$old" >&2; else echo "旧版本也没有启动成功，请马上查看日志" >&2; fi
fi
exit 1
