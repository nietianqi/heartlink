-- 邀请有礼、多月会员、单次牵线、红娘体验、定向寻偶和成婚费、线下活动、超级喜欢附言、合作方

-- ============ 邀请 ============
alter table users
  add column invite_code varchar(12) unique comment '本人的邀请码' after lang,
  add column invited_by bigint comment '邀请人' after invite_code,
  add column invite_used varchar(24) comment '注册时填写的邀请码' after invited_by,
  add column invite_rewarded_at datetime(3) comment '完成认证、发放奖励的时间' after invite_used,
  add key k_invited (invited_by);

create table invite_codes (
  id bigint primary key auto_increment, code varchar(24) not null unique, note varchar(80) not null,
  max_uses int not null, used int not null default 0, expires_at datetime(3), active boolean not null default true,
  contract_id bigint comment '红娘为定向寻偶客户邀请的站外人选', created_by bigint, created_at datetime(3) not null,
  key k_contract (contract_id)
) comment '运营和红娘发出的邀请码';

-- 赠送的 VIP。hours 是还没有用的时间；有付费会员或内测免费期间不计时，之后自动开始
create table vip_gifts (
  id bigint primary key auto_increment, user_id bigint not null, days int not null, hours int not null,
  reason varchar(12) not null comment 'invite|invited|gift', note varchar(80), ends_at datetime(3) comment '为空表示还没有开始计时', created_at datetime(3) not null,
  key k_user (user_id, ends_at), constraint fk_gift_user foreign key (user_id) references users(id) on delete cascade
);

-- ============ 多月会员 ============
alter table subscriptions
  add column months int not null default 1 comment '一个付费周期是几个月' after price,
  add column next_months int comment '下一期改为几个月' after next_plan,
  add column left_at datetime(3) comment '提前离开并退回未开始月份的时间' after ended_at;
alter table orders add column ref_id bigint comment '合同、牵线、活动或成婚确认的编号' after subscription_id, add key k_ref (kind, ref_id);

-- ============ 红娘 ============
alter table mm_contracts
  add column kind varchar(8) not null default 'base' comment 'base 基础套餐|trial 体验|target 定向寻偶' after staff_id,
  add column success_fee int not null default 0 comment '成婚费' after total,
  add column refund_days int not null default 0 comment '成婚确认后多少天内没有登记并分手时全额退还' after success_fee,
  add column pay_days int not null default 0 comment '成婚费的付款期限' after refund_days,
  add column report_days int not null default 0 comment '每隔几天沟通一次进展' after pay_days,
  add column reported_at datetime(3) comment '最近一次沟通进展' after report_days;

create table mm_marriages (
  id bigint primary key auto_increment, contract_id bigint not null, user_id bigint not null, staff_id bigint not null,
  kind varchar(10) not null comment 'agreed 双方书面确认结婚意思|registered 已登记结婚', happened_on date not null, partner varchar(80) not null comment '会员号或站外人选的称呼', note varchar(500),
  fee int not null, status varchar(10) not null comment 'reported 待会员确认|confirmed 待付款|paid|broken 已分手|withdrawn',
  confirmed_at datetime(3), due_on date, refund_until date, order_id bigint, paid_at datetime(3), broken_at datetime(3), created_at datetime(3) not null,
  key k_contract (contract_id), key k_user (user_id, status),
  constraint fk_marriage_contract foreign key (contract_id) references mm_contracts(id) on delete cascade
);

create table mm_singles (
  id bigint primary key auto_increment, from_id bigint not null, to_id bigint not null, staff_id bigint,
  message varchar(300) comment '发起人写给红娘的话', intro varchar(600) comment '红娘写给对方看的介绍', price int not null comment '0 表示内测期免费',
  status varchar(10) not null comment 'requested 待红娘查看|asking 征询对方|agreed 对方同意，待付款|arranging|scheduled|met|reviewed|declined|expired|canceled',
  closed_by char(1) comment 'a 发起人|b 对方|s 红娘|x 系统', close_reason varchar(300), refunded boolean not null default false,
  asked_at datetime(3), replied_at datetime(3), paid_at datetime(3), expires_at datetime(3), order_id bigint,
  meet_at datetime(3), meet_place varchar(200), reminded boolean not null default false,
  result varchar(12) comment 'continue|stop', result_note varchar(500), closed_at datetime(3), created_at datetime(3) not null,
  live tinyint generated always as (if(status in ('requested','asking','agreed','arranging','scheduled'), 1, null)) stored,
  unique key u_live (from_id, to_id, live), key k_to (to_id, status), key k_status (status, created_at), key k_staff (staff_id, status),
  constraint fk_single_from foreign key (from_id) references users(id) on delete cascade,
  constraint fk_single_to foreign key (to_id) references users(id) on delete cascade
) comment '单次牵线';

