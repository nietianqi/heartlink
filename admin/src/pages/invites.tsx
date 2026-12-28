import { useState } from 'react';
import { Link } from 'react-router-dom';
import { api } from '../api';
import { Card, Chips, Confirm, Load, md, Meter, Nothing, Page, Sheet, Stat, Tag, useA, useAct, ymd } from '../kit';

/** B08 邀请码、邀请有礼、赠送 VIP。 */
export function Invites() {
  const [ask, setAsk] = useState<'' | 'code' | 'gift'>(''), [, act] = useAct(), { toast } = useA();
  return <Load f={() => api.get('/invites')}>{(d, reload, set) => {
    const m = d.members, dead = (c: any) => !c.active || c.used >= c.maxUses || (c.expiresAt && Date.parse(c.expiresAt) < Date.now());
    const copy = async (t: string) => { try { await navigator.clipboard.writeText(t); toast('已复制'); } catch { toast(t); } };
    return <Page t="邀请与赠送" sub={d.invite.enabled ? `朋友完成认证后，双方各得 ${d.invite.rewardDays} 天 VIP${d.invite.required ? '；现在没有邀请码不能注册' : ''}` : '会员邀请功能已关闭'} e={<><button className="btn sec" onClick={() => setAsk('gift')}>赠送 VIP</button><button className="btn pri" onClick={() => setAsk('code')}>新建邀请码</button></>}>
      <div className="qs"><Stat l="邀请过朋友的会员" v={m.inviters} s={d.verified ? `占认证会员的 ${Math.round((m.inviters / d.verified) * 100)}%` : undefined} /><Stat l="会员邀请来的人" v={m.joined} s={`其中 ${m.verified} 人完成认证`} /><Stat l="渠道邀请码带来的人" v={d.codes.reduce((a: number, c: any) => a + c.used, 0)} s={`其中 ${d.codes.reduce((a: number, c: any) => a + c.verified, 0)} 人完成认证`} /><Stat l="送出的 VIP" v={<>{d.gifts.count} <span className="mu">份</span></>} s={d.gifts.waiting ? `${d.gifts.waiting} 份等付费功能打开后开始计时` : `${d.gifts.people} 位会员`} /></div>
      <Card cls="p0" t="邀请码" e={<span className="mu">活动、社群等渠道用；会员自己的邀请码在会员端生成</span>}>
        {d.codes.length ? <div className="tw"><table><thead><tr><th>邀请码</th><th>用途</th><th>名额</th><th className="r">完成认证</th><th>截止</th><th>新建</th><th>状态</th><th /></tr></thead><tbody>{d.codes.map((c: any) => <tr key={c.id}><td className="nw b num">{c.code}</td><td>{c.note}{c.contract && <div className="mu">合同 {c.contract} 的站外人选</div>}</td><td className="nw num">{c.used} / {c.maxUses}<Meter v={c.used} max={c.maxUses} /></td><td className="r">{c.verified}</td><td className="nw">{c.expiresAt ? md(new Date(Date.parse(c.expiresAt) - 1000).toISOString()) : '不限'}</td><td className="nw">{md(c.createdAt)}<div className="mu">{c.staff}</div></td><td><Tag c={dead(c) ? '' : 'g'}>{!c.active ? '已停用' : c.used >= c.maxUses ? '名额已满' : dead(c) ? '已过期' : '可以使用'}</Tag></td>
          <td className="nw"><button className="link" onClick={() => copy(d.base + c.code)}>复制链接</button>{'　'}<button className={'link' + (c.active ? ' d' : '')} onClick={() => act(async () => set(await api.post(`/invites/${c.id}/active`, { on: !c.active })), c.active ? '已停用' : '已启用')}>{c.active ? '停用' : '启用'}</button></td></tr>)}</tbody></table></div> : <Nothing>还没有邀请码。为每个渠道建一个，就能看出哪里来的会员认证率高。</Nothing>}
      </Card>
      <p className="mu">奖励天数、每人能邀请几位、是否必须有邀请码才能注册，在<Link to="/config?tab=service">内容与配置</Link>里改。</p>
      {ask === 'code' && <NewCode onClose={() => setAsk('')} done={set} />}
      {ask === 'gift' && <Gift all={d.verified} billing={d.billing} onClose={() => setAsk('')} done={reload} />}
    </Page>;
  }}</Load>;
}

