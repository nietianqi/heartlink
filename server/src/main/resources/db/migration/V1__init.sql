-- HeartLink 首版数据库结构（MySQL 8）
-- 约定：
--   所有时间为日本时间（JST，日本没有夏令时），由应用写入，不用数据库默认值；
--   *_enc  为应用层 AES-256-GCM 密文；*_hash 为 HMAC-SHA256 摘要，只用于查找和去重。

-- ============ 会员 ============
create table users (
  id bigint primary key auto_increment,
  member_no varchar(20) not null unique comment 'M-10001',
  phone_enc varchar(255), phone_hash char(43) unique,
  email_enc varchar(512), email_hash char(43) unique,
  status varchar(20) not null comment 'waitlist 候补|onboarding 待完善|open 正常流程|disabled 年龄未通过停用|banned 封禁|pending_delete 待注销|deleted 已注销',
  gender char(1), birth_date date, pref varchar(20), city varchar(40),
  declaration json comment '三项声明内容与时间',
  waitlist_reason varchar(10) comment 'city|ratio', waitlisted_at datetime(3), waitlist_invited_at datetime(3),
  profile_status varchar(12) not null default 'none' comment 'none|reviewing|approved|rejected',
  age_status varchar(12) not null default 'none' comment 'none|reviewing|resubmit|approved|failed',
  live_verified boolean not null default false, edu_verified boolean not null default false, income_verified boolean not null default false,
  verified_at datetime(3) comment '成为认证会员的时间',
  paused boolean not null default false,
  restrict_level tinyint not null default 0 comment '0 无|1 不能喜欢和发起新对话|2 另外不能发消息',
  restrict_until datetime(3) comment '空=等待人工复核', restrict_reason varchar(200),
  banned_at datetime(3),
  delete_requested_at datetime(3), delete_reasons json, status_before_delete varchar(20), deleted_at datetime(3),
  settings json not null, filters json not null,
  created_at datetime(3) not null, last_active_at datetime(3) not null, open_count int not null default 0,
  key k_pool (status, gender, verified_at), key k_created (created_at)
);

create table profiles (
  user_id bigint primary key,
  -- 需要审核的文字：审核通过后才写入以下 5 列；draft 是本人看到的最新版本
  nickname varchar(40), occupation varchar(40), bio varchar(600), ideal_note varchar(300), hometown varchar(40),
  draft json not null,
  -- 选择项：立即生效
  height int, marriage varchar(12), has_children varchar(12), education varchar(12), marry_when varchar(12),
  income varchar(12), smoking varchar(12), drinking varchar(12), accept_children varchar(12),
  years_in_japan int, stay_plan varchar(12),
  company_enc varchar(512) comment '不对外展示，只用于隐藏公司', company_key char(43),
  tags json not null, hidden_fields json not null,
  ideal_age_min int, ideal_age_max int, ideal_prefs json not null,
  completeness int not null default 0, updated_at datetime(3) not null,
  constraint fk_profile_user foreign key (user_id) references users(id) on delete cascade
);
create table hidden_companies (
  user_id bigint not null, company_key char(43) not null, name_enc varchar(512) not null, created_at datetime(3) not null,
  primary key (user_id, company_key), key k_company (company_key),
  constraint fk_hc_user foreign key (user_id) references users(id) on delete cascade
);

