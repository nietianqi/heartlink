import { createContext, useContext, useEffect, useRef, useState, type ReactNode } from 'react';
import { useSearchParams } from 'react-router-dom';
import { label } from '../../web/src/dict';
import { Sheet, useBusy, useLoad, Err, Loading, Ico } from '../../web/src/ui';

export { dict, label, options } from '../../web/src/dict';
export { yen, ymd, md, mdhm, hm, when, stamp, WEEK } from '../../web/src/format';
export { Sheet, Confirm, useBusy, Field, Chips, Switch, Range, Ico, Loading, Empty, Err, useLoad } from '../../web/src/ui';

export type Me = { id: number; name: string; login: string; role: string; lead: boolean; dev: boolean };
export const ROLE: Record<string, string> = { reviewer: '审核', matchmaker: '红娘', support: '客服', ops: '运营', finance: '财务', admin: '管理员' };
type Ctx = { me: Me; toast: (t: string) => void; fail: (e: unknown) => void; refreshTodo: () => void };
export const AdminCtx = createContext<Ctx>(null as never);
export const useA = () => useContext(AdminCtx);
export const can = (me: Me, ...roles: string[]) => me.role === 'admin' || roles.includes(me.role);

/** 执行一次操作：防重复点击，失败时提示。返回 true 表示成功。 */
export function useAct(): [boolean, (f: () => Promise<unknown>, ok?: string) => Promise<boolean>] {
  const [b, run] = useBusy(), { toast, fail, refreshTodo } = useA();
  return [b, async (f, ok) => { let good = false; await run(async () => { try { await f(); good = true; if (ok) toast(ok); refreshTodo(); } catch (e) { fail(e); } }); return good; }];
}

export const Tag = ({ c = '', children }: { c?: '' | 'g' | 'a' | 'r' | 'b' | 'p'; children: ReactNode }) => <span className={'tag ' + c}>{children}</span>;
export const KV = ({ k, children }: { k: string; children: ReactNode }) => <div className="kv"><b>{k}</b><span>{children ?? '—'}</span></div>;
export const Card = ({ t, e, children, cls = '' }: { t?: ReactNode; e?: ReactNode; children: ReactNode; cls?: string }) => <section className={'card ' + cls}>{t && <div className="ct"><h3>{t}</h3>{e && <div className="ce">{e}</div>}</div>}{children}</section>;
export const Page = ({ t, sub, e, children }: { t: ReactNode; sub?: ReactNode; e?: ReactNode; children: ReactNode }) => <><div className="pt"><div className="ph"><h1>{t}</h1>{sub && <div className="mu">{sub}</div>}</div>{e && <div className="ce">{e}</div>}</div>{children}</>;
/** 一个数字：标题、数值、说明。 */
export const Stat = ({ l, v, s, red, on, go }: { l: ReactNode; v: ReactNode; s?: ReactNode; red?: boolean; on?: boolean; go?: () => void }) => { const c = 'q' + (red ? ' red' : '') + (on ? ' on' : ''), x = <><div className="l">{l}</div><div className="v">{v}</div>{s && <div className="s">{s}</div>}</>; return go ? <button className={c} onClick={go}>{x}</button> : <div className={c}>{x}</div>; };
/** 人名旁边的小头像。 */
export const Pic = ({ id, s = 34 }: { id?: number | null; s?: number }) => (id ? <img className="pic" src={'/admin-api/mm/photos/' + id} alt="" loading="lazy" width={s} height={s} style={{ width: s, height: s }} /> : <i className="pic" style={{ width: s, height: s }}><Ico n="me" s={s * .6} /></i>);
/** 花了多少分钟：选填，用来统计红娘工时。 */
export const Min = ({ v, on }: { v: string; on: (v: string) => void }) => <div className="fld" style={{ marginTop: 14 }}><label className="lab" htmlFor="min">花了多少分钟<span className="o">选填，用来统计工时</span></label><div className="bar" style={{ margin: 0 }}><input id="min" className="inp n" inputMode="numeric" maxLength={3} value={v} onChange={(e) => on(e.target.value.replace(/\D/g, ''))} />{[10, 30, 60].map((n) => <button key={n} type="button" className="chip" onClick={() => on(String(n))}>{n}</button>)}</div></div>;
/** 名额用了多少的横条。 */
export const Meter = ({ v, max }: { v: number; max: number }) => <span className="meter" aria-hidden="true"><i style={{ width: Math.min(100, max ? (v / max) * 100 : 0) + '%' }} /></span>;
export const Nothing = ({ children }: { children: ReactNode }) => <div className="none">{children}</div>;

