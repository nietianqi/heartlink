// 用本机的 Edge 或 Chrome（无界面模式）操作页面。只用 Node 自带的功能，不需要安装别的包。
import { spawn } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';

const BROWSERS = [
  process.env.BROWSER,
  'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
  '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
  '/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge',
  '/usr/bin/google-chrome', '/usr/bin/chromium', '/usr/bin/chromium-browser',
];
export const OUT = path.join(import.meta.dirname, 'out'); // 失败时的截图放这里
export const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const s = JSON.stringify;

export async function launch() {
  const exe = BROWSERS.find((x) => x && existsSync(x));
  if (!exe) throw new Error('没有找到 Edge 或 Chrome。请用环境变量 BROWSER 指定浏览器程序的路径');
  const dir = mkdtempSync(path.join(tmpdir(), 'heartlink-e2e-'));
  const proc = spawn(exe, ['--headless=new', '--remote-debugging-port=0', '--user-data-dir=' + dir, '--no-first-run', '--disable-gpu', '--hide-scrollbars', 'about:blank'], { stdio: ['ignore', 'ignore', 'pipe'] });
  const url = await new Promise((ok, no) => {
    let text = '';
    proc.stderr.on('data', (d) => { text += d; const m = text.match(/ws:\/\/\S+/); if (m) ok(m[0]); });
    setTimeout(() => no(new Error('浏览器没有启动：' + text)), 20000).unref();
  });
  const ws = new WebSocket(url), wait = new Map(), subs = [];
  await new Promise((r) => { ws.onopen = r; });
  let id = 0;
  ws.onmessage = (e) => {
    const m = JSON.parse(e.data);
    if (!m.id) { subs.forEach((f) => f(m)); return; }
    const [ok, no] = wait.get(m.id);
    wait.delete(m.id);
    if (m.error) no(new Error(m.error.message)); else ok(m.result);
  };
  const send = (method, params = {}, sessionId) => new Promise((ok, no) => { wait.set(++id, [ok, no]); ws.send(s({ id, method, params, sessionId })); });

  const { userAgent } = await send('Browser.getVersion');
  /** 打开一个新页面。每个页面的登录状态互不相干。lang 是浏览器的语言，固定下来，测试结果才不会随电脑的语言变。 */
  const page = async (base, w = 375, h = 667, scale = 1, lang = 'zh-CN') => {
    const { browserContextId } = await send('Target.createBrowserContext');
    const { targetId } = await send('Target.createTarget', { url: 'about:blank', browserContextId });
    const { sessionId } = await send('Target.attachToTarget', { targetId, flatten: true });
    const c = (m, q) => send(m, q, sessionId), errors = [];
    subs.push((m) => {
      if (m.sessionId !== sessionId) return;
      if (m.method === 'Runtime.exceptionThrown') errors.push((m.params.exceptionDetails.exception?.description ?? m.params.exceptionDetails.text).slice(0, 300));
      if (m.method === 'Log.entryAdded' && m.params.entry.level === 'error') errors.push(m.params.entry.text + ' ' + (m.params.entry.url ?? ''));
    });
    await Promise.all([c('Page.enable'), c('Runtime.enable'), c('Log.enable'), c('DOM.enable'), c('Emulation.setUserAgentOverride', { userAgent: userAgent.replace('Headless', ''), acceptLanguage: lang })]);
    const size = (w, h, scale = 1) => c('Emulation.setDeviceMetricsOverride', { width: w, height: h, deviceScaleFactor: scale, mobile: w < 768 });
    await size(w, h, scale);

    const ev = async (expression) => {
      const r = await c('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true });
      if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description ?? r.exceptionDetails.text);
      return r.result.value;
    };
    const until = async (x, ms = 15000, what = x) => {
      for (const end = Date.now() + ms; Date.now() < end;) { try { if (await ev(`!!(${x})`)) return; } catch { /* 页面正在跳转 */ } await sleep(50); }
      throw new Error(`等不到：${what}\n    页面 ${await ev('location.pathname')}：${(await ev('document.body.innerText')).slice(0, 300).replace(/\n+/g, ' / ')}`);
    };
    // 按文字找按钮、链接、选项；先找完全一致的，再找包含的。打开弹层时只在弹层里找
    const find = (t) => `(()=>{const top=[...document.querySelectorAll('.sheet')].at(-1)??document;const l=[...top.querySelectorAll('button,a,[role=radio],[role=tab],label,summary')].filter(e=>e.getClientRects().length);const n=(e)=>(e.getAttribute('aria-label')||e.innerText||'').trim();return l.find(e=>n(e)===${s(t)})||l.find(e=>n(e).includes(${s(t)}))})()`;
    const setValue = (sel, v) => `(()=>{const e=document.querySelector(${s(sel)});const p={TEXTAREA:HTMLTextAreaElement,SELECT:HTMLSelectElement}[e.tagName]??HTMLInputElement;Object.getOwnPropertyDescriptor(p.prototype,'value').set.call(e,${s(v)});e.dispatchEvent(new Event(e.tagName==='SELECT'?'change':'input',{bubbles:true}))})()`;

    const p = {
      errors, ev, until, size,
      goto: async (u) => {
        await c('Page.navigate', { url: base + u });
        await sleep(100);
        await until(`document.readyState==='complete'&&!document.querySelector('.boot .spin,.empty .spin')`, 10000);
        await sleep(100);
      },
      see: (t, ms) => until(`document.body.innerText.includes(${s(t)})`, ms, `文字“${t}”出现`),
      gone: (t, ms) => until(`!document.body.innerText.includes(${s(t)})`, ms, `文字“${t}”消失`),
      text: () => ev('document.body.innerText'),
      click: async (t) => { await until(`(()=>{const e=${find(t)};return e&&!e.disabled})()`, 15000, `可以点的“${t}”`); await ev(`(()=>{const e=${find(t)};e.scrollIntoView({block:'center'});e.click()})()`); await sleep(100); },
      fill: async (sel, v) => { await until(`document.querySelector(${s(sel)})`, 15000, `输入框 ${sel}`); await ev(setValue(sel, v)); await sleep(50); },
      shot: async (file) => { mkdirSync(path.dirname(file), { recursive: true }); const r = await c('Page.captureScreenshot', { format: file.endsWith('.webp') ? 'webp' : 'png', quality: file.endsWith('.webp') ? 82 : undefined }); writeFileSync(file, Buffer.from(r.data, 'base64')); },
      html: async (html) => { const { frameTree } = await c('Page.getFrameTree'); await c('Page.setDocumentContent', { frameId: frameTree.frame.id, html }); await ev('document.fonts.ready.then(()=>1)'); },
      /** 会员登录：开发环境会把验证码显示在页面上。 */
      login: async (phone) => {
        await p.goto('/login/sms');
        await p.otp(phone);
        await until(`!location.pathname.startsWith('/login')`);
        await sleep(200);
      },
      otp: async (phone) => {
        await p.fill('#t', phone);
        await p.click('发送验证码');
        await p.see('验证码是');
        await p.fill('.code input', (await p.text()).match(/验证码是 (\d{6})/)[1]);
      },
      /** 后台登录：密码加两步验证，开发环境会显示当前验证码。 */
      staff: async (user) => {
        await p.goto('/');
        await p.fill('#l', user);
        await p.fill('#p', 'heartlink-dev');
        await p.click('下一步');
        await p.see('两步验证');
        await p.fill('#c', (await p.text()).match(/当前验证码 (\d{6})/)[1]);
        await p.click('登录');
        await p.see('，你好');
      },
    };
    return p;
  };
  return { page, close: async () => { try { await send('Browser.close'); } catch { /* 已经关了 */ } ws.close(); await sleep(400); try { rmSync(dir, { recursive: true, force: true }); } catch { /* 临时目录，系统会清理 */ } } };
}
