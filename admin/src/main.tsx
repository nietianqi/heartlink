import { StrictMode, useCallback, useEffect, useRef, useState, type FormEvent } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter, NavLink, Navigate, Route, Routes, useLocation, useNavigate, Link } from 'react-router-dom';
import { api } from './api';
import { AdminCtx, ROLE, ago, can, useEvery, Card, Err, Load, Loading, Page, Nothing, useA, type Me } from './kit';
import { Reviews } from './pages/reviews';
import { Reports, Report } from './pages/reports';
import { Members, MemberDetail } from './pages/members';
import { Mm } from './pages/mm';
import { Support } from './pages/support';
import { Orders } from './pages/orders';
import { Config } from './pages/config';
import { Metrics } from './pages/metrics';
import { Staff } from './pages/staff';
import './style.css';

const MENU: [string, string, string[], (kind: string) => boolean][] = [
  ['/reviews?kind=photo', '资料审核', ['reviewer'], (k) => k !== 'age'],
  ['/reviews?kind=age', '证件审核', ['reviewer'], (k) => k === 'age'],
  ['/reports', '举报处理', ['reviewer'], () => true],
  ['/members', '会员管理', ['reviewer', 'support', 'ops'], () => true],
  ['/mm', '红娘工作台', ['matchmaker'], () => true],
  ['/support', '客服消息', ['support'], () => true],
  ['/orders', '订单与退款', ['support', 'finance', 'ops'], () => true],
  ['/config', '内容与配置', ['ops'], () => true],
  ['/metrics', '数据看板', ['ops', 'finance'], () => true],
  ['/staff', '权限与日志', [], () => true],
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
      <h1>HeartLink 管理后台</h1><p className="mu" style={{ marginBottom: 18 }}>{step ? '两步验证' : '仅限工作人员使用'}</p>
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

function Home() {
  const { me } = useA();
  return <Page t={`${me.name}，你好`} sub={new Date().toLocaleDateString('zh-CN', { timeZone: 'Asia/Tokyo', month: 'long', day: 'numeric', weekday: 'long' })}>
    <Load f={() => api.get('/dashboard')}>{(d) => <>
      <h2 style={{ marginBottom: 8 }}>待办</h2>
      <div className="qs" style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fill,minmax(210px,1fr))' }}>{d.todo.map((x: any) => <Link key={x.label} className="q" to={x.link}><div className="l">{x.label}</div><div className="v">{x.count}</div><div className="s">{x.count && x.oldest ? '最早的已等 ' + ago(x.oldest) : x.count ? ' ' : '没有待办'}</div></Link>)}</div>
      <h2 style={{ margin: '20px 0 8px' }}>今天</h2>
      <div className="qs">{[['注册', d.today.registered], ['完成认证', d.today.verified], ['配对', d.today.matches], ['活跃会员', d.today.active]].map(([l, v]) => <div key={l} className="q"><div className="l">{l}</div><div className="v">{v}</div></div>)}</div>
    </>}</Load>
  </Page>;
}

/** 按角色显示页面。必须定义在 Shell 外面：写在里面的话，Shell 每次刷新都会重建整个页面，正在填的内容会丢。 */
function G({ r, children }: { r: string[]; children: React.ReactNode }) {
  const { me } = useA();
  return can(me, ...r) ? <>{children}</> : <Nothing>你的角色（{ROLE[me.role]}）不能使用这个页面。</Nothing>;
}

function Shell({ me, out }: { me: Me; out: () => void }) {
  const [msg, setMsg] = useState<string | null>(null), t = useRef(0), nav = useNavigate(), loc = useLocation(), [q, setQ] = useState(''), [todo, setTodo] = useState(0);
  const toast = useCallback((s: string) => { setMsg(s); clearTimeout(t.current); t.current = window.setTimeout(() => setMsg(null), 3200); }, []);
  const fail = useCallback((e: unknown) => toast((e as Error).message || '操作没有成功'), [toast]);
  const refreshTodo = useCallback(() => { api.get('/dashboard').then((d) => setTodo(d.todo.reduce((a: number, x: any) => a + x.count, 0))).catch(() => {}); }, []);
  useEffect(refreshTodo, [refreshTodo]);
  useEvery(60, refreshTodo);
  const kind = new URLSearchParams(loc.search).get('kind') ?? 'photo', ok = (r: string[]) => can(me, ...r);
  return (
    <AdminCtx.Provider value={{ me, toast, fail, todo, refreshTodo }}>
      <div className="adm">
        <nav className="side" aria-label="主菜单">
          <div className="lg">HeartLink<small>管理后台</small></div>
          <NavLink to="/" end className={({ isActive }) => (isActive ? 'on' : '')}>工作台{todo > 0 && <span className="tag r">{todo > 99 ? '99+' : todo}</span>}</NavLink>
          {MENU.filter((m) => ok(m[2])).map(([to, l, , on]) => <Link key={l} to={to} className={loc.pathname.startsWith(to.split('?')[0]) && on(kind) ? 'on' : ''}>{l}</Link>)}
          <div className="who"><b>{me.name}</b>{ROLE[me.role]}{me.lead ? '主管' : ''}<br /><button onClick={() => api.post('/logout').finally(out)}>退出登录</button></div>
        </nav>
        <div className="mainc">
          <header className="topb">
            {ok(['reviewer', 'support', 'ops']) && <form role="search" onSubmit={(e) => { e.preventDefault(); nav('/members?q=' + encodeURIComponent(q.trim())); }}><input className="inp" type="search" value={q} onChange={(e) => setQ(e.target.value)} placeholder="搜索会员号、手机号、昵称" aria-label="搜索会员" /></form>}
            <div className="e">{me.dev && <span className="tag a">开发环境</span>}<span className="mu">日本时间 {new Date().toLocaleTimeString('zh-CN', { timeZone: 'Asia/Tokyo', hour: '2-digit', minute: '2-digit' })}</span></div>
          </header>
          <main className="cnt">
            <Routes>
              <Route path="/" element={<Home />} />
              <Route path="/reviews" element={<G r={['reviewer']}><Reviews key={kind} /></G>} />
              <Route path="/reports" element={<G r={['reviewer']}><Reports /></G>} />
              <Route path="/reports/:id" element={<G r={['reviewer']}><Report /></G>} />
              <Route path="/members" element={<G r={['reviewer', 'support', 'ops']}><Members /></G>} />
              <Route path="/members/:id" element={<G r={['reviewer', 'support', 'ops']}><MemberDetail /></G>} />
              <Route path="/mm" element={<G r={['matchmaker']}><Mm /></G>} />
              <Route path="/support" element={<G r={['support']}><Support /></G>} />
              <Route path="/orders" element={<G r={['support', 'finance', 'ops']}><Orders /></G>} />
              <Route path="/config" element={<G r={['ops']}><Config /></G>} />
              <Route path="/metrics" element={<G r={['ops', 'finance']}><Metrics /></G>} />
              <Route path="/staff" element={<G r={[]}><Staff /></G>} />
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
