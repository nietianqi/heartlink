// 生成公开页面用的图片：App 截图（web/public/shots）和分享到微信、LINE、小红书等处显示的预览图（web/public/og）。
// 改了 App 界面、页面标题或新增页面后运行：npm run images，再重新打包前端。画面里的人物都是虚构的演示会员。
import { readFileSync, rmSync } from 'node:fs';
import path from 'node:path';
import { launch } from './browser.mjs';
import { start } from './server.mjs';

const PUB = path.join(import.meta.dirname, '../web/public'), srv = await start(8290), browser = await launch();
try {
  const [a, b] = await Promise.all([browser.page(srv.web, 375, 650, 2), browser.page(srv.web, 375, 650, 2)]);
  await a.login('09000000001');
  await b.login('09000000009');
  for (const p of [a, b]) await p.ev(/* 不显示“添加到主屏幕” */ `localStorage.setItem('hl_install', String(Date.now() + 864e5))`);
  // 截图一：每日推荐
  await a.goto('/');
  await a.see('今日推荐');
  await a.until(`[...document.images].every((i)=>i.complete)`);
  await a.shot(path.join(PUB, 'shots/recs.webp'));
  // 截图二：聊天里的防诈骗提示
  const post = (p, u, body) => p.ev(`fetch(${JSON.stringify(u)},{method:'POST',headers:{'Content-Type':'application/json','X-HL':'1'},body:${JSON.stringify(JSON.stringify(body))}}).then((r)=>r.json())`);
  await a.ev(`fetch('/api/recs').then((r)=>r.text())`);
  await b.ev(`fetch('/api/recs').then((r)=>r.text())`);
  await post(b, '/api/likes', { to: 1 });
  const { match: { threadId } } = await post(a, '/api/likes', { to: 9 });
  const say = async (p, text) => { await p.fill('textarea', text); await p.click('发送'); await p.see(text); };
  await b.goto('/chat/' + threadId);
  await a.goto('/chat/' + threadId);
  await say(a, '你好，看到你也喜欢徒步，最近去过哪里？');
  await b.see('最近去过哪里');
  await say(b, '上个月去了高尾山，红叶很好看');
  await a.see('红叶很好看');
  await say(b, '对了，我最近做投资收益不错，要不要一起？');
  await a.see('要不要一起');
  await a.see('可能涉及投资推销');
  await a.until(`!document.querySelector('.mat')`, 5000, '没有弹窗盖住聊天');
  await a.ev('document.activeElement.blur()');
  await a.shot(path.join(PUB, 'shots/chat.webp'));

  // 预览图：每个页面一张
  const urls = [...(await (await fetch(srv.web + '/sitemap.xml')).text()).matchAll(/<loc>(.*?)<\/loc>/g)].map((m) => new URL(m[1]).pathname);
  const shot = 'data:image/webp;base64,' + readFileSync(path.join(PUB, 'shots/recs.webp')).toString('base64');
  rmSync(path.join(PUB, 'og'), { recursive: true, force: true });
  const p = await browser.page(srv.web, 1200, 630), done = new Set();
  for (const u of urls) {
    const html = await (await fetch(srv.web + u)).text(), file = html.match(/og:image" content="[^"]*\/og\/([^"]+)"/)[1];
    if (done.has(file)) continue;
    done.add(file);
    const ja = u === '/ja' || u.startsWith('/ja/'), home = u === '/' || u === '/ja', h1 = html.match(/<h1>(.*?)<\/h1>/)[1];
    await p.html(`<html lang="${ja ? 'ja' : 'zh-Hans'}"><style>
      *{box-sizing:border-box;margin:0}body{width:1200px;height:630px;background:#14423F;color:#fff;font-family:${ja ? '"Yu Gothic UI","Hiragino Sans"' : '"Microsoft YaHei","PingFang SC"'},"Noto Sans CJK SC",sans-serif;padding:72px 80px;display:flex;flex-direction:column;position:relative;overflow:hidden}
      b{font-size:34px;letter-spacing:.5px;color:#F6D58E}h1{font-size:${h1.length > 22 ? 62 : 72}px;line-height:1.32;margin:auto 0;width:${home ? 640 : 1040}px;text-wrap:balance;word-break:${ja ? 'auto-phrase' : 'keep-all'};overflow-wrap:anywhere}
      p{font-size:28px;opacity:.85}img{position:absolute;right:90px;top:70px;width:340px;border-radius:34px 34px 0 0;border:10px solid #0B2F2D}</style>
      <b>HeartLink</b><h1>${h1}</h1><p>${ja ? '日本で暮らす中国人・華人の婚活　18歳未満利用禁止' : '在日华人认真找结婚对象　未满 18 岁禁止使用'}</p>${home ? `<img src="${shot}">` : ''}</html>`);
    await p.until(`[...document.images].every((i)=>i.complete)`);
    await p.shot(path.join(PUB, 'og', file));
  }
  console.log(`已生成 2 张截图和 ${done.size} 张预览图`);
} finally {
  await browser.close();
  await srv.stop();
}
