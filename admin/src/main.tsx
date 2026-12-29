import { StrictMode, useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter, Navigate, Route, Routes, useLocation, useNavigate, Link } from 'react-router-dom';
import { api } from './api';
import { AdminCtx, ROLE, ago, can, hm, md, useEvery, Card, Err, Ico, Load, Loading, Page, Nothing, useA, type Me } from './kit';
import { Reviews } from './pages/reviews';
import { Reports, Report } from './pages/reports';
import { Members, MemberDetail } from './pages/members';
import { Mm } from './pages/mm';
import { Singles } from './pages/singles';
import { Invites } from './pages/invites';
import { Meetup, Meetups } from './pages/meetups';
import { Partners } from './pages/partners';
import { Stories } from './pages/stories';
import { Support } from './pages/support';
import { Orders } from './pages/orders';
import { Config } from './pages/config';
import { Metrics } from './pages/metrics';
import { Staff } from './pages/staff';
import './style.css';

type Item = { to: string; l: string; i: string; r: string[]; on?: (kind: string) => boolean; todo?: (link: string) => boolean };
const starts = (...p: string[]) => (x: string) => p.some((y) => x.startsWith(y));
/** 左侧菜单：按工作内容分组。todo 决定哪些待办算在这一项的数字里。 */
const MENU: [string, Item[]][] = [
  ['审核', [
    { to: '/reviews?kind=photo', l: '资料审核', i: 'cam', r: ['reviewer'], on: (k) => k !== 'age', todo: (x) => x.startsWith('/reviews') && x !== '/reviews?kind=age' },
    { to: '/reviews?kind=age', l: '证件审核', i: 'shield', r: ['reviewer'], on: (k) => k === 'age', todo: (x) => x === '/reviews?kind=age' },
    { to: '/reports', l: '举报处理', i: 'flag', r: ['reviewer'], todo: starts('/reports') },
  ]],
  ['会员', [
    { to: '/members', l: '会员管理', i: 'people', r: ['reviewer', 'support', 'ops'] },
    { to: '/support', l: '客服消息', i: 'chat', r: ['support'], todo: starts('/support') },
  ]],
  ['红娘', [
    { to: '/mm', l: '签约客户', i: 'mm', r: ['matchmaker'], todo: starts('/mm') },
    { to: '/singles', l: '单次牵线', i: 'heart', r: ['matchmaker'], todo: starts('/singles') },
  ]],
  ['运营', [
    { to: '/invites', l: '邀请与赠送', i: 'gift', r: ['ops'] },
    { to: '/meetups', l: '线下活动', i: 'cal', r: ['ops'] },
    { to: '/partners', l: '合作方', i: 'shop', r: ['ops'], todo: starts('/partners') },
    { to: '/stories', l: '幸福故事', i: 'edit', r: ['ops'], todo: starts('/stories') },
    { to: '/config', l: '内容与配置', i: 'gear', r: ['ops'] },
  ]],
  ['财务与数据', [
    { to: '/orders', l: '订单与退款', i: 'yen', r: ['support', 'finance', 'ops'], todo: starts('/orders') },
    { to: '/metrics', l: '数据看板', i: 'chart', r: ['ops', 'finance'] },
  ]],
  ['系统', [{ to: '/staff', l: '权限与日志', i: 'lock', r: [] }]],
];

function Qr({ rows }: { rows: string[] }) {
  const n = rows.length;
  return <svg viewBox={`0 0 ${n} ${n}`} width={176} height={176} shapeRendering="crispEdges" role="img" aria-label="绑定验证器的二维码" style={{ display: 'block', margin: '0 auto 10px' }}><rect width={n} height={n} fill="#fff" /><path fill="#000" d={rows.flatMap((r, y) => [...r].map((c, x) => (c === '1' ? `M${x} ${y}h1v1h-1z` : ''))).join('')} /></svg>;
}

