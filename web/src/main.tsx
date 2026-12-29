import { StrictMode, useEffect, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter, Link, Navigate, NavLink, Route, Routes, useLocation, useNavigate } from 'react-router-dom';
import './style.css';
import { api } from './api';
import { Provider, useApp } from './ctx';
import { inApp, register } from './pwa';
import { Avatar, Ico } from './ui';
import { InvitedPage, Welcome, Login, Register, Onboarding, WaitlistPage, BannedPage, RestorePage } from './pages/auth';
import { AgePage, ProgressPage } from './pages/verify';
import { Home, MemberPage, FiltersPage } from './pages/discover';
import { LikesPage } from './pages/likes';
import { ChatPage, SupportPage } from './pages/chat';
import { PlansPage, CheckoutPage, MembershipPage, CardReturn, DevCard } from './pages/pay';
import { MmPage, MmBook, MmContract, MmRecPage, MmSingle } from './pages/mm';
import { EventPage, EventPeople, EventsPage, InvitePage, PartnersPage } from './pages/more';
import { MePage, EditProfile, SettingsPage, CompaniesPage, BlocksPage, NoticesPage, SafetyPage, AppealPage, DeletePage, InstallPage, ContactPage } from './pages/me';
import { LegalPage, LEGAL } from './pages/legal';
import { CertsPage, ValuesPage } from './pages/trust';
import { StoryPage } from './pages/steady';

const TABS = [['/', 'cards', '推荐'], ['/likes', 'heart', '心动'], ['/chat', 'chat', '消息'], ['/mm', 'mm', '红娘'], ['/me', 'me', '我的']] as const;

/** 不在底部菜单里的页面，算在哪一项下面。 */
const UNDER: [RegExp, string][] = [[/^\/(certs|values|story|notices|settings|safety|membership|plans|support|install)/, '/me'], [/^\/(u\/|filters)/, '/']];

function Nav() {
  const { me, pub } = useApp(), u = me.unread ?? {}, t = me.plan?.tier, here = useLocation().pathname, at = UNDER.find(([r]) => r.test(here))?.[1];
  const n: Record<string, number> = { '/likes': u.likes, '/chat': u.messages, '/mm': u.mm, '/me': u.notices };
  const more = ([['/events', 'cal', '线下活动', pub.meetups.enabled], ['/invite', 'gift', '邀请朋友', pub.invite.enabled && me.verified], ['/partners', 'shop', '生活服务', pub.partners.enabled]] as [string, string, string, boolean][]).filter((x) => x[3]);
  return (
    <nav className="nav" aria-label="主导航">
      <Link to="/" className="logo">HeartLink</Link>
      {TABS.map(([to, i, l]) => <NavLink key={to} to={to} end={to === '/'} className={({ isActive }) => (isActive || at === to ? 'on' : '')}><Ico n={i} s={23} />{l}{n[to] > 0 && <span className="dot" aria-label={`${n[to]} 条未读`}>{n[to] > 99 ? '99+' : n[to]}</span>}</NavLink>)}
      {more.length > 0 && <i className="more" />}
      {more.map(([to, i, l]) => <NavLink key={to} to={to} className={({ isActive }) => 'sub2' + (isActive ? ' on' : '')}><Ico n={i} s={22} />{l}</NavLink>)}
      {me.plan && <Link to={me.plan.beta || t !== 'FREE' ? '/membership' : '/plans'} className="vipbox"><b>{me.plan.beta ? '内测会员' : t === 'FREE' ? '普通会员' : t + ' 会员'}</b><span className="xs">{me.plan.beta ? '内测期间免费使用全部 VIP 权益' : t === 'FREE' ? '开通 VIP 查看谁喜欢我' : '查看会员权益和到期日'}</span></Link>}
    </nav>
  );
}

