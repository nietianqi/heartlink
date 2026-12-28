import { useState } from 'react';
import { api } from '../api';
import { ago, Ask, Card, Chips, Err, KV, label, left, Load, Loading, mdhm, Min, Nothing, Page, Pic, Sheet, Tabs, Tag, Talk, useAct, useEvery, useLoad, useQ, who, yen } from '../kit';
import { Meet, Profile, Result } from './mm';

const SSTAT: Record<string, [string, 'g' | 'a' | '' | 'b']> = { requested: ['待查看', 'a'], asking: ['等对方回复', ''], agreed: ['对方同意，等付款', 'b'], arranging: ['待安排见面', 'a'], scheduled: ['见面已安排', 'b'], met: ['待回访', 'a'], reviewed: ['已回访', 'g'], declined: ['没有继续', ''], expired: ['超过期限', ''], canceled: ['已取消', ''] };
const STEPS: [string, string[]][] = [['红娘查看', ['requested']], ['问对方', ['asking']], ['发起人付款', ['agreed']], ['安排见面', ['arranging', 'scheduled']], ['回访', ['met', 'reviewed']]];
const BY: Record<string, string> = { a: '发起人', b: '对方', s: '红娘', x: '系统' };
const past = (s: any) => s.meetAt && Date.parse(s.meetAt) <= Date.now();

/** B03 单次牵线：左边是请求列表，右边处理选中的一条。 */
export function Singles() {
  const [q, setQ] = useQ(), tab = q('tab', 'open'), [d, reload, e] = useLoad<any>(() => api.get('/singles?tab=' + tab), [tab]);
  useEvery(30, reload);
  const l: any[] = d?.items ?? [], cur = +q('s') || l[0]?.id;
  return <Page t="单次牵线" sub={d && !d.billing ? `付费功能还没有打开，现在是免费试做：已用 ${d.freeUsed} 次，共 ${d.freeTotal} 次` : '会员看中了某个人，请红娘去问。对方同意后，发起人才付款'}>
    <Tabs value={tab} onChange={(v) => setQ({ tab: v, s: null })} items={[['open', '进行中'], ['closed', '已结束']]} />
    {e && !d ? <Err e={e} retry={reload} /> : !d ? <Loading /> : !l.length && !q('s') ? <Card><Nothing>{tab === 'open' ? '现在没有进行中的请求' : '还没有结束的请求'}</Nothing></Card> : <div className="cols">
      <div className="card p0 queue" style={{ width: 290 }}><div className="qh">{tab === 'open' ? '进行中' : '已结束'} {l.length}</div>{l.map((x) => { const late = x.status === 'scheduled' && past(x), s = late ? SSTAT.met : SSTAT[x.status]; return <button key={x.id} className={'it' + (x.id === cur ? ' on' : '')} onClick={() => setQ({ s: x.id })}><div><b>{x.fromName} → {x.toName}</b></div><span className="mu">{x.staff ? x.staff + ' 负责' : '还没有人接'} · {mdhm(x.createdAt)}</span><Tag c={s[1]}>{s[0]}</Tag>{x.status === 'requested' && <Tag c="a">已等 {ago(x.createdAt)}</Tag>}{x.refunded ? <Tag>已退款</Tag> : null}</button>; })}</div>
      <div style={{ flex: 1 }}>{cur && <One key={cur} id={cur} after={reload} />}</div>
    </div>}
  </Page>;
}

function Person({ t, x, action }: { t: string; x: any; action?: React.ReactNode }) {
  const c = x.card, [o, setO] = useState(false);
  return <Card t={t} e={<>{action}<button className="link" onClick={() => setO(true)}>完整资料</button></>}>
    <div className="per">{c.photos[0] ? <img className="ph" src={'/admin-api/mm/photos/' + c.photos[0]} alt={c.name + '的照片'} /> : <span className="ph"><Pic s={40} /></span>}
      <div><h3 style={{ fontSize: 16 }}>{c.name}</h3><p className="mu">{who(c)} · {c.active}</p>
        <p style={{ margin: '6px 0' }}>{x.client && <Tag c="b">红娘客户</Tag>} {x.paused && <Tag c="a">已暂停资料</Tag>} {!x.open && <Tag c="r">账号不能牵线</Tag>} {c.badges.map((b: string) => <span key={b}><Tag c="p">{b}</Tag> </span>)}</p>
        <p className="mu">{c.fields.filter((f: any) => ['职业', '婚史', '结婚时间', '在日年限'].includes(f.k)).map((f: any) => f.v).join(' · ')}</p>
        {x.asked > 0 && <p className={x.asked >= 3 ? 'ambt' : 'mu'}>最近 30 天被单次牵线问过 {x.asked} 次</p>}</div></div>
    {o && <Sheet title={c.name} onClose={() => setO(false)}><Profile m={c} /></Sheet>}
  </Card>;
}

