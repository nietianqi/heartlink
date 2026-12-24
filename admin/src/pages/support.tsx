import { useState } from 'react';
import { Link } from 'react-router-dom';
import { api } from '../api';
import { ago, Err, Loading, Nothing, Page, Talk, Tag, useAct, useEvery, useLoad, useQ } from '../kit';

export function Support() {
  const [q, setQ] = useQ(), [l, reload, e] = useLoad<any[]>(() => api.get('/support')), cur = +q('t') || l?.[0]?.id, t = l?.find((x) => x.id === cur);
  useEvery(20, reload);
  if (e && !l) return <Err e={e} retry={reload} />;
  if (!l) return <Loading />;
  return <Page t="客服消息" sub="须在 1 个工作日内回复；等得最久的排在最前面">
    {l.length === 0 ? <div className="card"><Nothing>还没有会员咨询</Nothing></div> : <div className="cols">
      <div className="card p0 queue" style={{ width: 280 }}>{l.map((x) => <button key={x.id} className={'it' + (x.id === cur ? ' on' : '')} onClick={() => setQ({ t: x.id })}><div><b>{x.nickname ?? x.memberNo}</b>{x.needsReplySince ? <Tag c="a">等 {ago(x.needsReplySince)}</Tag> : <span className="mu">已回复</span>}</div><span className="mu">{x.memberNo}{x.staff && ' · ' + x.staff + ' 跟进'}</span></button>)}</div>
      <div className="card p0" style={{ flex: 1, height: 'calc(100vh - 150px)', display: 'flex', flexDirection: 'column' }}>{t && <><div className="ct"><h3>{t.nickname ?? '未命名'} <span className="mu">{t.memberNo}</span></h3><div className="ce"><Link to={'/members/' + t.userId}>会员资料</Link></div></div><div style={{ flex: 1, minHeight: 0 }}><Thread key={cur} id={cur} name={t.nickname ?? '会员'} after={reload} /></div></>}</div>
    </div>}
  </Page>;
}
function Thread({ id, name, after }: { id: number; name: string; after: () => Promise<void> }) {
  const [m, reload, e] = useLoad<any[]>(() => api.get('/support/' + id), [id]), [, act] = useAct();
  useEvery(10, reload);
  if (e && !m) return <Err e={e} retry={reload} />;
  return m ? <Talk list={m} name={name} onSend={(text) => act(async () => { await api.post('/support/' + id, { text }); await Promise.all([reload(), after()]); })} /> : <Loading />;
}
