import { useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { api } from '../api';
import { useApp } from '../ctx';
import { hm, md, mdhm, photo, WEEK, yen, ymd } from '../format';
import { Avatar, Badges, Chips, Confirm, Empty, Err, Field, Head, Ico, Loading, Sheet, useBusy, useLoad } from '../ui';
import { ProfileBody } from './discover';

const RST: Record<string, [string, string]> = { wait_a: ['等你回复', 'a'], wait_b: ['等待对方回复', 'a'], arranging: ['双方同意，正在安排见面', 'g'], scheduled: ['已约好见面', 'g'], met: ['已见面，等待回访', 'g'], reviewed: ['已完成', ''], expired: ['已过期', ''], declined: ['没有继续', ''], canceled: ['已取消', ''] };
const CST: Record<string, [string, string]> = { offered: ['等待你签约', 'a'], cooling: ['服务中（可无条件解约）', 'g'], serving: ['服务中', 'g'], paused: ['已暂停', 'a'], terminated: ['已解约', ''], ended: ['已期满', ''] };

/** R01 红娘服务 / 已签约时的服务首页 */
export function MmPage() {
  const { on, fail, toast } = useApp(), [d, load, err, set] = useLoad(() => api.get('/mm')), [del, setDel] = useState(false);
  useEffect(() => on((e) => { if (e.t === 'notice' || e.t === 'me') load(); }), [on]); // eslint-disable-line
  if (err) return <div className="col"><Head title="红娘服务" /><Err e={err} retry={load} /></div>;
  if (!d) return <div className="col"><Head title="红娘服务" /><Loading /></div>;
  const c = d.contract, live = c && ['cooling', 'serving', 'paused'].includes(c.status), q = d.consult, waiting = d.recs.filter((r: any) => r.canReply), rest = d.recs.filter((r: any) => !r.canReply);
  const card = (r: any) => { const s = RST[r.status] ?? ['', '']; return <Link key={r.id} className="th" style={{ border: '1px solid #DDE5E3', borderRadius: 12, marginBottom: 10 }} to={'/mm/rec/' + r.id}>{r.peer ? <Avatar id={r.peer.photos?.[0]} size={54} /> : <Avatar size={54} />}<div className="bd"><div className="l1"><b>{r.peer ? `${r.peer.name} ${r.peer.age}` : r.peerName}</b><span className="mu">{md(r.at)}</span></div><span className={'st ' + s[1]}>{r.side === 'b' && r.status === 'wait_b' ? '等你回复' : s[0]}</span>{r.canReply && r.expiresAt && <span className="mu xs"> {mdhm(r.expiresAt)} 前回复</span>}{r.status === 'scheduled' && <div className="sm">{mdhm(r.meetAt)}　{r.place}</div>}</div><Ico n="right" s={16} /></Link>; };
  return (
    <div className="col">
      <Head title="红娘服务" right={live && c.usage ? <span className="mu xs" style={{ whiteSpace: 'nowrap' }}>本月 {c.usage.used}/{c.usage.limit}</span> : null} />
      <div className="pad stack">
        {c?.status === 'offered' && <div className="card" style={{ borderColor: 'var(--pri)' }}><h2>{c.staff}发来了签约邀请</h2><p className="mu" style={{ margin: '4px 0 12px' }}>请先阅读书面说明，再决定是否签约。</p><Link className="btn pri" to={'/mm/contract/' + c.id}>查看合同说明</Link></div>}
        {live && <div className="plancard"><Avatar mm size={46} /><div style={{ flex: 1 }}><b>{c.staff} · 你的红娘</b><div className="xs" style={{ opacity: 0.88 }}>{CST[c.status][0]}　{ymd(c.endAt)} 期满</div></div>{d.threadId && <Link className="goldb" to={'/chat/' + d.threadId}>联系红娘</Link>}</div>}
        {c?.unpaid && <div className="card" style={{ borderColor: 'var(--bad)' }}><h2>服务已暂停</h2><p className="mu" style={{ margin: '4px 0 12px' }}>这个月的费用没有扣款成功。补交后立即恢复，合同期会按暂停的天数顺延；不想继续的话，可以在“合同与解约”里办理解约。</p><Link className="btn pri" to={'/checkout/MM?contract=' + c.id}>补交并恢复服务</Link></div>}
        {waiting.length > 0 && <div><div className="sec2" style={{ marginTop: 4 }}>等你回复</div>{waiting.map(card)}</div>}
        {q && ['booked', 'confirmed'].includes(q.status) && <div className="card"><div style={{ display: 'flex' }}><h2 style={{ fontSize: 16 }}>免费咨询</h2><span className={'st ' + (q.status === 'confirmed' ? 'g' : 'a')} style={{ marginLeft: 'auto', alignSelf: 'center' }}>{q.status === 'confirmed' ? '已确认' : '等待红娘确认'}</span></div><dl><div className="kv"><dt>时间</dt><dd>{mdhm(q.slotAt)}，约 30 分钟</dd></div><div className="kv"><dt>方式</dt><dd>{q.mode === 'video' ? '视频' : '线下见面'}</dd></div>{q.meetingInfo && <div className="kv"><dt>说明</dt><dd>{q.meetingInfo}</dd></div>}</dl><button className="link sm badt" style={{ marginTop: 6 }} onClick={() => setDel(true)}>取消预约</button></div>}
        {live ? <>
          {rest.length > 0 && <div><div className="sec2">推荐记录</div>{rest.map(card)}</div>}
          {!d.recs.length && <div className="card soft"><b>接下来</b><p className="sm" style={{ marginTop: 4 }}>红娘会先和你约一次访谈，确认你的择偶条件，再开始推荐。有想法随时在聊天里告诉红娘。</p></div>}
          <Link className="li card" to={'/mm/contract/' + c.id}><Ico n="lock" style={{ color: 'var(--pri)' }} />合同与解约<span className="e">{c.no}<Ico n="right" s={16} /></span></Link>
        </> : <>
          <Intro d={d} />
          {rest.length > 0 && <div><div className="sec2">红娘推荐记录</div>{rest.map(card)}</div>}
          {c && ['terminated', 'ended'].includes(c.status) && <Link className="li card" to={'/mm/contract/' + c.id}>上一份合同<span className="e">{CST[c.status][0]}<Ico n="right" s={16} /></span></Link>}
        </>}
      </div>
      {!live && c?.status !== 'offered' && !(q && ['booked', 'confirmed'].includes(q.status)) && <div className="foot">{d.verified ? <Link className="btn pri" to="/mm/book">预约免费咨询</Link> : <Link className="btn pri" to="/age">先完成年龄确认</Link>}</div>}
      {del && <Confirm title="取消这次咨询？" text="取消后可以重新预约其他时间。" yes="取消预约" no="保留" danger onClose={() => setDel(false)} onYes={async () => { try { set(await api.del('/mm/consults/' + q.id)); toast('已取消'); } catch (e) { fail(e); } setDel(false); }} />}
    </div>
  );
}

function Intro({ d }: { d: any }) {
  const m = d.mm;
  return (
    <>
      <div style={{ background: 'var(--dark)', color: '#fff', borderRadius: 14, padding: '20px 18px' }}><div style={{ fontSize: 20, fontWeight: 800, lineHeight: 1.45 }}>没时间慢慢找？<br />让红娘帮你筛选和牵线</div><div className="sm" style={{ opacity: 0.88, marginTop: 6 }}>中文服务 · 只推荐已完成年龄确认的会员</div></div>
      <div className="card"><div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'baseline' }}><b style={{ fontSize: 16 }}>基础红娘套餐</b>{d.billing?.enabled !== false && d.prices?.MM ? <span><b style={{ fontSize: 21, color: 'var(--dark)' }}>{yen(d.prices.MM)}</b><span className="mu"> 日元／月</span></span> : <span className="mu">内测期间暂不收费签约</span>}</div><p className="sm" style={{ color: 'var(--ink2)', marginTop: 6 }}>一对一访谈、见面安排与回访，含 VIP 权益；每月 {m.quota} 次有效推荐（双方都同意见面才计 1 次），签约期为 {Array.isArray(m.months) ? m.months.join('、') : m.months} 个月。</p></div>
      <div><div className="sec2" style={{ marginTop: 4 }}>服务流程</div>
        {[['预约免费咨询', '视频或线下 30 分钟，了解你的情况'], ['签约并一对一访谈', '确认择偶条件和不能接受的条件'], ['红娘推荐', `在 App 里收到推荐理由，你同意后再征询对方；${m.replyDays} 天内回复即可`], ['安排见面并回访', '协调时间地点，见面后分别回访']].map(([a, b], i) => <div className="step" key={a}><span className="num">{i + 1}</span><div><b>{a}</b><div className="mu">{b}</div></div></div>)}
      </div>
      <p className="mu xs">签约前会交付书面说明。签约期超过 2 个月且总金额超过 5 万日元的合同，签约后 8 日内可无条件解约；之后也可以随时解约，按已提供的服务结算。红娘服务不保证一定配对或结婚。</p>
    </>
  );
}

