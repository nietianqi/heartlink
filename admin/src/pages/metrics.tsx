import { useEffect, useMemo, useRef, useState } from 'react';
import { api, img, qs } from '../api';
import { Chips, label, Load, Page, Stat, Tag, useQ, yen } from '../kit';

const SERIES: [string, string, string][] = [['registered', '注册人数', '人'], ['verified', '完成认证人数', '人'], ['matches', '配对数', '对'], ['revenue', '收入（扣除退款）', '日元']];
const COLOR = '#257DE0';
type P = { k: string; name: string; v: Record<string, number> };

/** 按日、周（周一开始）、月汇总。 */
function group(daily: any[], by: string): P[] {
  const out = new Map<string, P>();
  for (const r of daily) {
    const d = new Date(r.day + 'T00:00:00Z');
    let k = r.day;
    if (by === 'week') { d.setUTCDate(d.getUTCDate() - ((d.getUTCDay() + 6) % 7)); k = d.toISOString().slice(0, 10); }
    if (by === 'month') k = r.day.slice(0, 7);
    let p = out.get(k);
    if (!p) { const [y, m, dd] = k.split('-'); out.set(k, (p = { k, name: by === 'month' ? `${y} 年 ${+m} 月` : `${+m} 月 ${+dd} 日${by === 'week' ? ' 起一周' : ''}`, v: { registered: 0, verified: 0, matches: 0, revenue: 0 } })); }
    for (const s of SERIES) p.v[s[0]] += r[s[0]];
  }
  return [...out.values()];
}
const nice = (m: number) => { if (m <= 4) return 4; const e = 10 ** Math.floor(Math.log10(m)); for (const f of [1, 2, 4, 5, 8, 10]) if (f * e >= m && (f * e) % 4 === 0) return f * e; return Math.ceil(m / (4 * e)) * 4 * e || 4; };

function Columns({ data, k, title, unit }: { data: P[]; k: string; title: string; unit: string }) {
  const box = useRef<HTMLDivElement>(null), [w, setW] = useState(480), [at, setAt] = useState<number | null>(null);
  useEffect(() => { const o = new ResizeObserver(([e]) => setW(Math.max(240, e.contentRect.width))); o.observe(box.current!); return () => o.disconnect(); }, []);
  const H = 170, L = 46, B = 22, T = 10, max = nice(Math.max(...data.map((d) => d.v[k]))), pw = w - L - 4, ph = H - T - B, band = pw / data.length, bw = Math.max(1, Math.min(24, band - 2)), y = (v: number) => T + ph - (v / max) * ph;
  const every = Math.max(1, Math.ceil(data.length / Math.max(2, Math.floor(pw / 76)))), sum = data.reduce((a, d) => a + d.v[k], 0), cur = at == null ? null : data[at];
  const short = (p: P) => { const s = p.k.split('-'); return s.length === 2 ? `${s[0]}/${+s[1]}` : `${+s[1]}/${+s[2]}`; };
  return <section className="card"><div className="ct"><h3>{title}</h3><span className="mu ce">合计 {yen(sum)} {unit}</span></div>
    <div className="ch" ref={box} onMouseLeave={() => setAt(null)}>
      <svg height={H} viewBox={`0 0 ${w} ${H}`} role="img" aria-label={`${title}，合计 ${sum} ${unit}。按左右方向键查看每一项。`} tabIndex={0} onBlur={() => setAt(null)} onKeyDown={(e) => { const n = { ArrowRight: 1, ArrowLeft: -1 }[e.key]; if (n) { e.preventDefault(); setAt((x) => Math.min(data.length - 1, Math.max(0, x == null ? (n > 0 ? 0 : data.length - 1) : x + n))); } }}>
        {[0, 1, 2, 3, 4].map((i) => <g key={i}><line x1={L} x2={w} y1={y((max / 4) * i)} y2={y((max / 4) * i)} stroke={i ? '#E8EDEC' : '#C9D3D1'} strokeWidth={1} /><text x={L - 7} y={y((max / 4) * i) + 4} textAnchor="end">{max >= 1e4 ? (max / 4) * i / 1e3 + (i ? 'K' : '') : yen((max / 4) * i)}</text></g>)}
        {data.map((d, i) => { const v = d.v[k], x = L + band * i + (band - bw) / 2, h = (v / max) * ph, r = Math.min(4, bw / 2, h); return <g key={d.k}>
          {i % every === 0 && <text x={L + band * (i + .5)} y={H - 5} textAnchor="middle">{short(d)}</text>}
          {v > 0 && <path fill={COLOR} opacity={at == null || at === i ? 1 : .45} d={`M${x} ${T + ph}V${T + ph - h + r}q0 ${-r} ${r} ${-r}h${bw - 2 * r}q${r} 0 ${r} ${r}V${T + ph}z`} />}
          <rect x={L + band * i} y={T} width={band} height={ph + B} fill="transparent" onMouseEnter={() => setAt(i)} /></g>; })}
      </svg>
      {cur && <div className="tip" role="status" style={{ left: Math.min(w - 60, Math.max(60, L + band * (at! + .5))), top: Math.max(30, y(cur.v[k]) - 6) }}><b>{yen(cur.v[k])} {unit}</b><span className="mu">{cur.name}</span></div>}
    </div></section>;
}

