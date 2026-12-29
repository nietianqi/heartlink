import { Fragment, useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { Link, Navigate, useLocation, useNavigate, useParams } from 'react-router-dom';
import { api, ApiError } from '../api';
import { useApp } from '../ctx';
import { md, stamp, when } from '../format';
import { Avatar, Confirm, Empty, Err, Head, Ico, Loading, useBusy, useLoad } from '../ui';
import { MeetBar } from './dates';
import { SteadyBar, SteadySheet } from './steady';
import { AgeGuide, PaySheet, ReportSheet, SafetyMenu } from './discover';

export function SupportPage() {
  const { fail } = useApp(), [id, setId] = useState(0);
  useEffect(() => { api.post('/support').then((r) => setId(r.threadId)).catch(fail); }, [fail]);
  return id ? <Navigate to={'/chat/' + id} replace /> : <Loading />;
}

/** 手机：列表和聊天各一页；电脑：左右两栏。 */
export function ChatPage() {
  const id = +(useParams().id ?? 0), [pc, setPc] = useState(() => matchMedia('(min-width:1024px)').matches);
  useEffect(() => { const m = matchMedia('(min-width:1024px)'), f = () => setPc(m.matches); m.addEventListener('change', f); return () => m.removeEventListener('change', f); }, []);
  if (!pc) return id ? <Room key={id} id={id} /> : <div className="col"><Head title="消息" big /><List /></div>;
  return <div className="col wide chatw" style={{ maxWidth: 'none' }}><div className="split"><div className="lst"><h1 style={{ fontSize: 18, padding: '18px 16px 8px' }}>消息</h1><List cur={id} /></div><div className="room">{id ? <Room key={id} id={id} pc /> : <Empty icon="chat" title="选择一个对话" />}</div></div></div>;
}

const who = (t: any) => (t.kind === 'match' ? t.peer?.name ?? '会员' : t.kind === 'mm' ? 'HeartLink 红娘' + (t.staff ? ' · ' + t.staff : '') : 'HeartLink 客服');

function List({ cur }: { cur?: number }) {
  const { me, on, toast, fail } = useApp(), [d, load, err] = useLoad(() => api.get('/threads')), nav = useNavigate(), [guide, setGuide] = useState(false), [ask, setAsk] = useState<any>(null);
  useEffect(() => on((e) => { if (['msg', 'read', 'threads', 'open'].includes(e.t)) load(); }), [on]); // eslint-disable-line
  if (err) return <Err e={err} retry={load} />;
  if (!d) return <Loading />;
  if (!d.fresh.length && !d.list.length) return <Empty icon="chat" title="还没有对话"><p>{me.verified ? '互相喜欢后就可以在这里聊天。' : '完成年龄确认后，和互相喜欢的人聊天。'}</p>{me.verified ? <Link className="btn pri" to="/">看今日推荐</Link> : <button className="btn pri" onClick={() => setGuide(true)}>了解年龄确认</button>}{guide && <AgeGuide onClose={() => setGuide(false)} />}</Empty>;
  const del = async (id: number) => { try { await api.del('/threads/' + id); toast('已删除，对方那边不受影响'); if (cur === id) nav('/chat'); load(); } catch (e) { fail(e); } };
  return (
    <div>
      {d.fresh.length > 0 && <><div className="sec2" style={{ margin: '12px 16px 8px' }}>新配对 {d.fresh.length}</div><div className="fresh">{d.fresh.map((t: any) => <Link key={t.id} to={'/chat/' + t.id}><Avatar id={t.peer.photos[0]} size={60} />{t.peer.name}</Link>)}</div></>}
      {d.list.map((t: any) => (
        <div className="thw" key={t.id}>
          <Link className={'th' + (cur === t.id ? ' on' : '')} to={'/chat/' + t.id}>
            {t.kind === 'match' ? <Avatar id={t.peer.photos[0]} size={52} /> : <Avatar mm size={52} />}
            <div className="bd"><div className="l1"><b>{who(t)}</b>{t.kind !== 'match' && <span className="st g">{t.kind === 'mm' ? '红娘' : '客服'}</span>}<span className="mu">{when(t.at)}</span></div><div className="l2"><span className="mu">{t.preview ?? (t.kind === 'match' ? '配对成功，发个消息打招呼吧' : '有问题可以在这里问')}</span>{t.unread > 0 && cur !== t.id && <span className="un" aria-label={t.unread + ' 条未读'}>{t.unread}</span>}</div></div>
          </Link>
          <button onClick={() => setAsk(t)} aria-label={'删除与' + who(t) + '的对话'}>删除</button>
        </div>
      ))}
      {ask && <Confirm title={`删除和${who(ask)}的对话？`} text="只从你这边删除，对方那边不受影响。以前的消息不会再显示，收到新消息时对话会重新出现。" yes="删除" danger onClose={() => setAsk(null)} onYes={async () => { await del(ask.id); setAsk(null); }} />}
    </div>
  );
}

interface Msg { id: number; mine: boolean; sender: string; text: string; at: string; card: any; risk: string[]; wait?: boolean }

/** C02 聊天 */
function Room({ id, pc }: { id: number; pc?: boolean }) {
  const { on, fail, toast, reload, me } = useApp(), nav = useNavigate(), loc = useLocation();
  const [d, setD] = useState<any>(null), [ms, setMs] = useState<Msg[]>([]), [err, setErr] = useState<Error | null>(null), [text, setText] = useState<string>((loc.state as any)?.text ?? ''), [note, setNote] = useState<React.ReactNode>(null), [sheet, setSheet] = useState<React.ReactNode>(null);
  const box = useRef<HTMLDivElement>(null), last = useRef(0), stick = useRef(true), more = useRef(false), ta = useRef<HTMLTextAreaElement>(null), [b, run] = useBusy();
  last.current = ms.filter((m) => !m.wait).at(-1)?.id ?? 0;

  const read = useCallback((upto: number) => { if (upto && document.visibilityState === 'visible') api.post(`/threads/${id}/read`, { upto }).then(() => reload()).catch(() => {}); }, [id, reload]);
  const merge = (a: Msg[], n: Msg[]) => { const seen = new Set(n.map((x) => x.id)); return [...a.filter((x) => !seen.has(x.id) && !x.wait), ...n].sort((x, y) => x.id - y.id); };
  const first = useCallback(async () => { try { const r = await api.get('/threads/' + id); setD(r); setMs(r.messages); more.current = r.more; setErr(null); read(r.messages.at(-1)?.id ?? 0); } catch (e) { setErr(e as Error); } }, [id, read]);
  const pull = useCallback(async () => {
    try { const r = await api.get(`/threads/${id}?after=${last.current}`); setD((o: any) => ({ ...o, ...r, messages: undefined })); if (r.messages.length) { setMs((o) => merge(o, r.messages)); read(r.messages.at(-1).id); } } catch (e) { if ((e as ApiError).status === 410) setErr(e as Error); }
  }, [id, read]);
  useEffect(() => { first(); }, [first]);
  useEffect(() => on((e) => { if (e.t === 'open' || (e.t === 'msg' || e.t === 'read') && e.thread === id) pull(); if (e.t === 'threads') pull(); }), [on, pull, id]);
  // 实时连接不可用时的兜底
  useEffect(() => { const t = setInterval(() => document.visibilityState === 'visible' && pull(), 20000), v = () => document.visibilityState === 'visible' && pull(); document.addEventListener('visibilitychange', v); return () => { clearInterval(t); document.removeEventListener('visibilitychange', v); }; }, [pull]);
  useLayoutEffect(() => { const x = box.current; if (x && stick.current) x.scrollTop = x.scrollHeight; }, [ms, d, note]);
  useEffect(() => { const t = ta.current; if (t) { t.style.height = 'auto'; t.style.height = Math.min(132, t.scrollHeight) + 'px'; } }, [text, d]);

  const older = async () => {
    const x = box.current!;
    stick.current = x.scrollHeight - x.scrollTop - x.clientHeight < 80;
    if (x.scrollTop > 60 || !more.current || !ms.length) return;
    more.current = false;
    const h = x.scrollHeight;
    try { const r = await api.get(`/threads/${id}?before=${ms[0].id}`); setMs((o) => merge(r.messages, o)); requestAnimationFrame(() => { x.scrollTop = x.scrollHeight - h; }); more.current = r.more; } catch { more.current = true; }
  };
  const send = () => run(async () => {
    const t = text.trim();
    if (!t) return;
    setNote(null); setText(''); stick.current = true;
    const tmp: Msg = { id: Number.MAX_SAFE_INTEGER, mine: true, sender: 'member', text: t, at: new Date().toISOString(), card: null, risk: [], wait: true };
    setMs((o) => [...o, tmp]);
    try { const r = await api.post(`/threads/${id}/messages`, { text: t }); setMs((o) => merge(o, [r])); reload().catch(() => {}); if (d.kind === 'match' && !d.started) setD({ ...d, started: true }); }
    catch (e) {
      const x = e as ApiError;
      setMs((o) => o.filter((m) => !m.wait)); setText(t);
      if (x.code === 'chat_quota') { setNote(<div className="ban" style={{ margin: '0 12px 8px' }}><Ico n="lock" s={18} /><span style={{ flex: 1 }}>{x.message}。VIP 不限次数。</span><Link className="link" to="/plans">开通 VIP</Link></div>); setSheet(<PaySheet onClose={() => setSheet(null)} title="今天的新对话用完了" text="明天 5:00 恢复。已经开始的对话不受影响。开通 VIP 后新对话不限次数。" />); }
      else if (x.code === 'contact_early' || x.code === 'restricted') setNote(<div className="ban red" role="alert" style={{ margin: '0 12px 8px' }}><Ico n="warn" s={18} />{x.message}</div>);
      else if (x.status === 410) setErr(x);
      else if (x.code === 'need_age') setSheet(<AgeGuide onClose={() => setSheet(null)} />);
      else fail(e);
    }
    ta.current?.focus();
  });
  const mark = (o: any) => { setD({ ...d, ...(o.safetySeen ? { showSafety: false } : { riskAck: o.riskAck }) }); api.post(`/threads/${id}/mark`, o).catch(() => {}); };
  const gone = () => { setSheet(null); nav('/chat', { replace: true }); };

  if (err) return <div className="col"><Head title="" back={pc ? undefined : '/chat'} />{(err as ApiError).code === 'need_age' ? <Empty icon="shield" title="先完成年龄确认"><p>{err.message}</p><Link className="btn pri" to="/age">去确认年龄</Link></Empty> : (err as ApiError).status === 410 || (err as ApiError).status === 404 ? <Empty icon="chat" title="对方已不可联系"><p>对话已经结束，消息记录不再显示。</p><Link className="btn sec" to="/chat">返回消息列表</Link></Empty> : <Err e={err} retry={first} />}</div>;
  if (!d) return <Loading />;
  const match = d.kind === 'match', name = who(d);
  const readTo = d.peerRead ?? 0, lastRead = ms.filter((m) => m.mine && m.id <= readTo).at(-1)?.id;
  const steady = () => setSheet(<SteadySheet id={id} name={name} s={d.steady} onClose={() => setSheet(null)} onDone={pull} />);
  const menu = () => setSheet(<SafetyMenu id={d.peer.id} name={name} onClose={() => setSheet(null)} onGone={gone} extra={<><button onClick={() => { setSheet(null); nav('/u/' + d.peer.id); }}><Ico n="me" />查看资料</button>{d.steady?.state === 'none' && <button onClick={steady}><Ico n="heart" />确定认真交往</button>}<button onClick={() => setSheet(<Confirm title={`和${name}解除配对？`} text="解除后双方的对话都会消失，90 天内不会再互相推荐。" yes="解除配对" danger onClose={() => setSheet(null)} onYes={async () => { try { await api.post(`/threads/${id}/unmatch`); toast('已解除配对'); gone(); } catch (e) { fail(e); } }} />)}><Ico n="x" />解除配对</button></>} />);
  return (
    <div className="chat">
      <Head back={pc ? undefined : '/chat'} title={match ? <Link to={'/u/' + d.peer.id} style={{ color: 'inherit', display: 'inline-flex', alignItems: 'center', gap: 8 }}><Avatar id={d.peer.photos[0]} size={32} />{name}</Link> : name} right={match && <button className="ib" aria-label="更多操作" onClick={menu}><Ico n="more" w={2.4} /></button>} />
      {match && d.showSafety && d.steady?.state !== 'on' && <div className="ban full"><Ico n="warn" s={18} /><span style={{ flex: 1 }}>初次聊天请不要透露住址和公司；不要向对方转账、借钱或投资。</span><button className="link" onClick={() => mark({ safetySeen: true })}>知道了</button></div>}
      {match && d.steady && <SteadyBar id={id} s={d.steady} name={name} onChange={async () => { await pull(); }} />}
      {match && d.meet && <MeetBar id={id} d={d} name={name} onChange={pull} onSteady={d.steady?.state === 'none' ? steady : undefined} />}
      <div className="msgs" ref={box} onScroll={older} role="log" aria-label="聊天记录">
        <div style={{ flex: 1 }} />
        {match && !more.current && <div className="tm">{md(d.matchedAt)} 你们互相喜欢了</div>}
        {!match && ms.length === 0 && <div className="tm">{d.kind === 'support' ? '请写下你的问题，客服会在 1 个工作日内回复' : '有问题可以在这里问红娘'}</div>}
        {ms.map((m, i) => {
          const gap = !i || new Date(m.at).getTime() - new Date(ms[i - 1].at).getTime() > 30 * 60e3;
          return (
            <Fragment key={m.id}>
              {gap && !m.wait && <div className="tm">{stamp(m.at)}</div>}
              {m.sender === 'system' ? <div className="sysm">{m.text}</div> : <div className={'bub' + (m.mine ? ' me' : '') + (m.wait ? ' wait' : '')}>{m.text}</div>}
              {m.id === lastRead && <div className="mu xs r" style={{ marginTop: -4, marginBottom: 6 }}>已读</div>}
              {m.risk.length > 0 && m.id > (d.riskAck ?? 0) && <div className="warnc" role="note"><b>这条消息可能涉及{m.risk.join('、')}</b><br />HeartLink 不会让会员之间投资、借钱或转账。如对方继续劝你，请举报。<div style={{ display: 'flex', gap: 10, marginTop: 9 }}><button className="btn dan s" onClick={() => setSheet(<ReportSheet id={d.peer.id} name={name} onClose={() => setSheet(null)} onDone={(x) => (x ? gone() : setSheet(null))} />)}>举报</button><button className="btn s" onClick={() => mark({ riskAck: m.id })}>我知道了</button></div></div>}
            </Fragment>
          );
        })}
      </div>
      {note}
      {match && !d.started && !ms.length && d.plan.chatsLeft !== null && <p className="mu xs c" style={{ paddingBottom: 6 }}>今天还可以发起 {d.plan.chatsLeft} 个新对话</p>}
      {me.restrict?.level >= 2 && match ? <div className="ban red" style={{ margin: 12 }}><Ico n="warn" s={18} />你的账号受到限制，暂时不能发消息。</div> :
        <form className="sendb" onSubmit={(e) => { e.preventDefault(); send(); }}>
          <textarea ref={ta} className="inp" rows={1} maxLength={1000} placeholder="输入消息" aria-label="输入消息" value={text} onChange={(e) => setText(e.target.value)} onKeyDown={(e) => { if (e.key === 'Enter' && !e.shiftKey && !e.nativeEvent.isComposing && matchMedia('(pointer:fine)').matches) { e.preventDefault(); send(); } }} />
          <button className="go" aria-label="发送" disabled={b || !text.trim()}><Ico n="send" s={21} /></button>
        </form>}
      {sheet}
    </div>
  );
}
