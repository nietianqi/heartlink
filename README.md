# HeartLink

面向在日华人的线上婚介 App：会员端 PWA、管理后台（含红娘工作台）和后端服务。功能依据《HeartLink在日华人婚恋App产品需求文档_v1.0》和《HeartLink在日华人婚恋App业务方案_v1.2》。

| 目录 | 内容 |
|---|---|
| `server/` | 后端：Java 21、Spring Boot 4、MySQL 8.4 |
| `web/` | 会员端：React + TypeScript，可安装到手机主屏幕 |
| `admin/` | 管理后台：React + TypeScript |
| `shared/` | 两端和后端共用的内容：选项和地区 `dict.json`、价值观问答 `values.json`、它们的日文 `ja.json`、法律文本 `legal.json` |
| `server/src/main/resources/site/` | 公开页面的文字：首页、价格、常见问题、地区页、文章（中文和日文） |
| `e2e/` | 在浏览器里走主要流程的测试，也用来生成截图和分享图 |
| `tools/Keys.java` | 生成上线用的密钥 |
| `deploy/` | 上线用的配置，以及更新、备份、恢复脚本 |
| `data/` | 本地开发时上传的照片和证件（已加密的证件也在这里），不要提交到代码库 |

## 本地运行

需要 Docker Desktop、Java 21、Node 22 以上。双击 `start-dev.cmd`，或在这个目录里运行：

```powershell
.\start-dev.cmd
```

启动后打开：

- 会员端 http://localhost:8180
- 管理后台 http://localhost:8181

数据库在 `127.0.0.1:3390`，容器名 `heartlink-mysql`。

### 演示账号

数据库为空时会自动写入演示会员和 7 个员工账号。`start-dev.cmd` 用的是完整数据（`SEED=full`）：35 位会员，还有配对、聊天、约见面、待审的证明、举报、红娘服务、单次牵线、线下活动、邀请和合作方的例子。只想要 17 位基本会员时用 `SEED=true`，自动测试用的就是这一种。

**会员**：手机号 `090-0000-0001` 到 `090-0000-0017`（1–8 是男性，9–17 是女性）。验证码直接显示在页面上，不会真的发短信。

**员工**：密码都是 `heartlink-dev`，两步验证码也显示在页面上。

| 账号 | 角色 | 能做什么 |
|---|---|---|
| `admin` | 管理员 | 全部功能、员工账号、操作日志 |
| `reviewer` | 审核员 | 照片、资料、证件审核，处理举报 |
| `reviewer2` | 审核主管 | 同上，另可复核申诉 |
| `mm` | 红娘 | 咨询、签约（基础套餐、体验、定向寻偶）、单次牵线、推荐、见面、回访、记录工时和成婚 |
| `support` | 客服 | 回复会员、查订单、申请退款 |
| `ops` | 运营 | 价格、权益、城市、风险词、通知文案、邀请码和赠送、线下活动、合作方、数据看板 |
| `finance` | 财务 | 订单、审批退款、数据看板 |

**模拟支付卡**：`4242` 成功，`0002` 被拒，`0341` 首次成功、续费失败。

要恢复成全新的演示数据，先停止服务，再执行下面的命令并删除 `data` 文件夹。这会清空本地数据库，不能恢复。

```powershell
docker compose down -v
```

### 改代码

页面改动可以实时看到（后端要先启动）：

```powershell
npm run dev:web
```

```powershell
npm run dev:admin
```

会员端在 http://localhost:5180，后台在 http://localhost:5181。

### 测试

测试使用同一个 MySQL 容器里的独立测试库，不影响演示数据。`AcceptanceTest` 里的方法名对应 PRD 的 AT01–AT20。

```powershell
cd server; .\mvnw.cmd test
```

页面流程测试会启动一套单独的服务（端口 8280、数据库 `heartlink_e2e`），用本机的 Edge 或 Chrome 点一遍注册、换语言、聊天、约见面、付款、红娘签约、审核等流程。先打包，再运行：

```powershell
npm run build; cd server; .\mvnw.cmd package -DskipTests; cd ..
```

```powershell
npm run e2e
```

## 语言

会员端和公开页面有中文、日文，管理后台只有中文。

**怎么选语言**：网址里的 `?lang=` → 以前选过的（Cookie `hl_lang`）→ 浏览器或系统的语言 → 中文。中文和日文都没有时用中文，繁体用户也看简体中文。

- 从站外打开公开页面时，服务器按上面的顺序跳到对应的语言；在站内点击不跳。点“中文／日本語”就是选语言，记住一年。
- 搜索引擎不跳转，两种语言都能收录。法律条款也不跳转。
- 会员在 App 里用的语言会存到账号上，通知和邮件也用这种语言。
- 会员自己写的内容不翻译。