export function Tabs({ items, value, onChange }: { items: [string, ReactNode, number?][]; value: string; onChange: (v: string) => void }) {
  return <div className="tabs" role="tablist">{items.map(([k, t, n]) => <button key={k} role="tab" aria-selected={k === value} onClick={() => onChange(k)}>{t}{n ? <i>{n}</i> : null}</button>)}</div>;
}
export function Pager({ page, total, size = 50, onPage }: { page: number; total: number; size?: number; onPage: (p: number) => void }) {
  const last = Math.max(0, Math.ceil(total / size) - 1);
  return <div className="pager"><span className="mu">共 {total.toLocaleString()} 条</span>{last > 0 && <><button className="btn sec s" disabled={page <= 0} onClick={() => onPage(page - 1)}>上一页</button><span>{page + 1} / {last + 1}</span><button className="btn sec s" disabled={page >= last} onClick={() => onPage(page + 1)}>下一页</button></>}</div>;
}
/** 等待时长：不到 1 小时显示分钟，不到 2 天显示小时，更长显示天。 */
export const ago = (s: string) => { const m = Math.max(0, Math.round((Date.now() - Date.parse(s)) / 60000)); return m < 60 ? m + ' 分钟' : m < 2880 ? Math.floor(m / 60) + ' 小时' : Math.floor(m / 1440) + ' 天'; };
export const left = (s: string) => { const m = Math.round((Date.parse(s) - Date.now()) / 60000); return m <= 0 ? '已超时 ' + ago(s) : '剩余 ' + (m < 60 ? m + ' 分钟' : Math.floor(m / 60) + ' 小时'); };
export const who = (u: { gender?: string | null; age?: number | null; pref?: string | null; city?: string | null }) => [label('gender', u.gender), u.age, (u.city ?? u.pref) || null].filter(Boolean).join(' · ');

/** 带输入框的确认弹窗：说明必填时未填不能提交。 */
export function Ask({ title, text, label: lab, yes, danger, min = 1, max = 500, initial = '', rows = 4, extra, picks, onYes, onClose, placeholder }: { picks?: string[]; title: string; text?: ReactNode; label: string; yes: string; danger?: boolean; min?: number; max?: number; initial?: string; rows?: number; extra?: ReactNode; placeholder?: string; onYes: (v: string) => Promise<boolean | void>; onClose: () => void }) {
  const [v, set] = useState(initial), [b, run] = useBusy(), n = [...v.trim()].length;
  return (
    <Sheet onClose={onClose} title={title}>
      {text && <div className="mu" style={{ marginBottom: 10 }}>{text}</div>}
      <label className="lab" htmlFor="ask">{lab}{min > 0 && <em>*</em>}{min > 1 && <span className={'v ' + (n < min ? 'mu' : 'okt')}>{n} / 至少 {min} 字</span>}</label>
      {picks && <div className="bar" style={{ flexWrap: 'wrap', marginBottom: 8 }}>{picks.map((x) => <button key={x} className="btn sec s" aria-pressed={v.includes(x)} onClick={() => set(v.includes(x) ? v.replace(x, '').replace(/^；|；(?=；|$)/g, '') : [v.trim(), x].filter(Boolean).join('；'))}>{x}</button>)}</div>}
      <textarea id="ask" className="inp" rows={rows} maxLength={max} value={v} autoFocus placeholder={placeholder} onChange={(e) => set(e.target.value)} />
      {extra}
      <div className="acts"><button className="btn sec" onClick={onClose}>取消</button><button className={'btn ' + (danger ? 'danf' : 'pri')} disabled={b || n < min} onClick={() => run(async () => { if ((await onYes(v.trim())) !== false) onClose(); })}>{yes}</button></div>
    </Sheet>
  );
}