function One({ id, after }: { id: number; after: () => Promise<void> }) {
  const [d, reload, e, set] = useLoad<any>(() => api.get('/singles/' + id), [id]), [ask, setAsk] = useState(''), [chat, setChat] = useState<'a' | 'b' | null>(null), [m, setM] = useState(''), [, act] = useAct();
  useEvery(30, reload);
  if (e && !d) return <Card><Err e={e} retry={reload} /></Card>;
  if (!d) return <Card><Loading /></Card>;
  const s = d.single, live = !['reviewed', 'declined', 'expired', 'canceled'].includes(s.status), late = s.status === 'scheduled' && past(s), st = late ? SSTAT.met : SSTAT[s.status];
  const at = STEPS.findIndex((x) => x[1].includes(late ? 'met' : s.status)), steps = STEPS.filter((x) => s.price > 0 || x[0] !== '发起人付款');
  const post = (path: string, b: any, ok: string) => act(async () => { set(await api.post(`/singles/${id}/${path}`, { ...b, minutes: m || null })); setM(''); await after(); }, ok);
  const close = () => { setAsk(''); setM(''); }, min = <Min v={m} on={setM} />, total = d.logs.reduce((n: number, x: any) => n + (x.minutes ?? 0), 0);
  return <>
    <Card t={<>{d.from.card.name} 想认识 {d.to.card.name}</>} e={<><Tag c={st[1]}>{st[0]}</Tag>{live && s.expiresAt && <span className="mu">{left(s.expiresAt)}</span>}</>}>
      {live && <ul className="steps">{steps.map(([t, k]) => { const i = STEPS.findIndex((x) => x[0] === t); return <li key={t} className={i < at ? 'ok' : i === at && k ? 'now' : ''}>{t}</li>; })}</ul>}
      {s.message && <div className="box"><small>{d.from.card.name} 写给红娘的话</small>{s.message}</div>}
      {s.intro && <div className="box"><small>给对方看的介绍</small>{s.intro}</div>}
      <div className="g2"><div><KV k="费用">{s.price ? `${yen(s.price)} 日元` : '内测免费'}{s.paidAt && ' · ' + mdhm(s.paidAt) + ' 已付'}{s.refunded ? ' · 已退款' : ''}</KV></div><div>{s.meetAt ? <KV k="见面">{mdhm(s.meetAt)}，{s.meetPlace}</KV> : <KV k="提交时间">{mdhm(s.createdAt)}</KV>}</div></div>
      {!live && <div className="box" style={{ marginTop: 10 }}>{s.result ? <><b>{s.result === 'continue' ? '双方愿意继续接触' : '没有继续'}</b>：{s.resultNote}</> : <>{BY[s.closedBy] ?? ''}{SSTAT[s.status][0]}{s.closeReason && '：' + (label('mmDecline', s.closeReason) || s.closeReason)}</>}</div>}
      <div className="acts l">
        {s.status === 'requested' && <><button className="btn pri" disabled={!d.to.open || d.to.paused} onClick={() => setAsk('ask')}>去问对方</button><button className="btn sec" onClick={() => setAsk('refuse')}>不去问</button></>}
        {['arranging', 'scheduled'].includes(s.status) && !late && <button className={'btn ' + (s.meetAt ? 'sec' : 'pri')} onClick={() => setAsk('meet')}>{s.meetAt ? '改见面时间' : '安排见面'}</button>}
        {(late || s.status === 'met') && <button className="btn pri" onClick={() => setAsk('result')}>记录回访</button>}
        {live && s.status !== 'requested' && <button className="btn sec" onClick={() => setAsk('cancel')}>取消这次牵线</button>}
        {s.staffId && <button className="btn sec" onClick={() => setAsk('log')}>添加记录</button>}
      </div>
      {s.status === 'requested' && (!d.to.open || d.to.paused) && <p className="help ambt">对方现在不能接受牵线，请选“不去问”并向发起人说明。</p>}
    </Card>
    <div className="pair"><Person t="发起人" x={d.from} action={s.staffId && <button className="link" onClick={() => setChat('a')}>发消息</button>} /><Person t="对方" x={d.to} action={s.askedAt && <button className="link" onClick={() => setChat('b')}>发消息</button>} /></div>
    {d.between.length > 0 && <Card t="两人以前的牵线">{d.between.map((x: any) => <KV key={x.id} k={mdhm(x.createdAt)}>{SSTAT[x.status][0]}{x.result && (x.result === 'continue' ? '，愿意继续接触' : '，没有继续')}</KV>)}</Card>}
    <Card t="服务记录" e={total > 0 && <span className="mu">共 {total} 分钟</span>}>{d.logs.length ? <div className="tl">{d.logs.map((l: any, i: number) => <div key={i}><span className="mu">{mdhm(l.createdAt)} {l.staff ?? ''}{l.minutes ? ` · ${l.minutes} 分钟` : ''}</span>{l.body}</div>)}</div> : <p className="mu">还没有记录</p>}</Card>

    {ask === 'ask' && <Ask title={`去问 ${d.to.card.name}`} text={<>对方会看到你写的介绍和 {d.from.card.name} 的公开资料，在期限内回复。没有联系方式，也不会提到费用。</>} label="给对方看的介绍" rows={5} max={600} placeholder="介绍发起人，说说为什么觉得两位合适" yes="发给对方" extra={min} onYes={(intro) => post('ask', { intro }, '已发给对方')} onClose={close} />}
    {ask === 'refuse' && <Ask title="不去问对方" text="会通知发起人，不收费。" label="原因（发起人会看到）" max={200} picks={['对方现在不方便接受牵线', '两位的结婚计划差异比较大', '对方正在和别人深入接触']} yes="回复发起人" extra={min} onYes={(why) => post('refuse', { why }, '已回复发起人')} onClose={close} />}
    {ask === 'meet' && <Meet r={{ ...s, nickname: d.to.card.name }} title={`${d.from.card.name} 和 ${d.to.card.name} 见面`} extra={min} onClose={close} go={(at, place) => post('meet', { at, place }, '已通知双方')} />}
    {ask === 'result' && <Result title={`回访：${d.from.card.name} 和 ${d.to.card.name}`} extra={min} onClose={close} go={(result, note) => post('result', { result, note }, '回访已记录')} />}
    {ask === 'log' && <Ask title="添加服务记录" label="内容（只有红娘能看到）" max={1000} yes="保存" extra={min} onYes={(body) => post('log', { body }, '已保存')} onClose={close} />}
    {ask === 'cancel' && <Cancel s={s} a={d.from.card.name} b={d.to.card.name} extra={min} onClose={close} go={(by, why) => post('cancel', { by, why }, '已取消，并通知双方')} />}
    {chat && <Sheet title={'给 ' + (chat === 'a' ? d.from : d.to).card.name + ' 发消息'} onClose={() => { setChat(null); reload(); }}><Load f={() => { const t = (chat === 'a' ? d.from : d.to).threadId; return t ? api.get('/mm/threads/' + t) : Promise.resolve([]); }} deps={[chat]}>{(l: any[], _, put) => <div style={{ height: 420, margin: '0 -24px -22px' }}><Talk list={l} name={(chat === 'a' ? d.from : d.to).card.name} onSend={(text) => act(async () => { const n = await api.post(`/singles/${id}/message`, { side: chat, text }); put(Array.isArray(n) ? n : [...l, n]); await reload(); })} /></div>}</Load></Sheet>}
  </>;
}