create table photos (
  id bigint primary key auto_increment, user_id bigint not null, pos int not null,
  status varchar(10) not null comment 'pending|approved|rejected',
  file_key varchar(80) not null, phash char(16) not null, width int not null, height int not null,
  checks json not null, reasons json not null, note varchar(300), created_at datetime(3) not null,
  key k_user (user_id, pos), key k_phash (phash),
  constraint fk_photo_user foreign key (user_id) references users(id) on delete cascade
);
create table reviews (
  id bigint primary key auto_increment, user_id bigint not null,
  kind varchar(10) not null comment 'photo|profile', photo_id bigint, payload json not null, checks json not null,
  status varchar(20) not null default 'pending' comment 'pending|approved|rejected|rejected_restrict|canceled',
  reasons json not null, note varchar(300), auto boolean not null default false,
  created_at datetime(3) not null, decided_at datetime(3), decided_by bigint,
  key k_queue (status, created_at), key k_user (user_id, kind, created_at),
  constraint fk_review_user foreign key (user_id) references users(id) on delete cascade
);
create table age_checks (
  id bigint primary key auto_increment, user_id bigint not null,
  doc_type varchar(12) not null, attempt int not null, front_key varchar(80), selfie_key varchar(80),
  status varchar(12) not null comment 'reviewing|approved|resubmit|failed', needs_supervisor boolean not null default false,
  reason varchar(300), birth_on_doc date, doc_expiry date, doc_hash char(43) comment '证件号码不可逆摘要，号码本身不保存',
  live_match boolean, method varchar(12) not null default 'manual',
  created_at datetime(3) not null, decided_at datetime(3), decided_by bigint, images_deleted_at datetime(3),
  key k_queue (status, created_at), key k_doc (doc_hash), key k_user (user_id),
  constraint fk_age_user foreign key (user_id) references users(id) on delete cascade
);
create table age_records (
  id bigint primary key auto_increment, member_no varchar(20) not null, doc_type varchar(12) not null, result varchar(12) not null,
  method varchar(12) not null, decided_by bigint, decided_at datetime(3) not null
) comment '年龄核验记录：账号注销后仍按法律保留，不含姓名和证件号码';
create table blocklist (
  id bigint primary key auto_increment, kind varchar(10) not null comment 'phone|email|device|doc', hash char(43) not null,
  member_no varchar(20), reason varchar(10) not null comment 'banned|deleted|age', until_at datetime(3) comment '空=永久', created_at datetime(3) not null,
  key k_hash (kind, hash)
);

-- ============ 登录 ============
create table otps (
  id bigint primary key auto_increment, target_hash char(43) not null, channel varchar(6) not null, purpose varchar(10) not null,
  code_hash char(43) not null, created_at datetime(3) not null, expires_at datetime(3) not null, used_at datetime(3),
  key k_target (target_hash, created_at)
);
create table otp_locks (target_hash char(43) primary key, fails int not null default 0, locked_until datetime(3));
create table otp_attempts (id bigint primary key auto_increment, device_hash char(43) not null, created_at datetime(3) not null, key k_dev (device_hash, created_at));
create table sessions (
  token_hash char(43) primary key, user_id bigint not null, scope varchar(8) not null comment 'full|appeal', device_hash char(43),
  created_at datetime(3) not null, last_seen_at datetime(3) not null, expires_at datetime(3) not null,
  key k_user (user_id), constraint fk_session_user foreign key (user_id) references users(id) on delete cascade
);

-- ============ 推荐、喜欢、配对 ============
create table recs (
  id bigint primary key auto_increment, user_id bigint not null, target_id bigint not null,
  day date not null comment '推荐日，5:00 起算', kind varchar(8) not null comment 'daily|select（SVIP 每日精选）',
  rank_no int not null, score double not null, likes_you boolean not null default false, super_you boolean not null default false,
  state varchar(8) not null default 'pending' comment 'pending|liked|super|skipped', acted_at datetime(3), created_at datetime(3) not null,
  unique key u_day (user_id, day, target_id), key k_target (target_id, day),
  constraint fk_rec_user foreign key (user_id) references users(id) on delete cascade,
  constraint fk_rec_target foreign key (target_id) references users(id) on delete cascade
);
create table likes (
  id bigint primary key auto_increment, from_id bigint not null, to_id bigint not null, is_super boolean not null default false,
  status varchar(10) not null comment 'active|matched|declined|expired|removed',
  created_at datetime(3) not null, expires_at datetime(3) not null, blur_token char(32) not null unique,
  live tinyint generated always as (if(status in ('active','matched'), 1, null)) stored,
  unique key u_live (from_id, to_id, live), key k_to (to_id, status, created_at),
  constraint fk_like_from foreign key (from_id) references users(id) on delete cascade,
  constraint fk_like_to foreign key (to_id) references users(id) on delete cascade
);
create table skips (
  id bigint primary key auto_increment, from_id bigint not null, to_id bigint not null, created_at datetime(3) not null, undone_at datetime(3),
  key k_pair (from_id, to_id, created_at),
  constraint fk_skip_from foreign key (from_id) references users(id) on delete cascade,
  constraint fk_skip_to foreign key (to_id) references users(id) on delete cascade
);
create table matches (
  id bigint primary key auto_increment, a_id bigint not null comment '较小的会员 id', b_id bigint not null,
  status varchar(8) not null comment 'active|ended', created_at datetime(3) not null,
  ended_at datetime(3), ended_by bigint, end_reason varchar(12) comment 'block|unmatch|deleted|banned',
  seen_a boolean not null default false, seen_b boolean not null default false,
  first_message_at datetime(3), safety_tip_at datetime(3),
  live tinyint generated always as (if(status = 'active', 1, null)) stored,
  unique key u_live (a_id, b_id, live), key k_b (b_id, status),
  constraint fk_match_a foreign key (a_id) references users(id) on delete cascade,
  constraint fk_match_b foreign key (b_id) references users(id) on delete cascade
);
create table profile_views (
  viewer_id bigint not null, target_id bigint not null, day date not null, stealth boolean not null, viewed_at datetime(3) not null,
  primary key (viewer_id, target_id, day), key k_target (target_id, viewed_at),
  constraint fk_view_viewer foreign key (viewer_id) references users(id) on delete cascade,
  constraint fk_view_target foreign key (target_id) references users(id) on delete cascade
);
create table blocks (
  from_id bigint not null, to_id bigint not null, created_at datetime(3) not null, primary key (from_id, to_id), key k_to (to_id),
  constraint fk_block_from foreign key (from_id) references users(id) on delete cascade,
  constraint fk_block_to foreign key (to_id) references users(id) on delete cascade
);
create table usage_counters (
  user_id bigint not null, kind varchar(10) not null comment 'like|newchat|super|super_buy', period varchar(24) not null, used int not null default 0,
  primary key (user_id, kind, period), constraint fk_usage_user foreign key (user_id) references users(id) on delete cascade
);

