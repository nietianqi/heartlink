import { useState } from 'react';
import { Link } from 'react-router-dom';
import { api, img } from '../api';
import { ago, Ask, Card, Chips, Confirm, dict, Err, KV, label, Load, Loading, md, mdhm, Min, Nothing, Page, Pic, Sheet, Tabs, Tag, Talk, useAct, useEvery, useLoad, useQ, who, ymd, yen } from '../kit';

const CSTAT: Record<string, [string, 'g' | 'a' | '' | 'r']> = { offered: ['待会员签约', 'a'], cooling: ['服务中 · 8 天冷静期', 'g'], serving: ['服务中', 'g'], paused: ['已暂停', 'a'], terminated: ['已解约', ''], ended: ['已到期', ''], withdrawn: ['已撤回', ''] };
const RSTAT: Record<string, [string, 'g' | 'a' | '' | 'b']> = { wait_a: ['等客户回复', 'a'], wait_b: ['等对方回复', 'a'], arranging: ['双方同意，待安排见面', 'b'], scheduled: ['见面已安排', 'b'], met: ['已见面，待回访', 'a'], reviewed: ['已回访', 'g'], declined: ['没有继续', ''], expired: ['超过 3 天未回复', ''], canceled: ['已取消', ''] };
const why = (r: any) => (r.declineReason ? (dict.mmDecline as any)[r.declineReason] ?? r.declineReason : '');

export function Mm() {
  const [q, setQ] = useQ(), tab = q('tab', 'clients');
  return <Page t="签约客户" sub="咨询、签约、推荐、见面和回访"><Tabs value={tab} onChange={(v) => setQ({ tab: v, c: null })} items={[['clients', '我的客户'], ['consults', '咨询预约'], ['ended', '已结束的合同']]} />{tab === 'consults' ? <Consults /> : <Clients key={tab} ended={tab === 'ended'} />}</Page>;
}

function Consults() {
  const [, act] = useAct(), [x, setX] = useState<[string, any] | null>(null);
  return <Load<any[]> f={() => api.get('/mm/consults')}>{(l, reload) => <>
    <div className="card p0 tw">{l.length ? <table><thead><tr><th>预约时间</th><th>会员</th><th>方式</th><th>想说的话</th><th>状态</th><th>负责红娘</th><th /></tr></thead><tbody>{l.map((c) => <tr key={c.id}><td className="nw">{mdhm(c.slotAt)}</td><td className="nw">{c.nickname} <span className="mu">{c.memberNo}</span></td><td className="nw">{c.mode === 'video' ? '视频' : '线下'}</td><td style={{ maxWidth: 300 }}>{c.message ?? '—'}{c.meetingInfo && <div className="mu">{c.meetingInfo}</div>}{c.note && <div className="mu">记录：{c.note}</div>}</td><td className="nw">{c.status === 'booked' ? <Tag c="a">待确认 · 已等 {ago(c.createdAt)}</Tag> : c.status === 'confirmed' ? <Tag c="b">已确认</Tag> : <Tag c="g">已完成</Tag>}</td><td>{c.staff ?? '—'}</td>
      <td className="nw">{c.status === 'booked' && <button className="link" onClick={() => setX(['confirm', c])}>确认预约</button>}{c.status === 'confirmed' && <button className="link" onClick={() => setX(['done', c])}>完成咨询</button>}{c.status === 'done' && (c.contract ? <span className="mu">{c.contract === 'offered' ? '已发出邀请' : '已签约'}</span> : <button className="link" onClick={() => setX(['offer', c])}>发出签约邀请</button>)}</td></tr>)}</tbody></table> : <Nothing>还没有咨询预约</Nothing>}</div>
    {x?.[0] === 'confirm' && <Ask title={`确认 ${x[1].nickname} 的预约`} text={`${mdhm(x[1].slotAt)}，${x[1].mode === 'video' ? '视频' : '线下'}。确认后由你负责，并通知会员。`} label={x[1].mode === 'video' ? '视频会议链接' : '见面地点'} rows={2} max={300} yes="确认预约" onYes={(v) => act(async () => { await api.post(`/mm/consults/${x[1].id}/confirm`, { info: v }); await reload(); }, '已确认并通知会员')} onClose={() => setX(null)} />}
    {x?.[0] === 'done' && <Ask title="完成咨询" label="咨询记录（只有红娘能看到）" max={1000} yes="保存" onYes={(v) => act(async () => { await api.post(`/mm/consults/${x[1].id}/done`, { note: v }); await reload(); }, '已保存，现在可以发出签约邀请')} onClose={() => setX(null)} />}
    {x?.[0] === 'offer' && <Offer c={x[1]} onClose={() => { setX(null); reload(); }} />}
  </>}</Load>;
}

