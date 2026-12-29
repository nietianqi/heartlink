import { useCallback, useEffect, useRef, useState, type PointerEvent } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { api, ApiError, shrink, track } from '../api';
import { useApp, type Full } from '../ctx';
import { options, words } from '../dict';
import { photo } from '../format';
import { canPrompt, install, installed, onInstallable } from '../pwa';
import { AskSingle } from './more';
import { SteadyHome } from './steady';
import { Badges, Chips, Confirm, Empty, Err, Field, Head, Ico, Loading, Lock, Range, Sheet, useBusy, useLoad } from '../ui';

/** 需要年龄确认时的引导 */
export function AgeGuide({ onClose }: { onClose: () => void }) {
  const { me } = useApp(), wait = me.progress?.age.status === 'reviewing';
  return (
    <Sheet onClose={onClose} title={wait ? '年龄确认正在审核' : '先完成年龄确认'}>
      <p className="mu" style={{ fontSize: 14, margin: '6px 0 18px' }}>{wait ? '通常在 24 小时内完成，通过后就可以喜欢、配对和聊天。' : '按照日本法律，喜欢和聊天前须用证件确认你已年满 18 岁。大约需要 2 分钟，通过后会成为认证会员。'}</p>
      {wait ? <button className="btn pri" onClick={onClose}>知道了</button> : <div className="stack6"><Link className="btn pri" to="/age">去确认年龄</Link><button className="btn txt" onClick={onClose}>以后再说</button></div>}
    </Sheet>
  );
}

/** 开通会员的引导 */
export function PaySheet({ title, text, onClose, superBuy }: { title: string; text: string; onClose: () => void; superBuy?: boolean }) {
  const { me } = useApp();
  useEffect(() => track('paywall_viewed'), []);
  return (
    <Sheet onClose={onClose} title={title}>
      <p className="mu" style={{ fontSize: 14, margin: '6px 0 18px' }}>{text}</p>
      <div className="stack6">
        {superBuy && <Link className="btn pri" to="/checkout/SUPER">购买超级喜欢</Link>}
        {me.plan.tier !== 'SVIP' && !me.plan.beta && <Link className={'btn ' + (superBuy ? 'sec' : 'pri')} to={'/plans' + (me.plan.tier === 'VIP' ? '?p=SVIP' : '')}>{me.plan.tier === 'VIP' ? '升级 SVIP' : '开通 VIP'}</Link>}
        <button className="btn txt" onClick={onClose}>知道了</button>
      </div>
    </Sheet>
  );
}

/** S01 举报 */
export function ReportSheet({ id, name, onClose, onDone }: { id: number; name: string; onClose: () => void; onDone: (blocked: boolean) => void }) {
  const { fail } = useApp(), [r, setR] = useState(''), [t, setT] = useState(''), [bl, setBl] = useState(true), [fs, setFs] = useState<File[]>([]), [ok, setOk] = useState(false), [b, run] = useBusy();
  if (ok) return <Sheet onClose={() => onDone(bl)} title="已收到你的举报"><p className="mu" style={{ fontSize: 14, margin: '6px 0 18px' }}>我们会在 24 小时内处理，结果会用站内通知告诉你。{bl && '你们已经互相看不到对方了。'}如果涉及紧急危险，请直接拨打 110。</p><button className="btn pri" onClick={() => onDone(bl)}>完成</button></Sheet>;
  return (
    <Sheet onClose={onClose} title={'举报' + name}>
      <p className="mu">举报内容不会告诉对方。系统会附上你们最近的聊天记录供审核。</p>
      <div role="radiogroup" aria-label="举报原因" style={{ margin: '10px 0 14px' }}>{options('reportReason').map(([k, v]) => <button key={k} className="opt" style={{ border: 0, borderBottom: '1px solid #EEF2F1', borderRadius: 0, margin: 0, padding: '11px 2px', boxShadow: 'none', background: 'none' }} role="radio" aria-checked={r === k} onClick={() => setR(k)}><span className="rad" />{v}</button>)}</div>
      <Field label="补充说明" hint="选填，最多 500 字" htmlFor="rp"><textarea id="rp" className="inp" style={{ minHeight: 76 }} maxLength={500} value={t} onChange={(e) => setT(e.target.value)} /></Field>
      <label className="btn sec s" style={{ cursor: 'pointer' }}><Ico n="cam" s={18} />添加截图（{fs.length}/3）<input className="vh" type="file" accept="image/*" multiple onChange={(e) => setFs([...fs, ...(e.target.files ?? [])].slice(0, 3))} /></label>
      {fs.length > 0 && <button className="link sm" style={{ marginLeft: 12 }} onClick={() => setFs([])}>清除</button>}
      <label className="chk" style={{ margin: '10px 0' }}><input type="checkbox" checked={bl} onChange={(e) => setBl(e.target.checked)} /><span>同时屏蔽对方（对方不会收到通知）</span></label>
      <button className="btn danf" disabled={!r || b} onClick={() => run(async () => { try { await api.upload('/reports', { targetId: String(id), reason: r, detail: t, block: String(bl), files: await Promise.all(fs.map((f) => shrink(f, 1800))) }); setOk(true); } catch (e) { fail(e); } })}>提交举报</button>
    </Sheet>
  );
}