export function MmBook() {
  const { fail, toast } = useApp(), nav = useNavigate(), [d, , err] = useLoad<any[]>(() => api.get('/mm/slots')), [day, setDay] = useState(0), [t, setT] = useState(''), [mode, setMode] = useState('video'), [msg, setMsg] = useState(''), [b, run] = useBusy();
  if (err) return <div className="col"><Head title="预约免费咨询" back /><Err e={err} /></div>;
  if (!d) return <Loading />;
  const cur = d[day], wd = (s: string) => WEEK[new Date(s + 'T00:00:00Z').getUTCDay()], slot = (x: any) => (typeof x === 'string' ? x : x.time ?? x.at);
  return (
    <div className="col">
      <Head title="预约免费咨询" back />
      {!d.length ? <Empty icon="cal" title="暂时没有可预约的时间"><p>请过几天再来看看，或者联系客服。</p><Link className="btn sec" to="/support">联系客服</Link></Empty> : <>
        <div className="pad">
          <p className="mu" style={{ marginBottom: 16 }}>约 30 分钟，免费，不需要付款信息。红娘会在 1 个工作日内确认。</p>
          <Field label="日期" req><div className="fresh" style={{ padding: '0 0 6px', gap: 8 }} role="radiogroup" aria-label="日期">{d.map((x, i) => <button key={x.date} className="chip" style={{ flex: 'none', textAlign: 'center', borderRadius: 12, lineHeight: 1.35, padding: '7px 13px' }} role="radio" aria-checked={i === day} onClick={() => { setDay(i); setT(''); }}>{wd(x.date)}<br />{+x.date.slice(5, 7)}/{+x.date.slice(8, 10)}</button>)}</div></Field>
          <Field label="时间" req hint="日本时间"><Chips items={cur.times.map((x: any) => [slot(x), /T/.test(slot(x)) ? hm(slot(x)) : slot(x)])} value={t} onChange={setT} /></Field>
          <Field label="方式" req><div className="seg" role="radiogroup" aria-label="方式">{[['video', '视频'], ['offline', '线下见面']].map(([k, n]) => <button key={k} role="radio" aria-checked={mode === k} onClick={() => setMode(k)}>{n}</button>)}</div></Field>
          <Field label="想先告诉红娘的话" hint="选填" htmlFor="ms"><textarea id="ms" className="inp" maxLength={500} value={msg} onChange={(e) => setMsg(e.target.value)} placeholder="例如：希望两年内结婚，平时工作比较忙" /></Field>
        </div>
        <div className="foot"><button className="btn pri" disabled={!t || b} onClick={() => run(async () => { try { await api.post('/mm/consults', { slotAt: /T/.test(t) ? t : `${cur.date}T${t}:00+09:00`, mode, message: msg }); toast('已提交，红娘会在 1 个工作日内确认'); nav('/mm', { replace: true }); } catch (e) { fail(e); } })}>提交预约</button></div>
      </>}
    </div>
  );
}

