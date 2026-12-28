import { useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { api } from '../api';
import { useApp } from '../ctx';
import { label } from '../dict';
import { hm, md, mdhm, mdw, photo, yen, ymd } from '../format';
import { L } from '../i18n';
import { Confirm, Empty, Err, Field, Head, Ico, Loading, Sheet, useBusy, useLoad } from '../ui';
import { AgeGuide } from './discover';

/** 复制文字；浏览器不允许时返回 false。 */
async function copy(t: string) { try { await navigator.clipboard.writeText(t); return true; } catch { return false; } }

// ---------------------------------------------------------------- 邀请
export function InvitePage() {
  const { toast, fail } = useApp(), [d, load, err] = useLoad(() => api.get('/invite'));
  if (err) return <div className="col"><Head title="邀请朋友" back /><Err e={err} retry={load} /></div>;
  if (!d) return <Loading />;
  const url = `${location.origin}/invite/${d.code}`, text = `我在 HeartLink 找结婚对象，注册时填我的邀请码 ${d.code}，完成认证后我们各得 ${d.days} 天 VIP。`;
  const share = async () => {
    if (navigator.share) { try { await navigator.share({ title: 'HeartLink', text, url }); } catch { /* 用户关掉了分享菜单 */ } return; }
    if (await copy(text + ' ' + url)) toast('已复制，可以发给朋友了'); else fail(new Error('没有复制成功，请长按邀请码复制'));
  };
  return (
    <div className="col mid">
      <Head title="邀请朋友" back />
      <div className="pad"><div className="halves">
        <div className="stack">
          <div className="band"><h2>朋友完成认证，<br />你们各得 {d.days} 天 VIP</h2><p>朋友注册时填写你的邀请码，通过资料审核和年龄确认后，自动发给你们两个人。</p></div>
          <div className="card stack">
            <b>你的邀请码</b>
            <div className="codeb"><b>{d.code}</b><button className="btn lt s" onClick={async () => { if (await copy(d.code)) toast('已复制邀请码'); }}><Ico n="copy" s={17} />复制</button></div>
            <button className="btn pri" disabled={d.left <= 0} onClick={share}><Ico n="share" s={19} />{d.left > 0 ? '发给朋友' : '名额已用完'}</button>
            <p className="mu xs c">最多邀请 {d.max} 位，还能邀请 {d.left} 位</p>
          </div>
          <div className="card stats"><div><b>{d.joined}</b>已注册</div><div><b>{d.verified}</b>已完成认证</div><div><b>{d.waiting}</b>待使用的 VIP 天数</div></div>
        </div>
        <div className="stack">
          <div className="card"><h3 style={{ marginBottom: 6 }}>收到的 VIP</h3>
            {!d.gifts.length ? <p className="mu">还没有收到。朋友完成认证后会显示在这里。</p> : d.gifts.map((g: any, i: number) => <div className="kv" key={i}><dt>{md(g.createdAt)}</dt><dd>{g.days} 天 VIP<span className="mu xs" style={{ display: 'block' }}>{L(g.note)}{g.endsAt ? `，用到 ${ymd(g.endsAt)}` : '，还没有开始计算'}</span></dd></div>)}
          </div>
          <div className="mu xs stack6"><p>这些天数接在现在的会员后面，不会浪费；内测免费期间不计算。</p><p>只邀请你认识、住在日本的单身朋友。为了拿奖励注册多个账号的，会取消奖励并停用账号。</p></div>
        </div>
      </div></div>
    </div>
  );
}

// ---------------------------------------------------------------- 线下活动
const span = (m: any) => `${mdw(m.startAt)}–${hm(m.endAt)}`;
const money = (n: number) => (n > 0 ? `${yen(n)} 日元` : '免费');

function EventCard({ m }: { m: any }) {
  const [mo, d] = md(m.startAt).match(/\d+/g)!, week = mdw(m.startAt).match(/（(.+?)）/)?.[1];
  return (
    <Link className="card ev" to={'/events/' + m.id}>
      <div className="day tn">{mo} 月<b>{d}</b>{week}</div>
      <div className="bd"><h3>{m.title}</h3>
        <div className="facts"><span><Ico n="clock" s={15} />{hm(m.startAt)}–{hm(m.endAt)}</span><span><Ico n="pin" s={15} />{L(m.pref)} {m.area}</span></div>
        <div style={{ display: 'flex', alignItems: 'center', gap: 10, marginTop: 8 }}><span className="price"><b style={{ fontSize: 17 }}>{money(m.now)}</b></span>{m.earlyUntil && <s className="mu xs">{yen(m.price)}</s>}<span style={{ marginLeft: 'auto' }}>{m.picking ? <span className="st a">可以选人了</span> : m.mine ? <span className="st g">已报名</span> : m.ended ? <span className="st">已结束</span> : <span className="mu xs">还剩 男 {Math.max(0, m.capM - m.men)}、女 {Math.max(0, m.capF - m.women)}</span>}</span></div>
      </div>
    </Link>
  );
}

export function EventsPage() {
  const [d, load, err] = useLoad(() => api.get('/meetups'));
  return (
    <div className="col mid">
      <Head title="线下活动" back />
      {err ? <Err e={err} retry={load} /> : !d ? <Loading /> : !d.items.length && !d.past.length ? <Empty icon="cal" title="最近没有活动"><p>有新活动时会显示在这里。</p><Link className="btn sec" to="/">看今日推荐</Link></Empty> : (
        <div className="pad"><div className="halves">
          <div className="stack">{d.items.map((m: any) => <EventCard key={m.id} m={m} />)}{!d.items.length && <p className="mu">最近没有新的活动。</p>}</div>
          <div className="stack">
            <div className="card"><h3 style={{ marginBottom: 6 }}>怎么参加</h3>{[['报名', '须先完成年龄确认，参加的都是认证会员'], ['到场签到', '报会员号，领一个号码牌'], ['活动后选人', '在 App 里选想继续认识的人，双方都选了就能聊天；只有一方选的，不会告诉对方']].map(([a, b], i) => <div className="step" key={a}><span className="num">{i + 1}</span><div><b>{a}</b><div className="mu">{b}</div></div></div>)}</div>
            {d.past.length > 0 && <><div className="sec2">参加过的</div>{d.past.map((m: any) => <EventCard key={m.id} m={m} />)}</>}
          </div>
        </div></div>
      )}
    </div>
  );
}

export function EventPage() {
  const id = useParams().id!, nav = useNavigate(), { fail, toast } = useApp(), [m, load, err, set] = useLoad(() => api.get('/meetups/' + id), [id]), [b, run] = useBusy(), [ask, setAsk] = useState(false), [age, setAge] = useState(false);
  if (err) return <div className="col"><Head title="线下活动" back="/events" /><Err e={err} retry={load} /></div>;
  if (!m) return <Loading />;
  const t = m.ticket, off = m.status === 'canceled';
  const join = () => {
    if (!m.verified) return setAge(true);
    if (m.online) return nav('/checkout/EVENT?ref=' + id);
    run(async () => { try { set(await api.post(`/meetups/${id}/join`)); toast('报名成功'); } catch (e) { fail(e); load(); } });
  };
  return (
    <div className="col mid">
      <Head title="线下活动" back="/events" />
      <div className="pad"><div className="halves">
        <div className="stack">
          {off && <div className="ban red"><Ico n="warn" s={18} /><span>活动已取消：{m.cancelReason}。在线付的费用会全额退回。</span></div>}
          {m.picking && <Link className="plancard" to={`/events/${id}/people`}><Ico n="heart" s={26} /><span style={{ flex: 1 }}><b>选出想继续认识的人</b><span className="xs" style={{ display: 'block', opacity: 0.88 }}>双方都选了就能聊天</span></span><span className="goldb">去选人</span></Link>}
          {t && !off && <div className="ticket"><div className="no">你的号码<b>{t.tag}</b>{t.checkedIn ? '已签到' : ''}</div><div className="tx"><b>报名成功</b><div className="sm" style={{ marginTop: 2 }}>{span(m)}<br />{t.place}</div><div className="mu xs" style={{ marginTop: 4 }}>{t.pay === 'online' ? `已付 ${yen(t.price)} 日元` : t.pay === 'onsite' ? `请在现场付 ${yen(t.price)} 日元` : '免费活动'}</div></div></div>}
          <div className="card stack">
            <h1 style={{ fontSize: 22 }}>{m.title}</h1>
            <dl>
              <div className="kv"><dt>时间</dt><dd>{span(m)}</dd></div>
              <div className="kv"><dt>地点</dt><dd>{L(m.pref)} {m.area}{!t && <span className="mu xs" style={{ display: 'block' }}>报名后显示详细地点</span>}</dd></div>
              <div className="kv"><dt>费用</dt><dd><b>{money(m.now)}</b>{m.now > 0 && '（含税），男女同价'}{m.earlyUntil && <span className="mu xs" style={{ display: 'block' }}>{mdhm(m.earlyUntil)} 前报名的价格，之后 {yen(m.price)} 日元</span>}</dd></div>
              {(m.ageMin || m.ageMax) && <div className="kv"><dt>年龄</dt><dd>{m.ageMin ?? 18}–{m.ageMax ?? 80} 岁</dd></div>}
              <div className="kv"><dt>报名截止</dt><dd>{mdhm(m.closeAt)}</dd></div>
            </dl>
            <p style={{ whiteSpace: 'pre-wrap' }}>{m.body}</p>
          </div>
        </div>
        <div className="stack">
          <div className="card"><h3 style={{ marginBottom: 10 }}>报名人数</h3><div className="cap"><span>男</span><div className="prog"><i style={{ width: Math.min(100, (m.men / m.capM) * 100) + '%' }} /></div><span className="tn">{m.men}/{m.capM}</span><span>女</span><div className="prog f"><i style={{ width: Math.min(100, (m.women / m.capF) * 100) + '%' }} /></div><span className="tn">{m.women}/{m.capF}</span></div></div>
          <div className="mu xs stack6">
            <p>{m.now > 0 ? (m.online ? `${mdhm(m.refundUntil)} 前取消，全额退款；之后取消不退款。主办方取消时全额退款。` : '内测期间不在线收费，费用在现场付。') : '免费活动，不能来时请提前取消，把名额留给别人。'}</p>
            <p>请带上能确认本人的证件。活动中不要借钱、转账或介绍投资，遇到时请告诉工作人员或在 App 里举报。</p>
          </div>
          {t?.canCancel && !off && <button className="btn txt badt" onClick={() => setAsk(true)}>取消报名</button>}
        </div>
      </div></div>
      {!t && !off && !m.ended && <div className="foot"><button className="btn pri" disabled={b || !!m.blocked} onClick={join}>{m.blocked ?? (m.online ? `报名并付款 ${yen(m.now)} 日元` : '报名')}</button></div>}
      {age && <AgeGuide onClose={() => setAge(false)} />}
      {ask && <Confirm title="取消报名？" text={t.refundable ? `已付的 ${yen(t.price)} 日元会全额退回。` : t.pay === 'online' ? `离活动开始不到 ${m.cancelDays} 天，取消后不退款。` : '取消后名额会留给别人。'} yes="取消报名" no="保留" danger onClose={() => setAsk(false)} onYes={async () => { try { set(await api.post(`/meetups/${id}/cancel`)); toast('已取消报名'); } catch (e) { fail(e); } setAsk(false); }} />}
    </div>
  );
}

/** 活动后选人 */
export function EventPeople() {
  const id = useParams().id!, nav = useNavigate(), { fail, toast } = useApp(), [d, load, err, set] = useLoad(() => api.get(`/meetups/${id}/people`), [id]), [b, run] = useBusy();
  if (err) return <div className="col"><Head title="活动后选人" back={'/events/' + id} /><Err e={err} /></div>;
  if (!d) return <Loading />;
  const n = d.items.filter((x: any) => x.picked).length;
  const pick = (x: any) => run(async () => {
    try { const r = await api.post(`/meetups/${id}/picks`, { to: x.id, on: !x.picked }); set(r); if (r.matched) { toast(`你和${x.card.name}互相选了，可以聊天了`); nav('/chat/' + r.matched); } }
    catch (e) { fail(e); load(); }
  });
  return (
    <div className="col mid">
      <Head title="活动后选人" back={'/events/' + id} right={<span className="mu xs" style={{ whiteSpace: 'nowrap' }}>已选 {n}/{d.max}</span>} />
      <div className="pad stack">
        <p className="mu">选出想继续认识的人，{mdhm(d.until)} 截止。双方都选了就能聊天；只有你选了的，不会告诉对方。</p>
        {!d.items.length ? <Empty icon="people" title="还没有可以选的人"><p>签到过的异性会显示在这里。</p></Empty> : <div className="grid">{d.items.map((x: any) => (
          <div key={x.id}>
            <Link className="gc" to={'/u/' + x.id}><img src={photo(x.card.photos[0])} alt={x.card.name} loading="lazy" /><span className="vb w">{x.tag} 号</span><div className="ov"><b>{x.card.name} {x.card.age}</b><div>{[L(x.card.city), x.card.occupation].filter(Boolean).join(' · ')}</div></div></Link>
            {x.threadId ? <Link className="btn lt s" style={{ width: '100%', marginTop: 8 }} to={'/chat/' + x.threadId}>去聊天</Link> : <button className={'btn s ' + (x.picked ? 'lk2' : 'sec')} style={{ width: '100%', marginTop: 8 }} aria-pressed={x.picked} disabled={b || !x.picked && n >= d.max} onClick={() => pick(x)}><Ico n="heart" s={17} fill={x.picked ? 'currentColor' : 'none'} />{x.picked ? '已选' : '想继续认识'}</button>}
          </div>))}</div>}
      </div>
    </div>
  );
}

// ---------------------------------------------------------------- 合作方
export function PartnersPage() {
  const { toast, fail } = useApp(), [d, load, err, set] = useLoad(() => api.get('/partners')), [on, setOn] = useState<any>(null);
  if (err) return <div className="col"><Head title="生活服务" back /><Err e={err} retry={load} /></div>;
  if (!d) return <Loading />;
  const sent = (id: number) => d.sent.find((x: any) => x.partnerId === id && x.status !== 'closed');
  return (
    <div className="col mid">
      <Head title="生活服务" back />
      {!d.items.length ? <Empty icon="shop" title="还没有合作方"><p>有新的服务时会显示在这里。</p></Empty> : <div className="pad stack">
        <p className="mu">签证、翻译、婚礼等服务由各公司自己提供，和 HeartLink 的会员服务分开签约。标有“广告”的是付费展示。</p>
        <div className="halves eq">{d.items.map((x: any) => { const s = sent(x.id); return (
          <div className="card svc" key={x.id}>
            <div className="tp"><h3>{x.name}</h3><span className="adl">{x.label === 'ad' ? '广告' : '合作'}</span></div>
            <div className="facts"><span>{label('partnerKind', x.kind)}</span>{x.area && <span><Ico n="pin" s={15} />{x.area}</span>}</div>
            <p style={{ whiteSpace: 'pre-wrap' }}>{x.intro}</p>
            {x.offer && <p className="okt b">会员优惠：{x.offer}</p>}
            <div style={{ display: 'flex', gap: 10, alignItems: 'center', flexWrap: 'wrap' }}>
              {s ? <><span className="st g" style={{ marginTop: 6 }}>{s.status === 'sent' ? '已转交，对方会联系你' : '已提交'}</span>{s.status === 'new' && <button className="link sm" style={{ marginTop: 6 }} onClick={async () => { try { set(await api.del(`/partners/${x.id}/leads`)); toast('已撤回'); } catch (e) { fail(e); } }}>撤回</button>}</> : <button className="btn lt s" onClick={() => setOn(x)}>请对方联系我</button>}
              {x.url && <a className="link sm" style={{ marginTop: 6 }} href={x.url} target="_blank" rel="noopener noreferrer sponsored">打开网站</a>}
            </div>
          </div>); })}</div>
      </div>}
      {on && <LeadSheet p={on} onClose={() => setOn(null)} onDone={(r) => { set(r); setOn(null); toast('已提交，对方会和你联系'); }} />}
    </div>
  );
}

function LeadSheet({ p, onClose, onDone }: { p: any; onClose: () => void; onDone: (r: any) => void }) {
  const { fail } = useApp(), [f, setF] = useState({ name: '', contact: '', message: '' }), [ok, setOk] = useState(false), [b, run] = useBusy();
  const s = (k: string) => (e: any) => setF({ ...f, [k]: e.target.value });
  return (
    <Sheet title={'请' + p.name + '联系我'} onClose={onClose}>
      <p className="mu" style={{ marginBottom: 14 }}>只把你在这里填写的内容转交给对方，不包括你的会员资料、照片和手机号。</p>
      <Field label="怎么称呼你" req htmlFor="ln"><input id="ln" className="inp" maxLength={40} value={f.name} onChange={s('name')} autoComplete="name" /></Field>
      <Field label="联系方式" req hint="电话或邮箱" htmlFor="lc"><input id="lc" className="inp" maxLength={100} value={f.contact} onChange={s('contact')} /></Field>
      <Field label="想咨询的内容" hint="选填" htmlFor="lm"><textarea id="lm" className="inp" style={{ minHeight: 76 }} maxLength={300} value={f.message} onChange={s('message')} /></Field>
      <label className="chk" style={{ marginBottom: 10 }}><input type="checkbox" checked={ok} onChange={(e) => setOk(e.target.checked)} /><span>我同意把以上内容转交给{p.name}，用来联系我</span></label>
      <button className="btn pri" disabled={!ok || !f.name.trim() || !f.contact.trim() || b} onClick={() => run(async () => { try { onDone(await api.post(`/partners/${p.id}/leads`, { ...f, consent: true })); } catch (e) { fail(e); } })}>提交</button>
    </Sheet>
  );
}

// ---------------------------------------------------------------- 单次牵线
/** 资料页里的“请红娘牵线”。 */
export function AskSingle({ c }: { c: any }) {
  const { fail, toast, pub } = useApp(), nav = useNavigate(), [on, setOn] = useState(false), [msg, setMsg] = useState(''), [b, run] = useBusy(), [st, setSt] = useState<any>(c.single);
  useEffect(() => setSt(c.single), [c]);
  if (!st || c.threadId) return null;
  const price = st.price > 0 ? `${yen(st.price)} 日元` : '内测期免费';
  return (
    <div className="card soft" style={{ marginTop: 18 }}>
      <div style={{ display: 'flex', gap: 12, alignItems: 'center' }}><span className="ring" style={{ width: 42, height: 42, flex: 'none', background: '#fff' }}><Ico n="mm" s={22} /></span><div style={{ flex: 1, minWidth: 0 }}><b>不好意思开口？请红娘去问</b><div className="mu xs">{st.id ? '红娘正在处理，有结果会通知你' : `对方同意见面后才付款 · ${price}`}</div></div></div>
      {st.id ? <Link className="btn sec s" style={{ width: '100%', marginTop: 12 }} to={'/mm/single/' + st.id}>查看进度</Link> : st.blocked ? <p className="mu xs" style={{ marginTop: 8 }}>{st.blocked}</p> : <button className="btn sec s" style={{ width: '100%', marginTop: 12 }} onClick={() => setOn(true)}>请红娘牵线</button>}
      {on && <Sheet title={'请红娘去问' + c.name} onClose={() => setOn(false)}>
        <div style={{ margin: '12px 0 4px' }}>{[['红娘先看双方条件', '不合适的会直接告诉你，不收费'], ['去问对方愿不愿意见面', `对方有 ${pub.single.replyDays} 天时间回复，不用付费`], [st.price > 0 ? `对方同意后，你付 ${yen(st.price)} 日元` : '对方同意后，直接安排见面', st.price > 0 ? '对方没有同意就不收费；对方临时取消时全额退款' : '内测期间不收费'], ['红娘安排时间和地点', '见面后分别回访']].map(([a, x], i) => <div className="step" key={i}><span className="num">{i + 1}</span><div><b>{a}</b><div className="mu">{x}</div></div></div>)}</div>
        <Field label="想对红娘说的话" hint="选填，对方看不到" htmlFor="sm"><textarea id="sm" className="inp" style={{ minHeight: 76 }} maxLength={300} value={msg} onChange={(e) => setMsg(e.target.value)} placeholder="例如：我们都喜欢徒步，想认识一下" /></Field>
        <button className="btn pri" disabled={b} onClick={() => run(async () => { try { const r = await api.post('/mm/singles', { to: c.id, message: msg }); setOn(false); toast('已告诉红娘，有结果会通知你'); nav('/mm/single/' + r.id); } catch (e) { fail(e); setOn(false); } })}>请红娘去问</button>
      </Sheet>}
    </div>
  );
}
