# HeartLink

面向在日华人的线上婚介 App：会员端 PWA、管理后台（含红娘工作台）和后端服务。功能依据《HeartLink在日华人婚恋App产品需求文档_v1.0》。

| 目录 | 内容 |
|---|---|
| `server/` | 后端：Java 21、Spring Boot 4、MySQL 8.4 |
| `web/` | 会员端：React + TypeScript，可安装到手机主屏幕 |
| `admin/` | 管理后台：React + TypeScript |
| `shared/` | 两端和后端共用的内容：选项和地区 `dict.json`、价值观问答 `values.json`、它们的日文 `ja.json`、法律文本 `legal.json` |
| `server/src/main/resources/site/` | 公开页面的文字：首页、价格、常见问题、地区页、文章（中文和日文） |
| `e2e/` | 在浏览器里走主要流程的测试，也用来生成截图和分享图 |
| `tools/Keys.java` | 生成上线用的密钥 |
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

数据库为空时会自动写入演示会员和 7 个员工账号。`start-dev.cmd` 用的是完整数据（`SEED=full`）：35 位会员，还有配对、聊天、约见面、待审的证明、举报和红娘服务的例子。只想要 17 位基本会员时用 `SEED=true`，自动测试用的就是这一种。

**会员**：手机号 `090-0000-0001` 到 `090-0000-0017`（1–8 是男性，9–17 是女性）。验证码直接显示在页面上，不会真的发短信。

**员工**：密码都是 `heartlink-dev`，两步验证码也显示在页面上。

| 账号 | 角色 | 能做什么 |
|---|---|---|
| `admin` | 管理员 | 全部功能、员工账号、操作日志 |
| `reviewer` | 审核员 | 照片、资料、证件审核，处理举报 |
| `reviewer2` | 审核主管 | 同上，另可复核申诉 |
| `mm` | 红娘 | 咨询、签约、推荐、见面、回访 |
| `support` | 客服 | 回复会员、查订单、申请退款 |
| `ops` | 运营 | 价格、权益、城市、风险词、通知文案、数据看板 |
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

### 1. 准备

- 一台装有 Java 21 的服务器，一个 MySQL 8.4 数据库，两个域名（会员端、后台）和 HTTPS 证书。
- Stripe 账号（信用卡）、Twilio 账号（短信）、SMTP 发信服务。
- 运行 `java tools/Keys.java` 生成密钥，保存到密码管理工具。

> `APP_SECRET` 丢失后，手机号、邮箱和证件图片都无法解密。请和数据库分开备份。

### 2. 构建

```powershell
npm ci; npm run build; cd server; .\mvnw.cmd package
```

需要部署的是 `server/target/heartlink-server.jar`、`web/dist`、`admin/dist`。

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

### 4. 启动

```
java -Dfile.encoding=UTF-8 -jar heartlink-server.jar
```

会员端监听 8180，后台监听 8181。两个端口都不要直接对外开放，由反向代理转发，代理要支持 WebSocket（`/ws`）。后台域名建议再加 IP 限制或 VPN。

`/api/health` 在启动完成并且能连上数据库时返回 200，否则返回 503，可以给负载均衡和监控使用。

### 5. 开放前检查

1. 后台“内容与配置”里填写经营者信息。没填写之前，系统不允许打开付费功能。
2. 法律文本（利用规约、隐私政策、会员服务条款、社区准则、特商法表记、红娘合同书面）都是草稿，须由日本律师审核后再使用。
3. 完成 PRD 里要求的网络异性介绍业届出，并在后台填写编号。
4. 用 Stripe 测试环境走一遍：购买、续费失败、取消、退款。
5. 用真实手机确认能收到短信、邮件和推送。
6. 设置每天备份数据库和 `STORAGE_DIR`，并试一次恢复。
7. 完成下面“搜索引擎”里的提交步骤。

## 搜索引擎

公开页面由服务器直接输出完整的 HTML，不用运行脚本就能读到全部内容。没登录的人打开 `/` 看到介绍页，登录后打开 `/` 进入 App。

已经做好的：每页单独的标题、简介和规范地址，中日文互相指向，结构化数据，站点地图 `/sitemap.xml`，文章订阅源 `/feed.xml`，抓取规则 `/robots.txt`，分享图，真正的 404 状态，App 内部页面和管理后台不收录。

### 上线时要做的

1. 只用一个域名对外。在反向代理上把 `http://` 和另一个域名（带或不带 `www`）用 301 跳转到 `BASE_URL`，并打开 HTTP/2 和 Brotli。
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

## 目前的限制

- 没有自动人脸检测、证件识别和 eKYC，照片和证件由审核员人工判断。
- Stripe、Twilio、SMTP 的代码已写好，但没有用真实账号测试过。
- 实时消息只支持单台服务器。要用多台时，需要先加入消息中间件。
- 上传文件存在服务器磁盘上，没有接对象存储。
- 单身、学历和收入证明由审核员人工核对，没有向开具的机关查询真假。
- 没有繁体中文。没有视频通话和线下活动报名。
- 地区页只有中文。日文文章有三篇，其他文章只有中文。
- 日文由程序开发时翻译，正式上线前请母语者再看一遍，法律文本由律师确认。
- 公开页面里的人数、手续和法规是 2026 年 12 月 25–26 日核对的，之后要有人定期更新。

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
| 退款 | 都从后台发起。直接在 Stripe 后台退款时，App 里的权益不会跟着调整 |
