import { useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { api, img } from '../api';
import { ago, Card, KV, label, left, Load, md, mdhm, Nothing, Page, Tabs, Tag, useAct, useQ, Zoom, useA } from '../kit';

export const DECISION: Record<string, string> = { dismiss: '不成立', warn: '警告', restrict: '限制聊天 7 天', ban: '封禁账号' };
const Risk = ({ v }: { v: string }) => (v === 'high' ? <Tag c="r">高风险</Tag> : <Tag>一般</Tag>);
const STAT: Record<string, string> = { open: '待处理', working: '处理中', closed: '已处理', appealing: '申诉待复核', appeal_closed: '申诉已复核' };

export function Reports() {
  const [q, setQ] = useQ(), tab = q('tab', 'open'), nav = useNavigate();
  return <Page t="举报处理" sub="须在 24 小时内处理；高风险的排在最前面">
    <Load key={tab} f={() => api.get('/reports?tab=' + tab)} deps={[tab]}>{(d) => <>
      <Tabs value={tab} onChange={(v) => setQ({ tab: v })} items={[['open', '待处理', d.counts.open], ['appeal', '申诉复核', d.counts.appeal], ['closed', '已结束']]} />
      <div className="card p0 tw">{d.items.length ? <table><thead><tr><th>单号</th><th>风险</th><th>原因</th><th>被举报人</th><th>来源</th><th>提交时间</th><th>{tab === 'closed' ? '处理结果' : tab === 'appeal' ? '原处理' : '时限'}</th><th>状态</th></tr></thead><tbody>
        {d.items.map((r: any) => <tr key={r.id} className="go" onClick={() => nav('/reports/' + r.id)}><td className="nw"><Link to={'/reports/' + r.id}>{r.no}</Link></td><td><Risk v={r.risk} /></td><td>{label('reportReason', r.reason)}</td><td className="nw">{r.targetNo}</td><td>{r.source === 'system' ? '系统' : '会员'}</td><td className="nw">{mdhm(r.createdAt)}</td>
          <td className={'nw' + (tab === 'open' && Date.parse(r.dueAt) < Date.now() ? ' badt b' : '')}>{tab === 'open' ? left(r.dueAt) : DECISION[r.decision]}</td><td>{STAT[r.status]}</td></tr>)}
      </tbody></table> : <Nothing>{tab === 'closed' ? '还没有处理过的举报' : '没有待处理的单子'}</Nothing>}</div>
    </>}</Load>
  </Page>;
}

export function Report() {
  const { id } = useParams();
  return <Load key={id} f={() => api.get('/reports/' + id)} deps={[id]}>{(d, reload) => <Detail d={d} reload={reload} />}</Load>;
}

function Detail({ d, reload }: { d: any; reload: () => Promise<void> }) {
  const { me } = useA(), t = d.target, open = ['open', 'working'].includes(d.status), appeal = d.status === 'appealing', hits = d.excerpt.flatMap((m: any) => m.risk ?? []);
  return (
    <Page t={'举报单 ' + d.no} sub={<Link to="/reports">返回列表</Link>} e={<><Risk v={d.risk} />{open && <Tag c={Date.parse(d.dueAt) < Date.now() ? 'r' : 'a'}>{left(d.dueAt)}</Tag>}<span className="mu">{mdhm(d.createdAt)} 提交</span></>}>
      <div className="cols">
        <div style={{ flex: 1.45 }}>
          <Card t="举报内容">
            <KV k="举报人">{d.source === 'system' ? '系统自动' : d.reporterNo ? <Link to={'/members/' + d.reporterId}>{d.reporterNo}</Link> : '已注销'}</KV>
            <KV k="被举报人">{t ? <><Link to={'/members/' + t.id}>{t.no}</Link> {t.nickname}（{label('gender', t.gender)}，{t.age} 岁）· 注册 {t.days} 天 · {t.verified ? '年龄确认已通过' : '未完成年龄确认'}{t.restrict > 0 && <> <Tag c="a">限制中</Tag></>}{t.status === 'banned' && <> <Tag c="r">已封禁</Tag></>}</> : `${d.targetNo}（已注销）`}</KV>
            <KV k="原因">{label('reportReason', d.reason)}</KV>
            <KV k="补充说明">{d.detail || '没有填写'}</KV>
            <KV k="系统提示">{d.riskHits ? `最近 7 天有 ${d.riskHits} 条消息命中风险规则` : '最近 7 天没有命中风险规则'}{hits.length > 0 && <>；节选里有：{[...new Set(hits)].map((h: any) => <span key={h}> <Tag c="r">{h}</Tag></span>)}</>}</KV>
            {d.screenshots?.length > 0 && <div className="strip">{d.screenshots.map((_: any, i: number) => <Zoom key={i} src={img(`/reports/${d.id}/shots/${i}`)} alt={`截图 ${i + 1}`} style={{ width: 96, height: 140 }} />)}</div>}
            {t?.photos?.length > 0 && <><p className="mu" style={{ marginTop: 10 }}>被举报人的照片</p><div className="strip" style={{ marginTop: 2 }}>{t.photos.map((p: number) => <Zoom key={p} src={img('/photos/' + p)} alt="被举报人的照片" />)}</div></>}
          </Card>
          <Card t="聊天记录（节选）" e={<span className="mu">举报时最近 20 条，更早的看不到</span>}>
            {d.excerpt.length ? d.excerpt.map((m: any, i: number) => <div key={i} className={'ex' + (m.target ? ' t' : '')}><b>{m.target ? '被举报人' : '对方'}</b><span>{m.text} {(m.risk ?? []).map((r: string) => <Tag key={r} c="r">{r}</Tag>)}</span><span className="mu" style={{ flex: 'none' }}>{mdhm(m.at)}</span></div>) : <Nothing>没有聊天记录</Nothing>}
          </Card>
        </div>
        <div style={{ flex: 1 }}>
          <Card t="被举报人历史">{d.history.length ? <table className="in"><thead><tr><th>日期</th><th>原因</th><th>结果</th></tr></thead><tbody>{d.history.map((h: any) => <tr key={h.no}><td className="nw">{md(h.createdAt)}</td><td>{label('reportReason', h.reason)}</td><td>{h.decision ? DECISION[h.decision] : STAT[h.status]}</td></tr>)}</tbody></table> : <p className="mu">以前没有被举报过</p>}</Card>
          {open ? <Decide d={d} reload={reload} /> : <Card t="处理结果"><KV k="决定"><b>{DECISION[d.decision]}</b></KV><KV k="说明">{d.decisionNote}</KV><KV k="处理人">{d.decidedName} · {d.decidedAt && mdhm(d.decidedAt)}</KV></Card>}
          {d.appealAt && <Card t="申诉"><KV k="申诉内容">{d.appealText}</KV><KV k="提交时间">{mdhm(d.appealAt)}</KV>{d.appealResult && <><KV k="复核结果"><b>{d.appealResult === 'revoke' ? '撤销原处理' : '维持原处理'}</b></KV><KV k="复核说明">{d.appealNote}</KV><KV k="复核人">{d.appealName} · {mdhm(d.appealDecidedAt)}</KV></>}</Card>}
          {appeal && (d.decidedBy === me.id ? <Card t="申诉复核"><p className="mu">原处理是你做的，须由另一位审核员复核。</p></Card> : <Appeal d={d} reload={reload} />)}
        </div>
      </div>
    </Page>
  );
}

function Decide({ d, reload }: { d: any; reload: () => Promise<void> }) {
  const [x, setX] = useState(''), [note, setN] = useState(''), [block, setB] = useState(true), [peers, setP] = useState(true), [b, act] = useAct();
  const go = () => act(async () => { await api.post(`/reports/${d.id}/decide`, { decision: x, note: note.trim(), blockIds: x === 'ban' && block, notifyPeers: x === 'ban' && peers }); await reload(); }, '已提交');
  return <Card t="处理决定">
    {Object.entries(DECISION).map(([k, l]) => <label className="opt" key={k}><input type="radio" name="d" checked={x === k} onChange={() => setX(k)} />{l}</label>)}
    <label className="lab" htmlFor="dn" style={{ marginTop: 10 }}>处理说明<em>*</em><span className="o">{x === 'dismiss' ? '内部记录' : '会显示给被处理的会员'}</span></label>
    <textarea id="dn" className="inp" rows={3} maxLength={1000} value={note} onChange={(e) => setN(e.target.value)} placeholder="写明依据社区准则的哪一条" />
    {x === 'ban' && <><label className="ckl"><input type="checkbox" checked={block} onChange={(e) => setB(e.target.checked)} />同时禁止这个手机号、邮箱和设备再次注册</label><label className="ckl"><input type="checkbox" checked={peers} onChange={(e) => setP(e.target.checked)} />通知和对方聊过天的会员</label></>}
    <button className={'btn ' + (x === 'ban' ? 'danf' : 'pri')} style={{ width: '100%', marginTop: 12 }} disabled={b || !x || !note.trim()} onClick={go}>提交{d.source === 'member' ? '并通知举报人' : ''}</button>
    <p className="help">提交后不能修改，只能通过申诉复核更正。</p>
  </Card>;
}

function Appeal({ d, reload }: { d: any; reload: () => Promise<void> }) {
  const [note, setN] = useState(''), [b, act] = useAct();
  const go = (result: string) => act(async () => { await api.post(`/reports/${d.id}/appeal`, { result, note: note.trim() }); await reload(); }, '复核完成，已通知会员');
  return <Card t="申诉复核" e={<span className="mu">已等 {ago(d.appealAt)}</span>}>
    <label className="lab" htmlFor="an">复核说明<em>*</em><span className="o">会显示给会员</span></label><textarea id="an" className="inp" rows={3} maxLength={1000} value={note} onChange={(e) => setN(e.target.value)} />
    <div className="acts"><button className="btn sec" disabled={b || !note.trim()} onClick={() => go('uphold')}>维持原处理</button><button className="btn pri" disabled={b || !note.trim()} onClick={() => go('revoke')}>撤销原处理</button></div>
  </Card>;
}