/** 点击放大查看的图片。 */
export function Zoom({ src, alt, style, cls = '' }: { src: string; alt: string; style?: React.CSSProperties; cls?: string }) {
  const [o, set] = useState(false), [bad, setBad] = useState(false);
  useEffect(() => setBad(false), [src]);
  if (bad) return <div className={'zoom off ' + cls} style={style}>图片已删除或看不了</div>;
  return <><button className={'zoom ' + cls} style={style} onClick={() => set(true)} aria-label={'放大' + alt}><img src={src} alt={alt} onError={() => setBad(true)} /></button>
    {o && <div className="big" role="dialog" aria-label={alt} onClick={() => set(false)}><img src={src} alt={alt} /><button autoFocus className="btn sec s" onKeyDown={(e) => e.key === 'Escape' && set(false)}>关闭</button></div>}</>;
}

/** 客服、红娘共用的聊天框。 */
export function Talk({ list, onSend, name, placeholder }: { list: any[]; onSend: (t: string) => Promise<boolean>; name: string; placeholder?: string }) {
  const [v, set] = useState(''), ref = useRef<HTMLDivElement>(null), n = list.length;
  useEffect(() => { ref.current!.scrollTop = 1e9; }, [n]);
  const go = async () => { const t = v.trim(); if (t && await onSend(t)) set(''); };
  return (
    <div className="talk">
      <div className="msgs" ref={ref}>
        {n === 0 && <Nothing>还没有消息</Nothing>}
        {list.map((m) => m.sender === 'system' ? <div key={m.id} className="sys">{m.text}</div> : <div key={m.id} className={'ms' + (m.sender === 'member' ? '' : ' me')}><p>{m.text}</p><span>{m.sender === 'member' ? name + ' · ' : ''}{stampOf(m.at)}</span></div>)}
      </div>
      <div className="send"><textarea className="inp" rows={2} maxLength={1000} value={v} aria-label="回复内容" placeholder={placeholder ?? '输入回复，Ctrl + Enter 发送'} onChange={(e) => set(e.target.value)} onKeyDown={(e) => { if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) { e.preventDefault(); go(); } }} /><button className="btn pri" disabled={!v.trim()} onClick={go}>发送</button></div>
    </div>
  );
}
import { stamp as stampOf } from '../../web/src/format';

/** 加载数据并处理加载中、失败两种状态；重新加载时保留原来的内容。 */
export function Load<T = any>({ f, deps = [], children }: { f: () => Promise<T>; deps?: unknown[]; children: (d: T, reload: () => Promise<void>, set: (v: T) => void) => ReactNode }) {
  const [d, reload, e, set] = useLoad<T>(f, deps);
  return e && !d ? <Err e={e} retry={reload} /> : d ? <>{children(d, reload, set)}</> : <Loading />;
}
/** 读写地址栏参数，刷新和后退都能保持筛选条件。 */
export function useQ(): [(k: string, d?: string) => string, (o: Record<string, string | number | null>) => void] {
  const [q, set] = useSearchParams();
  return [(k, d = '') => q.get(k) ?? d, (o) => set((p) => { const n = new URLSearchParams(p); for (const [k, v] of Object.entries(o)) v === null || v === '' ? n.delete(k) : n.set(k, String(v)); return n; }, { replace: true })];
}
/** 每隔一段时间执行一次；页面在后台时暂停。 */
export function useEvery(sec: number, f: () => void) {
  const r = useRef(f); r.current = f;
  useEffect(() => { const t = setInterval(() => { if (!document.hidden) r.current(); }, sec * 1000); return () => clearInterval(t); }, [sec]);
}
export const Lock = ({ t }: { t: string }) => <span className="mu"><Ico n="lock" s={13} /> {t}</span>;
export const PSTAT: Record<string, [string, 'g' | 'a' | 'r' | '']> = { pending: ['待审', 'a'], approved: ['已通过', 'g'], rejected: ['已驳回', 'r'], rejected_restrict: ['驳回并限制', 'r'], none: ['未提交', ''], reviewing: ['审核中', 'a'], resubmit: ['需补件', 'a'], failed: ['未通过', 'r'], canceled: ['已取消', ''] };
export const USTAT: Record<string, [string, 'g' | 'a' | 'r' | '']> = { onboarding: ['注册中', ''], open: ['正常', 'g'], waitlist: ['候补', 'a'], banned: ['已封禁', 'r'], disabled: ['已停用', 'r'], deleting: ['注销中', 'a'], deleted: ['已注销', ''] };
export const St = ({ m, v }: { m: Record<string, [string, any]>; v: string }) => <Tag c={m[v]?.[1]}>{m[v]?.[0] ?? v}</Tag>;
