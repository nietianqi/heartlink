-- ============ 认真交往 ============
alter table matches
  add column steady_by bigint comment '谁提出的',
  add column steady_asked_at datetime(3) comment '提出的时间；对方回复后清空',
  add column steady_clear boolean not null default false comment '提出的人选了：确定以后结束自己和其他人的对话',
  add column steady_at datetime(3) comment '双方都确认的时间',
  add column steady_end_at datetime(3) comment '结束交往的时间',
  add column steady_check_at datetime(3) comment '下次问候的时间',
  add key k_steady (steady_check_at);
-- 只在正在交往时有值；推荐、名单和搜索都用这一列把人排除
alter table users add column steady_match_id bigint comment '正在认真交往的那次配对', add key k_steady (steady_match_id);

-- ============ 幸福故事 ============
create table stories (
  id bigint primary key auto_increment, match_id bigint not null, author_id bigint, partner_id bigint, lang varchar(2) not null,
  names varchar(40) not null comment '公开时显示的称呼，会员自己写', pref varchar(20) comment '公开显示的地区，可以不写', met_on date not null comment '配对的日期，只公开到年月',
  title varchar(40) not null, body varchar(2000) not null,
  status varchar(10) not null comment 'asking 等对方同意|declined 对方不同意|pending 待审核|rejected|published|withdrawn', reason varchar(300),
  author_ok_at datetime(3) not null, partner_ok_at datetime(3), reviewed_by bigint, reviewed_at datetime(3), published_at datetime(3), created_at datetime(3) not null, updated_at datetime(3) not null,
  live tinyint generated always as (if(status in ('asking','pending','rejected','published'), 1, null)) stored,
  unique key u_live (match_id, live), key k_status (status, published_at), key k_author (author_id), key k_partner (partner_id),
  constraint fk_story_author foreign key (author_id) references users(id) on delete set null,
  constraint fk_story_partner foreign key (partner_id) references users(id) on delete set null
) comment '会员写的故事，双方都同意、审核通过才公开；注销账号以后保留，可以找客服撤下';