-- ============ 会话与消息 ============
create table threads (
  id bigint primary key auto_increment, kind varchar(8) not null comment 'match|mm|support',
  match_id bigint unique, user_id bigint comment 'mm、support 会话的会员', staff_id bigint,
  created_at datetime(3) not null, last_message_id bigint, last_message_at datetime(3), needs_reply_since datetime(3),
  key k_user (user_id, kind),
  constraint fk_thread_match foreign key (match_id) references matches(id) on delete cascade,
  constraint fk_thread_user foreign key (user_id) references users(id) on delete cascade
);
create table messages (
  id bigint primary key auto_increment, thread_id bigint not null, sender varchar(8) not null comment 'member|staff|system', sender_id bigint,
  body_enc text not null, risk json not null, card json, created_at datetime(3) not null,
  key k_thread (thread_id, id), constraint fk_msg_thread foreign key (thread_id) references threads(id) on delete cascade
);
create table thread_members (
  thread_id bigint not null, user_id bigint not null, last_read_id bigint not null default 0,
  hidden_upto_id bigint not null default 0 comment '左滑删除：只删本方', hidden boolean not null default false,
  risk_ack_id bigint not null default 0, safety_seen boolean not null default false, last_push_at datetime(3),
  primary key (thread_id, user_id), key k_user (user_id),
  constraint fk_tm_thread foreign key (thread_id) references threads(id) on delete cascade,
  constraint fk_tm_user foreign key (user_id) references users(id) on delete cascade
);
create table risk_hits (
  id bigint primary key auto_increment, user_id bigint not null, thread_id bigint, target_id bigint, rules json not null, created_at datetime(3) not null,
  key k_user (user_id, created_at), constraint fk_risk_user foreign key (user_id) references users(id) on delete cascade
);

-- ============ 举报与处罚 ============
create table reports (
  id bigint primary key auto_increment, no varchar(40) not null unique comment 'RP-000001',
  source varchar(8) not null comment 'member|system', reporter_id bigint, target_id bigint not null, target_no varchar(20) not null, thread_id bigint,
  reason varchar(10) not null, detail varchar(600), screenshots json not null, excerpt_enc mediumtext comment '最近 20 条消息的加密副本',
  risk varchar(8) not null comment 'high|normal', status varchar(14) not null comment 'open|working|closed|appealing|appeal_closed', handler_id bigint,
  decision varchar(10) comment 'dismiss|warn|restrict|ban', decision_note varchar(1000), decided_by bigint, decided_at datetime(3),
  appeal_text varchar(1000), appeal_at datetime(3), appeal_result varchar(10) comment 'uphold|revoke', appeal_note varchar(1000), appeal_by bigint, appeal_decided_at datetime(3),
  created_at datetime(3) not null, due_at datetime(3) not null,
  key k_target (target_id, created_at), key k_queue (status, risk, created_at)
) comment '违规处理记录：账号注销后按法律保留';

