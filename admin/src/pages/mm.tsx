import { useState } from 'react';
import { Link } from 'react-router-dom';
import { api, img } from '../api';
import { ago, Ask, Card, Chips, Confirm, dict, Err, KV, label, Load, Loading, md, mdhm, Nothing, Page, Sheet, Tabs, Tag, Talk, useAct, useEvery, useLoad, useQ, who, ymd, yen } from '../kit';

const CSTAT: Record<string, [string, 'g' | 'a' | '' | 'r']> = { offered: ['待会员签约', 'a'], cooling: ['服务中 · 8 天冷静期', 'g'], serving: ['服务中', 'g'], paused: ['已暂停', 'a'], terminated: ['已解约', ''], ended: ['已到期', ''], withdrawn: ['已撤回', ''] };
const RSTAT: Record<string, [string, 'g' | 'a' | '' | 'b']> = { wait_a: ['等客户回复', 'a'], wait_b: ['等对方回复', 'a'], arranging: ['双方同意，待安排见面', 'b'], scheduled: ['见面已安排', 'b'], met: ['已见面，待回访', 'a'], reviewed: ['已回访', 'g'], declined: ['没有继续', ''], expired: ['超过 3 天未回复', ''], canceled: ['已取消', ''] };
const why = (r: any) => (r.declineReason ? (dict.mmDecline as any)[r.declineReason] ?? r.declineReason : '');

export function Mm() {
  const [q, setQ] = useQ(), tab = q('tab', 'clients');
  return <Page t="红娘工作台"><Tabs value={tab} onChange={(v) => setQ({ tab: v, c: null })} items={[['clients', '我的客户'], ['consults', '咨询预约'], ['ended', '已结束的合同']]} />{tab === 'consults' ? <Consults /> : <Clients key={tab} ended={tab === 'ended'} />}</Page>;
}

function Consults() {
  const [, act] = useAct(), [x, setX] = useState<[string, any] | null>(null), [months, setM] = useState('3');
  return <Load<any[]> f={() => api.get('/mm/consults')}>{(l, reload) => <>
    <div className="card p0 tw">{l.length ? <table><thead><tr><th>预约时间</th><th>会员</th><th>方式</th><th>想说的话</th><th>状态</th><th>负责红娘</th><th /></tr></thead><tbody>{l.map((c) => <tr key={c.id}><td className="nw">{mdhm(c.slotAt)}</td><td className="nw">{c.nickname} <span className="mu">{c.memberNo}</span></td><td className="nw">{c.mode === 'video' ? '视频' : '线下'}</td><td style={{ maxWidth: 300 }}>{c.message ?? '—'}{c.meetingInfo && <div className="mu">{c.meetingInfo}</div>}{c.note && <div className="mu">记录：{c.note}</div>}</td><td className="nw">{c.status === 'booked' ? <Tag c="a">待确认 · 已等 {ago(c.createdAt)}</Tag> : c.status === 'confirmed' ? <Tag c="b">已确认</Tag> : <Tag c="g">已完成</Tag>}</td><td>{c.staff ?? '—'}</td>
      <td className="nw">{c.status === 'booked' && <button className="link" onClick={() => setX(['confirm', c])}>确认预约</button>}{c.status === 'confirmed' && <button className="link" onClick={() => setX(['done', c])}>完成咨询</button>}{c.status === 'done' && <button className="link" onClick={() => setX(['offer', c])}>发出签约邀请</button>}</td></tr>)}</tbody></table> : <Nothing>还没有咨询预约</Nothing>}</div>
    {x?.[0] === 'confirm' && <Ask title={`确认 ${x[1].nickname} 的预约`} text={`${mdhm(x[1].slotAt)}，${x[1].mode === 'video' ? '视频' : '线下'}。确认后由你负责，并通知会员。`} label={x[1].mode === 'video' ? '视频会议链接' : '见面地点'} rows={2} max={300} yes="确认预约" onYes={(v) => act(async () => { await api.post(`/mm/consults/${x[1].id}/confirm`, { info: v }); await reload(); }, '已确认并通知会员')} onClose={() => setX(null)} />}
    {x?.[0] === 'done' && <Ask title="完成咨询" label="咨询记录（只有红娘能看到）" max={1000} yes="保存" onYes={(v) => act(async () => { await api.post(`/mm/consults/${x[1].id}/done`, { note: v }); await reload(); }, '已保存，现在可以发出签约邀请')} onClose={() => setX(null)} />}
    {x?.[0] === 'offer' && <Sheet title={`向 ${x[1].nickname} 发出签约邀请`} onClose={() => setX(null)}><p className="mu" style={{ marginBottom: 12 }}>会员会在 App 里看到概要书面和合同书面，同意并付款后开始服务。月费按“内容与配置”里的价格。</p><div className="fld"><span className="lab">签约期</span><Chips items={[['1', '1 个月'], ['3', '3 个月'], ['6', '6 个月'], ['12', '12 个月']]} value={months} onChange={setM} /><p className="help">超过 2 个月且总额超过 5 万日元的合同，会员签约后 8 天内可以无条件解约，系统会自动按这条规则处理。</p></div>
      <div className="acts"><button className="btn sec" onClick={() => setX(null)}>取消</button><button className="btn pri" onClick={() => act(async () => { await api.post('/mm/contracts', { userId: x[1].userId, months: +months }); setX(null); }, '已发出，等会员签约')}>发出邀请</button></div></Sheet>}
  </>}</Load>;
}

