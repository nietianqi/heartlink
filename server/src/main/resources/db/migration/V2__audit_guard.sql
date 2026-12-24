-- 操作日志不可修改；只有保存满 3 年的可以由清理任务删除。
-- MySQL 开启 binlog 时，创建触发器需要 log_bin_trust_function_creators=1（RDS 在参数组里设置）。
create trigger audit_no_update before update on audit_logs for each row
  signal sqlstate '45000' set message_text = 'audit_logs is append-only';
DELIMITER $$
create trigger audit_no_delete before delete on audit_logs for each row
begin
  if old.created_at >= now() - interval 3 year then
    signal sqlstate '45000' set message_text = 'audit_logs is append-only';
  end if;
end$$
DELIMITER ;