export function SafetyMenu({ id, name, onClose, onGone, extra }: { id: number; name: string; onClose: () => void; onGone: () => void; extra?: React.ReactNode }) {
  const { toast, fail } = useApp(), [m, setM] = useState<'menu' | 'report' | 'block'>('menu');
  if (m === 'report') return <ReportSheet id={id} name={name} onClose={onClose} onDone={(bl) => (bl ? onGone() : onClose())} />;
  if (m === 'block') return <Confirm title={`屏蔽${name}？`} text="屏蔽后双方互相看不到对方，聊天也会消失。对方不会收到通知。可以在“设置 › 屏蔽列表”里解除。" yes="屏蔽" danger onClose={onClose} onYes={async () => { try { await api.post('/blocks', { userId: id }); toast('已屏蔽'); onGone(); } catch (e) { fail(e); } }} />;
  return <Sheet onClose={onClose} label="更多操作"><div className="menu">{extra}<button onClick={() => setM('block')}><Ico n="block" />屏蔽</button><button className="badt" onClick={() => setM('report')}><Ico n="flag" />举报</button></div></Sheet>;
}

/** 资料正文：手机详情页和电脑端右栏共用。 */
export function ProfileBody({ c }: { c: Full }) {
  const { me } = useApp(), v = c.values;
  return (
    <>
      <div style={{ margin: '2px 0 6px' }}><Badges l={c.badges} /></div>
      {v ? <div className="card soft match">
        <div className="mt"><b>价值观合拍度 {v.percent}%</b><div className="prog" aria-hidden="true"><i style={{ width: v.percent + '%' }} /></div></div>
        {v.same.length > 0 && <p className="sm"><span className="mu">想法一样：</span>{v.same.map((x) => x.q + '（' + x.a + '）').join('、')}</p>}
        {v.talk.length > 0 && <p className="sm"><span className="mu">可以聊聊：</span>{v.talk.join('、')}</p>}
        <p className="mu xs">根据你们各自回答的价值观问题计算，只供参考。</p>
      </div> : c.id !== me.id && me.answered < 6 && <Link className="card soft match sm" to="/values"><b>你们合不合拍？</b><br /><span className="mu">先回答 6 道价值观问题，就能看到和对方的合拍度。</span></Link>}
      {c.morePhotos > 0 && <p className="mu sm lockp"><Ico n="lock" s={15} />还有 {c.morePhotos} 张照片，互相喜欢后可以看</p>}
      {c.bio && <><div className="sec2" style={{ marginTop: 6 }}>自我介绍</div><p style={{ whiteSpace: 'pre-wrap' }}>{c.bio}</p></>}
      {c.allTags.length > 0 && <><div className="sec2">兴趣</div><div>{c.allTags.map((t) => <span key={t} className="tagv">{t}</span>)}</div></>}
      <div className="sec2">基本资料</div>
      <dl>{c.fields.map((f) => <div className="kv" key={f.k}><dt>{f.k}</dt><dd>{f.v}</dd></div>)}</dl>
      {c.ideal && <><div className="sec2">理想的另一半</div><p>{c.ideal}</p></>}
    </>
  );
}

