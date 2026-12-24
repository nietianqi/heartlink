import { useState } from 'react';
import { Link } from 'react-router-dom';
import { api, img, qs } from '../api';
import { Ask, can, Confirm, KV, Load, mdhm, Nothing, Page, Pager, Sheet, St, Tabs, useA, useAct, useQ, yen } from '../kit';

export const OSTAT: Record<string, [string, 'g' | 'a' | 'r' | '']> = { pending: ['待付款', ''], paid: ['已付款', 'g'], failed: ['扣款失败', 'r'], refunding: ['退款中', 'a'], refunded: ['已退款', ''] };
const RSTAT: Record<string, [string, 'g' | 'a' | 'r' | '']> = { requested: ['待审批', 'a'], done: ['已退款', 'g'], rejected: ['已驳回', ''], failed: ['退款失败，可重试', 'r'] };
const KIND: Record<string, string> = { subscribe: '开通', renew: '续费', upgrade: '升级', super: '超级喜欢', mm: '红娘服务' };
const day = (n: number) => new Date(Date.now() + 9 * 3600e3 - n * 86400e3).toISOString().slice(0, 10);

export function Orders() {
  const [q, setQ] = useQ(), { me } = useA(), tab = q('tab', 'orders');
  return <Page t="订单与退款" sub={tab === 'refunds' ? '客服申请，财务或运营审批；申请人不能自己审批' : '金额为日元，含税'}>
    <Tabs value={tab} onChange={(v) => setQ({ tab: v, page: null })} items={[['orders', '订单'], ['refunds', '退款']]} />
    {tab === 'refunds' ? <Refunds /> : <List me={me} q={q} setQ={setQ} />}
  </Page>;
}

function List({ me, q, setQ }: any) {
  const from = q('from', day(30)), to = q('to', day(0)), page = +q('page', '0'), key = qs({ q: q('q'), status: q('status'), from, to, page });
  const [text, setText] = useState(q('q')), [refund, setRefund] = useState<any>(null);
  return <>
    <form className="bar" onSubmit={(e) => { e.preventDefault(); setQ({ q: text.trim(), page: null }); }}>
      <input className="inp" type="date" aria-label="开始日期" value={from} max={to} onChange={(e) => setQ({ from: e.target.value, page: null })} /> 至 <input className="inp" type="date" aria-label="结束日期" value={to} min={from} onChange={(e) => setQ({ to: e.target.value, page: null })} />
      <select className="inp" aria-label="状态" value={q('status')} onChange={(e) => setQ({ status: e.target.value, page: null })}><option value="">全部状态</option>{Object.entries(OSTAT).map(([k, v]) => <option key={k} value={k}>{v[0]}</option>)}</select>
      <input className="inp" style={{ width: 230 }} type="search" value={text} onChange={(e) => setText(e.target.value)} placeholder="订单号或会员号（M-10001）" aria-label="订单号或会员号" /><button className="btn sec">查询</button>
      {can(me, 'finance', 'ops') && <a className="btn sec" style={{ marginLeft: 'auto' }} href={img('/orders/export' + qs({ from, to }))} download>导出 CSV</a>}
    </form>
    <Load f={() => api.get('/orders' + key)} deps={[key]}>{(d, reload) => <>
      <div className="qs"><div className="q"><div className="l">订单</div><div className="v">{d.total.toLocaleString()}</div></div><div className="q"><div className="l">实收（日元）</div><div className="v">{yen(d.paid - d.refunded)}</div></div><div className="q"><div className="l">付款合计（日元）</div><div className="v">{yen(d.paid)}</div></div><div className="q"><div className="l">退款合计（日元）</div><div className="v">{yen(d.refunded)}</div></div></div>
      <div className="card p0 tw">{d.items.length ? <table><thead><tr><th>订单号</th><th>会员</th><th>类型</th><th>商品</th><th className="r">金额</th><th>状态</th><th>付款方式</th><th>付款时间</th><th /></tr></thead><tbody>{d.items.map((o: any) => <tr key={o.id}><td className="nw">{o.no}{o.providerPaymentId && <div className="mu">{o.providerPaymentId}</div>}</td><td className="nw">{can(me, 'support', 'ops') ? <Link to={'/members/' + o.userId}>{o.memberNo}</Link> : o.memberNo}</td><td className="nw">{KIND[o.kind]}</td><td>{o.item}</td><td className="r">{yen(o.amount)}{o.refundedAmount > 0 && <div className="mu">已退 {yen(o.refundedAmount)}</div>}</td><td className="nw"><St m={OSTAT} v={o.status} />{o.failure && <div className="mu">{o.failure}</div>}</td><td>{o.methodLabel ?? '—'}</td><td className="nw">{o.paidAt ? mdhm(o.paidAt) : '—'}</td><td className="nw">{o.status === 'paid' && can(me, 'support') && <button className="link" onClick={() => setRefund(o)}>申请退款</button>}</td></tr>)}</tbody></table> : <Nothing>这段时间没有订单</Nothing>}</div>
      <Pager page={page} total={d.total} onPage={(p) => setQ({ page: p })} />
      {refund && <RefundAsk o={refund} onClose={() => setRefund(null)} done={reload} />}
    </>}</Load>
  </>;
}