/** 选一种服务发出签约邀请。价格来自“内容与配置”。 */
function Offer({ c, onClose }: { c: any; onClose: () => void }) {
  const [kind, setK] = useState('base'), [months, setM] = useState(''), [b, act] = useAct();
  return <Sheet title={`向 ${c.nickname} 发出签约邀请`} onClose={onClose}><p className="mu" style={{ marginBottom: 12 }}>会员会在 App 里看到概要书面和合同书面，同意并付款后开始服务。</p><Load f={() => api.get('/mm/kinds')}>{(d) => { const k = d.items.find((i: any) => i.kind === kind), n = kind === 'base' ? +(months || k.months) : k.months, sum = k.fee * n; return <>
    <div className="fld"><span className="lab">服务</span>{d.items.map((i: any) => <label key={i.kind} className="opt"><input type="radio" name="kind" checked={kind === i.kind} onChange={() => setK(i.kind)} /><span style={{ flex: 1 }}>{label('mmKind', i.kind)}<span className="mu" style={{ display: 'block', fontWeight: 400 }}>{i.kind === 'trial' ? `1 个月，${i.quota} 次有效推荐，不自动续约` : i.kind === 'target' ? `${i.months} 个月，每月 ${i.quota} 次有效推荐，按客户条件去找人；成婚费 ${yen(i.successFee)} 日元` : `每月 ${i.quota} 次有效推荐，没有入会费和成婚费`}</span></span><b className="nw">{yen(i.fee)} 日元{i.kind !== 'trial' && '／月'}</b></label>)}</div>
    {kind === 'base' && <div className="fld"><span className="lab">签约期</span><Chips items={[['1', '1 个月'], ['3', '3 个月'], ['6', '6 个月'], ['12', '12 个月']]} value={String(n)} onChange={setM} /></div>}
    <KV k="合计">{yen(sum)} 日元（含税）</KV>
    <p className="help">{n > 2 && sum > 50000 ? '这份合同超过 2 个月并且超过 5 万日元：会员收到合同书面后 8 天内可以无条件解约，系统会自动按这条规则处理。' : '这份合同不适用 8 天冷静期，会员解约时按已经提供的服务结算。'}</p>
    <div className="acts"><button className="btn sec" onClick={onClose}>取消</button><button className="btn pri" disabled={b} onClick={async () => { if (await act(async () => { await api.post('/mm/contracts', { userId: c.userId, kind, months: kind === 'base' ? n : null }); }, '已发出，等会员签约')) onClose(); }}>发出邀请</button></div>
  </>; }}</Load></Sheet>;
}

function Clients({ ended }: { ended: boolean }) {
  const [q, setQ] = useQ(), [l, reload, e] = useLoad<any[]>(() => api.get('/mm/clients?ended=' + ended), [ended]), cur = +q('c') || l?.[0]?.id;
  useEvery(30, reload);
  if (e && !l) return <Err e={e} retry={reload} />;
  if (!l) return <Loading />;
  if (!l.length) return <Card><Nothing>{ended ? '没有已结束的合同' : '还没有客户。会员咨询完成后，在“咨询预约”里发出签约邀请。'}</Nothing></Card>;
  return <div className="cols">
    <div className="card p0 queue" style={{ width: 270 }}><div className="qh">{ended ? '已结束' : '我的客户'} {l.length}</div>{l.map((c) => <button key={c.id} className={'it' + (c.id === cur ? ' on' : '')} onClick={() => setQ({ c: c.id })}><div><b>{c.nickname}</b><span className="mu">{label('gender', c.gender)} {c.age}</span></div><span className="mu">{label('mmKind', c.kind)} · {c.usage.month ? `第 ${c.usage.month} 个月，推荐 ${c.usage.used}/${c.usage.limit}` : CSTAT[c.status][0]}</span>
      {c.replySince && <Tag c="a">消息等了 {ago(c.replySince)}</Tag>} {c.waiting && <Tag c="b">待安排或回访</Tag>} {c.expiring && ['cooling', 'serving'].includes(c.status) && <Tag c="r">{md(c.endAt)} 到期</Tag>} {c.reportDue && Date.parse(c.reportDue) <= Date.now() && <Tag c="a">该沟通进展了</Tag>}</button>)}</div>
    <div style={{ flex: 1 }}><Client key={cur} id={cur} after={reload} /></div>
  </div>;
}