-- ============ 付费 ============
create table payment_methods (
  user_id bigint primary key, provider varchar(10) not null, customer_id varchar(80) not null, method_id varchar(80) not null,
  brand varchar(20) not null, last4 char(4) not null, updated_at datetime(3) not null
) comment '只保存支付服务商的令牌和卡号后 4 位';
create table card_setups (
  id varchar(80) primary key, user_id bigint not null, provider varchar(10) not null, return_to varchar(200) not null, done boolean not null default false, created_at datetime(3) not null
);
create table subscriptions (
  id bigint primary key auto_increment, user_id bigint not null, plan varchar(6) not null comment 'VIP|SVIP|MM',
  status varchar(10) not null comment 'pending|active|grace|ended|refunded', price int not null,
  period_no int not null default 1, period_start datetime(3) not null, period_end datetime(3) not null, anchor_day int not null,
  auto_renew boolean not null default true, next_plan varchar(6) comment '当期结束后降级到的套餐',
  grace_until datetime(3), canceled_at datetime(3), ended_at datetime(3), reminded_for datetime(3), grace_noticed_on date,
  contract_id bigint, provider varchar(10) not null, provider_id varchar(80), created_at datetime(3) not null,
  unique key u_provider (provider, provider_id), key k_user (user_id, status), key k_due (status, period_end)
);
create table orders (
  id bigint primary key auto_increment, no varchar(40) not null unique comment 'HL-20261211-000001',
  user_id bigint not null, member_no varchar(20) not null, kind varchar(10) not null comment 'subscribe|renew|upgrade|super|mm',
  item varchar(100) not null, plan varchar(6), qty int not null default 1, amount int not null comment '日元，含税',
  status varchar(10) not null comment 'pending|paid|failed|refunding|refunded', subscription_id bigint, provider varchar(10) not null, provider_payment_id varchar(80),
  method_label varchar(40), failure varchar(300), terms json comment '付款时会员看到的确认内容', request_key varchar(64) comment '防重复提交',
  created_at datetime(3) not null, paid_at datetime(3), refunded_amount int not null default 0,
  unique key u_payment (provider, provider_payment_id), unique key u_request (user_id, request_key), key k_user (user_id, created_at), key k_time (created_at)
);
create table refunds (
  id bigint primary key auto_increment, order_id bigint not null, amount int not null, reason varchar(500) not null, revoke_rights boolean not null,
  status varchar(10) not null comment 'requested|done|rejected|failed', requested_by bigint, requested_at datetime(3) not null,
  decided_by bigint, decided_at datetime(3), decide_note varchar(500), provider_refund_id varchar(80),
  key k_status (status, requested_at), constraint fk_refund_order foreign key (order_id) references orders(id)
);
create table super_packs (
  id bigint primary key auto_increment, user_id bigint not null, qty int not null, used int not null default 0, order_id bigint,
  created_at datetime(3) not null, expires_at datetime(3) not null, key k_user (user_id, expires_at),
  constraint fk_pack_user foreign key (user_id) references users(id) on delete cascade
);
create table provider_events (
  provider varchar(10) not null, event_id varchar(80) not null, type varchar(60) not null, received_at datetime(3) not null, primary key (provider, event_id)
) comment '支付回调幂等';