export function RefundAsk({ o, onClose, done }: { o: any; onClose: () => void; done: () => Promise<void> }) {
  const max = o.amount - o.refundedAmount, [a, setA] = useState(String(max)), [why, setW] = useState(''), [rev, setR] = useState(true), [b, act] = useAct(), n = +a, bad = !Number.isInteger(n) || n < 1 || n > max;
  return <Sheet title="申请退款" onClose={onClose}>
    <KV k="订单">{o.no} · {o.item}</KV><KV k="可退金额">{yen(max)} 日元</KV>
    <div className="fld" style={{ marginTop: 12 }}><label className="lab" htmlFor="ra">退款金额（日元）<em>*</em></label><input id="ra" className="inp" inputMode="numeric" value={a} onChange={(e) => setA(e.target.value.replace(/\D/g, ''))} />{bad && <p className="help err">请输入 1 到 {yen(max)} 之间的整数</p>}</div>
    <div className="fld"><label className="lab" htmlFor="rw">原因<em>*</em></label><textarea id="rw" className="inp" rows={3} maxLength={500} value={why} onChange={(e) => setW(e.target.value)} /></div>
    <label className="ckl"><input type="checkbox" checked={rev} onChange={(e) => setR(e.target.checked)} />退款后收回这笔订单对应的会员权益</label>
    <div className="acts"><button className="btn sec" onClick={onClose}>取消</button><button className="btn pri" disabled={b || bad || !why.trim()} onClick={async () => { if (await act(async () => { await api.post(`/orders/${o.id}/refund`, { amount: n, reason: why.trim(), revoke: rev }); await done(); }, '已提交，等待财务审批')) onClose(); }}>提交申请</button></div>
  </Sheet>;
}

function Refunds() {
  const { me } = useA(), [, act] = useAct(), [x, setX] = useState<[any, string] | null>(null);
  return <Load<any[]> f={() => api.get('/refunds')}>{(l, reload) => {
    const send = (id: number, action: string, note?: string) => act(async () => { try { await api.post(`/refunds/${id}/decide`, { action, note }); } finally { await reload(); } }, action === 'approve' ? '已退款' : '已驳回');
    return <><div className="card p0 tw">{l.length ? <table><thead><tr><th>申请时间</th><th>订单</th><th>会员</th><th className="r">退款金额</th><th>原因</th><th>申请人</th><th>状态</th><th>审批</th></tr></thead><tbody>{l.map((r) => <tr key={r.id}><td className="nw">{mdhm(r.requestedAt)}</td><td>{r.no}<div className="mu">{r.item}</div></td><td className="nw">{r.memberNo}</td><td className="r">{yen(r.amount)}{r.amount < r.orderAmount && <div className="mu">订单 {yen(r.orderAmount)}</div>}</td><td style={{ maxWidth: 280 }}>{r.reason}<div className="mu">{r.revokeRights ? '收回会员权益' : '不收回会员权益'}</div></td><td className="nw">{r.requestedName ?? '系统'}</td><td className="nw"><St m={RSTAT} v={r.status} /></td>
      <td>{['requested', 'failed'].includes(r.status) ? can(me, 'finance', 'ops') ? r.requestedBy === me.id ? <span className="mu">申请人不能自己审批</span> : <div style={{ display: 'flex', gap: 12 }}><button className="link" onClick={() => setX([r, 'approve'])}>批准</button><button className="link d" onClick={() => setX([r, 'reject'])}>驳回</button></div> : <span className="mu">等财务审批</span> : <>{r.decidedName ?? '系统'}<div className="mu">{r.decidedAt && mdhm(r.decidedAt)} {r.decideNote}</div></>}</td></tr>)}</tbody></table> : <Nothing>没有退款申请</Nothing>}</div>
      {x?.[1] === 'approve' && <Confirm title={`退款 ${yen(x[0].amount)} 日元？`} text={`订单 ${x[0].no}。批准后立刻调用支付服务商退款，不能撤回。`} yes="批准退款" onYes={async () => { await send(x[0].id, 'approve'); setX(null); }} onClose={() => setX(null)} />}
      {x?.[1] === 'reject' && <Ask title="驳回退款申请" label="说明" yes="驳回" danger onYes={(v) => send(x[0].id, 'reject', v)} onClose={() => setX(null)} />}
    </>;
  }}</Load>;
}
