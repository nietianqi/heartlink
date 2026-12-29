import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { api } from './api';

export type Tier = 'FREE' | 'VIP' | 'SVIP';
export interface Plan { tier: Tier; beta: boolean; until: string | null; plan: string | null; grace: boolean; autoRenew: boolean; likesLeft: number | null; chatsLeft: number | null; supersLeft: number; gift: boolean; giftDays: number }
export interface Brief { id: number; name: string; age: number; pref: string; city: string; occupation: string | null; height: number | null; badges: string[]; tags: string[]; photos: number[]; morePhotos: number }
export interface Full extends Brief { active: string; bio: string | null; allTags: string[]; fields: { k: string; v: string }[]; ideal: string | null; likesYou?: boolean; superYou?: boolean; note?: string | null; single?: { price: number; id: number | null; status: string | null; blocked: string | null } | null; liked?: boolean; threadId?: number | null; kind?: string; values?: { percent: number; same: { q: string; a: string }[]; talk: string[] } | null }
export interface Match { id: number; threadId: number; peer: Brief; openers: string[] }
export type Me = any;
export type Pub = any;
type Ev = { t: string; [k: string]: any };

interface App {
  pub: Pub; me: Me; reload: () => Promise<Me>; online: boolean;
  toast: (s: string, bad?: boolean) => void;
  /** 统一处理接口错误：显示提示。 */
  fail: (e: unknown) => void;
  on: (f: (e: Ev) => void) => () => void;
  match: Match | null; setMatch: (m: Match | null) => void;
}
const Ctx = createContext<App>(null as any);
export const useApp = () => useContext(Ctx);

export function Provider({ children }: { children: ReactNode }) {
  const [pub, setPub] = useState<Pub>(null), [me, setMe] = useState<Me>(null), [err, setErr] = useState(false);
  const [msg, setMsg] = useState<{ s: string; bad: boolean; n: number } | null>(null);
  const [match, setMatch] = useState<Match | null>(null), [online, setOnline] = useState(navigator.onLine);
  const ls = useRef(new Set<(e: Ev) => void>()), seen = useRef(0);

  const toast = useCallback((s: string, bad = false) => setMsg({ s, bad, n: Date.now() }), []);
  const fail = useCallback((e: unknown) => toast(e instanceof Error ? e.message : '操作没有成功', true), [toast]);
  const reload = useCallback(async () => {
    const m = await api.get('/me');
    setMe(m);
    if (m.newMatch && m.newMatch.id !== seen.current) { seen.current = m.newMatch.id; setMatch(m.newMatch); }
    return m;
  }, []);
  const on = useCallback((f: (e: Ev) => void) => { ls.current.add(f); return () => { ls.current.delete(f); }; }, []);

  const boot = useCallback(() => { setErr(false); Promise.all([api.get('/public').then(setPub), reload()]).catch(() => setErr(true)); }, [reload]);
  useEffect(boot, [boot]);
  useEffect(() => {
    const out = () => setMe((m: Me) => (m?.login ? { login: false } : m));
    const up = () => { setOnline(true); reload().catch(() => {}); }, down = () => setOnline(false);
    const vis = () => { if (document.visibilityState === 'visible') reload().catch(() => {}); };
    addEventListener('hl:logout', out); addEventListener('online', up); addEventListener('offline', down); document.addEventListener('visibilitychange', vis);
    return () => { removeEventListener('hl:logout', out); removeEventListener('online', up); removeEventListener('offline', down); document.removeEventListener('visibilitychange', vis); };
  }, [reload]);
  useEffect(() => { if (!msg) return; const t = setTimeout(() => setMsg(null), msg.bad ? 4200 : 2600); return () => clearTimeout(t); }, [msg]);

  // 实时消息：断线后逐步加长间隔重连；页面回到前台时立刻重连
  const uid = me?.login && me.stage !== 'banned' ? me.id : 0;
  useEffect(() => {
    if (!uid) return;
    let ws: WebSocket | null = null, timer = 0, beat = 0, wait = 1000, stop = false, bump = 0;
    // 告诉服务器页面在前台还是后台；在后台时新消息改发推送
    const tell = () => { if (ws?.readyState === 1) ws.send(document.visibilityState === 'visible' ? 'ping' : 'away'); };
    const open = () => {
      if (stop || ws && ws.readyState <= 1) return;
      ws = new WebSocket(location.origin.replace(/^http/, 'ws') + '/ws');
      ws.onopen = () => { wait = 1000; tell(); ls.current.forEach((f) => f({ t: 'open' })); beat = window.setInterval(tell, 25000); };
      ws.onmessage = (e) => {
        if (e.data === 'pong') return;
        const m = JSON.parse(e.data);
        ls.current.forEach((f) => f(m));
        clearTimeout(bump); // 未读数合并刷新
        bump = window.setTimeout(() => reload().catch(() => {}), 400);
      };
      ws.onclose = () => { clearInterval(beat); if (!stop) { timer = window.setTimeout(open, wait); wait = Math.min(30000, wait * 2); } };
    };
    const vis = () => { tell(); if (document.visibilityState === 'visible') { clearTimeout(timer); open(); } };
    open();
    document.addEventListener('visibilitychange', vis);
    return () => { stop = true; clearTimeout(timer); clearTimeout(bump); clearInterval(beat); document.removeEventListener('visibilitychange', vis); ws?.close(); };
  }, [uid, reload]);

  const v = useMemo(() => ({ pub, me, reload, toast, fail, on, match, setMatch, online }), [pub, me, reload, toast, fail, on, match, online]);
  return (
    <Ctx.Provider value={v}>
      {pub && me ? children : (
        <div className="boot">{err ? <><p>连接不上服务器，请检查网络。</p><button className="btn pri s" onClick={boot}>重试</button></> : <div className="spin" role="status" aria-label="正在加载" />}</div>
      )}
      <div className="toast-w" role="status" aria-live="polite">{msg && <div key={msg.n} className={'toast' + (msg.bad ? ' bad' : '')}>{msg.s}</div>}</div>
    </Ctx.Provider>
  );
}
