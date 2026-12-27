import { createElement, Fragment, type ReactNode } from 'react';

/**
 * 界面语言。源码里的文字一律写中文，构建时由 web/i18n-plugin.ts 换成对 t()、j() 的调用，日文在 ja.json 里按中文原文查。
 * 选择顺序：网址里的 ?lang= → 以前选过的（Cookie hl_lang，和官网页面、服务器共用）→ 系统或浏览器的首选语言 → 中文。
 */
export type Lang = 'zh' | 'ja';
const ok = (l: string | null | undefined): Lang | null => (l === 'ja' || l === 'zh' ? l : null);
const keep = (l: Lang) => { document.cookie = `hl_lang=${l}; Path=/; Max-Age=31536000; SameSite=Lax${location.protocol === 'https:' ? '; Secure' : ''}`; };
function pick(): Lang {
  const asked = ok(new URLSearchParams(location.search).get('lang'));
  if (asked) { keep(asked); return asked; }
  const chosen = ok(/(?:^|; )hl_lang=(\w+)/.exec(document.cookie)?.[1]);
  if (chosen) return chosen;
  for (const l of navigator.languages ?? [navigator.language]) { if (/^ja\b/i.test(l)) return 'ja'; if (/^(zh|yue)\b/i.test(l)) return 'zh'; }
  return 'zh';
}
export const lang = pick();
document.documentElement.lang = lang === 'ja' ? 'ja' : 'zh-CN';
if (lang === 'ja') document.querySelector('link[rel=manifest]')?.setAttribute('href', '/manifest.ja.webmanifest'); // 添加到主屏幕时的说明和快捷入口

// 日文只在需要时下载
const [ui, words]: Record<string, string>[] = lang === 'ja' ? await Promise.all([import('./ja.json'), import('../../shared/ja.json')]).then((l) => l.map((m) => m.default)) : [{}, {}];

/** 换语言：记住选择并重新打开当前页面，程序里已经取好的文字和服务器返回的内容才会一起换。 */
export function setLang(l: Lang) {
  keep(l);
  const q = new URLSearchParams(location.search);
  q.delete('lang');
  location.replace(location.pathname + (q.size ? '?' + q : ''));
}

const HOLE = /\{(\d+)\}/;
/** 普通文字。 */
export const t = (key: string, ...a: unknown[]): string => (ui[key] ?? key).replace(/\{(\d+)\}/g, (_, i) => String(a[+i] ?? ''));
/** 中间夹着链接、加粗等元素的文字。 */
export function j(key: string, ...a: ReactNode[]): ReactNode {
  if (a.every((x) => x === null || x === undefined || typeof x !== 'object')) return t(key, ...a.map((x) => (typeof x === 'boolean' ? '' : x)));
  return createElement(Fragment, null, ...(ui[key] ?? key).split(HOLE).map((s, i) => (i % 2 ? a[+s] : s)));
}
/** 选项、地名、兴趣等固定的词（shared/dict.json）。查不到就原样显示。 */
export const L = (x: string | null | undefined): string => (x ? words[x] ?? x : '');