function Client({ id, after }: { id: number; after: () => Promise<void> }) {
  const [d, reload, e, set] = useLoad<any>(() => api.get('/mm/clients/' + id), [id]), [tab, setTab] = useState('cands'), [ask, setAsk] = useState<[string, any?] | null>(null), [min, setMin] = useState(''), [, act] = useAct();
  useEvery(15, reload);
  if (e && !d) return <Err e={e} retry={reload} />;
  if (!d) return <Loading />;
  const c = d.contract, m = d.member, live = ['cooling', 'serving'].includes(c.status), cr = c.criteria ?? {}, both = async () => { await Promise.all([reload(), after()]); };
  const cond = [cr.ageMin && `${cr.ageMin}–${cr.ageMax} 岁`, cr.prefs?.join('、'), ...['education', 'income', 'marriage', 'hasChildren', 'smoking', 'marryWhen'].map((k) => cr[k]?.map((v: string) => label(k, v)).join('、'))].filter(Boolean).join('；');
  const act2 = (action: string, ok: string) => act(async () => { await api.post(`/mm/clients/${id}/contract`, { action }); setAsk(null); await both(); }, ok);
  return <>
    <Card t={<span className="pp"><Pic id={m.photos[0]} s={40} /><b style={{ fontSize: 16 }}>{m.name}</b><span className="mu" style={{ fontWeight: 400 }}>{label('mmKind', d.kind)} {c.months} 个月</span></span>} e={<><Tag c={CSTAT[c.status][1]}>{CSTAT[c.status][0]}</Tag><button className="link" onClick={() => setAsk(['member'])}>会员资料</button></>}>
      <div className="g2">
        <div><KV k="合同">{c.no} · {c.startAt ? `${ymd(c.startAt)} 至 ${ymd(c.endAt)}` : '未开始'}</KV><KV k="费用">每月 {yen(c.monthlyFee)} 日元，合计 {yen(c.total)} 日元{c.successFee > 0 && <div className="mu">另有成婚费 {yen(c.successFee)} 日元</div>}</KV><KV k="本月有效推荐">{d.usage.month ? `${d.usage.used} / ${d.usage.limit}` : '—'}<span className="mu">（双方都同意见面才计 1 次）</span></KV><KV k="本月工时"><span className={d.hours > 5 ? 'ambt b' : ''}>{d.hours} 小时</span> <span className="mu">目标不超过 5 小时</span></KV>{d.reportDue && <KV k="沟通进展">{ymd(d.reportDue)} 前<span className="mu">（每 {c.reportDays} 天一次）</span></KV>}{d.consult && <KV k="咨询记录">{d.consult.note}</KV>}</div>
        <div><KV k="希望">{c.wishes ?? <span className="ambt">访谈后填写</span>}</KV><KV k="不能接受">{c.dealbreakers ?? '—'}</KV><KV k="筛选条件">{cond || '按会员自己的筛选条件'}</KV></div>
      </div>
      <div className="acts l">{(live || c.status === 'paused') && <button className="btn sec s" onClick={() => setAsk(['criteria'])}>更新访谈结果和条件</button>}{live && c.reportDays > 0 && <button className="btn pri s" onClick={() => setAsk(['report'])}>发送进展</button>}{c.status === 'offered' && <button className="btn sec s" onClick={() => setAsk(['withdraw'])}>撤回邀请</button>}{c.status === 'serving' && <button className="btn sec s" onClick={() => setAsk(['pause'])}>暂停服务</button>}{c.status === 'paused' && (d.unpaid ? <span className="ambt" style={{ alignSelf: 'center' }}>续费没有扣款成功，会员补交后自动恢复</span> : <button className="btn pri s" onClick={() => act2('resume', '已恢复服务')}>恢复服务</button>)}{(live || c.status === 'paused') && <button className="btn dan s" onClick={() => setAsk(['terminate'])}>办理解约</button>}</div>
    </Card>
    <Tabs value={tab} onChange={setTab} items={[['cands', '候选人'], ['recs', '推荐与见面', d.recs.filter((r: any) => ['arranging', 'met'].includes(r.status)).length], ['chat', '客户消息'], ['log', '服务记录'], ...(d.kind === 'target' ? [['outer', '站外人选'], ['marry', '成婚']] as [string, string][] : [])]} />
    {tab === 'cands' && (live ? <Cands key={cond} id={id} done={both} edit={() => setAsk(['criteria'])} /> : <Card><Nothing>合同在服务中时才能推荐</Nothing></Card>)}
    {tab === 'recs' && <Recs d={d} act={act} done={both} />}
    {tab === 'chat' && <div className="card p0" style={{ height: 460 }}><Talk list={d.messages} name={m.name} onSend={(text) => act(async () => { await api.post(`/mm/clients/${id}/message`, { text }); await both(); })} /></div>}
    {tab === 'log' && <Card t="服务记录" e={<button className="btn sec s" onClick={() => setAsk(['log'])}>添加记录</button>}><div className="tl">{d.logs.map((l: any, i: number) => <div key={i}><span className="mu">{mdhm(l.createdAt)} {l.staff ?? ''}{l.minutes ? ` · ${l.minutes} 分钟` : ''}</span>{l.body}</div>)}</div></Card>}
    {tab === 'outer' && <Outer d={d} live={live} act={act} put={(x) => { set(x); }} />}
    {tab === 'marry' && <Marry d={d} act={act} put={(x) => { set(x); after(); }} />}
    {ask?.[0] === 'report' && <Ask title={`给 ${m.name} 发进展`} text="会作为消息发给客户，同时记进服务记录。" label="进展" rows={5} max={1000} placeholder="这两周看了哪些人、为什么推荐或没有推荐、接下来的安排" yes="发送" extra={<Min v={min} on={setMin} />} onYes={(text) => act(async () => { set(await api.post(`/mm/clients/${id}/report`, { text, minutes: min || null })); setMin(''); await after(); }, '已发给客户')} onClose={() => setAsk(null)} />}
    {ask?.[0] === 'criteria' && <Criteria d={d} onClose={() => setAsk(null)} done={async (x) => { set(x); await after(); }} />}
    {ask?.[0] === 'member' && <Sheet title={m.name} onClose={() => setAsk(null)}><Profile m={m} /></Sheet>}
    {ask?.[0] === 'log' && <Ask title="添加服务记录" label="内容（只有红娘能看到）" max={1000} yes="保存" extra={<Min v={min} on={setMin} />} onYes={(v) => act(async () => { await api.post(`/mm/clients/${id}/log`, { body: v, minutes: min || null }); setMin(''); await reload(); }, '已保存')} onClose={() => setAsk(null)} />}
    {ask?.[0] === 'withdraw' && <Confirm title="撤回签约邀请？" text="会员将不能再签这份合同，需要时可以重新发出。" yes="撤回" onYes={async () => { await act2('withdraw', '已撤回'); }} onClose={() => setAsk(null)} />}
    {ask?.[0] === 'pause' && <Confirm title="暂停服务？" text="暂停期间不能推荐，合同到期日按暂停的天数顺延。请先和客户确认。" yes="暂停服务" onYes={async () => { await act2('pause', '已暂停'); }} onClose={() => setAsk(null)} />}
    {ask?.[0] === 'terminate' && <Confirm title="办理解约？" danger yes="确认解约" text={<><p style={{ marginBottom: 8 }}>解约后不能恢复，进行中的推荐会取消。{d.settlement?.kind === 'cooling' ? '还在签约后 8 天内，全额退款。' : '按已提供的服务和法定上限结算，退款由财务审批。'}</p><KV k="已付">{yen(d.settlement?.paid ?? 0)} 日元</KV><KV k="已提供服务">{yen(d.settlement?.used ?? 0)} 日元</KV><KV k="解约费">{yen(d.settlement?.fee ?? 0)} 日元</KV><KV k="应退"><b>{yen(d.settlement?.refund ?? 0)} 日元</b></KV>{d.settlement?.owed > 0 && <KV k="客户应补">{yen(d.settlement.owed)} 日元</KV>}</>} onYes={async () => { await act2('terminate', '已解约'); }} onClose={() => setAsk(null)} />}
  </>;
}