export function useLike() {
  const { me, pub, setMatch, reload, fail, toast } = useApp(), [sheet, setSheet] = useState<React.ReactNode>(null);
  const close = () => setSheet(null);
  const like = useCallback(async (c: { id: number; name: string }, sup = false, note?: string): Promise<any | null> => {
    try {
      const r = await api.post('/likes', { to: c.id, super: sup, note });
      if (r.matched) setMatch(r.match); else if (sup) toast('已发送超级喜欢，对方会优先看到你');
      reload().catch(() => {});
      return r;
    } catch (e) {
      const x = e as ApiError;
      if (x.code === 'need_age') setSheet(<AgeGuide onClose={close} />);
      else if (x.code === 'like_quota') setSheet(<PaySheet onClose={close} title="今天的喜欢次数用完了" text="明天 5:00 恢复。开通 VIP 后喜欢不限次数。" />);
      else if (x.code === 'need_super') setSheet(<PaySheet onClose={close} title="没有可用的超级喜欢" text="超级喜欢会让对方优先看到你。VIP 每月送 5 次，SVIP 每月送 10 次。" superBuy={x.data.canBuy} />);
      else fail(e);
      return null;
    }
  }, [setMatch, reload, fail, toast]);
  /** 超级喜欢：还有次数、并且可以附言时，先问要不要附一句话。go 收到附言后再真正发送。 */
  const askNote = (c: { name: string }, go: (note?: string) => void) => (me.verified && pub.super.note && me.plan.supersLeft > 0 ? setSheet(<NoteSheet name={c.name} left={me.plan.supersLeft} onClose={close} go={(n) => { close(); go(n); }} />) : go());
  return { like, askNote, sheet, setSheet, verified: me.verified };
}

function NoteSheet({ name, left, onClose, go }: { name: string; left: number; onClose: () => void; go: (note?: string) => void }) {
  const [t, setT] = useState('');
  return (
    <Sheet title={'超级喜欢' + name} onClose={onClose}>
      <p className="mu" style={{ margin: '4px 0 12px' }}>对方会优先看到你。可以附一句话，审核后显示给对方；请不要写电话、LINE 等联系方式。</p>
      <textarea className="inp" aria-label="附一句话" style={{ minHeight: 84 }} maxLength={60} value={t} onChange={(e) => setT(e.target.value)} placeholder="例如：我也喜欢徒步，周末常去高尾山" />
      <p className="mu xs" style={{ textAlign: 'right', margin: '4px 0 10px' }}>{t.length}/60</p>
      <button className="btn pri" onClick={() => go(t.trim() || undefined)}><Ico n="star" s={19} />{t.trim() ? '发送超级喜欢和这句话' : '直接发送'}</button>
      <p className="mu xs c" style={{ marginTop: 8 }}>还有 {left} 次</p>
    </Sheet>
  );
}