**改文字**：源代码里一律写中文，日文按中文原文去查。

| 文字在哪里 | 日文写在 |
|---|---|
| 会员端页面 `web/src` | `web/src/ja.json`。缺少时 `npm run build` 会报错并列出来 |
| 接口的提示、通知、聊天里的系统消息 | `server/src/main/resources/ja-server.json`。缺少时显示中文，调试日志里会列出来 |
| 选项、地区、价值观问答 | `shared/ja.json` |

`{0}`、`{name}` 这样的占位符，中文和日文要一致，`LangTest` 会检查。

## 上线

下面按一台 Ubuntu 24.04 服务器来写，需要的文件都在 `deploy/` 里：

| 文件 | 用途 |
|---|---|
| `app.env.example` | 程序的环境变量 |
| `heartlink.service` | 开机启动，出错自动重启 |
| `nginx.conf` | HTTPS、域名跳转、转发到程序，后台只允许指定的 IP |
| `mysql.cnf` `setup.sql` | 数据库设置，建库和账号 |
| `release.sh` | 更新程序：先备份，新版本启动不了就换回旧版本 |
| `backup.sh` `heartlink-backup.timer` `backup.env.example` | 每天凌晨 3:30 备份并加密，保留 14 天 |
| `restore.sh` | 把备份恢复到新的数据库里，不影响正在使用的数据 |

### 1. 准备

- 服务器建议 4 GB 以上内存，安装 Java 21（`openjdk-21-jre-headless`）、MySQL 8.4、nginx、certbot（加 `python3-certbot-nginx`）、curl。
- 两个域名（会员端、后台），都指向这台服务器。防火墙只开放 80、443 和 SSH。
- Stripe 账号（信用卡）、Twilio 账号（短信）、SMTP 发信服务。
- 运行 `java tools/Keys.java` 生成密钥，保存到密码管理工具。

> `APP_SECRET` 丢失后，手机号、邮箱和图片都无法解密。备份里没有它，请单独保存。

### 2. 打包

在自己的电脑上，`app` 目录里运行：

```powershell
npm ci; npm run build; cd server; .\mvnw.cmd package; cd ..
```

```powershell
tar -czf heartlink.tar.gz server/target/heartlink-server.jar web/dist admin/dist deploy
```

### 3. 环境变量

| 变量 | 说明 |
|---|---|
| `APP_ENV=prod` | 必填。关闭开发验证码、演示数据和模拟支付 |
| `APP_SECRET` | 必填。由 `tools/Keys.java` 生成，之后不能更换 |
| `BASE_URL` `ADMIN_URL` | 必填。两个域名的完整地址，以 `https://` 开头 |
| `DB_URL` `DB_USER` `DB_PASSWORD` | 必填。`DB_URL` 参照 `application.yml` 的写法，并开启 SSL |
| `ADMIN_LOGIN` `ADMIN_PASSWORD` | 首次启动时创建第一个管理员（密码至少 10 位）。登录并绑定两步验证后删除 `ADMIN_PASSWORD` |
| `WEB_DIR` `ADMIN_DIR` `STORAGE_DIR` | 两个前端目录和上传文件目录 |
| `FORWARD_HEADERS=native` | 放在反向代理后面时必填，否则所有人会共用一个访问频率上限 |
| `SERVER_ADDRESS=127.0.0.1` | 两个端口都只在本机监听，外面只能经过反向代理访问 |
| `PAY_PROVIDER=stripe` `STRIPE_SECRET` `STRIPE_PUBLISHABLE` `STRIPE_WEBHOOK_SECRET` `STRIPE_PRODUCT` | 必填，否则不能启动。Webhook 地址是 `https://会员端域名/api/pay/stripe/webhook` |
| `SMS_PROVIDER=twilio` `TWILIO_SID` `TWILIO_TOKEN` `TWILIO_FROM` | 必填，否则不能启动。短信 |
| `SMTP_HOST` `SMTP_PORT` `SMTP_USER` `SMTP_PASSWORD` `MAIL_FROM` | 邮件 |
| `VAPID_PUBLIC` `VAPID_PRIVATE` `VAPID_SUBJECT` | 手机推送，由 `tools/Keys.java` 生成 |
| `SEO_INDEX` | 是否允许搜索引擎收录。`auto`（默认）：只有 `APP_ENV=prod` 时允许；`false`：不允许。内测期间不想被搜到就设为 `false` |
| `SEO_GOOGLE` `SEO_BING` `SEO_BAIDU` | 各搜索引擎后台给的网站验证码，见“搜索引擎” |
| `SEO_INDEXNOW` | 自己生成的 8–128 位字母数字。填写后每天自动通知 Bing 等搜索引擎哪些页面有变化 |
| `LOG_FILE` | 日志文件路径，例如 `/var/log/heartlink/app.log`。每天切分，保留 90 份。不填时只输出到控制台 |

