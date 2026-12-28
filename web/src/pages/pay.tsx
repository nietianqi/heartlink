import { useEffect, useRef, useState } from 'react';
import { Link, useLocation, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { api, ApiError, track } from '../api';
import { useApp } from '../ctx';
import { yen, ymd } from '../format';
import { Confirm, Empty, Err, Head, Ico, Loading, Sheet, useBusy, useLoad } from '../ui';

/** 会员权益文字，次数来自后台配置。 */
export function perks(pub: any, p: 'VIP' | 'SVIP') {
  const q = pub.quotas[p], v = pub.quotas.VIP;
  return p === 'VIP'
    ? [q.likes < 0 ? '喜欢不限次数' : `每天 ${q.likes} 次喜欢`, '查看谁喜欢我、谁看过我', '高级筛选：学历、年收入、婚史等', `每天 ${q.recs} 位推荐`, '新对话不限次数', '优先出现在别人的推荐里', `每月 ${q.supers} 次超级喜欢`, '找回刚跳过的人']
    : ['包含 VIP 的全部权益', `每天 ${q.recs + q.select} 位推荐${q.select ? `，其中 ${q.select} 位精选` : ''}`, '隐身浏览：看别人时不留记录', '聊天显示对方是否已读', '切换城市：提前认识另一个城市的人', `每月 ${q.supers} 次超级喜欢（VIP 为 ${v.supers} 次）`, '在推荐里排在更前面'];
}

const Perks = ({ l }: { l: string[] }) => <>{l.map((t) => <div key={t} className="perk"><Ico n="check" s={18} w={2.4} />{t}</div>)}</>;
/** 各种时长的总价。没有打开多月会员时只有 1 个月。 */
const terms = (pub: any, p: string) => (pub.terms.enabled ? [1, 3, 6] : [1]).map((m) => ({ m, price: pub.prices[m === 1 ? p : p + m] as number })).filter((x) => x.price > 0);

/** V01 会员套餐 */
export function PlansPage() {
  const { pub, me } = useApp(), [q, setQ] = useSearchParams(), p = (q.get('p') === 'SVIP' || me.plan.tier === 'VIP' && !me.plan.beta && q.get('p') !== 'VIP' ? 'SVIP' : 'VIP') as 'VIP' | 'SVIP';
  useEffect(() => { if (pub.billing.enabled) track('paywall_viewed'); }, []); // eslint-disable-line
  const l = terms(pub, p), [m, setM] = useState(() => (pub.terms.enabled ? 3 : 1)), sel = l.find((x) => x.m === m) ?? l[0]!;
  const cur = me.plan.tier === p && !me.plan.beta && !!me.plan.plan, lower = me.plan.tier === 'SVIP' && p === 'VIP' && !me.plan.beta;
  return (
    <div className="col mid">
      <Head title={pub.billing.enabled ? '开通会员' : '会员权益'} back />
      <div className="pad"><div className="halves eq"><div>
        {!pub.billing.enabled && <div className="ban" style={{ marginBottom: 14 }}><Ico n="star" s={18} />内测期间，VIP 权益对所有会员免费开放，不收取费用。开始收费前会提前通知，不会自动扣款。</div>}
        <div className="seg" role="radiogroup" aria-label="会员等级" style={{ marginBottom: 16 }}>{(['VIP', 'SVIP'] as const).map((x) => <button key={x} role="radio" aria-checked={p === x} onClick={() => setQ({ p: x }, { replace: true })}>{x}</button>)}</div>
        {pub.billing.enabled && <div role="radiogroup" aria-label="购买时长">
          {l.map((x) => { const off = Math.floor(100 - (x.price / (x.m * pub.prices[p])) * 100); return <button key={x.m} className="opt" role="radio" aria-checked={sel.m === x.m} onClick={() => setM(x.m)}><span className="rad" /><span style={{ flex: 1 }}><b style={{ fontSize: 16 }}>{x.m} 个月</b>{off > 0 && <span className="st a" style={{ marginLeft: 8 }}>省 {off}%</span>}<br /><span className="mu">{x.m === 1 ? '每月自动续费' : `平均每月 ${yen(Math.round(x.price / x.m))} 日元，每 ${x.m} 个月续费`}</span></span><span className="price"><b>{yen(x.price)}</b><span>日元</span></span></button>; })}
          <p className="mu xs" style={{ margin: '2px 0 14px' }}>随时可以取消续费。{pub.terms.enabled && `续费前 ${pub.terms.remindDays} 天会提醒你；提前找到对象时，还没开始的月份可以退款。`}</p>
        </div>}
        </div><div>
        <div className="card" style={{ marginBottom: 12 }}><h2 style={{ fontSize: 16, marginBottom: 6 }}>{p} 权益</h2><Perks l={perks(pub, p)} /></div>
        {pub.super.enabled && pub.billing.enabled && <Link className="li list" style={{ marginBottom: 12, border: 0 }} to="/checkout/SUPER"><span style={{ color: 'var(--super)', display: 'flex' }}><Ico n="star" /></span><span>单独购买超级喜欢<br /><span className="mu xs">{yen(pub.super.price)} 日元／次，{pub.super.validDays} 天内有效</span></span><span className="e"><Ico n="right" s={16} /></span></Link>}
        <p className="mu xs">{pub.billing.enabled && '价格含税。'}屏蔽、举报、隐藏资料等安全功能对所有会员免费。付费不会让别人看到你的资料后必须回应，也不能保证配对。</p>
        <p className="xs" style={{ marginTop: 8 }}><Link to="/membership-terms">会员服务条款</Link>　<Link to="/law">特定商取引法表记</Link></p>
      </div></div></div>
      {pub.billing.enabled && <div className="foot">{cur ? <Link className="btn sec" to="/membership">当前套餐，去会员管理</Link> : lower ? <Link className="btn sec" to="/membership">在会员管理中降级</Link> : <Link className="btn pri" to={`/checkout/${p}?months=${sel.m}`}>{p === 'SVIP' && !me.plan.beta && me.plan.plan === 'VIP' ? '升级到 SVIP' : `继续，${yen(sel.price)} 日元`}</Link>}</div>}
    </div>
  );
}

const stripeJs = () => new Promise<any>((ok, no) => {
  const w = window as any;
  if (w.Stripe) return ok(w.Stripe);
  const s = document.createElement('script');
  s.src = 'https://js.stripe.com/v3/';
  s.onload = () => ok(w.Stripe);
  s.onerror = () => no(new Error('付款验证组件加载失败，请检查网络后重试'));
  document.head.append(s);
});

/** V02 最终确认画面。所有条件直接显示，不折叠。 */
export function CheckoutPage() {
  const item = useParams().item!, [sp] = useSearchParams(), contractId = sp.get('contract') ? +sp.get('contract')! : undefined, ref = sp.get('ref') ? +sp.get('ref')! : undefined, months = ['VIP', 'SVIP'].includes(item) ? +(sp.get('months') ?? 1) : undefined, { pub, me, reload, fail } = useApp(), nav = useNavigate(), loc = useLocation();
  const [qty, setQty] = useState(1), [agree, setAgree] = useState(false), [b, run] = useBusy(), [done, setDone] = useState<any>(null), [bad, setBad] = useState(''), key = useRef(crypto.randomUUID()), what = { item, qty: item === 'SUPER' ? qty : undefined, contractId, ref, months };
  const [q, load, err] = useLoad(() => api.post('/checkout/preview', what), [item, qty, contractId, ref, months]);
  const card = async () => {
    try { sessionStorage.setItem('hl_back', loc.pathname + loc.search); const r = await api.post('/card/setup'); r.url.startsWith('/') ? nav(r.url) : location.assign(r.url); } catch (e) { fail(e); }
  };
  const finish = async (r: any) => {
    if (r.status === 'failed') { key.current = crypto.randomUUID(); setBad(r.message ?? '付款没有成功，请换一张卡再试'); return; }
    if (r.status === 'pending' && r.clientSecret) {
      const S = (await stripeJs())(pub.stripeKey), x = await S.confirmCardPayment(r.clientSecret);
      if (x.error) { key.current = crypto.randomUUID(); setBad(x.error.message); await api.post('/checkout/confirm', { orderId: r.orderId }).catch(() => {}); return; }
      r = await api.post('/checkout/confirm', { orderId: r.orderId });
    }
    await reload();
    setDone(r);
  };
  // 付款请求没有得到回复时，每 5 秒确认一次结果，最多 3 分钟；之后由服务器继续确认并发通知
  useEffect(() => {
    if (done?.status !== 'pending') return;
    let n = 0;
    const t = setInterval(async () => {
      if (++n > 36) { clearInterval(t); return; }
      const r = await api.post('/checkout/confirm', { orderId: done.orderId }).catch(() => null);
      if (!r || r.status === 'pending' && !r.clientSecret) return;
      clearInterval(t);
      if (r.status === 'failed') setDone(null);
      await finish(r).catch((e) => setBad((e as Error).message));
    }, 5000);
    return () => clearInterval(t);
  }, [done]); // eslint-disable-line
  const pay = () => run(async () => {
    setBad('');
    try { await finish(await api.post('/checkout/pay', { ...what, amount: q.amount, agree, requestKey: key.current })); }
    catch (e) {
      const x = e as ApiError;
      if (x.code === 'price_changed') { setAgree(false); await load(); setBad('价格或条件有变化，请重新确认'); } else if (x.code === 'need_card') setBad('请先添加付款方式'); else setBad(x.message);
      if (x.status !== 0) key.current = crypto.randomUUID(); // 断网时保留编号，重试不会重复扣款
    }
  });
  if (done) {
    const wait = done.status === 'pending', plan = !!months;
    const [title, to, go] = { MM: ['红娘服务已开始', '/mm', '查看红娘服务'], SUPER: ['超级喜欢已到账', '/', '去推荐里使用'], SINGLE: ['已付款，红娘开始安排见面', '/mm/single/' + ref, '查看进度'], EVENT: ['报名成功', '/events/' + ref, '查看号码和地点'], MARRY: ['成婚费已付', '/mm', '回到红娘服务'] }[item] ?? [`${done.plan ?? item} 权益已开通`, '/', '开始使用'];
    return <div className="col"><Head title={wait ? '正在确认付款' : '付款成功'} /><Empty icon={wait ? 'clock' : 'check'} tone={wait ? 'a' : ''} title={wait ? '银行正在处理' : title}><p>{wait ? '确认后会通知你，请不要重复付款。' : me.email ? '收据已发送到你绑定的邮箱，也可以在会员管理里查看。' : '收据可以在会员管理里查看。绑定邮箱后，下次会同时发到邮箱。'}</p>{!wait && plan && <div className="card" style={{ textAlign: 'left', width: '100%', maxWidth: 360, color: 'var(--ink)' }}><Perks l={perks(pub, item as 'VIP').slice(0, 5)} /></div>}<Link className="btn pri" to={to} replace>{go}</Link><Link className="btn txt" to="/membership" replace>会员管理</Link></Empty></div>;
  }
  return (
    <div className="col">
      <Head title="确认订单" back />
      {err ? <Err e={err} retry={load} /> : !q ? <Loading /> : <>
        <div className="pad">
          <p className="mu" style={{ marginBottom: 10 }}>请确认以下内容后付款。</p>
          {item === 'SUPER' && <div className="card" style={{ display: 'flex', alignItems: 'center', marginBottom: 10 }}><b style={{ flex: 1 }}>购买次数</b><button className="ib" aria-label="减少" disabled={qty <= 1} onClick={() => setQty(qty - 1)}>−</button><b aria-live="polite" style={{ width: 28, textAlign: 'center' }}>{qty}</b><button className="ib" aria-label="增加" disabled={qty >= pub.super.dailyMax} onClick={() => setQty(qty + 1)}><Ico n="plus" s={18} /></button></div>}
          <div className="card"><dl>
            {q.terms.map((t: any) => <div className="kv" key={t.k}><dt>{t.k}</dt><dd>{t.v}</dd></div>)}
            <div className="kv"><dt>使用的卡</dt><dd>{q.card ? <>{q.card.brand ?? q.card.label} {q.card.last4 && '****' + q.card.last4}　</> : '还没有添加　'}{q.amount > 0 || !q.card ? <button className="link sm" onClick={card}>{q.card ? '更换' : '添加付款方式'}</button> : null}</dd></div>
          </dl></div>
          <label className="chk" style={{ marginTop: 10 }}><input type="checkbox" checked={agree} onChange={(e) => setAgree(e.target.checked)} /><span>我已确认以上内容，并同意<Link to={item === 'MM' && contractId ? '/mm/contract/' + contractId : '/membership-terms'}>{item === 'MM' ? '合同书面' : '《会员服务条款》'}</Link></span></label>
          <p className="mu xs" style={{ marginTop: 12 }}><Link to="/law">特定商取引法表记</Link>　销售方：{pub.seller.name || '（运营公司名称待填写）'}</p>
          {bad && <div className="ban red" role="alert" style={{ marginTop: 12 }}><Ico n="warn" s={18} />{bad}</div>}
        </div>
        <div className="foot"><button className="btn pri" disabled={!agree || b || (!q.card && q.amount > 0)} onClick={pay}>{b ? '正在付款，请稍候…' : q.amount > 0 ? `确认并付款 ${yen(q.amount)} 日元` : '确认'}</button></div>
      </>}
    </div>
  );
}

/** 从 Stripe 添加卡片页面返回。 */
export function CardReturn() {
  const [sp] = useSearchParams(), nav = useNavigate(), { toast } = useApp(), [err, setErr] = useState(''), once = useRef(false);
  const back = sessionStorage.getItem('hl_back') ?? '/membership';
  useEffect(() => {
    if (once.current) return;
    once.current = true;
    const id = sp.get('setup') ?? sp.get('session_id');
    if (!id || sp.get('canceled')) { nav(back, { replace: true }); return; }
    api.post('/card/finish', { setup: id }).then(() => { toast('付款方式已保存'); nav(back, { replace: true }); }).catch((e) => setErr(e.message));
  }, []); // eslint-disable-line
  return err ? <div className="col"><Head title="付款方式" back={back} /><Empty icon="warn" tone="a" title="没有保存成功"><p>{err}</p><Link className="btn sec" to={back} replace>返回</Link></Empty></div> : <Loading />;
}

/** 开发环境：模拟的卡片页面。 */
export function DevCard() {
  const [sp] = useSearchParams(), id = sp.get('setup') ?? '', nav = useNavigate(), { fail } = useApp(), [b, run] = useBusy();
  return (
    <div className="col"><Head title="模拟支付" back />
      <div className="pad stack"><div className="ban"><Ico n="warn" s={18} />这是开发环境的模拟页面，不会产生真实付款。正式环境在 Stripe 页面输入卡号。</div>
        {[['4242', '付款成功'], ['0002', '付款时被拒绝'], ['0341', '首次成功，续费时失败']].map(([k, t]) => <button key={k} className="opt" disabled={b} onClick={() => run(async () => { try { await api.post('/card/mock', { setup: id, last4: k }); nav('/card/return?setup=' + encodeURIComponent(id), { replace: true }); } catch (e) { fail(e); } })}><b>测试卡 {k}</b><span className="mu" style={{ marginLeft: 'auto' }}>{t}</span></button>)}
      </div>
    </div>
  );
}

const OST: Record<string, [string, string]> = { paid: ['已付款', 'g'], failed: ['付款失败', 'd'], refunding: ['退款处理中', 'a'], refunded: ['已退款', ''], part_refunded: ['部分退款', 'a'], canceled: ['已取消', ''] };

/** F33 会员管理 */
export function MembershipPage() {
  const { pub, me, reload, fail, toast } = useApp(), [d, load, err, set] = useLoad(() => api.get('/membership')), [ask, setAsk] = useState<'' | 'cancel' | 'down' | 'months' | 'leave'>(''), [rc, setRc] = useState(''), nav = useNavigate();
  const act = (p: string, msg: string, b = {}) => async () => { try { set(await api.post('/membership/' + p, b)); await reload(); toast(msg); } catch (e) { fail(e); } setAsk(''); };
  const card = async () => { try { sessionStorage.setItem('hl_back', '/membership'); const r = await api.post('/card/setup'); r.url.startsWith('/') ? nav(r.url) : location.assign(r.url); } catch (e) { fail(e); } };
  if (err) return <div className="col"><Head title="会员管理" back /><Err e={err} retry={load} /></div>;
  if (!d) return <Loading />;
  const s = d.sub, wait = me.plan.giftDays, per = (m: number) => (m > 1 ? `每 ${m} 个月` : '每月'), next = s && (s.nextMonths ?? s.months), l = s ? terms(pub, s.nextPlan ?? s.plan) : [];
  return (
    <div className="col mid">
      <Head title="会员管理" back />
      <div className="pad"><div className="halves eq"><div className="stack">
        {me.plan.beta ? <div className="card"><h2>内测会员</h2><p className="mu">内测期间免费使用全部 VIP 权益。开始收费前会通知你，不会自动扣款。</p></div>
          : !s ? <div className="card"><h2>{me.plan.tier === 'FREE' ? '普通会员' : me.plan.tier + ' 会员'}</h2><p className="mu">{me.plan.tier === 'FREE' ? '没有生效中的订阅。' : me.plan.gift ? '正在使用赠送的 VIP，到期后不会扣款。' : me.plan.plan === 'MM' ? '红娘服务期间包含 VIP 权益。' : ''}{me.plan.until && ` 有效期到 ${ymd(me.plan.until)}。`}</p>{me.plan.tier !== 'SVIP' && <Link className="btn pri" style={{ marginTop: 12 }} to="/plans">查看会员套餐</Link>}</div>
            : <div className="card">
              <div style={{ display: 'flex', alignItems: 'center' }}><h2>{s.plan} 会员</h2><span className={'st ' + (s.status === 'grace' ? 'd' : s.autoRenew ? 'g' : 'a')} style={{ marginLeft: 'auto' }}>{s.status === 'grace' ? '扣款失败' : s.autoRenew ? '自动续费中' : s.leftAt ? '已提前离开' : '已取消续费'}</span></div>
              <dl><div className="kv"><dt>价格</dt><dd>{per(s.months)} {yen(s.price)} 日元（含税）</dd></div><div className="kv"><dt>当期</dt><dd>{ymd(s.periodStart)} 至 {ymd(s.periodEnd)}</dd></div><div className="kv"><dt>{s.autoRenew ? '下次扣款' : '到期'}</dt><dd>{ymd(s.periodEnd)}{s.autoRenew && (s.nextPlan && s.nextPlan !== s.plan || next !== s.months) && <span className="mu xs" style={{ display: 'block' }}>改为 {s.nextPlan ?? s.plan}，{per(next)}续费</span>}</dd></div></dl>
              {s.status === 'grace' && <div className="ban red" style={{ marginTop: 8 }}><Ico n="warn" s={18} /><span>续费扣款没有成功。请在 {ymd(s.graceUntil)} 前更换付款方式，之后权益会停止。</span></div>}
              <div className="stack6" style={{ marginTop: 12 }}>
                {s.plan === 'VIP' && s.autoRenew && <Link className="btn pri" to="/checkout/SVIP">升级到 SVIP</Link>}
                {s.plan === 'SVIP' && s.autoRenew && !s.nextPlan && <button className="btn sec" onClick={() => setAsk('down')}>下期降为 VIP</button>}
                {pub.terms.enabled && s.autoRenew && s.status === 'active' && l.length > 1 && <button className="btn sec" onClick={() => setAsk('months')}>更改续费时长</button>}
                {s.autoRenew ? <button className="btn txt" onClick={() => setAsk('cancel')}>取消自动续费</button> : !s.leftAt && <button className="btn sec" onClick={act('resume', '已恢复自动续费')}>恢复自动续费</button>}
              </div>
            </div>}
        {wait > 0 && !me.plan.beta && <div className="card soft sm">还有 {wait} 天赠送的 VIP，会在现在的会员结束后自动开始。</div>}
        {d.leave && <div className="card"><h3>已经找到对象了？</h3><p className="mu" style={{ margin: '4px 0 10px' }}>可以提前离开，退回还没开始的月份：{yen(d.leave.refund)} 日元。</p><button className="btn sec s" onClick={() => setAsk('leave')}>提前离开并退款</button></div>}
        {pub.billing.enabled && <button className="li list" style={{ border: 0 }} onClick={card}><Ico n="lock" style={{ color: 'var(--pri)' }} />付款方式<span className="e">{d.card ? `${d.card.brand ?? d.card.label ?? ''} ${d.card.last4 ? '****' + d.card.last4 : ''}` : '添加'}<Ico n="right" s={16} /></span></button>}
        </div><div className="stack">
        <div><div className="sec2" style={{ marginTop: 4 }}>订单和收据</div>{d.orders.length === 0 ? <p className="mu">还没有订单。</p> : <div className="card" style={{ padding: '4px 14px' }}>{d.orders.map((o: any) => { const st = OST[o.status] ?? [o.status, '']; return <div key={o.id} style={{ padding: '10px 0', borderBottom: '1px solid var(--hair)' }}><div style={{ display: 'flex', gap: 8 }}><b className="sm" style={{ flex: 1 }}>{o.item}</b><b className="sm">{yen(o.amount)} 日元</b></div><div className="mu xs" style={{ display: 'flex', gap: 8, alignItems: 'center' }}>{ymd(o.paidAt ?? o.createdAt)}<span className={'st ' + st[1]}>{st[0]}</span>{o.refundedAmount > 0 && <span>已退 {yen(o.refundedAmount)} 日元</span>}{o.paidAt && <button className="link xs" style={{ marginLeft: 'auto', fontSize: 13 }} onClick={() => api.get(`/orders/${o.id}/receipt`).then((r) => setRc(r.text)).catch(fail)}>收据</button>}</div>{o.failure && <div className="badt xs">{o.failure}</div>}</div>; })}</div>}</div>
        <p className="mu xs"><Link to="/membership-terms">会员服务条款</Link>　<Link to="/law">特定商取引法表记</Link></p>
      </div></div></div>
      {ask === 'months' && <Sheet title="更改续费时长" onClose={() => setAsk('')}><p className="mu" style={{ margin: '4px 0 12px' }}>从下次续费（{ymd(s.periodEnd)}）开始，当期不变。</p>{l.map((x) => <button key={x.m} className="opt" role="radio" aria-checked={next === x.m} disabled={next === x.m} onClick={act('months', '已更改续费时长', { months: x.m })}><span className="rad" /><span style={{ flex: 1 }}><b>{x.m} 个月</b><br /><span className="mu">平均每月 {yen(Math.round(x.price / x.m))} 日元</span></span><span className="price"><b>{yen(x.price)}</b><span>日元</span></span></button>)}</Sheet>}
      {ask === 'leave' && <Confirm title="提前离开并退款？" text={<><p>你买的是 {d.leave.months} 个月，已经开始第 {d.leave.started} 个月。还没开始的 {d.leave.months - d.leave.started} 个月退回 <b>{yen(d.leave.refund)} 日元</b>。</p><p>权益用到 {ymd(d.leave.until)}，不再续费。你的资料会马上停止展示，以后想回来可以在设置里恢复。{pub.terms.leaveMonths} 个月内只能办理一次。</p></>} yes="确认离开并退款" no="继续使用" onClose={() => setAsk('')} onYes={act('leave', '已办理退款，祝你们幸福', { refund: d.leave.refund })} />}
      {ask === 'cancel' && <Confirm title="取消自动续费？" text={`取消后不再扣款。权益可以用到 ${ymd(s.periodEnd)}，之后变为普通会员，资料和聊天记录都会保留。`} yes="取消自动续费" no="继续使用" onClose={() => setAsk('')} onYes={act('cancel', '已取消自动续费')} />}
      {ask === 'down' && <Confirm title="下期降为 VIP？" text={`SVIP 权益用到 ${ymd(s.periodEnd)}，之后按 VIP 的价格${per(next)} ${yen(pub.prices[next === 1 ? 'VIP' : 'VIP' + next])} 日元续费。`} yes="确认" onClose={() => setAsk('')} onYes={act('downgrade', '下期改为 VIP', { to: 'VIP' })} />}
      {rc && <Sheet title="收据" onClose={() => setRc('')}><pre className="card soft" style={{ whiteSpace: 'pre-wrap', fontFamily: 'inherit', fontSize: 13, margin: '10px 0 14px' }}>{rc}</pre><div className="two"><button className="btn sec" onClick={() => { const a = document.createElement('a'); a.href = URL.createObjectURL(new Blob(['\ufeff' + rc], { type: 'text/plain' })); a.download = 'HeartLink收据.txt'; a.click(); setTimeout(() => URL.revokeObjectURL(a.href), 1000); }}>下载</button><button className="btn pri" onClick={() => setRc('')}>关闭</button></div></Sheet>}
    </div>
  );
}