/** R02 红娘推荐 */
export function MmRecPage() {
  const id = +useParams().id!, { fail, toast } = useApp(), [d, load, err, set] = useLoad(() => api.get('/mm')), [no, setNo] = useState(false), [why, setWhy] = useState(''), [b, run] = useBusy();
  if (err) return <div className="col"><Head title="红娘推荐" back="/mm" /><Err e={err} retry={load} /></div>;
  if (!d) return <Loading />;
  const r = d.recs.find((x: any) => x.id === id), u = d.contract?.usage;
  if (!r) return <div className="col"><Head title="红娘推荐" back="/mm" /><Empty icon="mm" title="这条推荐已经结束" /></div>;
  const reply = (accept: boolean) => run(async () => { try { set(await api.post(`/mm/recs/${id}/reply`, { accept, reason: accept ? undefined : why || undefined })); toast(accept ? (r.side === 'a' ? '已告诉红娘，等待对方回复' : '已告诉红娘，会尽快安排见面') : '已告诉红娘'); setNo(false); } catch (e) { fail(e); load(); } });
  const s = RST[r.status] ?? ['', ''], p = r.peer;
  return (
    <div className="col">
      <Head title="红娘推荐" back="/mm" right={u && r.side === 'a' && <span className="mu xs" style={{ whiteSpace: 'nowrap' }}>本月 {u.used}/{u.limit}</span>} />
      <div className="pad stack">
        <div style={{ display: 'flex', gap: 10, alignItems: 'center' }}><Avatar mm size={42} /><div><b>{r.staff}{r.side === 'a' ? '为你推荐' : '想为你介绍一位会员'}</b><div className="mu xs">{md(r.at)}{r.canReply && ` · 请在 ${mdhm(r.expiresAt)} 前回复`}</div></div>{!r.canReply && <span className={'st ' + s[1]} style={{ marginLeft: 'auto' }}>{s[0]}</span>}</div>
        {r.status === 'scheduled' && <div className="card" style={{ background: 'var(--light)', borderColor: '#CFE3DF' }}><b>见面安排</b><p className="sm">{mdhm(r.meetAt)}（日本时间）<br />{r.place}</p><p className="mu xs" style={{ marginTop: 6 }}>第一次见面请选公共场所，不要让对方接送到家。<Link to="/safety">见面安全提示</Link></p></div>}
        {p ? <>
          <div style={{ border: '1px solid #DDE5E3', borderRadius: 14, overflow: 'hidden' }}><div style={{ display: 'flex' }}><img src={photo(p.photos[0])} alt={p.name + '的照片'} style={{ width: 136, height: 172, objectFit: 'cover' }} /><div style={{ padding: 14, flex: 1 }}><h2 style={{ fontSize: 20 }}>{p.name} <span style={{ fontSize: 16 }}>{p.age}</span></h2><p className="mu">{p.pref} {p.city}</p><p className="mu">{p.occupation}</p><div style={{ marginTop: 6 }}><Badges l={p.badges} /></div></div></div>{p.photos.length > 1 && <div style={{ display: 'flex', gap: 4, padding: 4, overflowX: 'auto' }}>{p.photos.slice(1).map((x: number) => <img key={x} src={photo(x)} alt="" style={{ width: 84, height: 108, objectFit: 'cover', borderRadius: 8 }} />)}</div>}</div>
          <div className="card" style={{ background: '#F3F9F8', borderColor: '#CFE3DF' }}><h3>{r.side === 'a' ? '推荐理由' : '红娘的介绍'}</h3><p className="sm" style={{ marginTop: 4, whiteSpace: 'pre-wrap' }}>{r.text}</p></div>
          <ProfileBody c={{ ...p, badges: [] }} />
        </> : <Empty icon="me" title={r.peerName}><p>这条推荐已经结束，不再显示对方的资料。</p></Empty>}
        {r.canReply && <p className="mu xs">{r.side === 'a' ? `你选择“愿意见面”后，${r.staff}才会征询对方；` : ''}见面由红娘协调安排，双方同意前不会交换联系方式。</p>}
      </div>
      {r.canReply && <div className="foot two"><button className="btn sec" disabled={b} onClick={() => setNo(true)}>暂不考虑</button><button className="btn pri w2" disabled={b} onClick={() => reply(true)}>愿意见面</button></div>}
      {no && <Sheet title="暂不考虑" onClose={() => setNo(false)}><p className="mu" style={{ marginBottom: 12 }}>可以选一个原因，帮助红娘下次推荐得更准。原因只有红娘能看到，不会告诉对方。</p><Chips group="mmDecline" value={why} onChange={(v) => setWhy(v === why ? '' : v)} /><button className="btn pri" style={{ marginTop: 20 }} disabled={b} onClick={() => reply(false)}>{why ? '提交' : '不填原因，直接提交'}</button></Sheet>}
    </div>
  );
}