Stripe Webhook 需要订阅：`invoice.paid`、`invoice.payment_failed`、`payment_intent.succeeded`、`customer.subscription.deleted`。

MySQL 需要设置 `log_bin_trust_function_creators=1`（创建“操作日志不可修改”的触发器时使用）和 `default-time-zone=+09:00`。`docker-compose.yml` 里有两项只为提速的参数，生产环境不要照搬。

### 4. 第一次安装

把 `heartlink.tar.gz` 传到服务器，在服务器上运行。`nano` 打开的文件都要改：填密码、密钥、域名和允许访问后台的 IP。

```
tar -xzf heartlink.tar.gz deploy
sudo useradd --system --no-create-home heartlink
sudo install -d -o heartlink -g heartlink -m 700 /var/lib/heartlink /var/lib/heartlink/files
sudo install -d -m 700 /etc/heartlink

# 数据库
sudo cp deploy/mysql.cnf /etc/mysql/mysql.conf.d/heartlink.cnf
sudo systemctl restart mysql
nano deploy/setup.sql
sudo mysql < deploy/setup.sql

# 设置
sudo install -m 600 deploy/app.env.example /etc/heartlink/app.env
sudo install -m 600 deploy/backup.env.example /etc/heartlink/backup.env
sudo nano /etc/heartlink/app.env
sudo nano /etc/heartlink/backup.env
sudo sh -c 'umask 077; openssl rand -base64 48 > /etc/heartlink/backup.key'

# 启动程序
sudo cp deploy/heartlink.service deploy/heartlink-backup.service deploy/heartlink-backup.timer /etc/systemd/system/
sudo systemctl daemon-reload
sudo bash deploy/release.sh heartlink.tar.gz
sudo systemctl enable heartlink
sudo systemctl enable --now heartlink-backup.timer

# HTTPS
sudo certbot certonly --nginx --deploy-hook "systemctl reload nginx" -d example.jp -d www.example.jp -d admin.example.jp
nano deploy/nginx.conf
sudo cp deploy/nginx.conf /etc/nginx/sites-available/heartlink
sudo ln -s /etc/nginx/sites-available/heartlink /etc/nginx/sites-enabled/
sudo nginx -t && sudo systemctl reload nginx
```

`/etc/heartlink/backup.key` 是备份的加密口令，也要保存到密码管理工具。

程序只在本机监听 8180（会员端）和 8181（后台），由 nginx 转发。`/api/health` 在启动完成并且能连上数据库时返回 200，否则返回 503，可以给监控使用。

**以后更新**：重新打包，传到服务器后运行 `sudo bash /opt/heartlink/current/deploy/release.sh heartlink.tar.gz`。

**看日志**：`journalctl -u heartlink`，或 `/var/log/heartlink/app.log`。

### 备份和恢复

- 备份包括数据库和会员照片。证件图像、自拍和证明文件**不在备份里**，因为隐私政策写明审核后按期删除。
- 只存在本机的备份，会和服务器一起坏掉。请在 `backup.env` 的 `OFFSITE_CMD` 里填写同步到别处的命令，在 `ALERT_CMD` 里填写失败时的通知。
- 每个月试一次恢复：

```
sudo bash /opt/heartlink/current/deploy/restore.sh
sudo bash /opt/heartlink/current/deploy/restore.sh 20261229-033000
```

第一条列出现有的备份，第二条恢复到新的数据库和目录，并显示会员、消息和订单的数量。试完后删掉新建的数据库和目录。

**恢复以后**（真的切换到备份时）：

1. 在 Stripe 后台核对备份时间以后的付款、退款和取消，补到系统里，或者退款。
2. 备份时间以后注销的会员会重新出现，要按记录再次注销。所以注销申请的记录最好在别处也留一份。
3. 证件正在审核的会员要重新上传，请通知他们。

### 5. 开放前检查

1. 后台“内容与配置”里填写经营者信息。没填写之前，系统不允许打开付费功能。
2. 法律文本（利用规约、隐私政策、会员服务条款、社区准则、特商法表记、红娘合同书面）都是草稿，须由日本律师审核后再使用。
3. 完成 PRD 里要求的网络异性介绍业届出，并在后台填写编号。
4. 用 Stripe 测试环境走一遍：购买、续费失败、取消、退款。
5. 用真实手机确认能收到短信、邮件和推送。
6. 确认每天的备份在运行（`systemctl list-timers`），已经同步到别处，并试一次恢复。
7. 完成下面“搜索引擎”里的提交步骤。