function NewCode({ onClose, done }: { onClose: () => void; done: (d: any) => void }) {
  const [f, set] = useState({ note: '', code: '', maxUses: '50', until: '' }), [b, act] = useAct(), badCode = f.code !== '' && !/^[A-Z0-9]{4,24}$/.test(f.code);
  return <Sheet title="新建邀请码" onClose={onClose}>
    <div className="fld"><label className="lab" htmlFor="n1">用途<em>*</em></label><input id="n1" className="inp" autoFocus maxLength={80} value={f.note} onChange={(e) => set({ ...f, note: e.target.value })} placeholder="例如：1 月新宿活动、东京校友群" /></div>
    <div className="fld"><label className="lab" htmlFor="n2">邀请码<span className="o">不填就自动生成</span></label><input id="n2" className="inp" maxLength={24} value={f.code} onChange={(e) => set({ ...f, code: e.target.value.toUpperCase().replace(/\s/g, '') })} />{badCode && <p className="help err">只能用 4–24 位字母和数字</p>}</div>
    <div className="f2"><div className="fld"><label className="lab" htmlFor="n3">名额（人）<em>*</em></label><input id="n3" className="inp" inputMode="numeric" value={f.maxUses} onChange={(e) => set({ ...f, maxUses: e.target.value.replace(/\D/g, '') })} /></div><div className="fld"><label className="lab" htmlFor="n4">截止日期<span className="o">不填就不限</span></label><input id="n4" className="inp" type="date" value={f.until} onChange={(e) => set({ ...f, until: e.target.value })} /></div></div>
    <div className="acts"><button className="btn sec" onClick={onClose}>取消</button><button className="btn pri" disabled={b || !f.note.trim() || badCode || !+f.maxUses} onClick={async () => { if (await act(async () => done(await api.post('/invites', { note: f.note.trim(), code: f.code || null, maxUses: +f.maxUses, until: f.until || null })), '已新建')) onClose(); }}>新建</button></div>
  </Sheet>;
}

function Gift({ all, billing, onClose, done }: { all: number; billing: boolean; onClose: () => void; done: () => Promise<void> }) {
  const [to, setTo] = useState('one'), [no, setNo] = useState(''), [days, setD] = useState('30'), [note, setN] = useState(''), [sure, setSure] = useState(false), [, act] = useAct(), { toast } = useA();
  const send = () => act(async () => { const r = await api.post('/gifts', { to, memberNo: no.trim() || null, days: +days, note: note.trim(), confirm: to === 'all' }); toast(r.count ? `已送给 ${r.count} 位会员` : '这份礼物已经送过了，没有重复赠送'); await done(); });
  if (sure) return <Confirm title={`送给全部 ${all} 位认证会员？`} text={<>每人 {days} 天 VIP，说明是“{note.trim()}”。送出后不能收回；同一份说明不会重复送给同一个人。</>} yes="确认赠送" onYes={async () => { if (await send()) onClose(); }} onClose={() => setSure(false)} />;
  return <Sheet title="赠送 VIP" onClose={onClose}>
    <div className="fld"><span className="lab">送给谁</span><Chips items={[['one', '一位会员'], ['all', `全部认证会员（${all} 位）`]]} value={to} onChange={(v) => { setTo(v); if (v === 'all' && !note) setN('感谢首发会员'); }} /></div>
    {to === 'one' && <div className="fld"><label className="lab" htmlFor="g1">会员号<em>*</em></label><input id="g1" className="inp" value={no} onChange={(e) => setNo(e.target.value)} placeholder="M-10001" /></div>}
    <div className="fld"><label className="lab" htmlFor="g2">天数<em>*</em></label><input id="g2" className="inp n" inputMode="numeric" value={days} onChange={(e) => setD(e.target.value.replace(/\D/g, ''))} /></div>
    <div className="fld"><label className="lab" htmlFor="g3">说明<em>*</em><span className="o">会员会看到</span></label><input id="g3" className="inp" maxLength={60} value={note} onChange={(e) => setN(e.target.value)} placeholder="例如：感谢首发会员" /></div>
    <p className="help">{billing ? '正在付费的会员，赠送的天数会接在到期之后。' : '付费功能打开之前不计时，打开后才开始算天数。'}</p>
    <div className="acts"><button className="btn sec" onClick={onClose}>取消</button><button className="btn pri" disabled={!+days || !note.trim() || (to === 'one' && !no.trim())} onClick={async () => { if (to === 'all') setSure(true); else if (await send()) onClose(); }}>{to === 'all' ? '下一步' : '赠送'}</button></div>
  </Sheet>;
}
