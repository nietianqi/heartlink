import { api, track } from './api';

const ua = navigator.userAgent;
export const isIOS = /iPhone|iPad|iPod/.test(ua) || (/Macintosh/.test(ua) && navigator.maxTouchPoints > 1);
export const installed = () => matchMedia('(display-mode: standalone)').matches || (navigator as any).standalone === true;
/** 在 LINE、微信等 App 里打开时，登录状态、安装和通知都不可靠。 */
export const inApp = /\bLine\//i.test(ua) ? 'LINE' : /MicroMessenger/i.test(ua) ? '微信' : /FBAN|FBAV|Instagram/i.test(ua) ? '这个 App' : null;

let prompt: any = null;
const subs = new Set<() => void>();
addEventListener('beforeinstallprompt', (e) => { e.preventDefault(); prompt = e; subs.forEach((f) => f()); });
addEventListener('appinstalled', () => { prompt = null; subs.forEach((f) => f()); });
export const onInstallable = (f: () => void) => { subs.add(f); return () => { subs.delete(f); }; };
export const canPrompt = () => !!prompt;
export async function install(): Promise<boolean> {
  if (!prompt) return false;
  track('install_prompt');
  prompt.prompt();
  const r = await prompt.userChoice;
  prompt = null;
  return r.outcome === 'accepted';
}

/** 注册 Service Worker；有新版本时通知页面。 */
export function register(onUpdate: (apply: () => void) => void, go: (link: string) => void) {
  if (!('serviceWorker' in navigator) || !import.meta.env.PROD) return;
  let refreshing = false;
  const had = !!navigator.serviceWorker.controller;
  navigator.serviceWorker.addEventListener('controllerchange', () => { if (had && !refreshing) { refreshing = true; location.reload(); } });
  navigator.serviceWorker.addEventListener('message', (e) => { if (e.data?.go) go(e.data.go); });
  navigator.serviceWorker.register('/sw.js').then((r) => {
    const ask = (w: ServiceWorker | null) => { if (w && navigator.serviceWorker.controller) onUpdate(() => w.postMessage('skipWaiting')); };
    ask(r.waiting);
    r.addEventListener('updatefound', () => { const w = r.installing; w?.addEventListener('statechange', () => { if (w.state === 'installed') ask(w); }); });
    setInterval(() => r.update().catch(() => {}), 3600e3);
  }).catch(() => {});
}

export type PushState = 'unsupported' | 'need_install' | 'denied' | 'on' | 'off';
export async function pushState(vapid: string | null): Promise<PushState> {
  if (!('PushManager' in window) || !('Notification' in window)) return isIOS && !installed() ? 'need_install' : 'unsupported';
  if (!vapid) return 'unsupported';
  if (Notification.permission === 'denied') return 'denied';
  const r = await navigator.serviceWorker.getRegistration();
  return (await r?.pushManager.getSubscription()) ? 'on' : 'off';
}
export async function enablePush(vapid: string): Promise<boolean> {
  if ((await Notification.requestPermission()) !== 'granted') return false;
  const r = await navigator.serviceWorker.ready;
  const key = Uint8Array.from(atob(vapid.replace(/-/g, '+').replace(/_/g, '/')), (c) => c.charCodeAt(0));
  const s = (await r.pushManager.getSubscription()) ?? (await r.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: key }));
  const j = s.toJSON();
  await api.post('/push/subscribe', { endpoint: j.endpoint, p256dh: j.keys!.p256dh, auth: j.keys!.auth });
  track('push_granted');
  return true;
}
export async function disablePush() {
  const r = await navigator.serviceWorker?.getRegistration(), s = await r?.pushManager.getSubscription();
  if (!s) return;
  await api.post('/push/unsubscribe', { endpoint: s.endpoint }).catch(() => {});
  await s.unsubscribe();
}