alter table mm_logs
  modify contract_id bigint, add column single_id bigint after contract_id,
  add column minutes int comment '花费的时间（分钟）' after body,
  add key k_single (single_id, id), add key k_time (created_at),
  add constraint fk_mmlog_single foreign key (single_id) references mm_singles(id) on delete cascade;

-- ============ 线下活动 ============
create table meetups (
  id bigint primary key auto_increment, title varchar(60) not null, body varchar(2000) not null, pref varchar(20) not null, area varchar(40) not null comment '公开显示的大致位置',
  place varchar(200) not null comment '详细地点，只给报名的人看', start_at datetime(3) not null, end_at datetime(3) not null, close_at datetime(3) not null comment '报名截止',
  price int not null, early_price int, early_until datetime(3), cap_m int not null, cap_f int not null, age_min int, age_max int,
  status varchar(10) not null comment 'draft|open|canceled|done', cancel_reason varchar(200), reminded boolean not null default false, asked boolean not null default false,
  created_by bigint, created_at datetime(3) not null, key k_status (status, start_at)
);
create table meetup_signups (
  id bigint primary key auto_increment, meetup_id bigint not null, user_id bigint not null, gender char(1) not null, tag_no int comment '现场号码',
  status varchar(10) not null comment 'joined|canceled', pay varchar(8) not null comment 'online 在线付款|onsite 现场付款|free 免费', price int not null, order_id bigint,
  checked_in_at datetime(3), canceled_at datetime(3), cancel_by varchar(8) comment 'member|host|system', created_at datetime(3) not null,
  live tinyint generated always as (if(status = 'joined', 1, null)) stored,
  unique key u_live (meetup_id, user_id, live), key k_user (user_id, status),
  constraint fk_signup_meetup foreign key (meetup_id) references meetups(id) on delete cascade,
  constraint fk_signup_user foreign key (user_id) references users(id) on delete cascade
);
create table meetup_picks (
  meetup_id bigint not null, from_id bigint not null, to_id bigint not null, created_at datetime(3) not null, primary key (meetup_id, from_id, to_id),
  constraint fk_pick_meetup foreign key (meetup_id) references meetups(id) on delete cascade,
  constraint fk_pick_from foreign key (from_id) references users(id) on delete cascade,
  constraint fk_pick_to foreign key (to_id) references users(id) on delete cascade
) comment '活动后的互相喜欢，只有双方都选了才告诉对方';

-- ============ 超级喜欢附言 ============
alter table likes
  add column note varchar(100) comment '附的一句话，审核通过后对方才能看到' after is_super,
  add column note_status varchar(10) comment 'pending|approved|rejected' after note;
alter table reviews add column like_id bigint after photo_id;

-- ============ 合作方 ============
create table partners (
  id bigint primary key auto_increment, name varchar(60) not null, kind varchar(10) not null, label varchar(4) not null comment 'ad 广告|coop 合作',
  intro varchar(600) not null, offer varchar(200) comment '给会员的优惠', area varchar(80), url varchar(300), monthly_fee int not null default 0 comment '固定合作费，只在后台显示',
  active boolean not null default false, sort int not null default 0, created_at datetime(3) not null, updated_at datetime(3) not null
);
create table partner_leads (
  id bigint primary key auto_increment, partner_id bigint not null, user_id bigint not null, member_no varchar(20) not null,
  name_enc varchar(512) not null, contact_enc varchar(512) not null, message_enc varchar(2000), consent_at datetime(3) not null comment '同意把联系方式转交给合作方的时间',
  status varchar(8) not null comment 'new|sent|closed', sent_at datetime(3), sent_by bigint, created_at datetime(3) not null,
  key k_status (status, created_at), key k_user (user_id, partner_id),
  constraint fk_lead_partner foreign key (partner_id) references partners(id),
  constraint fk_lead_user foreign key (user_id) references users(id) on delete cascade
);