const State = ({ m }: { m: any }) => { const t = /≥(\d+)%/.exec(m.target); if (!t || m.target.includes('月）')) return <span className="mu">—</span>; if (m.rate == null) return <Tag>没有数据</Tag>; return m.rate >= +t[1] ? <Tag c="g">✓ 达标</Tag> : <Tag c="a">! 未达标</Tag>; };

export function Metrics() {
  const [q, setQ] = useQ(), days = q('days', '30'), gender = q('gender'), by = q('by', +days > 60 ? 'week' : 'day'), [table, setT] = useState(false), key = qs({ days, gender });
  return <Page t="数据看板" e={<a className="btn sec" href={img('/metrics/export' + key)} download>导出 CSV</a>}>
    <div className="bar"><Chips items={[['7', '近 7 天'], ['30', '近 30 天'], ['90', '近 90 天'], ['365', '近 1 年']]} value={days} onChange={(v) => setQ({ days: v, by: null })} /><span style={{ width: 8 }} /><Chips items={[['', '全部'], ['m', '男'], ['f', '女']]} value={gender} onChange={(v) => setQ({ gender: v })} /><span style={{ width: 8 }} /><Chips items={[['day', '按日'], ['week', '按周'], ['month', '按月']]} value={by} onChange={(v) => setQ({ by: v })} /></div>
    <Load f={() => api.get('/metrics' + key)} deps={[key]}>{(d) => <Body d={d} by={by} gender={gender} table={table} setT={setT} />}</Load>
  </Page>;
}
function Body({ d, by, gender, table, setT }: any) {
  const data = useMemo(() => group(d.daily, by), [d, by]), r = d.pool.f ? d.pool.m / d.pool.f : null;
  return <>
    <div className="qs">{[['认证会员', d.pool.m + d.pool.f, `男 ${d.pool.m}，女 ${d.pool.f}`], ['男女比例', r == null ? '—' : r.toFixed(2) + ' : 1', '认证会员'], ['候补会员', d.pool.waitlist, '等待名额'], ['付费会员', d.plans.reduce((a: number, p: any) => a + p.n, 0), d.plans.map((p: any) => `${p.plan === 'MM' ? '红娘' : p.plan} ${p.n}`).join('，') || '还没有']].map(([l, v, s]) => <Stat key={l as string} l={l} v={v} s={s} />)}</div>
    <div className="ct" style={{ marginTop: 18 }}><h2>变化趋势</h2>{gender && <span className="mu">配对数不分性别</span>}<div className="ce"><button className="link" onClick={() => setT(!table)}>{table ? '看图表' : '看表格'}</button></div></div>
    {table ? <div className="card p0 tw"><table><thead><tr><th>{by === 'month' ? '月份' : '日期'}</th>{SERIES.map((s) => <th className="r" key={s[0]}>{s[1]}</th>)}</tr></thead><tbody>{[...data].reverse().map((p) => <tr key={p.k}><td className="nw">{p.name}</td>{SERIES.map((s) => <td className="r" key={s[0]}>{yen(p.v[s[0]])}</td>)}</tr>)}</tbody></table></div>
      : <div className="charts">{SERIES.map(([k, t, u]) => <Columns key={k} data={data} k={k} title={t} unit={u} />)}</div>}
    {d.service && <><h2 style={{ margin: '20px 0 10px' }}>服务情况</h2><div className="qs">{d.service.map((x: any) => <Stat key={x.name} l={x.name} v={<>{x.value.toLocaleString()} <span className="mu">{x.unit}</span></>} s={x.note} red={x.bad} />)}</div></>}
    <div className="halves"><div><h2 style={{ margin: '20px 0 8px' }}>走到了哪一步</h2><Funnel l={d.funnel} />{d.leave.length > 0 && <><h2 style={{ margin: '20px 0 8px' }}>注销的原因</h2><Bars l={d.leave.map((x: any) => ({ name: label('deleteReason', x.k), n: x.n }))} unit="次" /></>}</div>
      {d.areas && <div><h2 style={{ margin: '20px 0 8px' }}>各地区的会员</h2><Areas l={d.areas} /></div>}</div>
    <h2 style={{ margin: '20px 0 8px' }}>指标</h2>
    <div className="card p0 tw"><table><thead><tr><th>指标</th><th>怎么算</th><th className="r">分子 / 分母</th><th className="r">比率</th><th>目标</th><th>状态</th></tr></thead><tbody>{d.metrics.map((m: any) => <tr key={m.name}><td className="nw b">{m.name}</td><td className="mu">{m.def}</td><td className="r">{m.num.toLocaleString()} / {m.den.toLocaleString()}</td><td className="r b">{m.rate == null ? '—' : m.rate + '%'}</td><td className="nw">{m.target}</td><td className="nw"><State m={m} /></td></tr>)}</tbody></table></div>
    <p className="mu">人数少时比率波动大，先看分子和分母。</p>
    <Load f={() => api.get('/metrics/site' + qs({ days: String(d.daily.length) }))} deps={[d.daily.length]}>{(s) => <Visits s={s} />}</Load>
  </>;
}

