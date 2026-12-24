# HeartLink

面向在日华人的线上婚介 App：会员端 PWA、管理后台（含红娘工作台）和后端服务。功能依据《HeartLink在日华人婚恋App产品需求文档_v1.0》。

| 目录 | 内容 |
|---|---|
| `server/` | 后端：Java 21、Spring Boot 4、MySQL 8.4 |
| `web/` | 会员端：React + TypeScript，可安装到手机主屏幕 |
| `admin/` | 管理后台：React + TypeScript |
| `shared/dict.json` | 两端和后端共用的选项（学历、收入、驳回原因等） |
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

数据库为空时会自动写入 17 位演示会员和 7 个员工账号。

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
| `PAY_PROVIDER=stripe` `STRIPE_SECRET` `STRIPE_PUBLISHABLE` `STRIPE_WEBHOOK_SECRET` `STRIPE_PRODUCT` | 支付。Webhook 地址是 `https://会员端域名/api/pay/stripe/webhook` |
| `SMS_PROVIDER=twilio` `TWILIO_SID` `TWILIO_TOKEN` `TWILIO_FROM` | 短信 |
| `SMTP_HOST` `SMTP_PORT` `SMTP_USER` `SMTP_PASSWORD` `MAIL_FROM` | 邮件 |
| `VAPID_PUBLIC` `VAPID_PRIVATE` `VAPID_SUBJECT` | 手机推送，由 `tools/Keys.java` 生成 |

Stripe Webhook 需要订阅：`invoice.paid`、`invoice.payment_failed`、`payment_intent.succeeded`、`customer.subscription.deleted`。

MySQL 需要设置 `log_bin_trust_function_creators=1`（创建“操作日志不可修改”的触发器时使用）和 `default-time-zone=+09:00`。`docker-compose.yml` 里有两项只为提速的参数，生产环境不要照搬。

### 4. 启动

```
java -Dfile.encoding=UTF-8 -jar heartlink-server.jar
```

会员端监听 8180，后台监听 8181。两个端口都不要直接对外开放，由反向代理转发，代理要支持 WebSocket（`/ws`）。后台域名建议再加 IP 限制或 VPN。

### 5. 开放前检查

1. 后台“内容与配置”里填写经营者信息。没填写之前，系统不允许打开付费功能。
2. 法律文本（利用规约、隐私政策、会员服务条款、社区准则、特商法表记、红娘合同书面）都是草稿，须由日本律师审核后再使用。
3. 完成 PRD 里要求的网络异性介绍业届出，并在后台填写编号。
4. 用 Stripe 测试环境走一遍：购买、续费失败、取消、退款。
5. 用真实手机确认能收到短信、邮件和推送。
6. 设置每天备份数据库和 `STORAGE_DIR`，并试一次恢复。

## 目前的限制

- 没有自动人脸检测、证件识别和 eKYC，照片和证件由审核员人工判断。
- Stripe、Twilio、SMTP 的代码已写好，但没有用真实账号测试过。
- 实时消息只支持单台服务器。要用多台时，需要先加入消息中间件。
- 上传文件存在服务器磁盘上，没有接对象存储。
- 学历和收入认证显示“即将开放”（PRD 中属于第二阶段）。
- 审核驳回原因是固定选项，修改要改 `shared/dict.json`，不能在后台配置。
- 数据看板里的配对数和开聊率没有按性别区分。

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