export const Profile = ({ m }: { m: any }) => <div className="wide"><div className="cols" style={{ gap: 18 }}>
  <div style={{ width: 210, flex: 'none' }}>{m.photos.map((p: number) => <img key={p} src={img('/mm/photos/' + p)} alt={m.name + '的照片'} style={{ width: '100%', borderRadius: 8, display: 'block', marginBottom: 8 }} />)}</div>
  <div style={{ flex: 1 }}><p className="mu">{who(m)} · {m.active}</p><p style={{ margin: '6px 0' }}>{m.badges.map((b: string) => <span key={b}><Tag c="p">{b}</Tag> </span>)}</p><p style={{ whiteSpace: 'pre-wrap', margin: '8px 0' }}>{m.bio}</p>{m.fields.map((f: any) => <KV key={f.k} k={f.k}>{f.v}</KV>)}{m.ideal && <KV k="理想对象">{m.ideal}</KV>}{m.allTags?.length > 0 && <KV k="兴趣">{m.allTags.join('、')}</KV>}</div>
</div></div>;

function Cands({ id, done, edit }: { id: number; done: () => Promise<void>; edit: () => void }) {
  const [x, setX] = useState<[string, any] | null>(null);
  return <Load f={() => api.get(`/mm/clients/${id}/candidates`)} deps={[id]}>{(d, reload) => <div className="card p0"><div className="ct"><h3>候选人 {d.total}</h3><span className="mu">已排除未认证、互相屏蔽、已配对和 90 天内推荐过的会员</span><div className="ce"><button className="link" onClick={edit}>调整条件</button></div></div>
    {d.items.length ? <div className="tw"><table><thead><tr><th>会员</th><th>概况</th><th className="r">匹配度</th><th>说明</th><th>最近活动</th><th /></tr></thead><tbody>{d.items.map((c: any) => <tr key={c.id}><td><button className="pp" onClick={() => setX(['view', c])}><Pic id={c.card.photos[0]} s={38} /><b className="link">{c.card.name}</b></button></td><td>{c.card.age} · {c.card.city ?? c.card.pref} · {c.card.occupation}<div className="mu">{[c.education, c.marriage, c.marryWhen].filter(Boolean).join(' · ')}</div>{(c.single || c.invited) && <div style={{ marginTop: 3 }}>{c.invited && <Tag c="b">为这位客户邀请的</Tag>} {c.single && <Tag c="g">有单身证明</Tag>}</div>}</td><td className="r b">{c.score}</td><td style={{ maxWidth: 300 }}>{c.why.join('；') || '—'}</td><td className="nw">{c.active}</td><td className="nw"><button className="btn pri s" onClick={() => setX(['rec', c])}>推荐</button></td></tr>)}</tbody></table></div> : <Nothing>没有符合条件的会员，可以放宽条件再看</Nothing>}
    {x?.[0] === 'view' && <Sheet title={x[1].card.name} onClose={() => setX(null)}><Load f={() => api.get(`/mm/clients/${id}/candidates/${x[1].id}`)}>{(m) => <Profile m={m} />}</Load><div className="acts"><button className="btn sec" onClick={() => setX(null)}>关闭</button><button className="btn pri" onClick={() => setX(['rec', x[1]])}>推荐</button></div></Sheet>}
    {x?.[0] === 'rec' && <Rec id={id} c={x[1]} onClose={() => setX(null)} done={async () => { await Promise.all([reload(), done()]); }} />}
  </div>}</Load>;
}
function Rec({ id, c, onClose, done }: { id: number; c: any; onClose: () => void; done: () => Promise<void> }) {
  const [r, setR] = useState(''), [i, setI] = useState(''), [b, act] = useAct(), n = [...r.trim()].length;
  return <Sheet title={'推荐 ' + c.card.name} onClose={onClose}>
    <div className="fld"><label className="lab" htmlFor="rr">推荐理由<em>*</em><span className="o">给客户看</span><span className={'v ' + (n < 30 ? 'mu' : 'okt')}>{n} / 至少 30 字</span></label><textarea id="rr" className="inp" rows={5} maxLength={500} autoFocus value={r} onChange={(e) => setR(e.target.value)} placeholder="写明为什么合适：结婚计划、生活习惯、性格，以及需要提前知道的差异" /></div>
    <div className="fld"><label className="lab" htmlFor="ri">给对方看的介绍<span className="o">选填，客户同意后才会发给对方；不写就只展示公开资料</span></label><textarea id="ri" className="inp" rows={3} maxLength={500} value={i} onChange={(e) => setI(e.target.value)} /></div>
    <div className="acts"><button className="btn sec" onClick={onClose}>取消</button><button className="btn pri" disabled={b || n < 30} onClick={async () => { if (await act(async () => { await api.post(`/mm/clients/${id}/recs`, { targetId: c.id, reason: r.trim(), intro: i.trim() || null }); await done(); }, '已推荐，客户有 3 天时间回复')) onClose(); }}>发送推荐</button></div>
  </Sheet>;
}