/** 安装到主屏幕的提示：第二次打开起显示，关闭后 14 天内不再出现。 */
function InstallTip() {
  const { me } = useApp(), [, re] = useState(0), [hide, setHide] = useState(() => +(localStorage.getItem('hl_install') ?? 0) > Date.now());
  useEffect(() => onInstallable(() => re((x) => x + 1)), []);
  if (hide || installed() || !me.suggestInstall) return null;
  const off = () => { localStorage.setItem('hl_install', String(Date.now() + 14 * 86400e3)); setHide(true); };
  return <div className="ban" style={{ margin: '10px 14px 0', background: 'var(--light)', borderColor: '#CFE3DF', color: 'var(--dark)', alignItems: 'center' }}><Ico n="phone" s={20} /><span style={{ flex: 1 }}>添加到主屏幕，新消息不错过</span>{canPrompt() ? <button className="link" onClick={() => install().then((ok) => ok && off())}>安装</button> : <Link className="link" to="/install">怎么加</Link>}<button aria-label="关闭" onClick={off}><Ico n="x" s={18} /></button></div>;
}

/** H01 今日推荐 */
export function Home() {
  const { me, toast, fail, reload } = useApp(), nav = useNavigate(), [d, load, err, set] = useLoad(() => api.get('/recs'), [me.stage]);
  const { like, askNote, sheet, setSheet } = useLike(), [i, setI] = useState(0), [out, setOut] = useState<'x' | 'y' | 's' | null>(null), [dx, setDx] = useState(0), [back, setBack] = useState(false);
  const c: Full | undefined = d?.cards[0], start = useRef<{ x: number; y: number; t: number } | null>(null), busy = useRef(false), moved = useRef(false);
  useEffect(() => { setI(0); setDx(0); setOut(null); if (c) track('rec_viewed'); const n = d?.cards[1]?.photos[0]; if (n) new Image().src = photo(n, 'card'); }, [c?.id]); // eslint-disable-line

  const act = useCallback(async (k: 'x' | 'y' | 's', note?: string) => {
    if (!c || busy.current) return;
    busy.current = true;
    try {
      if (k === 'x') { setOut('x'); await api.post('/skips', { to: c.id }); }
      else { if (!me.verified) { await like(c, k === 's'); setDx(0); setBack(true); return; } const r = await like(c, k === 's', note); if (!r) { setDx(0); setBack(true); return; } setOut(k); }
      await new Promise((r) => setTimeout(r, 230));
      set((o: any) => o && { ...o, cards: o.cards.slice(1), left: o.left - 1, canUndo: k === 'x' || o.canUndo });
      if ((d?.cards.length ?? 0) <= 3) await load();
    } catch (e) { setOut(null); setDx(0); if ((e as ApiError).status === 404) { toast('这位会员已不可见'); await load(); } else fail(e); }
    finally { busy.current = false; }
  }, [c, d, like, load, me.verified, set, toast, fail]);
  const star = () => { if (c && !busy.current) askNote(c, (n) => act('s', n)); };
  const undo = async () => {
    try { await api.post('/skips/undo'); await load(); }
    catch (e) { if ((e as ApiError).code === 'need_vip') setSheet(<PaySheet onClose={() => setSheet(null)} title="找回刚跳过的人" text="这是 VIP 权益，每天可以找回刚刚跳过的那一位。" />); else fail(e); }
  };
  const step = (n: number) => c && setI((x) => (x + n + c.photos.length) % c.photos.length);
  useEffect(() => {
    const k = (e: KeyboardEvent) => {
      if ((e.target as HTMLElement).matches('input,textarea,select') || document.querySelector('.ovl,.mat') || e.ctrlKey || e.metaKey || e.altKey) return;
      if (e.key === 'ArrowLeft') act('x'); else if (e.key === 'ArrowRight') act('y'); else if (e.key === 'ArrowUp') { e.preventDefault(); star(); } else if (e.key === ' ' && !(e.target as HTMLElement).matches('button,a')) { e.preventDefault(); step(1); }
    };
    addEventListener('keydown', k);
    return () => removeEventListener('keydown', k);
  }, [act, c]); // eslint-disable-line

  const down = (e: PointerEvent) => { if (e.button) return; start.current = { x: e.clientX, y: e.clientY, t: Date.now() }; moved.current = false; setBack(false); };
  const move = (e: PointerEvent) => { if (!start.current || busy.current) return; const x = e.clientX - start.current.x; if (Math.abs(x) > 8 && !moved.current) { moved.current = true; (e.currentTarget as HTMLElement).setPointerCapture(e.pointerId); } if (moved.current) setDx(x); };
  const up = (e: PointerEvent) => {
    const s = start.current; start.current = null;
    if (!s || !c) return;
    if (moved.current) { const fast = Math.abs(dx) / (Date.now() - s.t) > 0.6; if (Math.abs(dx) > 110 || (fast && Math.abs(dx) > 40)) act(dx > 0 ? 'y' : 'x'); else { setBack(true); setDx(0); } return; }
    if (e.type === 'pointercancel') return;
    const r = e.currentTarget.getBoundingClientRect(), px = (e.clientX - r.left) / r.width, py = (e.clientY - r.top) / r.height;
    if (c.photos.length > 1 && py < 0.72 && px < 0.3) step(-1); else if (c.photos.length > 1 && py < 0.72 && px > 0.7) step(1); else nav('/u/' + c.id);
  };

  const head = <Head big title="" left={<h1 style={{ whiteSpace: 'nowrap', fontSize: 25, letterSpacing: .3 }}>今日推荐</h1>} right={<>{d && d.total > 0 && <span className="mu xs" style={{ whiteSpace: 'nowrap' }}>剩余 {d.left}/{d.total}</span>}{d?.canUndo && <button className="ib" aria-label="找回刚跳过的人" onClick={undo}><Ico n="undo" /></button>}<Link className="ib" to="/filters" aria-label="筛选"><Ico n="filter" /></Link></>} />;
  const tx = out === 'x' ? 'translateX(-130%) rotate(-14deg)' : out === 'y' ? 'translateX(130%) rotate(14deg)' : out === 's' ? 'translateY(-120%)' : `translateX(${dx}px) rotate(${dx / 26}deg)`;
  return (
    <div className="col wide recpage">
      {head}
      <InstallTip />
      {me.restrict && <Link to="/safety/appeal" className="ban red" style={{ margin: '10px 14px 0' }}><Ico n="warn" s={18} />你的账号目前受到限制：{me.restrict.reason}。点这里查看和申诉。</Link>}
      {me.paused && <Link to="/settings" className="ban" style={{ margin: '10px 14px 0' }}><Ico n="clock" s={18} />你的资料已暂停展示。点这里恢复。</Link>}
      {!me.verified && c && <Link to="/age" className="ban" style={{ margin: '10px 14px 0' }}><Ico n="shield" s={18} />{me.progress.age.status === 'reviewing' ? '年龄确认正在审核，通过后可以喜欢和聊天' : '完成年龄确认后才能喜欢和聊天，现在去确认'}</Link>}
      {err ? <Err e={err} retry={load} /> : !d ? <Loading /> : d.steady ? <SteadyHome s={d.steady} onChange={load} /> : !c ? <Done d={d} /> : (
        <div className="rec">
          <div className="lf">
            <div className="deck">
              {d.cards[1] && <div className="pc2" style={{ transform: 'scale(.96)', opacity: 0.75 }} aria-hidden="true"><img src={photo(d.cards[1].photos[0])} alt="" /></div>}
              <article key={c.id} className={'pc2' + (out ? ' go' : back ? ' back' : '')} style={{ transform: tx, opacity: out ? 0 : 1 }} onPointerDown={down} onPointerMove={move} onPointerUp={up} onPointerCancel={up} aria-label={`${c.name}，${c.age} 岁`}>
                <img src={photo(c.photos[i])} alt={`${c.name}的照片 ${i + 1}`} draggable={false} />
                {c.morePhotos > 0 && <span className="pcount"><Ico n="lock" s={12} w={2.2} /> 还有 {c.morePhotos} 张</span>}
                {c.photos.length > 1 && <><div className="pbar">{c.photos.map((p, k) => <i key={p} className={k === i ? 'on' : ''} />)}</div><span className="pcount">{i + 1}/{c.photos.length}</span></>}
                {dx > 50 && <span className="stampv y">喜欢</span>}{dx < -50 && <span className="stampv n">跳过</span>}
                <div className="pov">
                  <div><Badges l={c.badges} white />{c.superYou ? <span className="vb sp"><Ico n="star" s={13} w={2.2} />对你超级喜欢</span> : c.likesYou && <span className="vb o">喜欢了你</span>}{c.values && <span className="vb w"><Ico n="heart" s={13} w={2.2} />合拍度 {c.values.percent}%</span>}{c.kind === 'select' && <span className="vb" style={{ background: 'var(--dark)', color: 'var(--gold)' }}>精选</span>}</div>
                  <div className="nm">{c.name}<small>{c.age}</small></div>
                  <div className="sm">{[[c.pref, c.city].filter(Boolean).join(' '), c.occupation, c.height && c.height + ' cm'].filter(Boolean).join(' · ')}</div>
                  {c.note ? <div className="noteb" style={{ marginTop: 6 }}>{c.note}</div> : <div>{c.tags.slice(0, 3).map((t) => <span key={t} className="tagv">{t}</span>)}</div>}
                </div>
              </article>
            </div>
            <div className="acts">
              <button className="cb x" onClick={() => act('x')} aria-label="跳过"><Ico n="x" s={28} w={2.4} /></button>
              <button className="cb sup" onClick={star} aria-label={`超级喜欢，剩余 ${me.plan.supersLeft} 次`}><Ico n="star" s={24} w={2} /></button>
              <button className="cb lk" onClick={() => act('y')} aria-label="喜欢"><Ico n="heart" s={33} fill="currentColor" /></button>
            </div>
            <p className="mu xs c kb" style={{ display: 'none' }}>键盘：← 跳过　→ 喜欢　↑ 超级喜欢　空格 切换照片</p>
          </div>
          <div className="side" tabIndex={0} aria-label="资料详情">
            <div style={{ display: 'flex', alignItems: 'center' }}><h2 style={{ fontSize: 22 }}>{c.name} <span style={{ fontSize: 17 }}>{c.age}</span></h2><span className="mu xs" style={{ marginLeft: 10 }}>{c.active}</span><button className="ib" style={{ marginLeft: 'auto' }} aria-label="更多操作" onClick={() => setSheet(<SafetyMenu id={c.id} name={c.name} onClose={() => setSheet(null)} onGone={() => { setSheet(null); load(); reload(); }} />)}><Ico n="more" w={2.4} /></button></div>
            {c.note && <div className="noteb" style={{ margin: '4px 0 10px' }}>{c.name}说：{c.note}</div>}
            <ProfileBody c={c} />
            <AskSingle c={c} />
          </div>
        </div>
      )}
      {sheet}
    </div>
  );
}

