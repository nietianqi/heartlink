import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { api } from '../api';
import { useApp } from '../ctx';
import { ymd } from '../format';
import { Confirm, Empty, Err, Field, Head, Ico, Loading, Sheet, useBusy, useLoad } from '../ui';

export interface SteadyState { state: 'none' | 'mine' | 'asked' | 'on'; days: number | null; ready: boolean; others: number }

/** 提出或同意认真交往：说清楚会有什么变化，再问要不要结束和其他人的对话。 */
export function SteadySheet({ id, name, s, onClose, onDone }: { id: number; name: string; s: SteadyState; onClose: () => void; onDone: () => Promise<void> }) {
  const { fail, toast, reload } = useApp(), [clear, setClear] = useState(false), [b, run] = useBusy(), yes = s.state === 'asked';
  const go = () => run(async () => {
    try { await api.post(`/threads/${id}/steady`, { action: yes ? 'yes' : 'ask', clear }); toast(yes ? '你们开始认真交往了' : '已告诉对方，等对方回复'); onClose(); await onDone(); await reload(); } catch (e) { fail(e); }
  });
  return (
    <Sheet title={`和${name}确定认真交往？`} onClose={onClose}>
      {!s.ready ? <><p className="mu" style={{ fontSize: 14, margin: '6px 0 18px' }}>先互相聊几句，见过面、觉得合适了再确定也不晚。</p><button className="btn pri" onClick={onClose}>知道了</button></> : <>
        <ul className="dots2">
          {!yes && <li>对方同意以后才开始，对方也可以说想再了解一段时间</li>}
          <li>交往期间，双方都不会出现在推荐里，也不能再喜欢别人</li>
          <li>任何一方都可以随时结束，推荐会马上恢复</li>
        </ul>
        {s.others > 0 && <label className="chk" style={{ margin: '4px 0 14px' }}><input type="checkbox" checked={clear} onChange={(e) => setClear(e.target.checked)} /><span>确定以后，结束我和其他 {s.others} 个人的对话<span className="mu xs" style={{ display: 'block' }}>对方只会看到“已不可联系”，约好的见面也会取消。不能恢复。</span></span></label>}
        <div className="stack6"><button className="btn pri" disabled={b} onClick={go}>{yes ? '同意，认真交往' : '告诉对方'}</button><button className="btn txt" onClick={onClose}>再想想</button></div>
      </>}
    </Sheet>
  );
}

export function EndSteady({ name, onClose, onDone }: { name: string; onClose: () => void; onDone: () => Promise<unknown> }) {
  const { fail, toast, reload } = useApp();
  return <Confirm title="结束认真交往？" danger yes="结束" no="不结束" onClose={onClose} text={`建议先当面或在聊天里和对方说清楚。结束后会通知${name}，双方的资料重新开始展示，推荐也会恢复。对话会保留；写过的故事会一起撤下。`}
    onYes={async () => { try { await api.post('/steady/end'); toast('已结束，推荐恢复了'); onClose(); await reload(); await onDone(); } catch (e) { fail(e); onClose(); } }} />;
}

/** 聊天页顶部：对方提出时请我回复；交往中显示第几天。 */
export function SteadyBar({ id, s, name, onChange }: { id: number; s: SteadyState; name: string; onChange: () => Promise<void> }) {
  const { fail, pub } = useApp(), [b, run] = useBusy(), [m, setM] = useState<'' | 'yes' | 'end'>('');
  const act = (action: string) => run(async () => { try { await api.post(`/threads/${id}/steady`, { action }); } catch (e) { fail(e); } await onChange(); });
  return <>
    {s.state === 'asked' && <div className="meet card2"><Ico n="heart" s={18} /><div className="tx"><b>{name}想和你确定认真交往</b><div className="mu xs">不着急，想好了再回复</div></div><div className="ops"><button className="btn sec s" disabled={b} onClick={() => act('no')}>想再了解一下</button><button className="btn pri s" onClick={() => setM('yes')}>同意</button></div></div>}
    {s.state === 'mine' && <div className="meet"><Ico n="heart" s={18} /><span className="tx">已提出认真交往，等{name}回复</span><button className="link sm" disabled={b} onClick={() => act('cancel')}>收回</button></div>}
    {s.state === 'on' && <div className="meet on"><Ico n="heart" s={18} fill="currentColor" /><span className="tx">正在认真交往 · 第 {s.days} 天</span>{pub.stories.enabled && <Link className="link sm" to="/story">我们的故事</Link>}<button className="link sm mu" onClick={() => setM('end')}>结束</button></div>}
    {m === 'yes' && <SteadySheet id={id} name={name} s={s} onClose={() => setM('')} onDone={onChange} />}
    {m === 'end' && <EndSteady name={name} onClose={() => setM('')} onDone={onChange} />}
  </>;
}

