// HeartLink Service Worker：离线外壳、静态资源缓存、推送通知。接口和照片从不缓存。
const V = 'hl-4';
const APP = '/index.html'; // App 外壳。首页在没登录时是给搜索引擎和新访客看的介绍页，不能当外壳用
const SHELL = [APP, '/offline.html', '/manifest.webmanifest', '/icons/icon-192.png', '/icons/badge-96.png'];

self.addEventListener('install', (e) => {
  e.waitUntil(caches.open(V).then((c) => c.addAll(SHELL)));
});
self.addEventListener('activate', (e) => {
  e.waitUntil(caches.keys().then((ks) => Promise.all(ks.filter((k) => k !== V).map((k) => caches.delete(k))))
    // 打开页面的请求由浏览器自己发：由这里转发的话，会被标成站内点击，服务器就不会按浏览器语言换页面了
    .then(() => self.registration.navigationPreload?.enable()).then(() => self.clients.claim()));
});
self.addEventListener('message', (e) => { if (e.data === 'skipWaiting') self.skipWaiting(); });

self.addEventListener('fetch', (e) => {
  const u = new URL(e.request.url);
  if (e.request.method !== 'GET' || u.origin !== location.origin || u.pathname.startsWith('/api/') || u.pathname === '/ws') return;
  if (e.request.mode === 'navigate') {
    // 页面：优先网络；断网时 App 页面用缓存的外壳，再不行显示离线页
    e.respondWith(Promise.resolve(e.preloadResponse).then((r) => r || fetch(e.request)).then((r) => {
      if (r.ok && r.headers.get('X-Shell')) { const c = r.clone(); e.waitUntil(caches.open(V).then((x) => x.put(APP, c))); }
      return r;
    }).catch(async () => (await caches.match(APP)) || (await caches.match('/offline.html'))));
    return;
  }
  if (u.pathname.startsWith('/assets/') || u.pathname.startsWith('/icons/')) {
    e.respondWith(caches.match(e.request).then((hit) => hit || fetch(e.request).then((r) => {
      if (r.ok) { const c = r.clone(); e.waitUntil(caches.open(V).then((x) => x.put(e.request, c))); }
      return r;
    })));
  }
});

self.addEventListener('push', (e) => {
  let d = {};
  try { d = e.data.json(); } catch { d = { title: 'HeartLink', body: '你有新的通知／新しいお知らせがあります' }; }
  e.waitUntil((async () => {
    const wins = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
    // 正在看这个对话时不再弹通知
    if (d.link && wins.some((w) => w.focused && new URL(w.url).pathname === d.link)) return;
    await self.registration.showNotification(d.title || 'HeartLink', { body: d.body || '', icon: '/icons/icon-192.png', badge: '/icons/badge-96.png', tag: d.link || d.type, data: { link: d.link || '/' } });
  })());
});
self.addEventListener('notificationclick', (e) => {
  e.notification.close();
  const link = e.notification.data?.link || '/';
  e.waitUntil((async () => {
    const wins = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
    for (const w of wins) { w.postMessage({ go: link }); return w.focus(); }
    return self.clients.openWindow(link);
  })());
});