export function MmContract() {
  const id = useParams().id!, { fail, toast, reload, pub } = useApp(), nav = useNavigate(), [c, load, err, set] = useLoad(() => api.get('/mm/contracts/' + id), [id]), [a, setA] = useState([false, false]), [ask, setAsk] = useState(false), [b, run] = useBusy();
  if (err) return <div className="col"><Head title="红娘服务合同" back="/mm" /><Err e={err} retry={load} /></div>;
  if (!c) return <Loading />;
  const st = CST[c.status] ?? ['', ''], s = c.settlement, offered = c.status === 'offered';
  const save = () => { const t = `红娘服务${offered ? '概要书面' : '合同书面'} ${c.no}\n${c.contractAt ? '交付日：' + ymd(c.contractAt) : ''}\n\n` + c.document.items.map((x: any) => `【${x.k}】\n${x.v}`).join('\n\n'); const l = document.createElement('a'); l.href = URL.createObjectURL(new Blob(['\ufeff' + t], { type: 'text/plain' })); l.download = `红娘服务合同_${c.no}.txt`; l.click(); setTimeout(() => URL.revokeObjectURL(l.href), 1000); };
  return (
    <div className="col">
      <Head title={offered ? '签约前书面说明' : '红娘服务合同'} back="/mm" right={<button className="link sm" onClick={save}>保存</button>} />
      <div className="pad stack">
        <div style={{ display: 'flex', alignItems: 'center' }}><b>{c.no}</b><span className={'st ' + st[1]} style={{ marginLeft: 'auto' }}>{st[0]}</span></div>
        {c.status === 'cooling' && <div className="ban"><Ico n="clock" s={18} /><span>{ymd(c.coolingUntil)} 0:00 前可以无条件解约，已付费用全额退还。</span></div>}
        <div className="card"><dl>{c.document.items.map((x: any) => <div key={x.k} style={{ padding: '9px 0', borderBottom: '1px dashed var(--line)' }}><dt className="b sm" style={/无条件解约/.test(x.k) ? { color: 'var(--bad)' } : undefined}>{x.k}</dt><dd className="sm" style={{ margin: 0, ...(/无条件解约/.test(x.k) ? { color: 'var(--bad)', fontWeight: 700 } : {}) }}>{x.v}</dd></div>)}</dl></div>
        {offered && <div>
          <label className="chk"><input type="checkbox" checked={a[0]} onChange={(e) => setA([e.target.checked, a[1]])} /><span>我同意以电子方式（App 内页面和可保存的文件）接收书面说明和合同书面</span></label>
          <label className="chk"><input type="checkbox" checked={a[1]} onChange={(e) => setA([a[0], e.target.checked])} /><span>我已收到并读完以上说明，包括费用、解约和退款的条件</span></label>
          {!pub.billing.enabled && <div className="ban"><Ico n="warn" s={18} />付款功能还没有开放，暂时不能签约。</div>}
        </div>}
        {c.status === 'terminated' && s && <div className="card"><h3>解约结算</h3><dl><div className="kv"><dt>已付</dt><dd>{yen(s.paid)} 日元</dd></div><div className="kv"><dt>服务费用</dt><dd>{yen(s.used)} 日元</dd></div><div className="kv"><dt>解约金</dt><dd>{yen(s.fee)} 日元</dd></div><div className="kv"><dt>{s.owed ? '需补付' : '应退'}</dt><dd><b>{yen(s.owed || s.refund)} 日元</b></dd></div></dl></div>}
        {c.canTerminate && <button className="btn dan" onClick={() => setAsk(true)}>解约</button>}
      </div>
      {offered && <div className="foot"><button className="btn pri" disabled={!a.every(Boolean) || b || !pub.billing.enabled} onClick={() => run(async () => { try { await api.post(`/mm/contracts/${id}/accept`, { electronic: true, outline: true }); nav('/checkout/MM?contract=' + id); } catch (e) { fail(e); } })}>下一步：确认付款内容</button></div>}
      {ask && <Confirm danger title="确认解约？" yes="确认解约" no="再想想" onClose={() => setAsk(false)} onYes={async () => { try { set(await api.post(`/mm/contracts/${id}/terminate`)); await reload(); toast('已解约，结算结果已发到通知'); } catch (e) { fail(e); } setAsk(false); }}
        text={s.kind === 'cooling' ? <p>现在在 8 天无条件解约期内，已付的 <b>{yen(s.paid)} 日元</b> 会全额退还，不收任何费用。</p> : <><p>按今天计算：</p><dl><div className="kv"><dt>已付</dt><dd>{yen(s.paid)} 日元</dd></div><div className="kv"><dt>已提供服务</dt><dd>{yen(s.used)} 日元</dd></div><div className="kv"><dt>解约金</dt><dd>{yen(s.fee)} 日元（2 万日元或剩余金额的 20%，取低）</dd></div><div className="kv"><dt>{s.owed ? '需补付' : '应退'}</dt><dd><b>{yen(s.owed || s.refund)} 日元</b></dd></div></dl><p>解约后红娘服务和附带的 VIP 权益立即结束。</p></>} />}
    </div>
  );
}
