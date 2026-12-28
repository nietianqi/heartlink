import { useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { api } from '../api';
import { useApp } from '../ctx';
import { photo, when } from '../format';
import { Empty, Err, Head, Ico, Loading, Lock, useLoad } from '../ui';
import { useLike } from './discover';

/** L01 心动 */
export function LikesPage() {
  const { me } = useApp(), [q, setQ] = useSearchParams(), tab = q.get('tab') ?? 'got', [d, load, err] = useLoad(() => api.get('/likes?tab=' + tab), [tab, me.plan.tier, me.unread.likes]);
  const { like, sheet } = useLike(), [done, setDone] = useState<number[]>([]);
  const tabs: [string, string][] = [['got', '喜欢我的'], ['sent', '我喜欢的'], ['mutual', '互相喜欢'], ['visitors', '看过我']];
  const items = (d?.items ?? []).filter((x: any) => !done.includes(x.id));
  const skip = async (id: number) => { setDone([...done, id]); await api.post('/skips', { to: id }).catch(() => {}); };
  return (
    <div className="col mid">
      <Head title="心动" big />
      <div className="tabs" role="tablist">{tabs.map(([k, t]) => <button key={k} role="tab" aria-selected={tab === k} onClick={() => setQ(k === 'got' ? {} : { tab: k }, { replace: true })}>{t}{tab === k && d && !d.locked && d.count > 0 ? ' ' + d.count : k === 'got' && tab === k && d?.count > 0 ? ' ' + d.count : ''}</button>)}</div>
      {err ? <Err e={err} retry={load} /> : !d ? <Loading /> : d.locked ? <Locked tab={tab} d={d} /> : items.length === 0 ? (
        <Empty icon={tab === 'visitors' ? 'eye' : 'heart'} title={{ got: '还没有新的喜欢', sent: '你还没有喜欢别人', mutual: '还没有互相喜欢的人', visitors: '最近 30 天没有人看过你' }[tab]!}><p>{tab === 'got' || tab === 'visitors' ? '补充照片和自我介绍，会有更多人看到你。' : '去今日推荐看看吧。'}</p><Link className="btn sec" to={tab === 'got' || tab === 'visitors' ? '/me/edit' : '/'}>{tab === 'got' || tab === 'visitors' ? '完善资料' : '看今日推荐'}</Link></Empty>
      ) : (
        <div className="pad"><div className="grid">
          {items.map((c: any) => (
            <div key={c.id}>
              <Link className="gc" to={tab === 'mutual' && c.threadId ? '/chat/' + c.threadId : '/u/' + c.id}>
                <img src={photo(c.photos[0])} alt={c.name} loading="lazy" />
                {c.isSuper && <span className="vb sp"><Ico n="star" s={13} w={2.2} />超级喜欢</span>}
                <div className="ov"><b>{c.name} {c.age}</b><div>{c.city}{c.occupation && ' · ' + c.occupation}</div><div style={{ opacity: 0.85 }}>{when(c.at)}</div></div>
              </Link>
              {c.note && <div className="noteb" style={{ marginTop: 8 }}>{tab === 'sent' && <span className="xs" style={{ display: 'block', opacity: 0.8 }}>{c.noteStatus === 'pending' ? '附言正在审核' : c.noteStatus === 'rejected' ? '附言没有通过审核，对方看不到' : '你附的话'}</span>}{c.note}</div>}
              {tab === 'got' && <div className="two" style={{ marginTop: 8 }}><button className="btn sec s" onClick={() => skip(c.id)}>跳过</button><button className="btn lk2 s" onClick={async () => { if (await like(c)) setDone([...done, c.id]); }}>喜欢</button></div>}
            </div>
          ))}
        </div></div>
      )}
      {sheet}
    </div>
  );
}

function Locked({ tab, d }: { tab: string; d: any }) {
  if (tab === 'visitors') return <Empty icon="eye" title="看看谁对你感兴趣"><p>开通 VIP 后，可以看到最近 30 天谁看过你的资料。</p><Lock /><Link className="btn pri" to="/plans">开通 VIP</Link></Empty>;
  if (!d.count) return <Empty icon="heart" title="还没有新的喜欢"><p>补充照片和自我介绍，会有更多人看到你。</p><Link className="btn sec" to="/me/edit">完善资料</Link></Empty>;
  return (
    <div className="pad">
      <div className="paywrap">
        <div className="grid" aria-hidden="true">{d.items.map((x: any, i: number) => <div className="gc" key={i}><img src={'/api/likes/blur/' + x.blur} alt="" style={{ filter: 'blur(6px)' }} /></div>)}</div>
        <div className="paybox"><div><span style={{ color: 'var(--like)' }}><Ico n="heart" s={32} fill="#FBE3DC" /></span><h2>{d.count} 人喜欢了你</h2><p className="mu" style={{ margin: '4px 0 14px' }}>开通 VIP 查看是谁，直接喜欢回去就能配对</p><Link className="btn pri" to="/plans">开通 VIP</Link></div></div>
      </div>
      <div className="card soft sm" style={{ marginTop: 14 }}>普通会员在今日推荐里遇到他们时，资料卡上会出现“喜欢了你”标记。</div>
    </div>
  );
}
