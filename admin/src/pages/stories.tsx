import { useState } from 'react';
import { Link } from 'react-router-dom';
import { api } from '../api';
import { Ask, Card, Load, mdhm, Nothing, Page, Tag, useAct, ymd } from '../kit';

const SST: Record<string, [string, 'g' | 'a' | 'r' | '']> = { pending: ['待审核', 'a'], asking: ['等对方同意', ''], declined: ['对方不同意', ''], rejected: ['已退回', 'r'], published: ['已公开', 'g'], withdrawn: ['已撤下', ''] };

/** B11 幸福故事：只能公开、退回或撤下，不能改会员写的内容。 */
export function Stories() {
  const [ask, setAsk] = useState<{ id: number; off: boolean } | null>(null), [b, act] = useAct();
  return <Load f={() => api.get('/stories')}>{(d, _, set) => {
    const go = (id: number, action: string, ok: string, reason?: string) => act(async () => set(await api.post(`/stories/${id}/decide`, { action, reason })), ok);
    return <Page t="幸福故事" sub={d.enabled ? '会员自己写的经过，双方都同意后才到这里。请检查有没有真名、公司名、联系方式和夸大的内容；不能替会员修改。' : <>会员端已关闭，在<Link to="/config?tab=service">内容与配置</Link>里打开</>}>
      {d.items.length ? <div className="gridc">{d.items.map((s: any) => <section key={s.id} className="card">
        <div className="ct" style={{ margin: 0 }}><h3 style={{ fontSize: 15 }}>{s.title}</h3>{s.lang === 'ja' && <Tag>日文</Tag>}<div className="ce"><Tag c={SST[s.status][1]}>{SST[s.status][0]}</Tag></div></div>
        <p className="mu">{[s.names, s.pref].filter(Boolean).join(' · ')}</p>
        <p style={{ whiteSpace: 'pre-wrap' }}>{s.body}</p>
        <p className="mu">写的人 {s.authorNo ?? '已注销'}，对方 {s.partnerNo ?? '已注销'}{s.metOn && `，${ymd(s.metOn)} 配对`}{s.steadyDays != null && `，认真交往 ${s.steadyDays} 天${s.steadyEndAt ? '（已结束）' : ''}`}</p>
        <p className="mu">{s.partnerOkAt ? `双方同意：${mdhm(s.authorOkAt)}、${mdhm(s.partnerOkAt)}` : '对方还没有同意'}{s.publishedAt && s.status === 'published' && `；公开：${mdhm(s.publishedAt)}`}</p>
        {s.reason && s.status !== 'published' && <p className="mu">说明：{s.reason}</p>}
        {s.status === 'pending' && <div className="acts"><button className="btn sec s" disabled={b} onClick={() => setAsk({ id: s.id, off: false })}>退回修改</button><button className="btn pri s" disabled={b} onClick={() => go(s.id, 'publish', '已公开')}>公开</button></div>}
        {s.status === 'published' && <div className="acts"><button className="btn sec s" disabled={b} onClick={() => setAsk({ id: s.id, off: true })}>撤下</button></div>}
      </section>)}</div> : <Card><Nothing>还没有会员写的故事。没有公开的故事时，官网不会出现这个页面。</Nothing></Card>}
      {ask && <Ask title={ask.off ? '撤下这篇故事' : '退回给本人修改'} label={ask.off ? '撤下的理由（只记在后台）' : '需要改什么（会显示给写的人）'} yes={ask.off ? '撤下' : '退回'} danger={ask.off} max={200} onClose={() => setAsk(null)}
        onYes={async (t: string) => { const ok = await go(ask.id, ask.off ? 'off' : 'reject', ask.off ? '已撤下' : '已退回', t); if (ok) setAsk(null); return ok; }} />}
    </Page>;
  }}</Load>;
}