/** 首页：交往期间代替推荐。 */
export function SteadyHome({ s, onChange }: { s: { threadId: number; name: string; days: number; gone: boolean }; onChange: () => Promise<unknown> }) {
  const { me, pub } = useApp(), [end, setEnd] = useState(false);
  return (
    <Empty icon="heart" title={`你和${s.name}正在认真交往`}>
      <p>今天是第 {s.days} 天。交往期间不推荐新的人，你的资料也不会出现在别人的推荐里。</p>
      {s.gone && <p className="mu sm">{s.name}已经申请注销账号。你的资料会保持不展示，想重新认识人时再恢复。</p>}
      {!s.gone && <Link className="btn pri" to={'/chat/' + s.threadId}>去聊天</Link>}
      {pub.stories.enabled && <Link className="btn sec" to="/story">我们的故事</Link>}
      {me.plan.autoRenew && <Link className="btn txt" to="/membership">会员还在自动续费，去看看要不要取消</Link>}
      <button className="btn txt" onClick={() => setEnd(true)}>结束交往，恢复推荐</button>
      {end && <EndSteady name={s.name} onClose={() => setEnd(false)} onDone={onChange} />}
    </Empty>
  );
}

const ST: Record<string, [string, string, string]> = {
  asking: ['等对方同意', 'a', '对方看过并同意以后，再由工作人员确认，然后公开。'], pending: ['审核中', 'a', '你们都同意了。工作人员确认后公开，结果会通知你们。'],
  rejected: ['需要修改', 'd', ''], published: ['已公开', 'g', ''],
};