function Login({ done }: { done: () => void }) {
  const [login, setL] = useState(''), [pw, setP] = useState(''), [code, setC] = useState(''), [step, setStep] = useState<any>(null), [err, setE] = useState(''), [b, setB] = useState(false);
  const go = async (e: FormEvent) => {
    e.preventDefault(); setE(''); setB(true);
    try { if (!step) setStep(await api.post('/login', { login: login.trim(), password: pw })); else { await api.post('/totp', { code }); done(); } }
    catch (x: any) { setE(x.message); if (x.code === 'login') setStep(null); }
    setB(false);
  };
  return (
    <div className="lgn"><form onSubmit={go}>
      <img src="/icon.svg" alt="" width={44} height={44} style={{ display: 'block', marginBottom: 12 }} /><h1>HeartLink 管理后台</h1><p className="mu" style={{ marginBottom: 18 }}>{step ? '两步验证' : '仅限工作人员使用'}</p>
      {!step ? <>
        <div className="fld"><label className="lab" htmlFor="l">账号</label><input id="l" className="inp" autoFocus autoComplete="username" value={login} onChange={(e) => setL(e.target.value)} /></div>
        <div className="fld"><label className="lab" htmlFor="p">密码</label><input id="p" className="inp" type="password" autoComplete="current-password" value={pw} onChange={(e) => setP(e.target.value)} /></div>
      </> : <>
        {step.setup && <div style={{ marginBottom: 14 }}><p style={{ marginBottom: 10 }}>首次登录：用验证器 App（如 Google Authenticator）扫描二维码，或手动输入密钥。</p>{step.qr && <Qr rows={step.qr} />}<p className="b" style={{ overflowWrap: 'anywhere', textAlign: 'center' }}>{step.secret.match(/.{1,4}/g).join(' ')}</p></div>}
        {step.devCode && <div className="dev">开发环境：当前验证码 <b>{step.devCode}</b></div>}
        <div className="fld"><label className="lab" htmlFor="c">验证器里的 6 位数字</label><input id="c" className="inp" autoFocus inputMode="numeric" autoComplete="one-time-code" maxLength={6} value={code} onChange={(e) => setC(e.target.value.replace(/\D/g, ''))} /></div>
      </>}
      {err && <p className="err" role="alert" style={{ marginBottom: 10 }}>{err}</p>}
      <button className="btn pri" disabled={b || (step ? code.length < 6 : !login.trim() || !pw)}>{step ? '登录' : '下一步'}</button>
      {step && <p style={{ textAlign: 'center', marginTop: 10 }}><button type="button" className="link" onClick={() => { setStep(null); setC(''); setE(''); }}>换个账号</button></p>}
    </form></div>
  );
}

