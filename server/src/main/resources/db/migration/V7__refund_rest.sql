-- 按规则要全额退回的订单，如果另一笔部分退款还没处理完，先记下原因；那一笔有结果后，自动退剩下的
alter table orders add column give_back varchar(200) comment '等另一笔退款处理完后，退回剩下全部金额的原因' after refunded_amount;
