import { useState } from 'react';
import raw from '../../../shared/legal.json';
import { useApp } from '../ctx';
import { yen } from '../format';
import { Head, Ico } from '../ui';
import { lang, type Lang } from '../i18n';
import { LangSwitch } from './auth';

type Sec = [string, (string | string[])[]];
type Doc = { title: string; secs: Sec[]; rows?: [string, string][]; empty?: string; price?: { on: string; super: string; beta: string } };
/** 法务页面（中文、日文），正文在 shared/legal.json，服务器输出给搜索引擎的页面也用同一份。均为草案，上线前须由律师、行政书士确认。 */
export const LEGAL = raw as unknown as Record<string, { zh: Doc; ja: Doc }>;

// 跟着正文的语言走，不跟界面语言；String.raw 的文字构建时不处理
const DRAFT = { zh: String.raw`草案：运营公司信息还没有填写，正式上线前须由律师确认。`, ja: String.raw`草案：運営会社の情報は準備中です。正式公開前に弁護士の確認が必要です。` };

function Law({ l }: { l: 'zh' | 'ja' }) {
  const { pub } = useApp(), d = LEGAL.law[l], p = d.price!, fill = (t: string, v: Record<string, string>) => t.replace(/\{(\w+)\}/g, (_, k) => v[k] ?? '');
  const price = pub.billing.enabled ? fill(p.on, { VIP: yen(pub.prices.VIP), SVIP: yen(pub.prices.SVIP), MM: yen(pub.prices.MM), super: pub.super.enabled ? fill(p.super, { SUPER: yen(pub.super.price) }) : '' }) : p.beta;
  const vals: Record<string, string> = { price };
  for (const k of ['name', 'representative', 'address', 'phone', 'email', 'datingNo', 'invoiceNo']) vals[k] = pub.seller[k] || d.empty;
  return <dl>{d.rows!.map(([k, v]) => <div className="kv" key={k}><dt style={{ width: 128 }}>{k}</dt><dd>{fill(v, vals)}</dd></div>)}</dl>;
}

export function LegalPage({ id }: { id: string }) {
  const [l, set] = useState<Lang>(lang), { pub } = useApp(), d = LEGAL[id][l], z = l === 'zh', fill = (t: string) => t.replace('{id}', String(pub.idImageDays ?? 30));
  return (
    <div className="col" lang={z ? 'zh-CN' : 'ja'}>
      <Head title={d.title} back right={<LangSwitch l={l} set={set} />} />
      <article className="legal">
        {!pub.seller.name && <div className="ban" style={{ marginBottom: 16 }}><Ico n="warn" s={18} />{DRAFT[l]}</div>}
        {id === 'law' ? <Law l={l} /> : d.secs.map(([h, ps]) => <section key={h}><h2>{h}</h2>{ps.map((p, i) => (typeof p === 'string' ? <p key={i}>{fill(p)}</p> : <ul key={i}>{p.map((x) => <li key={x}>{fill(x)}</li>)}</ul>))}</section>)}
        {id === 'terms' || id === 'privacy' ? <p className="mu">{pub.seller.name}</p> : null}
      </article>
    </div>
  );
}