function Clients({ ended }: { ended: boolean }) {
  const [q, setQ] = useQ(), [l, reload, e] = useLoad<any[]>(() => api.get('/mm/clients?ended=' + ended), [ended]), cur = +q('c') || l?.[0]?.id;
  useEvery(30, reload);
  if (e && !l) return <Err e={e} retry={reload} />;
  if (!l) return <Loading />;
  if (!l.length) return <Card><Nothing>{ended ? '没有已结束的合同' : '还没有客户。会员咨询完成后，在“咨询预约”里发出签约邀请。'}</Nothing></Card>;
  return <div className="cols">
    <div className="card p0 queue" style={{ width: 236 }}><div className="qh">{ended ? '已结束' : '我的客户'} {l.length}</div>{l.map((c) => <button key={c.id} className={'it' + (c.id === cur ? ' on' : '')} onClick={() => setQ({ c: c.id })}><div><b>{c.nickname}</b><span className="mu">{label('gender', c.gender)} {c.age}</span></div><span className="mu">{c.usage.month ? `第 ${c.usage.month} 个月 · 本月 ${c.usage.used}/${c.usage.limit}` : CSTAT[c.status][0]}</span>
      {c.replySince && <Tag c="a">消息等了 {ago(c.replySince)}</Tag>} {c.waiting && <Tag c="b">待安排或回访</Tag>} {c.expiring && ['cooling', 'serving'].includes(c.status) && <Tag c="r">{md(c.endAt)} 到期</Tag>}</button>)}</div>
    <div style={{ flex: 1 }}><Client key={cur} id={cur} after={reload} /></div>
  </div>;
}

