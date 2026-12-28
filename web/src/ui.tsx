import { useEffect, useId, useRef, useState, type CSSProperties, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { Link, useNavigate } from 'react-router-dom';
import { photo } from './format';
import { options } from './dict';

const P: Record<string, ReactNode> = {
  cards: <><rect x="6" y="3.5" width="12" height="16" rx="2.5" /><path d="M3.5 7v10.5A2.5 2.5 0 0 0 6 20M20.5 7v10.5A2.5 2.5 0 0 1 18 20" /></>,
  heart: <path d="M12 20s-7.5-4.6-7.5-10.2A4.3 4.3 0 0 1 12 7a4.3 4.3 0 0 1 7.5 2.8C19.5 15.4 12 20 12 20z" />,
  chat: <path d="M4 5.5h16V16H9l-5 4z" />,
  mm: <><circle cx="9" cy="8" r="3.2" /><path d="M3.5 19c.6-3.4 2.8-5.2 5.5-5.2s4.9 1.8 5.5 5.2M16.5 5.5l1 2.1 2.3.3-1.7 1.6.4 2.3-2-1.1-2 1.1.4-2.3-1.7-1.6 2.3-.3z" /></>,
  me: <><circle cx="12" cy="8" r="3.6" /><path d="M5 20c.8-4 3.6-6.2 7-6.2s6.2 2.2 7 6.2" /></>,
  x: <path d="M6 6l12 12M18 6L6 18" />,
  star: <path d="M12 4l2.4 5 5.4.6-4 3.7 1.1 5.3L12 16l-4.9 2.6 1.1-5.3-4-3.7 5.4-.6z" />,
  filter: <path d="M4 6h16M7 12h10M10 18h4" />,
  shield: <><path d="M12 3.5l7 2.6v5.2c0 4.4-3 7.7-7 9.2-4-1.5-7-4.8-7-9.2V6.1z" /><path d="M8.8 12l2.2 2.2 4.2-4.4" /></>,
  pin: <><path d="M12 21s-6-5.6-6-11a6 6 0 0 1 12 0c0 5.4-6 11-6 11z" /><circle cx="12" cy="10" r="2.2" /></>,
  lock: <><rect x="5.5" y="10.5" width="13" height="9.5" rx="2" /><path d="M8.5 10.5V8a3.5 3.5 0 0 1 7 0v2.5" /></>,
  check: <path d="M5 12.5l4.2 4.2L19 7" />,
  more: <><circle cx="5.5" cy="12" r="1.3" /><circle cx="12" cy="12" r="1.3" /><circle cx="18.5" cy="12" r="1.3" /></>,
  send: <path d="M4 12l16-7-5.5 15-3-6z" />,
  cam: <><path d="M4 8h3.5L9 5.5h6L16.5 8H20v11H4z" /><circle cx="12" cy="13.5" r="3.5" /></>,
  plus: <path d="M12 5v14M5 12h14" />,
  bell: <path d="M6 16.5V11a6 6 0 0 1 12 0v5.5l1.5 1.5h-15zM10 20.5h4" />,
  clock: <><circle cx="12" cy="12" r="8" /><path d="M12 7.5V12l3 2" /></>,
  gear: <><circle cx="12" cy="12" r="3" /><path d="M12 3.5v2.3M12 18.2v2.3M3.5 12h2.3M18.2 12h2.3M6 6l1.6 1.6M16.4 16.4L18 18M6 18l1.6-1.6M16.4 7.6L18 6" /></>,
  help: <><circle cx="12" cy="12" r="8" /><path d="M9.8 9.5a2.3 2.3 0 0 1 4.4.8c0 1.6-2.2 1.9-2.2 3.4M12 16.7v.1" /></>,
  eye: <><path d="M2.5 12s3.5-6 9.5-6 9.5 6 9.5 6-3.5 6-9.5 6-9.5-6-9.5-6z" /><circle cx="12" cy="12" r="2.6" /></>,
  flag: <path d="M6 21V4M6 4.5h11l-2 4 2 4H6" />,
  cal: <><rect x="4" y="5.5" width="16" height="14" rx="2" /><path d="M4 10h16M8.5 3.5v4M15.5 3.5v4" /></>,
  back: <path d="M14.5 5.5L8 12l6.5 6.5" />,
  right: <path d="M9.5 6l6 6-6 6" />,
  undo: <path d="M8 5L4 9l4 4M4.5 9H14a5.5 5.5 0 0 1 0 11h-4" />,
  warn: <><path d="M12 4.5l8.5 15h-17z" /><path d="M12 10v4.5M12 17v.1" /></>,
  block: <><circle cx="12" cy="12" r="8" /><path d="M6.5 6.5l11 11" /></>,
  phone: <><rect x="7" y="3" width="10" height="18" rx="2" /><path d="M11 18h2" /></>,
  share: <path d="M12 15V4M8.5 7.5L12 4l3.5 3.5M7 11H5.5v9h13v-9H17" />,
  gift: <><rect x="4" y="9" width="16" height="11" rx="1.5" /><path d="M3 9h18M12 9v11M12 9c-2-4.5-6.5-4.3-6.5-1.8C5.5 9 9 9 12 9zM12 9c2-4.5 6.5-4.3 6.5-1.8C18.5 9 15 9 12 9z" /></>,
  people: <><circle cx="9" cy="8.5" r="3" /><path d="M3 19c.5-3.4 2.7-5 6-5s5.500 1.600 6 5M15.500 5.800a3 3 0 0 1 0 5.500M17.500 14.300c2 .6 3.200 2.200 3.500 4.700" /></>,
  shop: <path d="M4 9.500L5.500 4.500h13L20 9.500M4 9.500a2.700 2.700 0 0 0 5.300 0 2.700 2.700 0 0 0 5.400 0 2.700 2.700 0 0 0 5.300 0M5.500 12.500v7h13v-7M10 19.500v-4h4v4" />,
  edit: <path d="M5 19l1-4L16.500 4.500l3 3L9 18z" />,
  copy: <><rect x="8.500" y="8.500" width="11" height="11" rx="2" /><path d="M15.500 5.500v-1h-11v11h1" /></>,
  home: <path d="M4 11l8-6.500 8 6.500V19.500h-5.500V14h-5v5.500H4z" />,
  menu: <path d="M4 6.500h16M4 12h16M4 17.500h16" />,
  search: <><circle cx="11" cy="11" r="6" /><path d="M15.500 15.500L20 20" /></>,
  yen: <><circle cx="12" cy="12" r="8.500" /><path d="M8.500 7.500l3.500 4.500 3.500-4.500M12 12v5M9 13h6M9 15.200h6" /></>,
  chart: <path d="M4 4.500v15h16M8.500 16v-4M12.500 16V8M16.500 16v-6" />,
  out: <path d="M14 5H6v14h8M10 12h10M17 9l3 3-3 3" />,
};
export function Ico({ n, s = 22, fill = 'none', w = 1.8, style }: { n: string; s?: number; fill?: string; w?: number; style?: CSSProperties }) {
  return <svg width={s} height={s} viewBox="0 0 24 24" fill={fill} stroke="currentColor" strokeWidth={w} strokeLinecap="round" strokeLinejoin="round" style={{ flex: 'none', ...style }} aria-hidden="true">{P[n]}</svg>;
}

/** big：底部菜单里的一级页面，标题大号、靠左。 */
export function Head({ title, back, right, left, big }: { title: ReactNode; back?: string | true | (() => void); right?: ReactNode; left?: ReactNode; big?: boolean }) {
  const nav = useNavigate();
  const go = () => (typeof back === 'function' ? back() : typeof back === 'string' ? nav(back) : history.state?.idx > 0 ? nav(-1) : nav('/'));
  return (
    <header className={'hd' + (big ? ' big' : '')}>
      <div className="sd">{left ?? (back ? <button className="ib" onClick={go} aria-label="返回"><Ico n="back" s={24} /></button> : null)}</div>
      <h1 className="t">{title}</h1>
      <div className="sd e">{right}</div>
    </header>
  );
}

export function Avatar({ id, size = 50, mm, alt = '' }: { id?: number | null; size?: number; mm?: boolean; alt?: string }) {
  const st = { width: size, height: size };
  if (mm) return <div className="av mm" style={st}><Ico n="mm" s={size * 0.52} /></div>;
  return id ? <img className="av" style={st} src={photo(id, 'thumb')} alt={alt} loading="lazy" /> : <div className="av mm" style={{ ...st, background: '#DCE7E4', color: '#8FA9A4' }}><Ico n="me" s={size * 0.55} /></div>;
}

/** 底部弹层（电脑端为居中对话框）：Esc 关闭，焦点留在弹层里，关闭后回到原来的按钮。 */
export function Sheet({ onClose, title, children, label }: { onClose: () => void; title?: ReactNode; children: ReactNode; label?: string }) {
  const ref = useRef<HTMLDivElement>(null), id = useId(), close = useRef(onClose);
  close.current = onClose;
  useEffect(() => {
    const old = document.activeElement as HTMLElement | null, box = ref.current!;
    box.focus();
    const key = (e: KeyboardEvent) => {
      if (e.key === 'Escape') { e.stopPropagation(); close.current(); }
      if (e.key !== 'Tab') return;
      const f = [...box.querySelectorAll<HTMLElement>('button:not(:disabled),a[href],input,select,textarea')];
      if (!f.length) return;
      if (e.shiftKey && (document.activeElement === f[0] || document.activeElement === box)) { e.preventDefault(); f[f.length - 1].focus(); }
      else if (!e.shiftKey && document.activeElement === f[f.length - 1]) { e.preventDefault(); f[0].focus(); }
    };
    document.addEventListener('keydown', key, true);
    const o = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    return () => { document.removeEventListener('keydown', key, true); document.body.style.overflow = o; old?.focus?.(); };
  }, []);
  return createPortal(
    <div className="ovl" onClick={(e) => e.target === e.currentTarget && onClose()}>
      <div className="sheet" ref={ref} tabIndex={-1} role="dialog" aria-modal="true" aria-labelledby={title ? id : undefined} aria-label={label}>
        {title && <h2 id={id}>{title}</h2>}
        {children}
      </div>
    </div>, document.body);
}

export function Confirm({ title, text, yes, danger, onYes, onClose, no = '取消' }: { title: string; text?: ReactNode; yes: string; danger?: boolean; onYes: () => Promise<void> | void; onClose: () => void; no?: string }) {
  const [b, run] = useBusy();
  return (
    <Sheet onClose={onClose} title={title}>
      {text && <div className="mu" style={{ fontSize: 14 }}>{text}</div>}
      <div className="two" style={{ marginTop: 18 }}>
        <button className="btn sec" onClick={onClose}>{no}</button>
        <button className={'btn ' + (danger ? 'danf' : 'pri')} disabled={b} onClick={() => run(async () => { await onYes(); })}>{yes}</button>
      </div>
    </Sheet>
  );
}

/** 防止重复点击：执行期间 busy 为 true。 */
export function useBusy(): [boolean, (f: () => Promise<void>) => Promise<void>] {
  const [b, set] = useState(false), lock = useRef(false), live = useRef(true);
  useEffect(() => { live.current = true; return () => { live.current = false; }; }, []);
  return [b, async (f) => {
    if (lock.current) return;
    lock.current = true; set(true);
    try { await f(); } finally { lock.current = false; if (live.current) set(false); }
  }];
}

export function Field({ label, req, hint, value, err, children, htmlFor }: { label: string; req?: boolean; hint?: string; value?: ReactNode; err?: string | null; children: ReactNode; htmlFor?: string }) {
  const L = htmlFor ? 'label' : 'legend';
  const inner = <><L className="lab" {...(htmlFor ? { htmlFor } : {})}><span>{label}{req && <em> *</em>}</span>{hint && <span className="o">{hint}</span>}{value && <span className="v">{value}</span>}</L>{children}{err && <div className="help err" role="alert">{err}</div>}</>;
  return htmlFor ? <div className="fld">{inner}</div> : <fieldset className="fld">{inner}</fieldset>;
}

export function Chips({ group, value, onChange, multi, items, max, disabled }: { group?: string; items?: [string, string][]; value: any; onChange: (v: any) => void; multi?: boolean; max?: number; disabled?: boolean }) {
  const list = items ?? options(group!);
  return (
    <div className="chips" role={multi ? 'group' : 'radiogroup'}>
      {list.map(([k, t]) => {
        const on = multi ? (value ?? []).includes(k) : value === k;
        return (
          <button type="button" key={k} className="chip" disabled={disabled} {...(multi ? { 'aria-pressed': on } : { role: 'radio', 'aria-checked': on })}
            onClick={() => { if (!multi) return onChange(k); const v: string[] = value ?? []; if (on) onChange(v.filter((x) => x !== k)); else if (!max || v.length < max) onChange([...v, k]); }}>{t}</button>
        );
      })}
    </div>
  );
}

export function Switch({ on, onChange, label, disabled }: { on: boolean; onChange: (v: boolean) => void; label: string; disabled?: boolean }) {
  return <button type="button" className="sw" role="switch" aria-checked={on} aria-label={label} disabled={disabled} onClick={() => onChange(!on)} />;
}

export function Range({ min, max, lo, hi, onChange, label }: { min: number; max: number; lo: number; hi: number; onChange: (lo: number, hi: number) => void; label: string }) {
  const pc = (v: number) => ((v - min) / (max - min)) * 100;
  return (
    <div className="range">
      <div className="tr"><i style={{ left: pc(lo) + '%', right: 100 - pc(hi) + '%' }} /></div>
      <input type="range" min={min} max={max} value={lo} aria-label={label + '下限'} onChange={(e) => onChange(Math.min(+e.target.value, hi), hi)} />
      <input type="range" min={min} max={max} value={hi} aria-label={label + '上限'} onChange={(e) => onChange(lo, Math.max(+e.target.value, lo))} />
    </div>
  );
}

/** 一组设置项：小标题和白色圆角的列表。 */
export const Group = ({ t, children }: { t: ReactNode; children: ReactNode }) => <section className="grp"><h2>{t}</h2><div className="list">{children}</div></section>;

export const Badges = ({ l, white }: { l: string[]; white?: boolean }) => <>{l.map((b) => <span key={b} className={'vb' + (white ? ' w' : '')}><Ico n="shield" s={13} w={2.2} />{b}</span>)}</>;
export const Lock = ({ t = 'VIP' }: { t?: string }) => <span className="lock"><Ico n="lock" s={12} w={2.3} />{t}</span>;
export const Loading = () => <div className="empty"><div className="spin" role="status" aria-label="正在加载" /></div>;
export function Empty({ icon, title, children, tone = '' }: { icon: string; title: string; children?: ReactNode; tone?: string }) {
  return <div className="empty"><div className={'ring ' + tone}><Ico n={icon} s={34} /></div><h2>{title}</h2>{children}</div>;
}
export const Err = ({ e, retry }: { e: Error; retry?: () => void }) => <Empty icon="warn" title="没有加载成功" tone="a"><p>{e.message}</p>{retry && <button className="btn sec" onClick={retry}>重试</button>}</Empty>;
export const Row = ({ to, onClick, icon, children, e }: { to?: string; onClick?: () => void; icon?: string; children: ReactNode; e?: ReactNode }) => {
  const inner = <>{icon && <span style={{ color: 'var(--pri)', display: 'flex' }}><Ico n={icon} /></span>}<span>{children}</span><span className="e">{e}<Ico n="right" s={16} /></span></>;
  return to ? <Link className="li" to={to}>{inner}</Link> : <button className="li" onClick={onClick}>{inner}</button>;
};
/** 滚动锁定以外的简单数据加载。 */
export function useLoad<T = any>(f: () => Promise<T>, deps: unknown[] = []): [T | null, () => Promise<void>, Error | null, (v: T | null) => void] {
  const [d, set] = useState<T | null>(null), [e, setE] = useState<Error | null>(null), n = useRef(0);
  const load = async () => { const k = ++n.current; try { const v = await f(); if (k === n.current) { set(v); setE(null); } } catch (x) { if (k === n.current) setE(x as Error); } };
  useEffect(() => { set(null); setE(null); load(); return () => { n.current++; }; }, deps); // eslint-disable-line
  return [d, load, e, set];
}