function Recs({ d, act, done }: { d: any; act: any; done: () => Promise<void> }) {
  const [x, setX] = useState<[string, any] | null>(null);
  return <div className="card p0">{d.recs.length ? <div className="tw"><table><thead><tr><th>推荐时间</th><th>候选人</th><th>状态</th><th>详情</th><th /></tr></thead><tbody>{d.recs.map((r: any) => <tr key={r.id}><td className="nw">{mdhm(r.createdAt)}</td><td className="nw">{r.nickname} <span className="mu">{r.memberNo}</span></td><td className="nw"><Tag c={RSTAT[r.status][1]}>{RSTAT[r.status][0]}</Tag></td>
    <td style={{ maxWidth: 380 }}>{r.meetAt && <div>见面：{mdhm(r.meetAt)}，{r.meetPlace}</div>}{r.status === 'declined' && <div>{r.declineBy === 'a' ? '客户' : '对方'}暂不考虑{why(r) && '：' + why(r)}</div>}{r.result && <div>{r.result === 'continue' ? '双方愿意继续接触' : '没有继续'}：{r.resultNote}</div>}{['wait_a', 'wait_b'].includes(r.status) && r.expiresAt && <div>{mdhm(r.expiresAt)} 前有效</div>}<div className="mu">{r.reason}</div></td>
    <td className="nw">{['arranging', 'scheduled'].includes(r.status) && Date.parse(r.meetAt ?? '2999-01-01') > Date.now() && <button className="link" onClick={() => setX(['meet', r])}>{r.meetAt ? '改时间' : '安排见面'}</button>}{(r.status === 'met' || (r.status === 'scheduled' && Date.parse(r.meetAt) <= Date.now())) && <button className="link" onClick={() => setX(['result', r])}>记录回访</button>}</td></tr>)}</tbody></table></div> : <Nothing>还没有推荐过</Nothing>}
    {x?.[0] === 'meet' && <Meet r={x[1]} onClose={() => setX(null)} go={(at, place) => act(async () => { await api.post(`/mm/recs/${x[1].id}/meet`, { at, place }); await done(); }, '已通知双方')} />}
    {x?.[0] === 'result' && <Result r={x[1]} onClose={() => setX(null)} go={(result, note) => act(async () => { await api.post(`/mm/recs/${x[1].id}/result`, { result, note }); await done(); }, '回访已记录')} />}
  </div>;
}
export function Meet({ r, title, extra, onClose, go }: { r: any; title?: string; extra?: React.ReactNode; onClose: () => void; go: (at: string, place: string) => Promise<boolean> }) {
  const [at, setA] = useState(r.meetAt ? new Date(Date.parse(r.meetAt) + 9 * 3600e3).toISOString().slice(0, 16) : ''), [p, setP] = useState(r.meetPlace ?? '');
  return <Sheet title={title ?? '安排与 ' + r.nickname + ' 见面'} onClose={onClose}><p className="mu" style={{ marginBottom: 12 }}>先和双方确认时间。首次见面请选白天、人多的公共场所。保存后系统会通知双方，前一天再提醒一次。</p>
    <div className="fld"><label className="lab" htmlFor="ma">见面时间（日本时间）<em>*</em></label><input id="ma" type="datetime-local" className="inp" value={at} onChange={(e) => setA(e.target.value)} /></div>
    <div className="fld"><label className="lab" htmlFor="mp">地点<em>*</em></label><input id="mp" className="inp" maxLength={200} value={p} onChange={(e) => setP(e.target.value)} placeholder="例如：新宿站东口 某某咖啡馆" /></div>{extra}
    <div className="acts"><button className="btn sec" onClick={onClose}>取消</button><button className="btn pri" disabled={!at || !p.trim()} onClick={async () => { if (await go(at + ':00+09:00', p.trim())) onClose(); }}>保存并通知双方</button></div></Sheet>;
}
export function Result({ r, title, extra, onClose, go }: { r?: any; title?: string; extra?: React.ReactNode; onClose: () => void; go: (x: string, note: string) => Promise<boolean> }) {
  const [v, setV] = useState(''), [n, setN] = useState('');
  return <Sheet title={title ?? '回访：与 ' + r.nickname + ' 的见面'} onClose={onClose}><div className="fld"><span className="lab">结果<em>*</em></span><Chips items={[['continue', '双方愿意继续接触'], ['stop', '没有继续']]} value={v} onChange={setV} /></div>
    <div className="fld"><label className="lab" htmlFor="rn">{v === 'stop' ? '没有继续的原因' : '双方的反馈'}<em>*</em></label><textarea id="rn" className="inp" rows={4} maxLength={500} value={n} onChange={(e) => setN(e.target.value)} /></div>{extra}
    <div className="acts"><button className="btn sec" onClick={onClose}>取消</button><button className="btn pri" disabled={!v || !n.trim()} onClick={async () => { if (await go(v, n.trim())) onClose(); }}>保存</button></div></Sheet>;
}

