import { useState } from 'react';
import { api } from '../api';
import { useApp } from '../ctx';
import { label } from '../dict';
import { mdw } from '../format';
import { Chips, Confirm, Field, Ico, Sheet, useBusy } from '../ui';

interface Plan { id: number; mine: boolean; at: string; kind: string; place: string; text: string | null; status: 'proposed' | 'accepted' | 'done' }
export interface Meet { want: boolean; both: boolean; plan: Plan | null }

const two = (n: number) => String(n).padStart(2, '0');
/** 日本时间的 “年-月-日T时:分”。 */
const local = (t: number) => { const d = new Date(t + 9 * 3600e3); return `${d.getUTCFullYear()}-${two(d.getUTCMonth() + 1)}-${two(d.getUTCDate())}T${two(d.getUTCHours())}:${two(d.getUTCMinutes())}`; };

/** 聊天页顶部的约见面：想见面 → 提议 → 约好 → 见面后的感受。 */
export function MeetBar({ id, d, name, onChange, onSteady }: { id: number; d: any; name: string; onChange: () => Promise<void>; onSteady?: () => void }) {
  const { fail, toast } = useApp(), [b, run] = useBusy(), [m, setM] = useState<'' | 'new' | 'off' | 'intro'>(''), t: Meet = d.meet, p = t.plan;
  const act = (path: string, body?: unknown, say?: string) => run(async () => { try { await api.post(path, body); if (say) toast(say); setM(''); } catch (e) { fail(e); } await onChange(); });
  const share = async () => {
    const text = `我 ${mdw(p!.at)} 和 HeartLink 上认识的${name}见面，地点：${p!.place}。如果到时候联系不上我，请给我打电话。`;
    try { if (navigator.share) await navigator.share({ text }); else { await navigator.clipboard.writeText(text); toast('行程已复制，可以发给朋友'); } } catch { /* 会员取消了分享 */ }
  };
  const line = p && <><b>{mdw(p.at)}</b> · {label('dateKind', p.kind)} · {p.place}{p.text && <span className="mu"><br />{p.text}</span>}</>;
  const bar = !p ? (
    !d.started ? null : t.both ? <div className="meet"><Ico n="cal" s={18} /><span className="tx">你们都想见面</span>{onSteady && <button className="link sm" onClick={onSteady}>确定交往</button>}<button className="btn pri s" onClick={() => setM('new')}>约时间地点</button></div>
      : <div className="meet"><Ico n="cal" s={18} /><span className="tx">{t.want ? '已记下你想见面，对方也想时会告诉你们' : '聊得来的话，可以试试约见面'}</span>{t.want ? <button className="link sm" disabled={b} onClick={() => act(`/threads/${id}/meet`, { want: false })}>取消</button> : <button className="btn sec s" onClick={() => setM('intro')}>想见面</button>}</div>
  ) : p.status === 'proposed' ? (
    <div className="meet card2"><Ico n="cal" s={18} /><div className="tx"><div className="mu xs">{p.mine ? '你的提议，等对方回复' : `${name}想约你见面`}</div>{line}</div>
      {p.mine ? <button className="link sm" disabled={b} onClick={() => act(`/dates/${p.id}/cancel`)}>收回</button> : <div className="ops"><button className="btn sec s" disabled={b} onClick={() => act(`/dates/${p.id}/reply`, { yes: false })}>这次不方便</button><button className="btn pri s" disabled={b} onClick={() => act(`/dates/${p.id}/reply`, { yes: true })}>同意</button></div>}</div>
  ) : p.status === 'accepted' ? (
    <div className="meet card2"><Ico n="cal" s={18} /><div className="tx"><div className="okt xs">见面约好了</div>{line}</div>
      <div className="ops"><button className="btn sec s" onClick={share}><Ico n="share" s={16} />告诉朋友</button><button className="link sm" onClick={() => setM('off')}>取消见面</button></div></div>
  ) : (
    <div className="meet card2"><Ico n="heart" s={18} /><div className="tx">和{name}的见面怎么样？<div className="mu xs">只有你自己能看到，对方不会知道</div></div>
      <div className="ops">{[['again', '想再见面'], ['unsure', '还不确定'], ['stop', '不想继续']].map(([k, x]) => <button key={k} className="btn sec s" disabled={b} onClick={() => act(`/dates/${p.id}/feedback`, { v: k }, k === 'stop' ? '已记下。需要时可以在右上角的菜单里解除配对' : '已记下')}>{x}</button>)}</div></div>
  );
  return <>
    {bar}
    {m === 'intro' && <Sheet title="想和对方见面？" onClose={() => setM('')}><p className="mu" style={{ fontSize: 14, margin: '6px 0 18px' }}>先悄悄记下来，对方不会知道。对方也点了“想见面”时，才会告诉你们两个人。也可以直接提议时间和地点。</p><div className="stack6"><button className="btn pri" disabled={b} onClick={() => act(`/threads/${id}/meet`, { want: true })}>先悄悄记下</button><button className="btn sec" onClick={() => setM('new')}>直接约时间地点</button></div></Sheet>}
    {m === 'new' && <Propose id={id} onClose={() => setM('')} onDone={onChange} />}
    {m === 'off' && <Confirm title="取消这次见面？" text="会通知对方。临时有事时，最好再发条消息说明一下。" yes="取消见面" no="不取消" danger onClose={() => setM('')} onYes={() => act(`/dates/${p!.id}/cancel`)} />}
  </>;
}

function Propose({ id, onClose, onDone }: { id: number; onClose: () => void; onDone: () => Promise<void> }) {
  const { fail, toast } = useApp(), [b, run] = useBusy(), [f, setF] = useState({ at: '', kind: 'coffee', place: '', note: '' });
  const send = () => run(async () => { try { await api.post(`/threads/${id}/dates`, { ...f, note: f.note || null }); toast('已发给对方，等对方回复'); onClose(); await onDone(); } catch (e) { fail(e); } });
  return (
    <Sheet title="约时间和地点" onClose={onClose}>
      <form onSubmit={(e) => { e.preventDefault(); send(); }} style={{ marginTop: 10 }}>
        <Field label="时间" req hint="日本时间" htmlFor="da"><input id="da" className="inp" type="datetime-local" step={300} min={local(Math.ceil((Date.now() + 3600e3) / 300e3) * 300e3)} max={local(Date.now() + 60 * 86400e3)} value={f.at} onChange={(e) => setF({ ...f, at: e.target.value })} /></Field>
        <Field label="做什么" req><Chips group="dateKind" value={f.kind} onChange={(v) => setF({ ...f, kind: v })} /></Field>
        <Field label="地点" req hint="车站、商场等人多的地方" htmlFor="dp"><input id="dp" className="inp" maxLength={60} placeholder="例如：新宿站南口附近的咖啡店" value={f.place} onChange={(e) => setF({ ...f, place: e.target.value })} /></Field>
        <Field label="补充说明" hint="选填" htmlFor="dn"><input id="dn" className="inp" maxLength={100} value={f.note} onChange={(e) => setF({ ...f, note: e.target.value })} /></Field>
        <p className="mu xs" style={{ marginBottom: 14 }}>第一次见面请选白天、人多的公共场所，不要约在家里，也不要借钱或转账。</p>
        <button className="btn pri" disabled={b || !f.at || !f.place.trim()}>发给对方</button>
      </form>
    </Sheet>
  );
}
