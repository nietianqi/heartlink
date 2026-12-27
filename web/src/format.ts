export const yen = (n: number) => n.toLocaleString('ja-JP');
const p2 = (n: number) => String(n).padStart(2, '0');
/** 所有时间按日本时间显示。 */
const jst = (s: string) => { const d = new Date(new Date(s).getTime() + 9 * 3600e3); return { y: d.getUTCFullYear(), m: d.getUTCMonth() + 1, d: d.getUTCDate(), h: d.getUTCHours(), i: d.getUTCMinutes(), w: d.getUTCDay(), day: Math.floor(d.getTime() / 86400e3) }; };
const today = () => Math.floor((Date.now() + 9 * 3600e3) / 86400e3);
export const WEEK = ['周日', '周一', '周二', '周三', '周四', '周五', '周六'];
export const hm = (s: string) => { const t = jst(s); return `${t.h}:${p2(t.i)}`; };
export const ymd = (s: string) => { const t = jst(s); return `${t.y} 年 ${t.m} 月 ${t.d} 日`; };
/** 带星期的日期，约见面时用。 */
export const mdw = (s: string) => `${md(s)}（${WEEK[jst(s).w]}）${hm(s)}`;
export const md = (s: string) => { const t = jst(s); return `${t.m} 月 ${t.d} 日`; };
export const mdhm = (s: string) => `${md(s)} ${hm(s)}`;
/** 列表里的时间：今天显示几点，昨天，一周内显示周几，更早显示日期。 */
export const when = (s: string) => { const t = jst(s), n = today() - t.day; return n <= 0 ? hm(s) : n === 1 ? '昨天' : n < 7 ? WEEK[t.w] : md(s); };
export const stamp = (s: string) => { const t = jst(s), n = today() - t.day; return (n <= 0 ? '今天 ' : n === 1 ? '昨天 ' : md(s) + ' ') + hm(s); };
export const photo = (id: number | undefined | null, size: 'full' | 'card' | 'thumb' = 'card') => (id ? `/api/photos/${id}/${size}` : '');