## 搜索引擎

公开页面由服务器直接输出完整的 HTML，不用运行脚本就能读到全部内容。没登录的人打开 `/` 看到介绍页，登录后打开 `/` 进入 App。

已经做好的：每页单独的标题、简介和规范地址，中日文互相指向，结构化数据，站点地图 `/sitemap.xml`，文章订阅源 `/feed.xml`，抓取规则 `/robots.txt`，分享图，真正的 404 状态，App 内部页面和管理后台不收录。

### 上线时要做的

1. 只用一个域名对外。`deploy/nginx.conf` 已经写好从 `http://` 和 `www` 的 301 跳转，并打开了 HTTP/2。
2. 在 [Google Search Console](https://search.google.com/search-console) 和 [Bing Webmaster Tools](https://www.bing.com/webmasters) 添加网站，把验证码填到 `SEO_GOOGLE`、`SEO_BING`，重启后完成验证，再提交 `https://会员端域名/sitemap.xml`。
3. 需要百度流量时，在百度搜索资源平台做同样的事（`SEO_BAIDU`）。服务器在日本、没有中国 ICP 备案的网站，百度收录通常较慢。
4. 在后台填写经营者信息。没填写时，“关于我们”和特商法表记会写明尚未公布，也不会输出公司的结构化数据。
5. 在后台“数据看板 › 官网页面”看每个页面的访问、搜索来源和带来的注册。统计不使用 Cookie。

### 改内容

- 页面在 `server/src/main/resources/site/zh/` 和 `ja/`，每个文件开头是标题、简介等，`---` 之后是正文。价格、次数、开放地区用 `{{price.VIP}}` 这样的占位符，会跟着后台配置变化。
- 新增文章：复制一个 `a-*.html`，改 `path`、标题、简介和日期。文章会自动出现在页脚、站点地图、订阅源 `/feed.xml` 和相关文章里；文章列表要手动加，把文章地址的最后一段写进 `articles.html` 对应的分组。还要在至少两个其他页面的正文里加链接，`SiteTest` 会检查。`order` 决定先后，主题相近的文章请排在一起，因为每篇底部推荐的是排在它后面的三篇。首页显示哪几篇，在 `home.html` 的 `{{block pick …}}` 里写。
- 引用数字和手续时，把来源链接写成 `<a rel="cite" href="…">`，并更新 `checked`（核对日期）。手续和统计数字建议每半年核对一次。
- 改了标题、新增页面或改了 App 界面后，重新生成分享图和截图：`npm run images`，再执行 `npm run build`。
- `SiteTest` 会检查标题重复、简介长度、失效的站内链接、缺少的图片和 18 岁提示。

## 收费和增长功能

业务方案里的功能都可以在后台“内容与配置”里单独打开或关闭。下面是第一次启动时的状态：

| 功能 | 开始时 | 在哪里改 |
|---|---|---|
| 付费功能（总开关） | 关 | 内容与配置 › 付费与权益。要先填好经营者信息 |
| 3 个月、6 个月会员，提前找到对象退款 | 开 | 内容与配置 › 付费与权益 |
| 超级喜欢附一句话（审核后显示） | 关 | 内容与配置 › 付费与权益 |
| 邀请朋友，双方各得 7 天 VIP | 开 | 内容与配置 › 红娘、邀请和活动 |
| 内测邀请码（没有邀请码不能注册） | 关 | 内容与配置 › 红娘、邀请和活动；邀请码在“邀请与赠送”里生成 |
| 单次牵线 | 开。付费功能关着时免费试做，最多 30 次 | 内容与配置 › 红娘、邀请和活动 |
| 红娘体验、定向寻偶 | 关 | 内容与配置 › 红娘、邀请和活动 |
| 线下活动、合作方 | 关 | 内容与配置 › 红娘、邀请和活动 |
| 认真交往：双方确认后都退出推荐 | 开 | 内容与配置 › 红娘、邀请和活动 |
| 幸福故事：双方同意、审核通过后公开 | 开。没有公开的故事时，官网上不出现这一页 | 内容与配置 › 红娘、邀请和活动；审核在“幸福故事” |

完整的演示数据（`SEED=full`）会把这些功能全部打开，方便查看。

没有做的：真实支付和短信账号的测试（需要账号）、付费曝光（方案写明单个城市男女活跃会员各满 1,000 人后再做）。

## 目前的限制

- 没有自动人脸检测、证件识别和 eKYC，照片和证件由审核员人工判断。
- Stripe、Twilio、SMTP 的代码已写好，但没有用真实账号测试过。
- `deploy/` 里的备份、恢复和更新脚本在本机的容器里测试过，生产模式也启动过。`nginx.conf`、systemd 配置和上面的安装步骤还没有在真实服务器上跑过。
- 实时消息只支持单台服务器。要用多台时，需要先加入消息中间件。
- 上传文件存在服务器磁盘上，没有接对象存储。
- 单身、学历和收入证明由审核员人工核对，没有向开具的机关查询真假。
- 没有繁体中文。没有视频通话。
- Stripe 更改续费时长（1、3、6 个月之间）的代码没有用真实账号验证过。
- 地区页只有中文。日文文章有五篇，其他文章只有中文。
- 日文由程序开发时翻译，正式上线前请母语者再看一遍，法律文本由律师确认。
- 公开页面里的人数、手续和法规是 2026 年 12 月 25–29 日核对的，之后要有人定期更新。

## 开发时补充的规则

PRD 没有写明，开发时先按下面处理，需要产品确认。大部分可以在后台修改。

| 规则 | 现在的处理 |
|---|---|
| 男女比例从多少人开始限制 | 认证会员满 50 人后 |
| 两人举报触发自动限制的时间范围 | 30 天内 |
| 骚扰类举报的风险等级 | 内容含威胁词时按高风险处理 |
| 升级 SVIP 的差价很小时 | 不足 50 日元不收 |
| 推荐过但没有操作的人 | 7 天内再次推荐时分数乘 0.8 |
| 红娘当月没用完的推荐次数 | 顺延到下个月 |
| 候补会员获得名额 | 系统发出邀请，会员 7 天内登录即可继续 |
| 红娘合同某个月扣款失败 | 宽限 3 天，之后暂停服务。会员补交后立即恢复，合同期按暂停的天数顺延 |
| 重复扣款或多扣款 | 系统发现后自动全额退回多出的部分，在后台退款列表里能看到 |
| 被封禁的会员 | 停止自动续费 |
| 见面前一方屏蔽对方、注销或被封禁 | 取消见面，通知另一方“见面取消”，不说明原因 |
| 单身证明的有效期 | 开具日期在 3 个月以内才能通过，标识从开具日期起显示 1 年。改了婚史就取消 |
| 学历、收入证明 | 改了学历或年收入，标识就取消，要重新提交 |
| 证明被驳回 | 同一种证明 24 小时内被驳回 3 次后，要等一天才能再交 |
| 证明的审核时间 | 目标是 3 天内，超过后在后台标为超时 |
| 价值观问答 | 12 题，都可以不答。两个人共同答过 6 题以上才显示相同的比例，不显示对方选了什么 |
| 想见面 | 只有两个人都点了才告诉双方 |
| 约见面 | 聊过天才能提，时间在 1 小时以后、60 天以内。同时只能有一个约定。前一天 18:00 提醒，第二天 12:00 问感受，感受只有自己能看到 |
| 认真交往 | 配对以后，一方提出、另一方同意才开始，之后两个人都不再被推荐，也不能喜欢别人、参加活动或请红娘牵线。任何一方可以随时结束。每 30 天问候一次 |
| 第一张以外的照片 | 会员可以设成配对后才显示，免费。第一张始终公开 |
| 幸福故事 | 认真交往满 30 天才能写，60–1000 字。称呼自己起，不显示照片。双方同意、审核通过才公开，任何一方可以随时撤下。注销以后故事保留，可以找客服撤下 |
| 单次牵线 | 对方 3 天内回复，发起人 3 天内付款。每人同时最多 3 个，同一个人 90 天内不能再问。发起人在见面时间定好前取消全额退款，定好后不退 |
| 定向寻偶 | 每月 3 次有效推荐。成婚费在确认成婚后 14 天内付 |
| 站外人选的邀请码 | 有效 30 天，只能用 1 次。本人注册并完成年龄确认后才能推荐 |
| 邀请朋友 | 每位会员最多邀请 10 人。赠送的 VIP 接在付费会员后面，免费内测期间不计算 |
| 提前找到对象退款 | 12 个月内一次，办理后资料停止展示 |
| 线下活动 | 开始 3 天前取消全额退款。开始前 3 小时起可以签到。结束后 48 小时内可以选人，最多 5 位，双方都选才能聊天。有人报名后不能改时间、地点和价格，要改就取消重开 |
| 退款 | 会员提前离开、单次牵线和活动取消按规则自动退款，其他都从后台发起。直接在 Stripe 后台退款时，App 里的权益不会跟着调整 |
