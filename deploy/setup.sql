-- 第一次安装时用 MySQL 管理员运行。先把密码换掉，密码里不要用双引号和反斜杠。
create database heartlink character set utf8mb4 collate utf8mb4_0900_ai_ci;
create user 'heartlink'@'%' identified by '换成自己生成的长密码';
grant all privileges on `heartlink`.* to 'heartlink'@'%';
-- 恢复备份时会建 heartlink_日期_时间 这样的新数据库
grant all privileges on `heartlink\_%`.* to 'heartlink'@'%';