/** 我们的故事：写、请对方同意、撤下。 */
export function StoryPage() {
  const { fail, toast } = useApp(), [d, load, err, set] = useLoad(() => api.get('/story')), [b, run] = useBusy(), [ed, setEd] = useState(false), [off, setOff] = useState(false);
  const [f, setF] = useState({ names: '', title: '', body: '', showPref: true, agree: false }), s = d?.story;
  useEffect(() => { if (s?.mine) setF({ names: s.names, title: s.title, body: s.body, showPref: !!s.pref, agree: false }); }, [s?.id]); // eslint-disable-line
  if (err) return <div className="col"><Head title="我们的故事" back /><Err e={err} retry={load} /></div>;
  if (!d) return <Loading />;
  const save = () => run(async () => { try { set(await api.post('/story', f)); setEd(false); toast('已发给对方，等对方同意'); } catch (e) { fail(e); } });
  const reply = (yes: boolean) => run(async () => { try { set(await api.post(`/story/${s.id}/reply`, { yes })); toast(yes ? '已同意，审核后公开' : '已告诉对方，不会公开'); } catch (e) { fail(e); } });
  const n = f.body.trim().length, form = d.can && (!s || ed);
  return (
    <div className="col mid">
      <Head title="我们的故事" back />
      <div className="pad" style={{ maxWidth: 640 }}>
        {!s && !d.can && <Empty icon="edit" title={d.steady ? '再过一段时间来写吧' : '确定认真交往以后可以写'}><p>{d.steady ? `从 ${ymd(d.from)} 起可以写下你们的经过。` : '两个人在聊天里确定认真交往、满一段时间后，可以把认识的经过写下来，给还在找的人一点信心。'}</p><Link className="btn sec" to="/">返回</Link></Empty>}
        {s && !form && <>
          <div className="card">
            <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}><h2 style={{ flex: 1 }}>{s.title}</h2><span className={'st ' + ST[s.status][1]}>{s.status === 'asking' && !s.mine ? '等你同意' : ST[s.status][0]}</span></div>
            <p className="mu sm" style={{ margin: '2px 0 10px' }}>{[s.names, s.pref].filter(Boolean).join(' · ')}</p>
            <p style={{ whiteSpace: 'pre-wrap' }}>{s.body}</p>
          </div>
          {s.status === 'rejected' && <div className="ban red" style={{ margin: '12px 0' }}><Ico n="warn" s={18} />{s.reason}</div>}
          {s.status === 'asking' && !s.mine ? <>
            <p className="mu sm" style={{ margin: '14px 0' }}>{d.peer}写了这篇故事。你同意并通过审核后，会显示在 HeartLink 的公开网站上，任何人都能看到。不显示你们的照片和昵称，以后可以随时撤下。</p>
            <div className="two"><button className="btn sec" disabled={b} onClick={() => reply(false)}>不想公开</button><button className="btn pri" disabled={b} onClick={() => reply(true)}>同意公开</button></div>
          </> : <>
            {ST[s.status][2] && <p className="mu sm" style={{ margin: '14px 0' }}>{ST[s.status][2]}</p>}
            {s.status === 'published' && <p className="mu sm" style={{ margin: '14px 0' }}>{ymd(s.publishedAt)} 公开。<a href="/stories" target="_blank" rel="noreferrer">看公开页面</a></p>}
            <div className="two">{s.mine && d.can && <button className="btn sec" onClick={() => setEd(true)}>修改</button>}<button className="btn danf" onClick={() => setOff(true)}>{s.status === 'published' ? '撤下' : '不公开了'}</button></div>
            {s.mine && s.status === 'published' && d.can && <p className="mu xs" style={{ marginTop: 10 }}>修改后要对方重新同意、重新审核，这段时间不会显示。</p>}
          </>}
        </>}
        {form && <form onSubmit={(e) => { e.preventDefault(); save(); }}>
          <p className="mu" style={{ marginBottom: 14 }}>写下你们怎么认识、怎么决定在一起。对方同意、工作人员确认后，会公开在 HeartLink 网站上。没有报酬，也不会影响你们的会员权益。</p>
          <Field label="怎么称呼你们" req hint="不要写真名" htmlFor="sn"><input id="sn" className="inp" maxLength={20} placeholder="例如：L 和 M" value={f.names} onChange={(e) => setF({ ...f, names: e.target.value })} /></Field>
          <Field label="标题" req htmlFor="st"><input id="st" className="inp" maxLength={30} placeholder="例如：第三次见面，我们聊到了以后" value={f.title} onChange={(e) => setF({ ...f, title: e.target.value })} /></Field>
          <Field label="故事" req value={`${n}/1000`} hint="至少 60 字" htmlFor="sb"><textarea id="sb" className="inp" style={{ minHeight: 220 }} maxLength={1000} placeholder="可以写：第一次聊了什么、见面去了哪里、什么时候觉得合适" value={f.body} onChange={(e) => setF({ ...f, body: e.target.value })} /></Field>
          <label className="chk" style={{ margin: '4px 0 10px' }}><input type="checkbox" checked={f.showPref} onChange={(e) => setF({ ...f, showPref: e.target.checked })} /><span>显示居住的都道府县（{d.pref}）</span></label>
          <label className="chk" style={{ margin: '0 0 16px' }}><input type="checkbox" checked={f.agree} onChange={(e) => setF({ ...f, agree: e.target.checked })} /><span>内容是真实的，我同意公开。注销账号以后故事会保留，想撤下时可以联系客服。</span></label>
          <div className="two">{ed && <button type="button" className="btn sec" onClick={() => setEd(false)}>取消</button>}<button className="btn pri" disabled={b || !f.names.trim() || !f.title.trim() || n < 60 || !f.agree}>发给{d.peer}看</button></div>
        </form>}
      </div>
      {off && <Confirm title={s.status === 'published' ? '撤下这篇故事？' : '不公开这篇故事？'} text="会马上从公开页面消失，对方会收到通知。以后可以重新写。" yes={s.status === 'published' ? '撤下' : '不公开'} danger onClose={() => setOff(false)} onYes={async () => { try { set(await api.post(`/story/${s.id}/withdraw`)); toast('已撤下'); } catch (e) { fail(e); } setOff(false); }} />}
    </div>
  );
}