/** 互相喜欢时弹出的全屏页（M01）。已经打开和这个人的聊天时（比如从通知点进来）不弹，免得盖住消息。 */
function MatchModal() {
  const { match, setMatch, me, reload } = useApp(), nav = useNavigate(), here = useLocation().pathname === '/chat/' + match?.threadId;
  useEffect(() => { if (here) setMatch(null); }, [here]); // eslint-disable-line
  useEffect(() => {
    if (!match) return;
    api.post(`/matches/${match.id}/seen`).then(() => reload()).catch(() => {});
    const k = (e: KeyboardEvent) => e.key === 'Escape' && setMatch(null);
    addEventListener('keydown', k);
    return () => removeEventListener('keydown', k);
  }, [match?.id]); // eslint-disable-line
  if (!match || here) return null;
  const go = (text = '') => { setMatch(null); nav('/chat/' + match.threadId, { state: { text } }); };
  return (
    <div className="mat" role="dialog" aria-modal="true" aria-label="配对成功">
      <h1>互相喜欢了！</h1>
      <p style={{ opacity: 0.9, marginTop: 6 }}>你和{match.peer.name}都喜欢了对方</p>
      <div className="pics"><Avatar id={me.photo?.id} size={112} alt="我" /><Avatar id={match.peer.photos[0]} size={112} alt={match.peer.name} /></div>
      {match.openers.length > 0 && <p className="sm" style={{ opacity: 0.85, marginBottom: 8 }}>可以这样开场</p>}
      {match.openers.map((o) => <button key={o} className="op" onClick={() => go(o)}>{o}</button>)}
      <div style={{ width: '100%', maxWidth: 320, marginTop: 24 }} className="stack">
        <button className="btn lk2" autoFocus onClick={() => go()}>发消息打招呼</button>
        <button className="btn" style={{ border: '1.5px solid rgba(255,255,255,.6)' }} onClick={() => setMatch(null)}>继续看推荐</button>
      </div>
    </div>
  );
}