function Client({ id, after }: { id: number; after: () => Promise<void> }) {
  const [d, reload, e, set] = useLoad<any>(() => api.get('/mm/clients/' + id), [id]), [tab, setTab] = useState('cands'), [ask, setAsk] = useState<[string, any?] | null>(null), [, act] = useAct();
  useEvery(15, reload);
  if (e && !d) return <Err e={e} retry={reload} />;
  if (!d) return <Loading />;
  const c = d.contract, m = d.member, live = ['cooling', 'serving'].includes(c.status), cr = c.criteria ?? {}, both = async () => { await Promise.all([reload(), after()]); };
  const cond = [cr.ageMin && `${cr.ageMin}–${cr.ageMax} 岁`, cr.prefs?.join('、'), ...['education', 'income', 'marriage', 'hasChildren', 'smoking', 'marryWhen'].map((k) => cr[k]?.map((v: string) => label(k, v)).join('、'))].filter(Boolean).join('；');
  const act2 = (action: string, ok: string) => act(async () => { await api.post(`/mm/clients/${id}/contract`, { action }); setAsk(null); await both(); }, ok);
  return <>
    <Card t={<>{m.name} · 红娘服务 {c.months} 个月</>} e={<><Tag c={CSTAT[c.status][1]}>{CSTAT[c.status][0]}</Tag><button className="link" onClick={() => setAsk(['member'])}>会员资料</button></>}>
      <div className="g2">
        <div><KV k="合同">{c.no} · {c.startAt ? `${ymd(c.startAt)} 至 ${ymd(c.endAt)}` : '未开始'}</KV><KV k="费用">每月 {yen(c.monthlyFee)} 日元，合计 {yen(c.total)} 日元</KV><KV k="本月有效推荐">{d.usage.month ? `${d.usage.used} / ${d.usage.limit}` : '—'}<span className="mu">（双方都同意见面才计 1 次）</span></KV>{d.consult && <KV k="咨询记录">{d.consult.note}</KV>}</div>
        <div><KV k="希望">{c.wishes ?? <span className="ambt">访谈后填写</span>}</KV><KV k="不能接受">{c.dealbreakers ?? '—'}</KV><KV k="筛选条件">{cond || '按会员自己的筛选条件'}</KV></div>
      </div>
      <div className="acts l">{(live || c.status === 'paused') && <button className="btn sec s" onClick={() => setAsk(['criteria'])}>更新访谈结果和条件</button>}{c.status === 'offered' && <button className="btn sec s" onClick={() => setAsk(['withdraw'])}>撤回邀请</button>}{c.status === 'serving' && <button className="btn sec s" onClick={() => setAsk(['pause'])}>暂停服务</button>}{c.status === 'paused' && (d.unpaid ? <span className="ambt" style={{ alignSelf: 'center' }}>续费没有扣款成功，会员补交后自动恢复</span> : <button className="btn pri s" onClick={() => act2('resume', '已恢复服务')}>恢复服务</button>)}{(live || c.status === 'paused') && <button className="btn dan s" onClick={() => setAsk(['terminate'])}>办理解约</button>}</div>
    </Card>
    <Tabs value={tab} onChange={setTab} items={[['cands', '候选人'], ['recs', '推荐与见面', d.recs.filter((r: any) => ['arranging', 'met'].includes(r.status)).length], ['chat', '客户消息'], ['log', '服务记录']]} />
    {tab === 'cands' && (live ? <Cands key={cond} id={id} done={both} edit={() => setAsk(['criteria'])} /> : <Card><Nothing>合同在服务中时才能推荐</Nothing></Card>)}
    {tab === 'recs' && <Recs d={d} act={act} done={both} />}
    {tab === 'chat' && <div className="card p0" style={{ height: 460 }}><Talk list={d.messages} name={m.name} onSend={(text) => act(async () => { await api.post(`/mm/clients/${id}/message`, { text }); await both(); })} /></div>}
    {tab === 'log' && <Card t="服务记录" e={<button className="btn sec s" onClick={() => setAsk(['log'])}>添加记录</button>}><div className="tl">{d.logs.map((l: any, i: number) => <div key={i}><span className="mu">{mdhm(l.createdAt)} {l.staff ?? ''}</span>{l.body}</div>)}</div></Card>}
    {ask?.[0] === 'criteria' && <Criteria d={d} onClose={() => setAsk(null)} done={async (x) => { set(x); await after(); }} />}
    {ask?.[0] === 'member' && <Sheet title={m.name} onClose={() => setAsk(null)}><Profile m={m} /></Sheet>}
    {ask?.[0] === 'log' && <Ask title="添加服务记录" label="内容（只有红娘能看到）" max={1000} yes="保存" onYes={(v) => act(async () => { await api.post(`/mm/clients/${id}/log`, { body: v }); await reload(); }, '已保存')} onClose={() => setAsk(null)} />}
    {ask?.[0] === 'withdraw' && <Confirm title="撤回签约邀请？" text="会员将不能再签这份合同，需要时可以重新发出。" yes="撤回" onYes={async () => { await act2('withdraw', '已撤回'); }} onClose={() => setAsk(null)} />}
    {ask?.[0] === 'pause' && <Confirm title="暂停服务？" text="暂停期间不能推荐，合同到期日按暂停的天数顺延。请先和客户确认。" yes="暂停服务" onYes={async () => { await act2('pause', '已暂停'); }} onClose={() => setAsk(null)} />}
    {ask?.[0] === 'terminate' && <Confirm title="办理解约？" danger yes="确认解约" text={<><p style={{ marginBottom: 8 }}>解约后不能恢复，进行中的推荐会取消。{d.settlement?.kind === 'cooling' ? '还在签约后 8 天内，全额退款。' : '按已提供的服务和法定上限结算，退款由财务审批。'}</p><KV k="已付">{yen(d.settlement?.paid ?? 0)} 日元</KV><KV k="已提供服务">{yen(d.settlement?.used ?? 0)} 日元</KV><KV k="解约费">{yen(d.settlement?.fee ?? 0)} 日元</KV><KV k="应退"><b>{yen(d.settlement?.refund ?? 0)} 日元</b></KV>{d.settlement?.owed > 0 && <KV k="客户应补">{yen(d.settlement.owed)} 日元</KV>}</>} onYes={async () => { await act2('terminate', '已解约'); }} onClose={() => setAsk(null)} />}
  </>;
}