/** 工作台：有事要做的放大显示，没有待办的收成一行；右边是今天的数字和接下来的安排。 */
function Home() {
  const { me } = useA();
  return <Page t={`${me.name}，你好`} sub={new Date().toLocaleDateString('zh-CN', { timeZone: 'Asia/Tokyo', month: 'long', day: 'numeric', weekday: 'long' })}>
    <Load f={() => api.get('/dashboard')}>{(d) => {
      const has = d.todo.filter((x: any) => x.count > 0), none = d.todo.filter((x: any) => !x.count), menu = MENU.flatMap((m) => m[1]);
      return <div className="home">
        <div>
          {has.length > 0 ? <div className="todos">{has.map((x: any) => { const it = menu.find((m) => m.todo?.(x.link)) ?? menu.find((m) => x.link.startsWith(m.to.split('?')[0])), old = x.oldest && Date.now() - Date.parse(x.oldest) > 864e5; return <Link key={x.label} className="td" to={x.link}><span className="ti"><Ico n={it?.i ?? 'bell'} s={20} /></span><span className="tt"><b>{x.label}</b><span className={old ? 'ambt' : 'mu'}>{!x.oldest ? '等待处理' : Date.now() - Date.parse(x.oldest) < 6e4 ? '刚刚收到' : '最早的已等 ' + ago(x.oldest)}</span></span><span className="tn">{x.count}</span></Link>; })}</div>
            : <Card><div className="empty"><div className="ring"><Ico n="check" s={30} /></div><h2>现在没有待办</h2></div></Card>}
          {none.length > 0 && <Card t="现在没有待办的"><div className="dones">{none.map((x: any) => <Link key={x.label} to={x.link}><Ico n="check" s={14} w={2.4} />{x.label}</Link>)}</div></Card>}
        </div>
        <div>
          <Card t="今天"><div className="today">{[['注册', d.today.registered], ['完成认证', d.today.verified], ['配对', d.today.matches], ['活跃会员', d.today.active]].map(([l, v]) => <div key={l}><b>{v}</b><span>{l}</span></div>)}</div></Card>
          {can(me, 'matchmaker', 'ops') && <Card t="接下来 7 天">{d.soon.length ? <div className="soon">{d.soon.map((x: any, i: number) => <Link key={i} to={x.link}><span className="sd"><b>{md(x.at).replace(/ /g, '')}</b>{hm(x.at)}</span><span className="sn">{x.name}<small>{x.kind}</small></span></Link>)}</div> : <p className="mu">没有安排好的咨询、见面或活动</p>}</Card>}
        </div>
      </div>;
    }}</Load>
  </Page>;
}

/** 按角色显示页面。必须定义在 Shell 外面：写在里面的话，Shell 每次刷新都会重建整个页面，正在填的内容会丢。 */
function G({ r, children }: { r: string[]; children: React.ReactNode }) {
  const { me } = useA();
  return can(me, ...r) ? <>{children}</> : <Nothing>你的角色（{ROLE[me.role]}）不能使用这个页面。</Nothing>;
}

const PAGES: [string, string[], React.ReactNode][] = [
  ['/reports', ['reviewer'], <Reports />], ['/reports/:id', ['reviewer'], <Report />],
  ['/members', ['reviewer', 'support', 'ops'], <Members />], ['/members/:id', ['reviewer', 'support', 'ops'], <MemberDetail />],
  ['/mm', ['matchmaker'], <Mm />], ['/singles', ['matchmaker'], <Singles />], ['/support', ['support'], <Support />],
  ['/invites', ['ops'], <Invites />], ['/meetups', ['ops'], <Meetups />], ['/meetups/:id', ['ops'], <Meetup />], ['/partners', ['ops'], <Partners />], ['/stories', ['ops'], <Stories />],
  ['/orders', ['support', 'finance', 'ops'], <Orders />], ['/config', ['ops'], <Config />], ['/metrics', ['ops', 'finance'], <Metrics />], ['/staff', [], <Staff />],
];

const Go = ({ to, l, i, on, n }: { to: string; l: string; i: string; on: boolean; n: number }) => <Link to={to} className={on ? 'on' : ''} aria-current={on ? 'page' : undefined}><Ico n={i} s={18} /><span>{l}</span>{n > 0 && <i>{n > 99 ? '99+' : n}</i>}</Link>;