-- ============ 红娘 ============
create table mm_consults (
  id bigint primary key auto_increment, user_id bigint not null, slot_at datetime(3) not null, mode varchar(8) not null comment 'video|offline', message varchar(500),
  status varchar(10) not null comment 'booked|confirmed|done|canceled', staff_id bigint, meeting_info varchar(300), note varchar(1000),
  created_at datetime(3) not null, confirmed_at datetime(3), done_at datetime(3), key k_status (status, slot_at), key k_user (user_id),
  constraint fk_consult_user foreign key (user_id) references users(id) on delete cascade
);
create table mm_contracts (
  id bigint primary key auto_increment, no varchar(40) not null unique, user_id bigint not null, staff_id bigint not null,
  months int not null, monthly_fee int not null, total int not null, quota int not null comment '每月有效推荐次数',
  status varchar(12) not null comment 'offered|cooling|serving|paused|terminated|ended|withdrawn',
  special boolean not null comment '是否属于特定继续的役务（超过 2 个月且超过 5 万日元）',
  e_consent_at datetime(3), outline_at datetime(3), contract_at datetime(3), cooling_until datetime(3),
  start_at datetime(3), end_at datetime(3), paused_at datetime(3),
  wishes varchar(1000), dealbreakers varchar(1000), criteria json not null, interviewed_at datetime(3),
  terminated_at datetime(3), terminate_kind varchar(10) comment 'cooling|midterm', settlement json, created_at datetime(3) not null,
  key k_user (user_id, status), key k_staff (staff_id, status), constraint fk_contract_user foreign key (user_id) references users(id) on delete cascade
);
create table mm_recs (
  id bigint primary key auto_increment, contract_id bigint not null, client_id bigint not null, target_id bigint not null, staff_id bigint not null,
  reason varchar(600) not null comment '给 A 看的推荐理由', intro varchar(600) comment '给 B 看的介绍', score int not null,
  status varchar(10) not null comment 'wait_a|wait_b|arranging|scheduled|met|reviewed|declined|expired|canceled',
  decline_by char(1), decline_reason varchar(300), a_replied_at datetime(3), b_replied_at datetime(3), expires_at datetime(3),
  valid_month int comment '计入第几个服务月', meet_at datetime(3), meet_place varchar(200), reminded boolean not null default false,
  result varchar(12) comment 'continue|stop', result_note varchar(500), reviewed_at datetime(3), created_at datetime(3) not null,
  key k_client (client_id, status), key k_target (target_id, status), key k_contract (contract_id),
  constraint fk_mmrec_contract foreign key (contract_id) references mm_contracts(id) on delete cascade,
  constraint fk_mmrec_client foreign key (client_id) references users(id) on delete cascade,
  constraint fk_mmrec_target foreign key (target_id) references users(id) on delete cascade
);
create table mm_logs (
  id bigint primary key auto_increment, contract_id bigint not null, staff_id bigint, body varchar(1000) not null, created_at datetime(3) not null,
  key k_contract (contract_id, id), constraint fk_mmlog_contract foreign key (contract_id) references mm_contracts(id) on delete cascade
);

-- ============ 通知 ============
create table notifications (
  id bigint primary key auto_increment, user_id bigint not null, type varchar(20) not null, title varchar(60) not null, body varchar(400) not null, link varchar(200),
  created_at datetime(3) not null, read_at datetime(3), key k_user (user_id, id),
  constraint fk_notif_user foreign key (user_id) references users(id) on delete cascade
);
create table push_subs (
  id bigint primary key auto_increment, user_id bigint not null, endpoint varchar(700) not null, endpoint_hash char(43) not null unique,
  p256dh varchar(200) not null, auth varchar(60) not null, created_at datetime(3) not null, key k_user (user_id),
  constraint fk_push_user foreign key (user_id) references users(id) on delete cascade
);
create table outbox (
  id bigint primary key auto_increment, channel varchar(6) not null comment 'sms|email|push', user_id bigint, to_enc varchar(512), kind varchar(20) not null,
  subject varchar(200), body_enc text not null, link varchar(200), send_after datetime(3) not null, sent_at datetime(3), attempts int not null default 0, error varchar(300),
  created_at datetime(3) not null, key k_due (sent_at, send_after), key k_user (user_id)
);

-- ============ 后台 ============
create table staff (
  id bigint primary key auto_increment, login varchar(40) not null unique, name varchar(40) not null,
  role varchar(12) not null comment 'reviewer|matchmaker|support|ops|finance|admin', is_lead boolean not null default false comment '审核主管',
  pass_hash varchar(200) not null, totp_enc varchar(255), totp_ready boolean not null default false,
  active boolean not null default true, fails int not null default 0, locked_until datetime(3), created_at datetime(3) not null, last_login_at datetime(3)
);
create table staff_sessions (
  token_hash char(43) primary key, staff_id bigint not null, stage varchar(6) not null comment 'totp|full', created_at datetime(3) not null, expires_at datetime(3) not null,
  constraint fk_ss_staff foreign key (staff_id) references staff(id) on delete cascade
);
create table audit_logs (
  id bigint primary key auto_increment, staff_id bigint, staff_name varchar(40), action varchar(40) not null, target varchar(80), detail json not null, ip varchar(64),
  created_at datetime(3) not null, key k_time (created_at), key k_target (target)
);
create table app_config (cfg_key varchar(40) primary key, value json not null, updated_by bigint, updated_at datetime(3) not null);
create table events (
  id bigint primary key auto_increment, name varchar(30) not null, user_id bigint, gender char(1), props json not null, created_at datetime(3) not null,
  key k_name (name, created_at), key k_user (user_id, name)
);
create table job_runs (name varchar(40) primary key, last_key varchar(30) not null, last_at datetime(3) not null);
