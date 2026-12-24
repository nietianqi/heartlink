import { useEffect, useMemo, useRef, useState } from 'react';
import { api, img, qs } from '../api';
import { Chips, Load, Page, Tag, useQ, yen } from '../kit';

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
    <div className="qs">{[['认证会员', d.pool.m + d.pool.f, `男 ${d.pool.m}，女 ${d.pool.f}`], ['男女比例', r == null ? '—' : r.toFixed(2) + ' : 1', '认证会员'], ['候补会员', d.pool.waitlist, '等待名额'], ['付费会员', d.plans.reduce((a: number, p: any) => a + p.n, 0), d.plans.map((p: any) => `${p.plan === 'MM' ? '红娘' : p.plan} ${p.n}`).join('，') || '还没有']].map(([l, v, s]) => <div className="q" key={l as string}><div className="l">{l}</div><div className="v">{v}</div><div className="s">{s}</div></div>)}</div>
    <div className="ct" style={{ marginTop: 18 }}><h2>变化趋势</h2>{gender && <span className="mu">配对数不分性别</span>}<div className="ce"><button className="link" onClick={() => setT(!table)}>{table ? '看图表' : '看表格'}</button></div></div>
    {table ? <div className="card p0 tw"><table><thead><tr><th>{by === 'month' ? '月份' : '日期'}</th>{SERIES.map((s) => <th className="r" key={s[0]}>{s[1]}</th>)}</tr></thead><tbody>{[...data].reverse().map((p) => <tr key={p.k}><td className="nw">{p.name}</td>{SERIES.map((s) => <td className="r" key={s[0]}>{yen(p.v[s[0]])}</td>)}</tr>)}</tbody></table></div>
      : <div className="charts">{SERIES.map(([k, t, u]) => <Columns key={k} data={data} k={k} title={t} unit={u} />)}</div>}
    <h2 style={{ margin: '20px 0 8px' }}>指标</h2>
    <div className="card p0 tw"><table><thead><tr><th>指标</th><th>怎么算</th><th className="r">分子 / 分母</th><th className="r">比率</th><th>目标</th><th>状态</th></tr></thead><tbody>{d.metrics.map((m: any) => <tr key={m.name}><td className="nw b">{m.name}</td><td className="mu">{m.def}</td><td className="r">{m.num.toLocaleString()} / {m.den.toLocaleString()}</td><td className="r b">{m.rate == null ? '—' : m.rate + '%'}</td><td className="nw">{m.target}</td><td className="nw"><State m={m} /></td></tr>)}</tbody></table></div>
    <p className="mu">人数少时比率波动大，先看分子和分母。</p>
  </>;
}
