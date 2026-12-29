// 页面流程测试：像真人一样在浏览器里点一遍主要流程。用法：npm run e2e；只跑其中几个：npm run e2e -- chat pay
import { mkdirSync, rmSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { launch, OUT, sleep } from './browser.mjs';
import { start } from './server.mjs';

const phone = (n) => '0900000' + String(n).padStart(4, '0'); // 演示会员 1–8 男，9–17 女
const same = (a, b, what) => { if (a !== b) throw new Error(`${what}：应为 ${JSON.stringify(b)}，实际 ${JSON.stringify(a)}`); };

// 几个流程同时运行：员工账号第一次登录要绑定两步验证，所以每个流程用不同的员工账号
const flows = {
  '公开页面到注册': async ({ web, admin, srv }) => {
    const p = await web();
    await p.goto('/articles/romance-scam');
    await p.see('6 个信号');
    await p.click('免费注册');
    await p.until(`location.pathname==='/login/sms'&&location.search===''`); // 来源记下后从地址栏去掉
    await p.otp('08012345678');
    await p.see('请先确认以下三项');
    for (const t of ['我已年满 18 岁', '我目前单身', '我居住在日本']) await p.click(t);
    await p.click('确认并继续');
    await p.click('女');
    await p.fill('#bd', '1995-04-03');
    await p.fill('select[aria-label=区市]', '江东区');
    await p.click('下一步');
    await p.click('确认');
    await p.until(`location.pathname==='/onboarding'`);
    same(srv.sql(`select props->>'$.from' from events where name='otp_verified' and props->>'$.from'<>'null'`), '/articles/romance-scam', '注册来源');
    const a = await admin();
    await a.staff('finance');
    await a.goto('/metrics');
    await a.see('官网页面');
    await a.see('识别交友诈骗');
    await p.goto('/'); // 登录后打开首页进入 App，不再显示介绍页
    await p.until(`location.pathname==='/onboarding'`);
  },

  '首页和 App 切换': async ({ web }) => {
    const p = await web();
    await p.goto('/');
    await p.see('在日华人，认真找结婚对象');
    same(await p.ev(`document.querySelectorAll('h1').length`), 1, '首页一级标题数量');
    await p.click('打开菜单');
    await p.click('价格');
    await p.until(`location.pathname==='/pricing'`);
    await p.goto('/likes'); // 没登录时打开 App 页面，回到 App 的欢迎页
    await p.until(`location.pathname==='/'`);
    await p.login(phone(4));
    await p.goto('/');
    await p.see('今日推荐');
    await p.goto('/pricing'); // 登录后仍能看公开页面
    await p.see('会员对比');
  },

  '聊天、风险提示和删除对话': async ({ web }) => {
    const [a, b] = await Promise.all([web(), web()]);
    await Promise.all([a.login(phone(1)), b.login(phone(9))]);
    await a.goto('/u/9');
    await a.click('喜欢');
    await a.see('已喜欢小雨');
    await a.goto('/trust'); // 离开 App，配对时收不到弹窗
    await b.goto('/u/1');
    await b.click('喜欢');
    await b.until(`/配对|去聊天/.test(document.body.innerText)`); // 互相喜欢后可以聊天
    await a.goto('/chat/' + await a.ev(`fetch('/api/threads').then((r)=>r.json()).then((d)=>[...d.fresh, ...d.list].find((t)=>t.peer?.name==='小雨').id)`)); // 从通知直接点进聊天
    await a.until(`document.querySelector('textarea')&&!document.querySelector('.mat')`, 5000, '配对弹窗没有盖住聊天');
    await a.ev(`new Promise((r)=>setTimeout(r,600))`);
    same(await a.ev(`!!document.querySelector('.mat')`), false, '聊天页上有配对弹窗');
    await a.goto('/chat');
    await a.click('小雨');
    await b.goto('/chat');
    await b.click('子墨');
    const say = async (p, t) => { await p.fill('textarea', t); await p.click('发送'); };
    await say(a, '最近有个投资机会，收益很高');
    await b.see('最近有个投资机会，收益很高');
    await b.until(`/诈骗|风险|转账/.test(document.body.innerText)`);
    await b.goto('/chat');
    await b.click('删除与子墨的对话');
    await b.see('只从你这边删除'); // 先确认，不会一点就删
    await b.click('取消');
    await b.see('子墨');
    await b.click('删除与子墨的对话');
    await b.ev(`[...document.querySelectorAll('.sheet button,.dlg button,[role=dialog] button')].find((x)=>x.innerText.trim()==='删除').click()`);
    await b.see('已删除，对方那边不受影响');
    await say(a, '周末有空一起喝咖啡吗');
    await b.click('子墨'); // 收到新消息后对话重新出现
    await b.see('周末有空一起喝咖啡吗');
    same((await b.text()).includes('最近有个投资机会'), false, '删除前的消息还在显示');
  },

  '按浏览器语言显示日文，可以换回中文': async ({ web }) => {
    const p = await web('ja');
    await p.goto('/');
    await p.until(`location.pathname==='/ja'`);
    await p.click('無料で登録する');
    await p.until(`location.pathname==='/login/sms'`);
    await p.until(`document.documentElement.lang==='ja'`);
    await p.fill('#t', phone(6));
    await p.click('認証コードを送る');
    await p.see('認証コードは');
    await p.fill('.code input', (await p.text()).match(/認証コードは\D*(\d{6})/)[1]);
    await p.see('今日のおすすめ');
    for (const u of ['/settings', '/filters', '/certs', '/values', '/mm', '/plans', '/membership', '/invite', '/support', '/safety', '/install']) { // 没有会员自己写的内容的页面，不应该出现简体字
      await p.goto(u);
      await p.until(`!document.querySelector('.spin,.load')&&document.body.innerText.length>30`);
      await sleep(250);
      const left = await p.ev(`(()=>{const w=document.createTreeWalker(document.getElementById('root'),4),o=[];for(let n;n=w.nextNode();){const t=n.data.trim();if(/[们这谁说吗么证请询级员资审时间还没对现发设]/.test(t))o.push(t.slice(0,40))}return o})()`);
      same(JSON.stringify(left), '[]', `日文界面 ${u} 里的中文`);
    }
    await p.goto('/settings');
    await p.click('表示言語');
    await p.click('中文');
    await p.see('界面语言');
    await p.goto('/ja/pricing'); // 自己选过中文以后，不再按浏览器语言跳到日文
    await p.until(`location.pathname==='/pricing'`);
  },

  '提交单身证明和审核': async ({ web, admin, srv }) => {
    const [p, a] = await Promise.all([web(), admin()]);
    await Promise.all([p.login(phone(8)), a.staff('reviewer2')]);
    await p.goto('/certs');
    await p.click('提交证明'); // 第一项是单身证明
    await p.click('独身证明书');
    const put = (n) => p.ev(`new Promise((ok)=>{const c=document.createElement('canvas');c.width=900;c.height=640;const x=c.getContext('2d');x.fillStyle='#eee';x.fillRect(0,0,900,640);x.fillStyle='#333';x.font='40px sans-serif';x.fillText('SAMPLE',300,300);c.toBlob((b)=>{const i=[...document.querySelectorAll('input[type=file]')].at(${n}),d=new DataTransfer();d.items.add(new File([b],'a.jpg',{type:'image/jpeg'}));i.files=d.files;i.dispatchEvent(new Event('change',{bubbles:true}));setTimeout(ok,500)},'image/jpeg')})`);
    await put(0);
    await put(-1);
    await p.click('提交审核');
    await p.see('审核中');
    await a.goto('/reviews?kind=cert');
    await a.see('独身证明书');
    await a.until(`[...document.images].length>=2&&[...document.images].every((i)=>i.complete&&i.naturalWidth)`, 8000, '证明和证件的图像');
    await a.fill('input[type=date]', srv.sql('select curdate()'));
    await a.ev(`document.querySelector('.rv input[type=checkbox],form input[type=checkbox],input[type=checkbox]').click()`);
    await a.click('通过');
    for (let i = 0; i < 50 && srv.sql('select status from certs where user_id=8') !== 'approved'; i++) await sleep(100);
    same(srv.sql('select status from certs where user_id=8'), 'approved', '审核结果');
    await p.goto('/certs');
    await p.see('标识显示到');
  },

  '价值观问答和约见面': async ({ web, srv }) => {
    const [a, b] = await Promise.all([web(), web()]);
    await Promise.all([a.login(phone(2)), b.login(phone(10))]);
    for (const p of [a, b]) {
      await p.goto('/values');
      for (const t of ['长期在日本', '想要', '放在一起管', '两个人都继续工作', '一人一半', p === a ? '当天说清楚' : '写下来慢慢说']) { await p.click(t); await sleep(150); }
      await p.see('已经可以看到合拍度了');
    }
    await a.goto('/u/10');
    await a.see('有矛盾时怎么办'); // 只提示可以聊的话题，不说对方选了什么
    same((await a.text()).includes('写下来慢慢说'), false, '看到了对方的回答');
    const post = (p, u, body) => p.ev(`fetch(${JSON.stringify(u)},{method:'POST',headers:{'Content-Type':'application/json','X-HL':'1'},body:${JSON.stringify(JSON.stringify(body))}}).then((r)=>r.json())`);
    await post(a, '/api/likes', { to: 10 });
    const { match: { threadId } } = await post(b, '/api/likes', { to: 2 });
    await post(a, `/api/threads/${threadId}/messages`, { text: '周末一起喝咖啡吗' });
    await a.goto('/chat/' + threadId);
    await b.goto('/chat/' + threadId);
    await a.click('想见面');
    await a.ev(`[...document.querySelectorAll('.sheet button')].find((x)=>x.innerText.includes('先悄悄记下')).click()`);
    await a.see('已记下你想见面');
    same((await b.text()).includes('你们都想见面'), false, '对方提前知道了');
    await b.click('想见面');
    await b.ev(`[...document.querySelectorAll('.sheet button')].find((x)=>x.innerText.includes('先悄悄记下')).click()`);
    await b.until(`!document.querySelector('.sheet')`);
    await b.click('约时间地点');
    await b.fill('#da', new Date(Date.now() + 2 * 864e5 + 9 * 36e5).toISOString().slice(0, 11) + '14:00');
    same(await b.ev(`Number(document.querySelector('#da').min.slice(-2))%5`), 0, '最早时间要落在 5 分钟的格子上，否则整点会被浏览器判为无效');
    await b.fill('#dp', '上野站公园口的咖啡店');
    await b.click('发给对方');
    await a.see('想约你见面');
    await a.click('同意');
    await b.see('见面约好了');
    same(srv.sql('select status from date_plans'), 'accepted', '约定的状态');
    await a.click('取消见面');
    await a.click('取消见面');
    await b.see('取消了');
  },

  '开通会员和取消续费': async ({ web, srv }) => {
    const p = await web();
    await p.login(phone(3));
    await p.goto('/checkout/VIP');
    await p.click('添加');
    await p.click('0002'); // 会被拒绝的卡
    await p.see('确认订单');
    await p.click('我已确认以上内容');
    await p.click('确认并付款');
    await p.until(`document.querySelector('[role=alert]')`);
    await p.click('更换');
    await p.click('4242');
    await p.see('确认订单');
    await p.click('我已确认以上内容');
    await p.click('确认并付款');
    await p.see('付款成功');
    same(srv.sql(`select count(*) from orders o join users u on u.id=o.user_id where o.status='paid' and u.id=3`), '1', '付款成功的订单数');
    await p.goto('/membership');
    await p.click('取消自动续费');
    await p.click('取消自动续费');
    await p.see('已取消续费');
  },

  '红娘签约、欠费暂停和补交': async ({ web, admin, srv }) => {
    const [p, a] = await Promise.all([web(), admin()]), inSheet = (t) => a.ev(`[...document.querySelectorAll('.sheet button')].find((x)=>x.innerText.trim()===${JSON.stringify(t)}).click()`);
    await Promise.all([p.login(phone(7)), a.staff('mm')]);
    await p.goto('/mm/book');
    await p.click(':'); // 第一个可以预约的时间
    await p.click('提交预约');
    await p.see('已提交');
    await a.goto('/mm?tab=consults');
    await a.see('向北');
    await a.click('确认预约');
    await a.fill('#ask', 'https://meet.example.com/abc');
    await inSheet('确认预约');
    await a.see('已确认');
    await a.click('完成咨询');
    await a.fill('#ask', '希望两年内结婚，对方长期在日。');
    await a.click('保存');
    await a.see('已完成');
    await a.click('发出签约邀请');
    await a.see('签约期');
    await a.click('发出邀请');
    await a.gone('签约期');
    const id = srv.sql('select max(id) from mm_contracts where user_id=7');
    await p.goto('/mm/contract/' + id);
    await p.click('我同意以电子方式');
    await p.click('我已收到并读完');
    await p.click('下一步：确认付款内容');
    await p.click('添加');
    await p.click('4242');
    await p.see('确认订单');
    await p.click('我已确认以上内容');
    await p.click('确认并付款');
    await p.see('红娘服务已开始');
    // 模拟第 2 个月扣款失败、宽限期也过了
    srv.sql(`update subscriptions set status='expired' where contract_id=${id}; update mm_contracts set status='paused', paused_at=now(3)-interval 2 day, cooling_until=now(3)-interval 20 day where id=${id}`);
    await p.goto('/mm');
    await p.see('服务已暂停');
    await p.click('补交并恢复服务');
    await p.see('第 2 个月');
    await p.click('我已确认以上内容');
    await p.click('确认并付款');
    await p.see('付款成功', 8000).catch(() => p.see('红娘服务'));
    same(srv.sql(`select status from mm_contracts where id=${id}`), 'serving', '补交后的合同状态');
  },

  '确定认真交往，写故事，审核后公开': async ({ web, admin, srv }) => {
    const [a, b, m, v] = await Promise.all([web(), web(), admin(), web()]);
    srv.sql(`insert into staff(login,name,role,is_lead,pass_hash,created_at) select 'ops2','运营二',role,is_lead,pass_hash,created_at from staff where login='ops'`);
    await Promise.all([b.login(phone(12)), m.staff('ops2')]);
    await b.goto('/settings');
    await b.click('第一张以外的照片');
    await b.click('配对后显示');
    await b.until(`!document.querySelector('.sheet')&&document.body.innerText.includes('配对后显示')`);
    srv.sql('delete from otps where used_at is not null'); // 同一个手机号刚在别的流程里登录过，不等 60 秒
    await a.login(phone(3));
    const post = (p, u, body) => p.ev(`fetch(${JSON.stringify(u)},{method:'POST',headers:{'Content-Type':'application/json','X-HL':'1'},body:${JSON.stringify(JSON.stringify(body))}}).then((r)=>r.json())`);
    await post(a, '/api/likes', { to: 12 });
    const { match: { threadId } } = await post(b, '/api/likes', { to: 3 });
    await post(a, `/api/threads/${threadId}/messages`, { text: '今天聊得很开心' });
    await a.goto('/chat/' + threadId);
    await a.click('更多操作');
    await a.click('确定认真交往');
    await a.see('先互相聊几句'); // 只有一方说过话时还不能提
    await a.click('知道了');
    await post(b, `/api/threads/${threadId}/messages`, { text: '我也是' });
    await a.goto('/chat/' + threadId);
    await b.goto('/chat/' + threadId);
    await a.click('更多操作');
    await a.click('确定认真交往');
    await a.click('告诉对方');
    await a.see('已提出认真交往');
    await b.see('想和你确定认真交往'); // 不用刷新页面
    await b.click('同意');
    await b.click('同意，认真交往');
    for (const p of [a, b]) await p.see('正在认真交往');
    await a.goto('/');
    await a.see('交往期间不推荐新的人');
    await a.goto('/story');
    await a.see('再过一段时间来写吧');
    srv.sql('update matches set steady_at=date_sub(steady_at, interval 31 day) where steady_at is not null');
    await v.goto('/stories');
    await v.until(`document.title.includes('页面不存在')`); // 没有公开的故事时，这个页面不存在
    await a.goto('/story');
    await a.fill('#sn', 'J 和 Q');
    await a.fill('#st', '从一条徒步路线聊起');
    await a.fill('#sb', '（测试用）我们先在聊天里说各自走过的路线，第一次见面去了上野，走了很久也没有觉得累。后来每个周末都会见面，慢慢开始聊以后住在哪里、怎么安排工作和家人，觉得可以一起认真走下去。');
    await a.click('内容是真实的');
    await a.click('发给');
    await a.see('等对方同意');
    await b.goto('/story');
    await b.click('同意公开');
    await b.see('审核中');
    await m.goto('/stories');
    await m.see('从一条徒步路线聊起');
    await m.click('公开');
    await m.see('已公开');
    await v.goto('/stories');
    await v.see('从一条徒步路线聊起');
    await b.goto('/story');
    await b.click('撤下'); // 任何一方都可以撤下
    await b.click('撤下');
    await b.see('已撤下');
    await v.goto('/stories');
    await v.until(`document.title.includes('页面不存在')`);
    await a.goto('/chat/' + threadId);
    await a.click('结束');
    await a.click('结束');
    await a.gone('正在认真交往');
    await a.goto('/');
    await a.see('今日推荐');
  },

  '请红娘牵线：对方同意后才付款': async ({ web, admin, srv }) => {
    const [a, b, m] = await Promise.all([web(), web(), admin()]);
    await Promise.all([a.login(phone(13)), m.staff('admin')]);
    const to = await a.ev(`fetch('/api/recs').then((r)=>r.json()).then((d)=>JSON.stringify(d).match(/"id":(\\d+)/g).map((x)=>+x.slice(5)).find((x)=>[4,5,6,7,8].includes(x)))`); // 1–8 是演示会员里的男性，编号和手机号尾数一样
    await a.goto('/u/' + to);
    await a.click('请红娘牵线');
    await a.fill('#sm', '我们都喜欢徒步，想认识一下');
    await a.click('请红娘去问');
    await a.see('红娘看双方条件');
    await m.goto('/singles');
    await m.see('我们都喜欢徒步');
    await m.click('去问对方');
    await m.fill('#ask', '她喜欢徒步，也打算长期留在日本，觉得你们可以见一面。');
    await m.click('发给对方');
    await m.gone('对方会看到你写的介绍');
    srv.sql('delete from otps where used_at is not null'); // 同一个手机号刚在别的流程里登录过，不等 60 秒
    await b.login(phone(to));
    const id = srv.sql('select max(id) from mm_singles where from_id=13');
    await b.goto('/mm/single/' + id);
    await b.see('觉得你们可以见一面');
    await b.see('你不用付费');
    await b.click('愿意见面');
    for (let i = 0; i < 50 && srv.sql(`select status from mm_singles where id=${id}`) !== 'agreed'; i++) await sleep(100);
    await a.goto('/mm/single/' + id);
    await a.click('付款 5,500 日元');
    await a.click('添加');
    await a.click('4242');
    await a.see('确认订单');
    await a.click('我已确认以上内容');
    await a.click('确认并付款');
    await a.see('红娘开始安排见面');
    same(srv.sql(`select status from mm_singles where id=${id}`), 'arranging', '付款后的状态');
  },

  '办一场线下活动：报名、签到、互选': async ({ web, admin, srv }) => {
    const [m, a, b] = await Promise.all([admin(), web(), web()]), at = (h) => new Date(Date.now() + (h + 9) * 36e5).toISOString().slice(0, 16);
    await m.staff('ops');
    await m.goto('/config?tab=service');
    await m.ev(`[...document.querySelectorAll('.card')].find((c)=>c.querySelector('h2,h3')?.innerText.trim()==='线下活动').querySelector('[role=switch],input[type=checkbox]').click()`); // 开始时是关着的
    await m.click('保存');
    await m.click('确认保存');
    await m.gone('确认保存');
    await m.goto('/meetups');
    await m.click('新建活动');
    for (const [k, v] of Object.entries({ mtitle: '上野公园散步', mb: '先散步，再喝茶。', mstartAt: at(2), mendAt: at(4), mcloseAt: at(1), marea: '上野站附近', mplace: '上野公园南口', mprice: '0' })) await m.fill('#' + k, v);
    await m.click('存为草稿');
    await m.click('发布');
    await m.see('报名中');
    const id = srv.sql('select max(id) from meetups');
    srv.sql('delete from otps where used_at is not null');
    await Promise.all([a.login(phone(6)), b.login(phone(14))]);
    for (const p of [a, b]) {
      await p.goto('/events/' + id);
      same((await p.text()).includes('上野公园南口'), false, '没报名就看到了详细地点');
      await p.click('报名');
      await p.see('你的号码');
      await p.see('上野公园南口');
    }
    await m.goto('/meetups/' + id);
    await m.see('报名名单 2');
    await m.ev(`(async()=>{for(const e of document.querySelectorAll('tbody [role=switch],tbody input[type=checkbox]')){e.click();await new Promise((r)=>setTimeout(r,400))}})()`);
    for (let i = 0; i < 50 && srv.sql(`select count(*) from meetup_signups where meetup_id=${id} and checked_in_at is not null`) !== '2'; i++) await sleep(100);
    srv.sql(`update meetups set start_at=now(3)-interval 2 hour, end_at=now(3)-interval 5 minute, close_at=now(3)-interval 3 hour where id=${id}`); // 活动结束了
    await a.goto(`/events/${id}/people`);
    await a.click('想继续认识');
    await a.see('已选 1/');
    await b.goto(`/events/${id}/people`);
    await b.click('想继续认识');
    await b.until(`location.pathname.startsWith('/chat/')`);
  },

  '用朋友的邀请链接注册': async ({ web, srv }) => {
    const [a, p] = await Promise.all([web(), web()]);
    await a.login(phone(15));
    await a.goto('/invite');
    const code = await a.ev(`fetch('/api/invite').then((r)=>r.json()).then((d)=>d.code)`);
    await a.see(code);
    await p.goto('/invite/' + code);
    await p.see('朋友邀请你');
    await p.see(code);
    await p.click('用手机号注册');
    await p.otp('08087654321');
    for (const t of ['我已年满 18 岁', '我目前单身', '我居住在日本']) await p.click(t);
    await p.click('确认并继续');
    await p.see('邀请码有效');
    await p.click('男');
    await p.fill('#bd', '1992-05-06');
    await p.fill('select[aria-label=区市]', '江东区');
    await p.click('下一步');
    await p.click('确认');
    await p.until(`location.pathname==='/onboarding'`);
    same(srv.sql('select count(*) from users where invited_by=15'), '1', '记下了邀请人');
  },

  '审核照片必须选原因': async ({ admin, srv }) => {
    const a = await admin();
    srv.sql(`update photos set status='pending' where user_id=12 order by id limit 1; insert into reviews(kind,user_id,photo_id,payload,checks,status,reasons,auto,created_at) select 'photo',user_id,id,'{}','{}','pending','[]',0,now(3) from photos where user_id=12 and status='pending'`);
    await a.staff('reviewer');
    await a.goto('/reviews?kind=photo');
    await a.click('驳回');
    await a.see('请先选驳回原因');
    await a.click('看不清脸');
    await a.click('驳回');
    await a.gone('看不清脸');
    same(srv.sql(`select count(*) from photos where user_id=12 and status='rejected'`), '1', '被驳回的照片');
  },

  '客服写到一半的回复不丢': async ({ web, admin }) => {
    const [p, a] = await Promise.all([web(), admin()]);
    await Promise.all([p.login(phone(5)), a.staff('support')]);
    await p.goto('/support');
    await p.fill('textarea', '请问出生日期填错了怎么改？');
    await p.click('发送');
    await a.goto('/support');
    await a.click('书恒');
    await a.fill('.send textarea', '写到一半的回复');
    await a.fill('input[placeholder^=搜索会员号]', '10005');
    await sleep(300);
    same(await a.ev(`document.querySelector('.send textarea').value`), '写到一半的回复', '回复内容');
  },
};

const only = process.argv.slice(2), begin = Date.now();
rmSync(OUT, { recursive: true, force: true });
mkdirSync(OUT, { recursive: true });
const srv = await start();
const browser = await launch();
let failed = 0;
const queue = Object.entries(flows).filter(([n]) => !only.length || only.some((x) => n.includes(x)));
const one = async ([name, flow]) => {
  const t = Date.now(), pages = [], open = (base, w, h) => async (lang) => { const p = await browser.page(base, w, h, 1, lang); pages.push(p); return p; };
  try {
    await flow({ web: open(srv.web, 375, 667), admin: open(srv.admin, 1360, 800), srv });
    const errors = pages.flatMap((p) => p.errors).filter((e) => !/status of 4\d\d/.test(e)); // 401、422 等是流程里预期的回应
    if (errors.length) throw new Error('页面脚本报错：' + errors.join('\n    '));
    console.log(`✓ ${name}（${((Date.now() - t) / 1000).toFixed(1)} 秒）`);
  } catch (e) {
    failed++;
    console.log(`✗ ${name}\n    ${e.message}`);
    for (const [i, p] of pages.entries()) await p.shot(path.join(OUT, `${name}-${i + 1}.png`)).catch(() => {});
  }
};
// 同时最多跑 5 个：再多时电脑忙不过来，会错过几秒后自动消失的提示
await Promise.all(Array.from({ length: 5 }, async () => { while (queue.length) await one(queue.shift()); }));
await browser.close();
const serverErrors = srv.errors();
if (serverErrors.length) writeFileSync(path.join(OUT, 'server.log'), srv.log());
await srv.stop();
if (serverErrors.length) { failed++; console.log('✗ 服务器日志里有错误：\n    ' + serverErrors.slice(0, 5).join('\n    ') + '\n    完整日志：' + path.join(OUT, 'server.log')); }
console.log(failed ? `有 ${failed} 项没有通过，截图在 ${OUT}` : `全部通过，用时 ${((Date.now() - begin) / 1000).toFixed(0)} 秒`);
process.exit(failed ? 1 : 0);