/** 定向寻偶：为客户邀请站外的人选。本人同意后用邀请码注册，完成年龄确认才能推荐。 */
function Outer({ d, live, act, put }: { d: any; live: boolean; act: any; put: (x: any) => void }) {
  const [o, setO] = useState(false), [note, setN] = useState(''), [ok, setOk] = useState(false);
  return <Card cls="p0" t="站外人选" e={live && <button className="btn sec s" onClick={() => { setO(true); setN(''); setOk(false); }}>邀请一位</button>}>
    {d.codes.length ? <div className="tw"><table><thead><tr><th>邀请码</th><th>备注</th><th>发出时间</th><th>状态</th></tr></thead><tbody>{d.codes.map((c: any) => <tr key={c.id}><td className="b num">{c.code}</td><td>{c.note}</td><td className="nw">{mdhm(c.createdAt)}</td><td><Tag c={c.used ? 'g' : 'a'}>{c.used ? '已注册' : '等本人注册'}</Tag></td></tr>)}</tbody></table></div> : <Nothing>还没有邀请过站外人选</Nothing>}
    {o && <Sheet title="邀请站外人选" onClose={() => setO(false)}><p className="mu" style={{ marginBottom: 12 }}>会生成一个只能用 1 次、30 天内有效的邀请码。对方用它注册并完成年龄确认后，会排在这位客户的候选人最前面。</p>
      <div className="fld"><label className="lab" htmlFor="on">备注<em>*</em><span className="o">只有红娘能看到，不要写联系方式</span></label><input id="on" className="inp" autoFocus maxLength={60} value={note} onChange={(e) => setN(e.target.value)} placeholder="例如：朋友介绍的王小姐" /></div>
      <label className="ckl"><input type="checkbox" checked={ok} onChange={(e) => setOk(e.target.checked)} /><span>已经说明是为谁介绍、会怎样使用资料，并得到本人同意</span></label>
      <div className="acts"><button className="btn sec" onClick={() => setO(false)}>取消</button><button className="btn pri" disabled={!note.trim() || !ok} onClick={async () => { if (await act(async () => put(await api.post(`/mm/clients/${d.contract.id}/codes`, { note: note.trim(), consent: true })), '已生成邀请码')) setO(false); }}>生成邀请码</button></div></Sheet>}
  </Card>;
}