function Cancel({ s, a, b, extra, onClose, go }: { s: any; a: string; b: string; extra: React.ReactNode; onClose: () => void; go: (by: string, why: string) => Promise<boolean> }) {
  const [by, setBy] = useState(''), [why, setW] = useState(''), paid = !!s.orderId;
  return <Sheet title="取消这次牵线" onClose={onClose}>
    <div className="fld"><span className="lab">是谁的原因<em>*</em></span><Chips items={[['b', `${b} 不方便`], ['a', `${a} 要取消`], ['s', '时间约不上等其他原因']]} value={by} onChange={setBy} /></div>
    {paid && by && <p className={'help ' + (by === 'a' && s.meetAt ? 'ambt' : '')} style={{ marginBottom: 12 }}>{by === 'a' && s.meetAt ? '见面时间已经确定，发起人取消时不退款。' : `已付的 ${yen(s.price)} 日元会全额退给发起人。`}</p>}
    <div className="fld"><label className="lab" htmlFor="cy">原因<em>*</em><span className="o">记在服务记录里</span></label><textarea id="cy" className="inp" rows={3} maxLength={200} value={why} onChange={(e) => setW(e.target.value)} /></div>
    {extra}
    <div className="acts"><button className="btn sec" onClick={onClose}>返回</button><button className="btn danf" disabled={!by || !why.trim()} onClick={async () => { if (await go(by, why.trim())) onClose(); }}>确认取消</button></div>
  </Sheet>;
}