function Shell() {
  const { me, online } = useApp(), loc = useLocation(), nav = useNavigate();
  const [update, setUpdate] = useState<(() => void) | null>(null), [hideIn, setHideIn] = useState(false);
  useEffect(() => { register((f) => setUpdate(() => f), (l) => nav(l)); }, []); // eslint-disable-line
  useEffect(() => { scrollTo(0, 0); }, [loc.pathname]);
  const top = (
    <>
      {!online && <div className="ban full red" role="status"><Ico n="warn" s={18} />没有连接网络，恢复后会自动更新</div>}
      {inApp && !hideIn && <div className="ban full"><Ico n="warn" s={18} /><span style={{ flex: 1 }}>你正在{inApp}里浏览。请点右上角菜单，用 {/iPhone|iPad/.test(navigator.userAgent) ? 'Safari' : 'Chrome'} 打开，才能保存登录状态和接收通知。{inApp === 'LINE' && <> <a className="link" href={location.origin + '/?openExternalBrowser=1'}>用浏览器打开</a></>}</span><button aria-label="关闭提示" onClick={() => setHideIn(true)}><Ico n="x" s={18} /></button></div>}
      {update && <div className="ban full" role="status"><Ico n="bell" s={18} /><span style={{ flex: 1 }}>有新版本可用</span><button className="link" onClick={update}>立即更新</button></div>}
    </>
  );
  const legal = Object.keys(LEGAL).map((k) => <Route key={k} path={'/' + k} element={<LegalPage id={k} />} />);
  const stage = me.login ? me.stage : 'out';
  const page = (els: React.ReactNode) => <main className="main">{top}<Routes>{legal}{els}</Routes></main>;

  if (stage === 'out') return page(<><Route path="/" element={<Welcome />} /><Route path="/invite/:code" element={<InvitedPage />} /><Route path="/login/:channel" element={<Login />} /><Route path="*" element={<Navigate to="/" replace state={{ next: loc.pathname }} />} /></>);
  if (stage === 'declare') return page(<Route path="*" element={<Register />} />);
  if (stage === 'waitlist') return page(<Route path="*" element={<WaitlistPage />} />);
  if (stage === 'banned' || stage === 'disabled') return page(<Route path="*" element={<BannedPage />} />);
  if (stage === 'pending_delete') return page(<Route path="*" element={<RestorePage />} />);
  if (stage === 'onboarding') return page(<><Route path="/onboarding" element={<Onboarding />} /><Route path="/settings/delete" element={<DeletePage />} /><Route path="*" element={<Navigate to="/onboarding" replace />} /></>);

  const browse = stage === 'active' || stage === 'need_age';
  const tabbed = /^\/(likes|mm|me)?$/.test(loc.pathname) || loc.pathname === '/chat';
  const nav2 = browse || loc.pathname === '/me';
  return (
    <div className={'app' + (nav2 ? ' withnav' : '')}>
      {nav2 && <div className={tabbed ? '' : 'pcnav'}><Nav /></div>}
      <main className={'main' + (tabbed && nav2 ? ' tabbed' : '')}>
        {top}
        <Routes>
          {legal}
          <Route path="/" element={browse ? <Home /> : <Navigate to="/progress" replace />} />
          <Route path="/onboarding" element={stage !== 'rejected' && me.progress.age.status === 'none' ? <Navigate to="/age" replace state={{ first: true }} /> : <Navigate to="/me/edit" replace />} />
          <Route path="/progress" element={<ProgressPage />} />
          <Route path="/age" element={<AgePage />} />
          <Route path="/u/:id" element={<MemberPage />} />
          <Route path="/filters" element={<FiltersPage />} />
          <Route path="/likes" element={<LikesPage />} />
          <Route path="/chat" element={<ChatPage />} />
          <Route path="/chat/:id" element={<ChatPage />} />
          <Route path="/support" element={<SupportPage />} />
          <Route path="/plans" element={<PlansPage />} />
          <Route path="/checkout/:item" element={<CheckoutPage />} />
          <Route path="/membership" element={<MembershipPage />} />
          <Route path="/card/return" element={<CardReturn />} />
          <Route path="/dev/card" element={<DevCard />} />
          <Route path="/mm" element={<MmPage />} />
          <Route path="/mm/book" element={<MmBook />} />
          <Route path="/mm/rec/:id" element={<MmRecPage />} />
          <Route path="/mm/contract/:id" element={<MmContract />} />
          <Route path="/mm/single/:id" element={<MmSingle />} />
          <Route path="/invite" element={<InvitePage />} />
          <Route path="/invite/:code" element={<Navigate to="/invite" replace />} />
          <Route path="/events" element={<EventsPage />} />
          <Route path="/events/:id" element={<EventPage />} />
          <Route path="/events/:id/people" element={<EventPeople />} />
          <Route path="/partners" element={<PartnersPage />} />
          <Route path="/me" element={<MePage />} />
          <Route path="/me/edit" element={<EditProfile />} />
          <Route path="/certs" element={<CertsPage />} />
          <Route path="/values" element={<ValuesPage />} />
          <Route path="/story" element={<StoryPage />} />
          <Route path="/notices" element={<NoticesPage />} />
          <Route path="/settings" element={<SettingsPage />} />
          <Route path="/settings/companies" element={<CompaniesPage />} />
          <Route path="/settings/blocks" element={<BlocksPage />} />
          <Route path="/settings/contact/:channel" element={<ContactPage />} />
          <Route path="/settings/delete" element={<DeletePage />} />
          <Route path="/install" element={<InstallPage />} />
          <Route path="/safety" element={<SafetyPage />} />
          <Route path="/safety/appeal" element={<AppealPage />} />
          <Route path="*" element={<Navigate to="/" replace />} />
        </Routes>
      </main>
      <MatchModal />
    </div>
  );
}

// 从哪个公开页面点进来注册的，只在这次打开期间保存，注册成功时一起提交，用来统计哪些页面带来了会员
const from = new URLSearchParams(location.search).get('from');
if (from) sessionStorage.setItem('hl_from', from);
if (from || /[?&]lang=/.test(location.search)) history.replaceState(history.state, '', location.pathname);

createRoot(document.getElementById('root')!).render(<StrictMode><BrowserRouter><Provider><Shell /></Provider></BrowserRouter></StrictMode>);