function Shell({ me, out }: { me: Me; out: () => void }) {
  const [msg, setMsg] = useState<string | null>(null), t = useRef(0), nav = useNavigate(), loc = useLocation(), [q, setQ] = useState(''), [todos, setTodos] = useState<any[]>([]), [open, setOpen] = useState(false);
  const toast = useCallback((s: string) => { setMsg(s); clearTimeout(t.current); t.current = window.setTimeout(() => setMsg(null), 3200); }, []);
  const fail = useCallback((e: unknown) => toast((e as Error).message || '操作没有成功'), [toast]);
  const refreshTodo = useCallback(() => { api.get('/dashboard').then((d) => setTodos(d.todo)).catch(() => {}); }, []);
  useEffect(refreshTodo, [refreshTodo]);
  useEvery(60, refreshTodo);
  useEffect(() => { setOpen(false); document.documentElement.scrollTop = 0; }, [loc.pathname]);
  const kind = new URLSearchParams(loc.search).get('kind') ?? 'photo', ok = (r: string[]) => can(me, ...r);
  const count = (f?: (x: string) => boolean) => (f ? todos.reduce((a, x) => a + (f(x.link) ? x.count : 0), 0) : 0);
  return (
    <AdminCtx.Provider value={{ me, toast, fail, refreshTodo }}>
      <div className={'adm' + (open ? ' open' : '')}>
        <nav className="side" aria-label="主菜单">
          <div className="lg"><img src="/icon.svg" alt="" width={30} height={30} /><span>HeartLink<small>管理后台</small></span></div>
          <div className="menu">
            <Go to="/" l="工作台" i="home" on={loc.pathname === '/'} n={0} />
            {MENU.map(([g, l]) => [g, l.filter((m) => ok(m.r))] as const).filter(([, l]) => l.length).map(([g, l]) => <div key={g} className="mg"><small>{g}</small>{l.map((m) => <Go key={m.l} to={m.to} l={m.l} i={m.i} on={loc.pathname.split('/')[1] === m.to.slice(1).split('?')[0] && (m.on?.(kind) ?? true)} n={count(m.todo)} />)}</div>)}
          </div>
          <div className="who"><span className="av">{me.name.slice(0, 1)}</span><span><b>{me.name}</b>{ROLE[me.role]}{me.lead ? '主管' : ''}</span><button onClick={() => api.post('/logout').finally(out)} aria-label="退出登录" title="退出登录"><Ico n="out" s={18} /></button></div>
        </nav>
        <button className="shade" aria-label="关闭菜单" onClick={() => setOpen(false)} />
        <div className="mainc">
          <header className="topb">
            <button className="mbtn" aria-label="打开菜单" aria-expanded={open} onClick={() => setOpen(true)}><Ico n="menu" /></button>
            {ok(['reviewer', 'support', 'ops']) && <form role="search" onSubmit={(e) => { e.preventDefault(); nav('/members?q=' + encodeURIComponent(q.trim())); }}><Ico n="search" s={17} /><input className="inp" type="search" value={q} onChange={(e) => setQ(e.target.value)} placeholder="搜索会员号、手机号、昵称" aria-label="搜索会员" /></form>}
            <div className="e">{me.dev && <span className="tag a">开发环境</span>}<span className="mu num">日本时间 {new Date().toLocaleTimeString('zh-CN', { timeZone: 'Asia/Tokyo', hour: '2-digit', minute: '2-digit' })}</span></div>
          </header>
          <main className="cnt">
            <Routes>
              <Route path="/" element={<Home />} />
              <Route path="/reviews" element={<G r={['reviewer']}><Reviews key={kind} /></G>} />
              {PAGES.map(([p, r, el]) => <Route key={p} path={p} element={<G r={r}>{el}</G>} />)}
              <Route path="*" element={<Navigate to="/" replace />} />
            </Routes>
          </main>
        </div>
      </div>
      {msg && <div className="toast" role="status">{msg}</div>}
    </AdminCtx.Provider>
  );
}

function App() {
  const [me, set] = useState<Me | null | undefined>(undefined), [e, setE] = useState<Error | null>(null);
  const load = useCallback(() => { setE(null); api.get('/me').then(set).catch((x) => (x.status === 401 ? set(null) : setE(x))); }, []);
  useEffect(() => { load(); const f = () => set(null); window.addEventListener('hl:logout', f); return () => window.removeEventListener('hl:logout', f); }, [load]);
  if (e) return <div className="lgn"><Card><Err e={e} retry={load} /></Card></div>;
  if (me === undefined) return <Loading />;
  return me ? <Shell me={me} out={() => set(null)} /> : <Login done={load} />;
}

createRoot(document.getElementById('root')!).render(<StrictMode><BrowserRouter><App /></BrowserRouter></StrictMode>);