const MSTAT: Record<string, [string, 'g' | 'a' | '' | 'b']> = { reported: ['等客户确认', 'a'], confirmed: ['已确认，等付款', 'b'], paid: ['已付成婚费', 'g'], broken: ['没有登记并分手', ''], withdrawn: ['已撤回', ''] };
function Marry({ d, act, put }: { d: any; act: any; put: (x: any) => void }) {
  const c = d.contract, [x, setX] = useState<[string, any?] | null>(null), [f, set] = useState({ kind: 'agreed', on: '', partner: '', note: '', written: false }), has = d.marriages.some((m: any) => ['reported', 'confirmed', 'paid'].includes(m.status));
  const go = (mid: number, action: string, note?: string) => act(async () => put(await api.post(`/mm/clients/${c.id}/marriages/${mid}`, { action, note })), '已记录');
  return <Card t="成婚" e={!has && c.startAt && <button className="btn sec s" onClick={() => setX(['add'])}>记录成婚</button>}>
    <p className="mu" style={{ marginBottom: 10 }}>成婚指双方书面确认结婚意思，或者已经登记结婚。会员确认后 {c.payDays} 天内付成婚费 {yen(c.successFee)} 日元；确认后 {c.refundDays} 天内没有登记并分手的，全额退还。</p>
    {d.marriages.map((m: any) => <div className="box" key={m.id}><div className="ct" style={{ marginBottom: 4 }}><b>{m.kind === 'registered' ? '已经登记结婚' : '双方书面确认结婚意思'} · {ymd(m.happenedOn)}</b><div className="ce"><Tag c={MSTAT[m.status][1]}>{MSTAT[m.status][0]}</Tag></div></div>对方：{m.partner}{m.note && '；' + m.note}<div className="mu">成婚费 {yen(m.fee)} 日元{m.status === 'confirmed' && `，付款期限 ${ymd(m.dueOn)}`}{m.paidAt && `，${mdhm(m.paidAt)} 已付`}{m.refundUntil && m.kind === 'agreed' && m.status !== 'broken' && `；退还期限 ${ymd(m.refundUntil)}`}</div>
      <div style={{ marginTop: 6, display: 'flex', gap: 14 }}>{['reported', 'confirmed'].includes(m.status) && <button className="link" onClick={() => setX(['withdraw', m])}>写错了，撤回</button>}{['confirmed', 'paid'].includes(m.status) && m.kind === 'agreed' && <button className="link d" onClick={() => setX(['broken', m])}>没有登记并分手</button>}</div></div>)}
    {x?.[0] === 'withdraw' && <Confirm title="撤回这条成婚记录？" text="撤回后会员不用付成婚费，可以重新记录。" yes="撤回" onYes={async () => { if (await go(x[1].id, 'withdraw')) setX(null); }} onClose={() => setX(null)} />}
    {x?.[0] === 'broken' && <Ask title="没有登记并分手" text={x[1].status === 'paid' ? `会提交 ${yen(x[1].fee)} 日元的全额退款，由财务审批。` : '会员不用再付成婚费。'} label="情况说明" yes="确认" onYes={(v) => go(x[1].id, 'broken', v)} onClose={() => setX(null)} />}
    {x?.[0] === 'add' && <Sheet title="记录成婚" onClose={() => setX(null)}>
      <div className="fld"><span className="lab">依据<em>*</em></span><Chips items={[['agreed', '双方书面确认结婚意思'], ['registered', '已经登记结婚']]} value={f.kind} onChange={(kind) => set({ ...f, kind })} /></div>
      <div className="f2"><div className="fld"><label className="lab" htmlFor="yo">日期<em>*</em></label><input id="yo" type="date" className="inp" value={f.on} onChange={(e) => set({ ...f, on: e.target.value })} /></div><div className="fld"><label className="lab" htmlFor="yp">对方<em>*</em></label><input id="yp" className="inp" maxLength={80} value={f.partner} onChange={(e) => set({ ...f, partner: e.target.value })} placeholder="会员号或称呼" /></div></div>
      <div className="fld"><label className="lab" htmlFor="yn">说明<span className="o">选填</span></label><textarea id="yn" className="inp" rows={2} maxLength={500} value={f.note} onChange={(e) => set({ ...f, note: e.target.value })} /></div>
      {f.kind === 'agreed' && <label className="ckl"><input type="checkbox" checked={f.written} onChange={(e) => set({ ...f, written: e.target.checked })} /><span>已经拿到双方的书面确认</span></label>}
      <div className="acts"><button className="btn sec" onClick={() => setX(null)}>取消</button><button className="btn pri" disabled={!f.on || !f.partner.trim() || (f.kind === 'agreed' && !f.written)} onClick={async () => { if (await act(async () => put(await api.post(`/mm/clients/${c.id}/marriages`, { ...f, note: f.note.trim() || null })), '已记录，等客户确认')) setX(null); }}>保存并请客户确认</button></div>
    </Sheet>}
  </Card>;
}

