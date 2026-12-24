-- 公开页面的内容指纹：内容变化时更新时间，站点地图的 lastmod 和 IndexNow 通知用
create table site_pages (
  path varchar(120) primary key, hash char(16) not null, modified_at datetime(3) not null, announced_hash char(16)
);
