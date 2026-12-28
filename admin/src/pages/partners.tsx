import { useState } from 'react';
import { Link } from 'react-router-dom';
import { api } from '../api';
import { Card, Chips, KV, label, Load, mdhm, Nothing, options, Page, Sheet, Switch, Tag, useAct, yen } from '../kit';

const LAB: Record<string, string> = { ad: '广告', coop: '合作' }, LST: Record<string, [string, 'a' | 'g' | '']> = { new: ['待转交', 'a'], sent: ['已转交', 'g'], closed: ['已关闭', ''] };

/** B10 合作方和会员的咨询。 */
export function Partners() {
  const [ed, setEd] = useState<any>(null), [lead, setLead] = useState<number | null>(null);
  return <Load f={() => api.get('/partners')}>{(d, _, set) => <Page t="合作方" sub={d.enabled ? '只收固定合作费；每一条都会标明“广告”或“合作”' : <>会员端还没有显示，在<Link to="/config?tab=service">内容与配置</Link>里打开</>} e={<button className="btn pri" onClick={() => setEd({})}>新增合作方</button>}>
    {d.items.length ? <div className="gridc">{d.items.map((p: any) => <section key={p.id} className="card">
      <div className="ct" style={{ margin: 0 }}><h3 style={{ fontSize: 15 }}>{p.name}</h3><Tag>{LAB[p.label]}</Tag><div className="ce"><Tag c={p.active ? 'g' : ''}>{p.active ? '显示中' : '未显示'}</Tag></div></div>
      <p className="mu">{label('partnerKind', p.kind)}{p.area && ' · ' + p.area}</p><p>{p.intro}</p>{p.offer && <p className="okt">{p.offer}</p>}
      <div className="nums"><span>咨询 <b>{p.leads}</b></span><span>待转交 <b>{p.waiting}</b></span><span>每月 <b>{yen(p.monthlyFee)}</b>日元</span></div>
      <div className="acts l"><button className="btn sec s" onClick={() => setEd(p)}>修改</button></div></section>)}</div> : <Card><Nothing>还没有合作方</Nothing></Card>}
    <Card cls="p0" t="会员的咨询" e={<span className="mu">联系方式加密保存，每次查看都会记日志</span>}>{d.leads.length ? <div className="tw"><table><thead><tr><th>提交时间</th><th>会员</th><th>合作方</th><th>同意转交</th><th>状态</th><th /></tr></thead><tbody>{d.leads.map((l: any) => <tr key={l.id}><td className="nw">{mdhm(l.createdAt)}</td><td className="nw">{l.memberNo}</td><td>{l.partner}</td><td className="nw">{mdhm(l.consentAt)}</td><td className="nw"><Tag c={LST[l.status][1]}>{LST[l.status][0]}</Tag>{l.staff && <div className="mu">{l.staff}{l.sentAt && ' ' + mdhm(l.sentAt)}</div>}</td><td className="nw"><button className="link" onClick={() => setLead(l.id)}>{l.status === 'new' ? '查看并处理' : '查看'}</button></td></tr>)}</tbody></table></div> : <Nothing>还没有会员咨询</Nothing>}</Card>
    {ed && <Edit p={ed} onClose={() => setEd(null)} done={set} />}
    {lead && <Lead id={lead} onClose={() => setLead(null)} done={set} />}
  </Page>}</Load>;
}

function Lead({ id, onClose, done }: { id: number; onClose: () => void; done: (d: any) => void }) {
  const [b, act] = useAct(), go = async (status: string, ok: string) => { if (await act(async () => done(await api.post('/partners/leads/' + id, { status })), ok)) onClose(); };
  return <Sheet title="会员的咨询" onClose={onClose}><Load f={() => api.get('/partners/leads/' + id)}>{(l) => <>
    <KV k="合作方">{l.partner}</KV><KV k="会员">{l.memberNo}</KV><KV k="称呼">{l.name}</KV><KV k="联系方式">{l.contact}</KV><KV k="想问的事">{l.message ?? '没有填写'}</KV><KV k="同意转交">{mdhm(l.consentAt)} 会员本人同意把以上内容转交给 {l.partner}</KV>
    {l.status === 'new' && <><p className="help">只把以上内容发给这家合作方，不要附上会员的资料和照片。</p><div className="acts"><button className="btn sec" disabled={b} onClick={() => go('closed', '已关闭')}>不转交，关闭</button><button className="btn pri" disabled={b} onClick={() => go('sent', '已记录为已转交')}>已经转交给合作方</button></div></>}
  </>}</Load></Sheet>;
}

function Edit({ p, onClose, done }: { p: any; onClose: () => void; done: (d: any) => void }) {
  const [f, set] = useState<any>({ name: p.name ?? '', kind: p.kind ?? '', label: p.label ?? 'coop', intro: p.intro ?? '', offer: p.offer ?? '', area: p.area ?? '', url: p.url ?? '', monthlyFee: String(p.monthlyFee ?? 0), active: !!p.active, sort: String(p.sort ?? 0) }), [b, act] = useAct();
  const T = (k: string, l: string, max: number, req = false, o = '') => <div className="fld"><label className="lab" htmlFor={'p' + k}>{l}{req && <em>*</em>}{o && <span className="o">{o}</span>}</label><input id={'p' + k} className="inp" maxLength={max} value={f[k]} onChange={(e) => set({ ...f, [k]: e.target.value })} /></div>, badUrl = f.url && !/^https:\/\/\S+$/.test(f.url);
  const v = { ...f, offer: f.offer.trim() || null, area: f.area.trim() || null, url: f.url.trim() || null, monthlyFee: +f.monthlyFee || 0, sort: +f.sort || 0 };
  return <Sheet title={p.id ? '修改合作方' : '新增合作方'} onClose={onClose}><div className="wide">
    {T('name', '名称', 60, true)}
    <div className="fld"><span className="lab">类型<em>*</em></span><Chips items={options('partnerKind')} value={f.kind} onChange={(x) => set({ ...f, kind: x })} /></div>
    <div className="fld"><span className="lab">标记<em>*</em><span className="o">付费刊登选“广告”，会员端会照实显示</span></span><Chips items={[['ad', '广告'], ['coop', '合作']]} value={f.label} onChange={(x) => set({ ...f, label: x })} /></div>
    <div className="fld"><label className="lab" htmlFor="pi">介绍<em>*</em></label><textarea id="pi" className="inp" rows={3} maxLength={600} value={f.intro} onChange={(e) => set({ ...f, intro: e.target.value })} /></div>
    <div className="f2">{T('offer', '给会员的优惠', 200)}{T('area', '服务地区', 80)}{T('url', '网址', 300, false, '以 https:// 开头')}{T('monthlyFee', '每月合作费（日元）', 9, false, '只记在后台')}</div>{badUrl && <p className="help err" style={{ marginTop: -8 }}>网址须以 https:// 开头</p>}
    <div className="f2">{T('sort', '排序', 4, false, '数字小的在前')}<div className="fld"><span className="lab">在会员端显示</span><Switch on={f.active} label="在会员端显示" onChange={(x) => set({ ...f, active: x })} /></div></div>
    <div className="acts"><button className="btn sec" onClick={onClose}>取消</button><button className="btn pri" disabled={b || !f.name.trim() || !f.kind || !f.intro.trim() || !!badUrl} onClick={async () => { if (await act(async () => done(p.id ? await api.put('/partners/' + p.id, v) : await api.post('/partners', v)), '已保存')) onClose(); }}>保存</button></div>
  </div></Sheet>;
}
