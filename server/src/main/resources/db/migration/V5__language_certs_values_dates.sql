-- 界面语言、资格证明、价值观问答、约见面

alter table users
  add column lang char(2) not null default 'zh' comment '最近使用的界面语言，邮件和推送按它发' after city,
  add column single_on date comment '单身证明的开具日期；为空表示没有认证' after income_verified;

alter table profiles
  add column answers json comment '价值观问答：题号 → 选项' after tags,
  add column languages json comment '会说的语言' after stay_plan,
  add column japanese varchar(12) comment '日语水平' after languages;

-- 单身、学历、收入证明。图片按证件图片同样的期限删除，审核结果保留
create table certs (
  id bigint primary key auto_increment, user_id bigint not null,
  kind varchar(10) not null comment 'single|education|income', doc_type varchar(16) not null,
  claim varchar(12) comment '提交时资料里写的学历、收入或婚史',
  file_keys json not null, id_key varchar(80) comment '证件上姓名和出生日期的部分，用来核对是同一个人',
  status varchar(12) not null comment 'reviewing|approved|rejected|canceled', reason varchar(300), issued_on date,
  created_at datetime(3) not null, decided_at datetime(3), decided_by bigint, images_deleted_at datetime(3),
  key k_queue (status, created_at), key k_user (user_id, kind),
  constraint fk_cert_user foreign key (user_id) references users(id) on delete cascade
);

-- 想见面：只有双方都点了才会告诉对方
alter table matches add column meet_a datetime(3) after safety_tip_at, add column meet_b datetime(3) after meet_a;

create table date_plans (
  id bigint primary key auto_increment, match_id bigint not null, proposer_id bigint not null,
  meet_at datetime(3) not null, kind varchar(12) not null, place varchar(80) not null, note varchar(200),
  status varchar(10) not null comment 'proposed|accepted|declined|canceled|done',
  replied_at datetime(3), closed_by bigint, reminded boolean not null default false, asked boolean not null default false,
  feedback_a varchar(8) comment 'again|unsure|stop，只有本人和运营统计能看到', feedback_b varchar(8), created_at datetime(3) not null,
  key k_match (match_id, status), key k_due (status, meet_at),
  constraint fk_plan_match foreign key (match_id) references matches(id) on delete cascade
);