function Done({ d }: { d: any }) {
  const { me } = useApp(), few = d.total === 0, free = d.tier === 'FREE' && !me.plan.beta;
  return (
    <Empty icon="check" title={few ? '今天没有合适的新推荐' : '今天的推荐看完了'}>
      <p>{few ? '附近的新会员还不多。可以放宽筛选条件，明天 5:00 会重新推荐。' : '明天 5:00 更新。'}</p>
      {few && <Link className="btn sec" to="/filters">调整筛选条件</Link>}
      {free && <Link className="btn pri" to="/plans">开通 VIP，每天多看 {d.extra} 人</Link>}
      <Link className="btn txt" to="/mm">了解红娘服务</Link>
    </Empty>
  );
}

export function Gallery({ ids, name, children }: { ids: number[]; name: string; children?: React.ReactNode }) {
  const [i, setI] = useState(0);
  return (
    <div className="gal">
      <div className="rail" tabIndex={0} role="group" aria-label={name + '的照片，可左右滑动'} onScroll={(e) => setI(Math.round(e.currentTarget.scrollLeft / e.currentTarget.clientWidth))}>{ids.map((p, k) => <img key={p} src={photo(p, 'full')} alt={`${name}的照片 ${k + 1}`} loading={k ? 'lazy' : undefined} />)}</div>
      {ids.length > 1 && <div className="dots" aria-hidden="true">{ids.map((p, k) => <i key={p} className={k === i ? 'on' : ''} />)}</div>}
      {children}
    </div>
  );
}