/** 横向的数量条：长度按最大的一项算，数字写在右边。 */
function Bars({ l, unit, note }: { l: { name: string; n: number; s?: string }[]; unit: string; note?: string }) {
  const max = Math.max(1, ...l.map((x) => x.n));
  return <section className="card"><ul className="bars">{l.map((x) => <li key={x.name}><span>{x.name}</span><span className="tr" aria-hidden="true">{x.n > 0 && <i style={{ width: (x.n / max) * 100 + '%', background: COLOR }} />}</span><b>{yen(x.n)} <span className="mu">{unit}</span></b><span className="mu">{x.s ?? ''}</span></li>)}</ul>{note && <p className="mu" style={{ marginTop: 8 }}>{note}</p>}</section>;
}
function Funnel({ l }: { l: { name: string; n: number }[] }) {
  const all = l[0].n;
  return <Bars l={l.map((x, i) => ({ ...x, s: i && all ? Math.round((x.n / all) * 100) + '%' : '' }))} unit="人" note="只看这段时间注册的人，百分比是占注册人数的比例，不含已经注销的。不在 App 里约见面也可以确定交往，所以后一步有时会比前一步多。" />;
}
function Areas({ l }: { l: any[] }) {
  return <div className="card p0 tw"><table><thead><tr><th>地区</th><th className="r">男</th><th className="r">女</th><th className="r">男女比例</th><th className="r">近 7 天来过</th><th className="r">候补</th></tr></thead><tbody>{l.map((a) => <tr key={a.pref}><td className="nw b">{a.pref}</td><td className="r">{a.m}</td><td className="r">{a.f}</td><td className="r">{a.m && a.f ? (a.m / a.f).toFixed(1) + ' : 1' : a.m ? '没有女会员' : a.f ? '没有男会员' : '—'}</td><td className="r">{a.active}</td><td className="r">{a.waiting}</td></tr>)}</tbody></table><p className="mu" style={{ padding: '0 14px 12px' }}>只算现在会出现在推荐里的认证会员，不含暂停资料和认真交往中的人。</p></div>;
}

const REF: Record<string, string> = { search: '搜索引擎', ai: 'AI 助手', social: '社交平台', direct: '直接打开或来源不明', internal: '站内点击', other: '其他网站' };
/** 官网各页面带来了多少访问和注册。 */
function Visits({ s }: { s: any }) {
  const all = s.refs.reduce((a: number, r: any) => a + r.views, 0);
  return <>
    <h2 style={{ margin: '24px 0 8px' }}>官网页面</h2>
    {!s.indexable && <p className="mu" style={{ marginBottom: 8 }}>现在的环境不允许搜索引擎收录，所以不会有搜索流量。正式环境（APP_ENV=prod）默认允许。</p>}
    {!s.pages.length ? <div className="card mu">这段时间还没有人打开过公开页面。</div> : <>
      <div className="card p0 tw"><table><thead><tr><th>页面</th><th>地址</th><th className="r">访问</th><th className="r">其中来自搜索</th><th className="r">带来的注册</th></tr></thead><tbody>{s.pages.map((p: any) => <tr key={p.path}><td className="nw b">{p.name}</td><td className="mu">{p.path}</td><td className="r">{yen(p.views)}</td><td className="r">{yen(p.search)}</td><td className="r">{yen(p.registered)}</td></tr>)}</tbody></table></div>
      <div className="card p0 tw" style={{ marginTop: 12 }}><table><thead><tr><th>来源</th><th className="r">访问</th><th className="r">占比</th></tr></thead><tbody>{s.refs.map((r: any) => <tr key={r.ref}><td>{REF[r.ref] ?? r.ref}</td><td className="r">{yen(r.views)}</td><td className="r">{all ? Math.round((r.views / all) * 100) : 0}%</td></tr>)}</tbody></table></div>
    </>}
    <p className="mu">已排除搜索引擎的爬虫。同一个人打开几次就算几次。</p>
  </>;
}