const Profile = ({ m }: { m: any }) => <div className="wide"><div className="cols" style={{ gap: 18 }}>
  <div style={{ width: 210, flex: 'none' }}>{m.photos.map((p: number) => <img key={p} src={img('/mm/photos/' + p)} alt={m.name + '的照片'} style={{ width: '100%', borderRadius: 8, display: 'block', marginBottom: 8 }} />)}</div>
  <div style={{ flex: 1 }}><p className="mu">{who(m)} · {m.active}</p><p style={{ margin: '6px 0' }}>{m.badges.map((b: string) => <span key={b}><Tag c="p">{b}</Tag> </span>)}</p><p style={{ whiteSpace: 'pre-wrap', margin: '8px 0' }}>{m.bio}</p>{m.fields.map((f: any) => <KV key={f.k} k={f.k}>{f.v}</KV>)}{m.ideal && <KV k="理想对象">{m.ideal}</KV>}{m.allTags?.length > 0 && <KV k="兴趣">{m.allTags.join('、')}</KV>}</div>
</div></div>;

function Cands({ id, done, edit }: { id: number; done: () => Promise<void>; edit: () => void }) {
  const [x, setX] = useState<[string, any] | null>(null);
  return <Load f={() => api.get(`/mm/clients/${id}/candidates`)} deps={[id]}>{(d, reload) => <div className="card p0"><div className="ct"><h3>候选人 {d.total}</h3><span className="mu">已排除未认证、互相屏蔽、已配对和 90 天内推荐过的会员</span><div className="ce"><button className="link" onClick={edit}>调整条件</button></div></div>
    {d.items.length ? <div className="tw"><table><thead><tr><th>会员</th><th>概况</th><th className="r">匹配度</th><th>说明</th><th>最近活动</th><th /></tr></thead><tbody>{d.items.map((c: any) => <tr key={c.id}><td><button className="pp" onClick={() => setX(['view', c])}>{c.card.photos[0] ? <img src={img('/mm/photos/' + c.card.photos[0])} alt="" loading="lazy" /> : <i />}<b className="link">{c.card.name}</b></button></td><td>{c.card.age} · {c.card.city ?? c.card.pref} · {c.card.occupation}<div className="mu">{[c.education, c.marriage, c.marryWhen].filter(Boolean).join(' · ')}</div></td><td className="r b">{c.score}</td><td style={{ maxWidth: 300 }}>{c.why.join('；') || '—'}</td><td className="nw">{c.active}</td><td className="nw"><button className="btn pri s" onClick={() => setX(['rec', c])}>推荐</button></td></tr>)}</tbody></table></div> : <Nothing>没有符合条件的会员，可以放宽条件再看</Nothing>}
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
function Meet({ r, onClose, go }: { r: any; onClose: () => void; go: (at: string, place: string) => Promise<boolean> }) {
  const [at, setA] = useState(r.meetAt ? new Date(Date.parse(r.meetAt) + 9 * 3600e3).toISOString().slice(0, 16) : ''), [p, setP] = useState(r.meetPlace ?? '');
  return <Sheet title={'安排与 ' + r.nickname + ' 见面'} onClose={onClose}><p className="mu" style={{ marginBottom: 12 }}>先和双方确认时间。首次见面请选白天、人多的公共场所。保存后系统会通知双方，前一天再提醒一次。</p>
    <div className="fld"><label className="lab" htmlFor="ma">见面时间（日本时间）<em>*</em></label><input id="ma" type="datetime-local" className="inp" value={at} onChange={(e) => setA(e.target.value)} /></div>
    <div className="fld"><label className="lab" htmlFor="mp">地点<em>*</em></label><input id="mp" className="inp" maxLength={200} value={p} onChange={(e) => setP(e.target.value)} placeholder="例如：新宿站东口 某某咖啡馆" /></div>
    <div className="acts"><button className="btn sec" onClick={onClose}>取消</button><button className="btn pri" disabled={!at || !p.trim()} onClick={async () => { if (await go(at + ':00+09:00', p.trim())) onClose(); }}>保存并通知双方</button></div></Sheet>;
}
function Result({ r, onClose, go }: { r: any; onClose: () => void; go: (x: string, note: string) => Promise<boolean> }) {
  const [v, setV] = useState(''), [n, setN] = useState('');
  return <Sheet title={'回访：与 ' + r.nickname + ' 的见面'} onClose={onClose}><div className="fld"><span className="lab">结果<em>*</em></span><Chips items={[['continue', '双方愿意继续接触'], ['stop', '没有继续']]} value={v} onChange={setV} /></div>
    <div className="fld"><label className="lab" htmlFor="rn">{v === 'stop' ? '没有继续的原因' : '双方的反馈'}<em>*</em></label><textarea id="rn" className="inp" rows={4} maxLength={500} value={n} onChange={(e) => setN(e.target.value)} /></div>
    <div className="acts"><button className="btn sec" onClick={onClose}>取消</button><button className="btn pri" disabled={!v || !n.trim()} onClick={async () => { if (await go(v, n.trim())) onClose(); }}>保存</button></div></Sheet>;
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