/** H02 资料详情 */
export function MemberPage() {
  const id = +useParams().id!, nav = useNavigate(), { me, toast, fail } = useApp(), [c, load, err] = useLoad<Full>(() => api.get('/members/' + id), [id]), { like, askNote, sheet, setSheet } = useLike(), [b, run] = useBusy();
  const back = () => (history.state?.idx > 0 ? nav(-1) : nav('/'));
  if (err) return <div className="col"><Head title="" back /><Empty icon="eye" title="这位会员已不可见"><p>{err.message}</p></Empty></div>;
  if (!c) return <Loading />;
  return (
    <div className="col mid"><div className="mp">
      <Gallery ids={c.photos} name={c.name}><div className="top"><button className="ib" onClick={back} aria-label="返回"><Ico n="back" s={24} /></button>{id !== me.id && <button className="ib" aria-label="更多操作" onClick={() => setSheet(<SafetyMenu id={id} name={c.name} onClose={() => setSheet(null)} onGone={() => { setSheet(null); nav('/', { replace: true }); }} />)}><Ico n="more" w={2.4} /></button>}</div></Gallery>
      <div className="pad" style={{ paddingBottom: 24 }}><div className="mpb">
        <h1 style={{ fontSize: 23 }}>{c.name} <span style={{ fontSize: 18 }}>{c.age}</span><span className="mu xs" style={{ marginLeft: 10, fontWeight: 400 }}>{c.active}</span></h1>
        <p className="mu" style={{ fontSize: 14 }}>{[[c.pref, c.city].filter(Boolean).join(' '), c.occupation].filter(Boolean).join(' · ')}</p>
        {(c.superYou || c.likesYou) && <span className={'vb ' + (c.superYou ? 'sp' : 'o')} style={{ marginTop: 6 }}>{c.superYou ? '对你超级喜欢' : '喜欢了你'}</span>}
        {c.note && <div className="noteb" style={{ marginTop: 6 }}>{c.note}</div>}
        <div style={{ marginTop: 8 }}><ProfileBody c={c} /></div>
        {id !== me.id && <AskSingle c={c} />}
      </div></div></div>
      {id !== me.id && <div className="foot two">
        {c.threadId ? <Link className="btn pri" to={'/chat/' + c.threadId}>去聊天</Link> : c.liked ? <button className="btn sec" disabled>已喜欢，等待对方回应</button> : <>
          <button className="btn sec" disabled={b} onClick={() => run(async () => { try { await api.post('/skips', { to: id }); back(); } catch (e) { fail(e); } })}>跳过</button>
          <button className="btn supb" style={{ flex: '0 0 56px' }} disabled={b} aria-label={`超级喜欢，剩余 ${me.plan.supersLeft} 次`} onClick={() => askNote(c, (n) => run(async () => { const r = await like(c, true, n); if (r) { if (r.matched) await load(); else back(); } }))}><Ico n="star" s={22} w={2} /></button>
          <button className="btn lk2 w2" disabled={b} onClick={() => run(async () => { const r = await like(c); if (r) { if (!r.matched) toast('已喜欢' + c.name); if (r.matched) await load(); else back(); } })}><Ico n="heart" fill="currentColor" s={20} />喜欢</button></>}
      </div>}
      {id === me.id && <div className="foot"><Link className="btn sec" to="/me/edit">编辑资料</Link></div>}
      {sheet}
    </div>
  );
}