function Criteria({ d, onClose, done }: { d: any; onClose: () => void; done: (x: any) => Promise<void> }) {
  const c = d.contract, [w, setW] = useState(c.wishes ?? ''), [x, setX] = useState(c.dealbreakers ?? ''), [f, set] = useState<any>({ ageMin: '', ageMax: '', prefs: [], ...c.criteria }), [b, act] = useAct();
  const M = (g: string, l: string) => <div className="fld" key={g}><span className="lab">{l}<span className="o">不选就是不限</span></span><Chips group={g} multi value={f[g] ?? []} onChange={(v) => set({ ...f, [g]: v })} /></div>;
  const bad = (!!f.ageMin !== !!f.ageMax) || (f.ageMin && (+f.ageMin < 18 || +f.ageMax > 80 || +f.ageMin > +f.ageMax));
  const save = async () => { const cr = { ...f }; for (const k of ['ageMin', 'ageMax']) if (cr[k]) cr[k] = +cr[k]; else delete cr[k]; if (await act(async () => { await done(await api.put('/mm/clients/' + c.id, { wishes: w.trim() || null, dealbreakers: x.trim() || null, criteria: cr })); }, '已保存')) onClose(); };
  return <Sheet title="访谈结果和筛选条件" onClose={onClose}><div className="wide">
    <div className="fld"><label className="lab" htmlFor="cw">希望条件</label><textarea id="cw" className="inp" rows={3} maxLength={1000} value={w} onChange={(e) => setW(e.target.value)} /></div>
    <div className="fld"><label className="lab" htmlFor="cx">不能接受的条件</label><textarea id="cx" className="inp" rows={2} maxLength={1000} value={x} onChange={(e) => setX(e.target.value)} /></div>
    <h3 style={{ margin: '4px 0 10px' }}>候选人筛选条件</h3>
    <div className="fld"><span className="lab">年龄</span><input className="inp n" inputMode="numeric" aria-label="最小年龄" value={f.ageMin} onChange={(e) => set({ ...f, ageMin: e.target.value.replace(/\D/g, '') })} /> 至 <input className="inp n" inputMode="numeric" aria-label="最大年龄" value={f.ageMax} onChange={(e) => set({ ...f, ageMax: e.target.value.replace(/\D/g, '') })} /> 岁{bad && <p className="help err">请填写 18 到 80 之间的范围，两项都要填</p>}</div>
    <div className="fld"><span className="lab">居住地<span className="o">不选就是不限</span></span><Chips multi items={Object.entries(dict.prefs).filter(([, v]) => v.length).map(([k]) => [k, k])} value={f.prefs} onChange={(v) => set({ ...f, prefs: v })} /></div>
    {M('education', '学历')}{M('income', '年收入')}{M('marriage', '婚史')}{M('hasChildren', '子女')}{M('smoking', '吸烟')}{M('marryWhen', '结婚时间')}
    <div className="acts"><button className="btn sec" onClick={onClose}>取消</button><button className="btn pri" disabled={b || !!bad} onClick={save}>保存</button></div></div></Sheet>;
}
