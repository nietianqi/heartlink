-- 本系统改了订阅以后，支付服务商那边也要改；没有同步成功的留在这里，由定时任务重试。
alter table subscriptions
  add sync_due datetime(3) comment '还没有同步到支付服务商；为空表示已一致',
  add sync_no int not null default 0 comment '每次改动加 1，防止旧状态覆盖新状态',
  add sync_tries int not null default 0,
  add key k_sync (sync_due),
  add key k_contract (contract_id);
