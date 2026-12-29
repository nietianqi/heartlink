import { useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { api, img, qs } from '../api';
import { Ask, can, Card, Chips, KV, label, Load, md, mdhm, Nothing, Page, Pager, PSTAT, Sheet, St, Tag, useA, useAct, useQ, USTAT, who, ymd, yen, Zoom } from '../kit';
import { DECISION } from './reports';
import { OSTAT, RefundAsk } from './orders';

export function Members() {
  const [q, setQ] = useQ(), nav = useNavigate(), page = +q('page', '0'), key = qs({ q: q('q'), status: q('status'), page });
  return <Page t="会员管理" sub={q('q') && <>搜索“{q('q')}” <button className="link" onClick={() => setQ({ q: null, page: null })}>清除</button></>}>
    <div className="bar"><Chips items={[['', '全部'], ['verified', '认证会员'], ['onboarding', '注册中'], ['waitlist', '候补'], ['restricted', '限制中'], ['banned', '已封禁'], ['disabled', '已停用'], ['deleting', '注销中']]} value={q('status')} onChange={(v) => setQ({ status: v, page: null })} /></div>
    <Load f={() => api.get('/members' + key)} deps={[key]}>{(d) => <>
      <div className="card p0 tw">{d.items.length ? <table><thead><tr><th>会员号</th><th>昵称</th><th>概况</th><th>状态</th><th>资料</th><th>年龄确认</th><th>注册</th><th>最近活动</th></tr></thead><tbody>
        {d.items.map((u: any) => <tr key={u.id} className="go" onClick={() => nav('/members/' + u.id)}><td className="nw"><Link to={'/members/' + u.id}>{u.memberNo}</Link></td><td>{u.nickname ?? <span className="mu">待审核</span>}</td><td className="nw">{who(u) || '—'}</td><td className="nw"><St m={USTAT} v={u.status} />{u.restrictLevel > 0 && (!u.restrictUntil || Date.parse(u.restrictUntil) > Date.now()) && <> <Tag c="a">限制中</Tag></>}{u.paused && <> <Tag>已暂停</Tag></>}</td><td><St m={PSTAT} v={u.profileStatus} /></td><td><St m={PSTAT} v={u.ageStatus} /></td><td className="nw">{md(u.createdAt)}</td><td className="nw">{u.lastActiveAt ? mdhm(u.lastActiveAt) : '—'}</td></tr>)}
      </tbody></table> : <Nothing>没有找到会员。手机号和邮箱须输入完整。</Nothing>}</div>
      <Pager page={page} total={d.total} onPage={(p) => setQ({ page: p })} />
    </>}</Load>
  </Page>;
}

const INFO: [string, string, string?][] = [['height', '身高'], ['education', '学历', 'education'], ['income', '年收入', 'income'], ['marriage', '婚史', 'marriage'], ['hasChildren', '子女', 'hasChildren'], ['yearsInJapan', '在日年数'], ['stayPlan', '在留打算', 'stayPlan'], ['japanese', '日语水平', 'japanese'], ['hometown', '家乡'], ['smoking', '吸烟', 'smoking'], ['drinking', '饮酒', 'drinking'], ['marryWhen', '结婚时间', 'marryWhen'], ['acceptChildren', '对方有子女', 'acceptChildren']];
const SUB: Record<string, string> = { active: '生效中', grace: '扣款失败，宽限中', ended: '已结束', pending: '待付款', refunded: '已退款' };
const flat = (o: any) => Object.entries(o ?? {}).filter(([, v]) => v !== null && v !== '' && v !== false).map(([k, v]) => `${({ note: '说明', reason: '理由', blockIds: '禁止再注册', notifyPeers: '通知聊过的会员', before: '改前', after: '改后', gender: '性别', birthDate: '出生日期' } as any)[k] ?? k}：${v === true ? '是' : typeof v === 'object' ? JSON.stringify(v) : v}`).join('；');

export function MemberDetail() {
  const { id } = useParams();
  return <Load key={id} f={() => api.get('/members/' + id)} deps={[id]}>{(d, reload) => <Detail d={d} reload={reload} />}</Load>;
}
function Detail({ d, reload }: { d: any; reload: () => Promise<void> }) {
  const { me } = useA(), [, act] = useAct(), [ask, setAsk] = useState<string | null>(null), [contact, setC] = useState<any>(null), [refund, setRefund] = useState<any>(null), p = d.profile;
  const limited = d.restrict > 0 && (!d.restrictUntil || Date.parse(d.restrictUntil) > Date.now()), gone = ['deleted', 'deleting'].includes(d.status);
  const doit = (action: string, ok: string) => async (note: string) => act(async () => { await api.post(`/members/${d.id}/action`, { action, note, blockIds: action === 'ban', notifyPeers: action === 'ban' }); await reload(); }, ok);
  return (
    <Page t={<>{p?.nickname ?? '未命名'} <span className="mu" style={{ fontSize: 15 }}>{d.no}</span></>} sub={<><St m={USTAT} v={d.status} /> {limited && <Tag c="a">限制中</Tag>} {d.paused && <Tag>已暂停资料</Tag>} {d.steady && <Tag c="g">认真交往中</Tag>} {d.plan !== 'FREE' && <Tag c="p">{d.plan}</Tag>}</>}
      e={can(me, 'reviewer') && !gone && <>
        {limited ? <button className="btn sec s" onClick={() => setAsk('unrestrict')}>解除限制</button> : d.status === 'open' && <button className="btn sec s" onClick={() => setAsk('restrict')}>限制 7 天</button>}
        {d.status === 'open' && <button className="btn sec s" onClick={() => setAsk('reset')}>重置资料</button>}
        {!['banned', 'disabled'].includes(d.status) && <button className="btn dan s" onClick={() => setAsk('ban')}>封禁</button>}
      </>}>
      <div className="cols">
        <div style={{ flex: 1.3 }}>
          <Card t="资料" e={<St m={PSTAT} v={d.profileStatus} />}>
            {d.photos.length > 0 && can(me, 'reviewer') && <div className="strip" style={{ marginBottom: 10 }}>{d.photos.map((x: any) => <Zoom key={x.id} src={img('/photos/' + x.id)} alt={'照片（' + PSTAT[x.status]?.[0] + '）'} style={{ width: 84, height: 104 }} />)}</div>}
            {p?.bio && <p style={{ marginBottom: 10, whiteSpace: 'pre-wrap' }}>{p.bio}</p>}
            <div className="g2"><KV k="概况">{who(d) || '—'}</KV><KV k="出生日期">{d.birthDate ? ymd(d.birthDate) : '—'}</KV><KV k="职业">{p?.occupation}</KV>{INFO.map(([k, l, g]) => <KV key={k} k={l}>{p?.[k] == null ? '—' : g ? label(g, p[k]) : k === 'height' ? p[k] + ' cm' : k === 'yearsInJapan' ? p[k] + ' 年' : p[k]}</KV>)}<KV k="资料完整度">{p?.completeness ?? 0}%</KV></div>
            {p?.idealNote && <KV k="理想对象">{p.idealNote}</KV>}{p?.tags?.length > 0 && <KV k="兴趣">{p.tags.join('、')}</KV>}
          </Card>
          {can(me, 'support', 'ops', 'finance') && <Card t="订单" cls="p0">{d.orders.length ? <div className="tw"><table><thead><tr><th>订单号</th><th>商品</th><th className="r">金额</th><th>状态</th><th>时间</th><th /></tr></thead><tbody>{d.orders.map((o: any) => <tr key={o.id}><td className="nw">{o.no}</td><td>{o.item}</td><td className="r">{yen(o.amount)}{o.refundedAmount > 0 && <div className="mu">已退 {yen(o.refundedAmount)}</div>}</td><td><St m={OSTAT} v={o.status} /></td><td className="nw">{mdhm(o.paidAt ?? o.createdAt)}</td><td className="nw">{o.status === 'paid' && can(me, 'support') && <button className="link" onClick={() => setRefund(o)}>申请退款</button>}</td></tr>)}</tbody></table></div> : <Nothing>没有订单</Nothing>}</Card>}
          <Card t="操作记录" cls="p0">{d.logs.length ? <div className="tw"><table><thead><tr><th>时间</th><th>操作人</th><th>操作</th><th>内容</th></tr></thead><tbody>{d.logs.map((l: any, i: number) => <tr key={i}><td className="nw">{mdhm(l.createdAt)}</td><td className="nw">{l.staffName ?? '系统'}</td><td className="nw">{l.action}</td><td>{flat(l.detail)}</td></tr>)}</tbody></table></div> : <Nothing>没有操作记录</Nothing>}</Card>
        </div>
        <div style={{ flex: 1 }}>
          <Card t="账号">
            <KV k="手机号">{contact?.phone ?? d.phone ?? '—'}</KV><KV k="邮箱">{contact ? contact.email ?? '未绑定' : d.email ?? '未绑定'}</KV>
            {!contact && !gone && <p style={{ margin: '4px 0 8px' }}><button className="link" onClick={() => setAsk('contact')}>查看完整联系方式</button></p>}
            <KV k="注册时间">{mdhm(d.createdAt)}</KV><KV k="最近活动">{d.lastActiveAt ? mdhm(d.lastActiveAt) : '—'}</KV><KV k="成为认证会员">{d.verifiedAt ? mdhm(d.verifiedAt) : '还没有'}</KV>
            {limited && <KV k="限制原因">{d.restrictReason}{d.restrictUntil && <>（到 {mdhm(d.restrictUntil)}）</>}</KV>}
          </Card>
          <Card t="认证" e={can(me, 'support') && d.ageStatus !== 'approved' && d.gender && !gone && <button className="link" onClick={() => setAsk('correct')}>更正性别、生日</button>}>
            <KV k="年龄确认"><St m={PSTAT} v={d.ageStatus} /></KV>{d.badges.length > 0 && <KV k="标记">{d.badges.join('、')}</KV>}
            {d.certs.map((c: any, i: number) => <KV key={'c' + i} k={label('certKind', c.kind)}>{PSTAT[c.status]?.[0] ?? '已作废'}{c.issuedOn && ' · ' + ymd(c.issuedOn) + '开具'}{c.reason && '：' + c.reason}{c.decidedAt && <span className="mu"> {md(c.decidedAt)}</span>}</KV>)}
            {d.ageChecks.map((a: any, i: number) => <KV key={i} k={'第 ' + a.attempt + ' 次'}>{label('docType', a.docType)} · {PSTAT[a.status]?.[0]}{a.reason && '：' + a.reason}{a.decidedAt && <span className="mu"> {md(a.decidedAt)}</span>}</KV>)}
          </Card>
          <Card t="会员订阅">{d.subscriptions.length ? d.subscriptions.map((s: any, i: number) => <KV key={i} k={s.plan === 'MM' ? '红娘服务' : s.plan}>{SUB[s.status]} · 到 {md(s.periodEnd)}{s.status === 'active' && (s.autoRenew ? '，自动续费' : '，不续费')}</KV>) : <p className="mu">{can(me, 'support', 'ops', 'finance') ? '没有订阅' : '当前 ' + (d.plan === 'FREE' ? '普通会员' : d.plan)}</p>}</Card>
          {can(me, 'reviewer') && <Card t="被举报记录">{d.reports.length ? d.reports.map((r: any) => <KV key={r.id} k={md(r.createdAt)}><Link to={'/reports/' + r.id}>{r.no}</Link> {label('reportReason', r.reason)} · {r.decision ? DECISION[r.decision] : '待处理'}</KV>) : <p className="mu">没有被举报过</p>}</Card>}
        </div>
      </div>
      {ask === 'contact' && <Ask title="查看完整联系方式" text="查看理由会记入操作日志。" label="查看理由" min={5} max={200} rows={2} yes="查看" onYes={async (v) => act(async () => setC(await api.post(`/members/${d.id}/contact`, { reason: v })))} onClose={() => setAsk(null)} />}
      {ask === 'restrict' && <Ask title="限制聊天 7 天" label="原因（会显示给会员）" yes="限制 7 天" danger onYes={doit('restrict', '已限制')} onClose={() => setAsk(null)} />}
      {ask === 'unrestrict' && <Ask title="解除限制" label="原因" yes="解除限制" onYes={doit('unrestrict', '已解除限制')} onClose={() => setAsk(null)} />}
      {ask === 'reset' && <Ask title="重置资料" text="会清空昵称、职业、自我介绍等文字，会员须重新填写并审核。照片不受影响。" label="原因（会显示给会员）" yes="重置资料" danger onYes={doit('reset', '已重置资料')} onClose={() => setAsk(null)} />}
      {ask === 'ban' && <Ask title={'封禁 ' + d.no} text="账号会立刻停用，自动续费停止；同时禁止这个手机号、邮箱和设备再次注册，并通知和对方聊过天的会员。会员可以在 7 天内申诉一次。" label="原因（会显示给会员）" yes="封禁账号" danger onYes={doit('ban', '已封禁')} onClose={() => setAsk(null)} />}
      {ask === 'correct' && <Correct d={d} reload={reload} onClose={() => setAsk(null)} />}
      {refund && <RefundAsk o={refund} onClose={() => setRefund(null)} done={reload} />}
    </Page>
  );
}
function Correct({ d, reload, onClose }: { d: any; reload: () => Promise<void>; onClose: () => void }) {
  const [g, setG] = useState(d.gender), [b, setB] = useState(d.birthDate), [why, setW] = useState(''), [busy, act] = useAct();
  return <Sheet title="更正性别、出生日期" onClose={onClose}>
    <p className="mu" style={{ marginBottom: 10 }}>会员注册后不能自己修改这两项，只能由客服核实后更正。</p>
    <div className="fld"><span className="lab">性别</span><Chips group="gender" value={g} onChange={setG} /></div>
    <div className="fld"><label className="lab" htmlFor="cb">出生日期</label><input id="cb" type="date" className="inp" value={b} onChange={(e) => setB(e.target.value)} /></div>
    <div className="fld"><label className="lab" htmlFor="cw">理由<em>*</em></label><input id="cw" className="inp" maxLength={200} value={why} onChange={(e) => setW(e.target.value)} /></div>
    <div className="acts"><button className="btn sec" onClick={onClose}>取消</button><button className="btn pri" disabled={busy || !b || !why.trim()} onClick={async () => { if (await act(async () => { await api.post(`/members/${d.id}/correct`, { gender: g, birthDate: b, reason: why.trim() }); await reload(); }, '已更正')) onClose(); }}>保存</button></div>
  </Sheet>;
}