/** H03 筛选 */
export function FiltersPage() {
  const { pub, fail, toast } = useApp(), nav = useNavigate(), [f, , err, set] = useLoad(() => api.get('/filters')), [n, setN] = useState<number | null>(null), [b, run] = useBusy();
  const key = JSON.stringify(f);
  useEffect(() => { if (!f) return; const t = setTimeout(() => api.post('/filters/count', f).then((r) => setN(r.count)).catch(() => setN(null)), 300); return () => clearTimeout(t); }, [key]); // eslint-disable-line
  if (err) return <div className="col"><Head title="筛选条件" back /><Err e={err} /></div>;
  if (!f) return <Loading />;
  const s = (k: string) => (v: any) => set({ ...f, [k]: v }), hl = f.heightMin ?? 140, hh = f.heightMax ?? 210, adv: [string, string][] = [['education', '学历'], ['income', '年收入'], ['marriage', '婚史'], ['hasChildren', '是否有子女'], ['smoking', '吸烟']];
  const reset = () => set({ ageMin: 18, ageMax: 80, prefs: [], heightMin: null, heightMax: null, marryWhen: [], education: [], income: [], marriage: [], hasChildren: [], smoking: [], certs: [], vip: f.vip });
  return (
    <div className="col">
      <Head title="筛选条件" back right={<button className="link" onClick={reset}>重置</button>} />
      <div className="pad">
        <Field label="年龄" value={`${f.ageMin}–${f.ageMax} 岁`}><Range label="年龄" min={18} max={80} lo={f.ageMin} hi={f.ageMax} onChange={(a, z) => set({ ...f, ageMin: a, ageMax: z })} /></Field>
        <Field label="居住地" hint="不选表示都可以"><Chips multi items={words(pub.openPrefs)} value={f.prefs} onChange={s('prefs')} /></Field>
        <Field label="身高" value={hl === 140 && hh === 210 ? '不限' : `${hl}–${hh} cm`}><Range label="身高" min={140} max={210} lo={hl} hi={hh} onChange={(a, z) => set({ ...f, heightMin: a === 140 ? null : a, heightMax: z === 210 ? null : z })} /></Field>
        <Field label="希望何时结婚"><Chips multi group="marryWhen" value={f.marryWhen} onChange={s('marryWhen')} /></Field>
        <Field label="证明" hint="只看提交过并核对通过的人"><Chips multi group="certKind" value={f.certs} onChange={s('certs')} /></Field>
        <div style={{ display: 'flex', alignItems: 'center', gap: 8, margin: '22px 0 12px' }}><h3>高级筛选</h3>{!f.vip && <Lock />}</div>
        {f.vip ? adv.map(([k, t]) => <Field key={k} label={t}><Chips multi group={k} value={f[k]} onChange={s(k)} /></Field>)
          : <><div className="card soft">{adv.map(([k, t]) => <div className="kv" key={k}><b>{t}</b><span className="mu">不限</span><span style={{ flex: 'none', color: 'var(--amber)' }}><Ico n="lock" s={16} /></span></div>)}</div><Link className="btn sec" style={{ marginTop: 12 }} to="/plans">开通 VIP 使用高级筛选</Link></>}
        <p className="mu xs" style={{ marginTop: 14 }}>筛选从明天的推荐开始生效，今天已经生成的不变。</p>
      </div>
      <div className="foot">
        {n !== null && n < 5 && <p className="ambt sm c" style={{ marginBottom: 8 }}>符合条件的人比较少，可以适当放宽{f.prefs.length ? '居住地' : '年龄'}范围</p>}
        <button className="btn pri" disabled={b} onClick={() => run(async () => { try { await api.put('/filters', f); toast('已保存，明天的推荐开始生效'); nav(-1); } catch (e) { fail(e); } })}>{n === null ? '保存' : `保存（${n} 位会员符合条件）`}</button>
      </div>
    </div>
  );
}
