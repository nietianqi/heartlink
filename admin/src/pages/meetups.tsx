import { useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { api } from '../api';
import { Ask, Card, dict, hm, KV, Load, mdhm, Nothing, Page, Sheet, Stat, Switch, Tag, useAct, ymd, yen, WEEK } from '../kit';

const MSTAT: Record<string, [string, 'g' | 'a' | '' | 'b']> = { draft: ['草稿', 'a'], open: ['报名中', 'g'], done: ['已结束', ''], canceled: ['已取消', ''] };
const stat = (m: any): [string, any] => (m.status === 'open' && Date.parse(m.startAt) < Date.now() ? ['进行中', 'b'] : m.status === 'open' && Date.parse(m.closeAt) < Date.now() ? ['报名截止', 'b'] : MSTAT[m.status]);
const jst = (s?: string | null) => (s ? new Date(Date.parse(s) + 9 * 3600e3) : null);
const local = (s?: string | null) => jst(s)?.toISOString().slice(0, 16) ?? '';
const price = (m: any) => (m.price ? yen(m.price) + ' 日元' : '免费');

/** B09 线下活动。 */
export function Meetups() {
  const [add, setAdd] = useState(false), nav = useNavigate();
  return <Load f={() => api.get('/meetups')}>{(d) => {
    const now = Date.now(), up = d.items.filter((m: any) => ['draft', 'open'].includes(m.status) && Date.parse(m.endAt) > now).reverse(), old = d.items.filter((m: any) => !up.includes(m));
    return <Page t="线下活动" sub={d.cfg.enabled ? `男女同价；开始前 ${d.cfg.cancelDays} 天取消可以全额退款` : <>会员端还没有显示活动，在<Link to="/config?tab=service">内容与配置</Link>里打开</>} e={<button className="btn pri" onClick={() => setAdd(true)}>新建活动</button>}>
      <h2 style={{ marginBottom: 10 }}>接下来的活动</h2>
      {up.length ? <div className="gridc">{up.map((m: any) => { const t = jst(m.startAt)!, s = stat(m); return <Link key={m.id} className="card" to={'/meetups/' + m.id}>
        <div className="evh"><span className="evd">{t.getUTCMonth() + 1} 月<b>{t.getUTCDate()}</b>{WEEK[t.getUTCDay()]}</span><span style={{ flex: 1, minWidth: 0 }}><h3 style={{ fontSize: 15 }}>{m.title}</h3><span className="mu">{hm(m.startAt)}–{hm(m.endAt)} · {m.pref} {m.area}</span></span><Tag c={s[1]}>{s[0]}</Tag></div>
        <div className="nums"><span>男 <b>{m.men}</b>/ {m.capM}</span><span>女 <b>{m.women}</b>/ {m.capF}</span><span>{price(m)}</span></div></Link>; })}</div>
        : <Card><Nothing>还没有安排活动</Nothing></Card>}
      {old.length > 0 && <Card cls="p0" t="以前的活动"><div className="tw"><table><thead><tr><th>时间</th><th>活动</th><th className="r">报名（男／女）</th><th className="r">到场</th><th className="r">互相选中</th><th className="r">收入（日元）</th><th>状态</th></tr></thead><tbody>{old.map((m: any) => <tr key={m.id} className="go" onClick={() => nav('/meetups/' + m.id)}><td className="nw">{mdhm(m.startAt)}</td><td><Link to={'/meetups/' + m.id}>{m.title}</Link></td><td className="r">{m.men}／{m.women}</td><td className="r">{m.checked}</td><td className="r">{m.matched} 对</td><td className="r">{yen(m.income)}</td><td><Tag c={stat(m)[1]}>{stat(m)[0]}</Tag></td></tr>)}</tbody></table></div></Card>}
      {add && <Edit cfg={d.cfg} onClose={() => setAdd(false)} done={(r) => nav('/meetups/' + r.id)} />}
    </Page>;
  }}</Load>;
}

const PAY: Record<string, string> = { online: '在线已付', onsite: '现场付款', free: '免费' };
export function Meetup() {
  const { id } = useParams(), [ask, setAsk] = useState(''), [, act] = useAct();
  return <Load key={id} f={() => api.get('/meetups/' + id)} deps={[id]}>{(d, _, set) => {
    const m = d.meetup, l: any[] = d.people, on = l.filter((x) => x.status === 'joined'), s = stat(m), t = jst(m.startAt)!, live = ['draft', 'open'].includes(m.status) && Date.parse(m.startAt) > Date.now();
    const go = (p: string, b: any, ok: string) => act(async () => set(await api.post(`/meetups/${id}/${p}`, b)), ok);
    return <Page t={m.title} sub={<><Link to="/meetups">线下活动</Link> · <Tag c={s[1]}>{s[0]}</Tag></>} e={live && <><button className="btn sec" onClick={() => setAsk('edit')}>修改</button><button className="btn dan" onClick={() => setAsk('cancel')}>取消活动</button>{m.status === 'draft' && <button className="btn pri" onClick={() => go('publish', {}, '已发布，会员可以报名了')}>发布</button>}</>}>
      {m.status === 'canceled' && <div className="box">取消原因：{m.cancelReason}</div>}
      <div className="qs"><Stat l="男性报名" v={<>{m.men}<span className="mu"> / {m.capM}</span></>} /><Stat l="女性报名" v={<>{m.women}<span className="mu"> / {m.capF}</span></>} /><Stat l="已签到" v={<>{m.checked}<span className="mu"> / {on.length}</span></>} /><Stat l="互相选中" v={<>{m.matched}<span className="mu"> 对</span></>} /><Stat l="在线收入（日元）" v={yen(m.income)} /></div>
      <div className="cols">
        <div style={{ flex: 1.6 }}><Card cls="p0" t={'报名名单 ' + on.length} e={<span className="mu">{d.canCheckIn ? '到场时打开签到' : '开始前 3 小时可以签到'}</span>}>
          {l.length ? <div className="tw"><table><thead><tr><th>号码</th><th>会员</th><th>性别</th><th className="r">年龄</th><th>付款</th><th>报名</th><th>签到</th></tr></thead><tbody>{l.map((x) => <tr key={x.id} style={x.status === 'canceled' ? { opacity: .55 } : undefined}><td className="num b">{x.tagNo ?? '—'}</td><td className="nw">{x.nickname} <span className="mu">{x.memberNo}</span></td><td>{x.gender === 'm' ? '男' : '女'}</td><td className="r">{x.age}</td><td className="nw">{PAY[x.pay]}{x.pay === 'onsite' && ' ' + yen(x.price)}</td><td className="nw">{mdhm(x.createdAt)}</td><td className="nw">{x.status === 'canceled' ? <span className="mu">已取消</span> : d.canCheckIn || x.checkedInAt ? <span style={{ display: 'inline-flex', gap: 8, alignItems: 'center' }}><Switch on={!!x.checkedInAt} disabled={!d.canCheckIn} label={x.nickname + '签到'} onChange={(v) => go('check-in', { signupId: x.id, on: v }, v ? '已签到' : '已撤销签到')} />{x.checkedInAt && <span className="mu">{hm(x.checkedInAt)}</span>}</span> : <span className="mu">—</span>}</td></tr>)}</tbody></table></div> : <Nothing>还没有人报名</Nothing>}
        </Card></div>
        <div style={{ flex: 1 }}><Card t="活动内容">
          <KV k="时间">{ymd(m.startAt)}（{WEEK[t.getUTCDay()]}）{hm(m.startAt)}–{hm(m.endAt)}</KV><KV k="报名截止">{mdhm(m.closeAt)}</KV><KV k="大致位置">{m.pref} {m.area}</KV><KV k="详细地点">{m.place}<div className="mu">只给报名的人看</div></KV>
          <KV k="价格">{price(m)}{m.earlyPrice != null && <div className="mu">{mdhm(m.earlyUntil)} 前 {m.earlyPrice ? yen(m.earlyPrice) + ' 日元' : '免费'}</div>}</KV><KV k="年龄">{m.ageMin || m.ageMax ? `${m.ageMin ?? 18}–${m.ageMax ?? 80} 岁` : '不限'}</KV>
          <p style={{ whiteSpace: 'pre-wrap', marginTop: 12 }}>{m.body}</p>
        </Card></div>
      </div>
      {ask === 'edit' && <Edit m={m} locked={on.length > 0} cfg={{}} onClose={() => setAsk('')} done={set} />}
      {ask === 'cancel' && <Ask title="取消这场活动？" danger text={on.length ? `会通知 ${on.length} 位报名的人，已付的费用全额退回。取消后不能恢复。` : '取消后不能恢复。'} label="原因（报名的人会看到）" max={200} yes="取消活动" onYes={(why) => go('cancel', { why, confirm: true }, '已取消，并通知了报名的人')} onClose={() => setAsk('')} />}
    </Page>;
  }}</Load>;
}

function Edit({ m, cfg, locked, onClose, done }: { m?: any; cfg: any; locked?: boolean; onClose: () => void; done: (r: any) => void }) {
  const [f, set] = useState<any>({ title: m?.title ?? '', body: m?.body ?? '', pref: m?.pref ?? '东京都', area: m?.area ?? '', place: m?.place ?? '', startAt: local(m?.startAt), endAt: local(m?.endAt), closeAt: local(m?.closeAt), price: String(m?.price ?? cfg.price ?? 0), earlyPrice: m?.earlyPrice == null ? '' : String(m.earlyPrice), earlyUntil: local(m?.earlyUntil), capM: String(m?.capM ?? 10), capF: String(m?.capF ?? 10), ageMin: String(m?.ageMin ?? ''), ageMax: String(m?.ageMax ?? '') }), [b, act] = useAct();
  const T = (k: string, l: string, p: any = {}, req = true) => <div className="fld"><label className="lab" htmlFor={'m' + k}>{l}{req && <em>*</em>}{p.o && <span className="o">{p.o}</span>}</label><input id={'m' + k} className="inp" type={p.type} inputMode={p.n ? 'numeric' : undefined} maxLength={p.max} disabled={p.lock && locked} placeholder={p.ph} value={f[k]} onChange={(e) => set({ ...f, [k]: p.n ? e.target.value.replace(/\D/g, '') : e.target.value })} /></div>;
  const at = (v: string) => (v ? v + ':00+09:00' : null), num = (v: string) => (v === '' ? null : +v);
  const ok = ['title', 'body', 'area', 'place', 'startAt', 'endAt', 'closeAt', 'price', 'capM', 'capF'].every((k) => String(f[k]).trim()) && (f.earlyPrice === '') === (f.earlyUntil === '');
  const save = async () => { const v = { ...f, startAt: at(f.startAt), endAt: at(f.endAt), closeAt: at(f.closeAt), earlyUntil: at(f.earlyUntil), price: +f.price, earlyPrice: num(f.earlyPrice), capM: +f.capM, capF: +f.capF, ageMin: num(f.ageMin), ageMax: num(f.ageMax) }; if (await act(async () => done(m ? await api.put('/meetups/' + m.id, v) : await api.post('/meetups', v)), m ? '已保存' : '已存为草稿，检查后再发布')) onClose(); };
  return <Sheet title={m ? '修改活动' : '新建活动'} onClose={onClose}><div className="wide">
    {locked && <div className="box a">已经有人报名，时间、地点和价格不能改。需要改时请取消活动，重新发布。</div>}
    {T('title', '活动名称', { max: 60, ph: '例如：新宿周末咖啡会' })}
    <div className="fld"><label className="lab" htmlFor="mb">活动说明<em>*</em></label><textarea id="mb" className="inp" rows={5} maxLength={2000} value={f.body} onChange={(e) => set({ ...f, body: e.target.value })} placeholder="流程、适合谁参加、费用包含什么、要带什么" /></div>
    <div className="g3">{T('startAt', '开始', { type: 'datetime-local', lock: true })}{T('endAt', '结束', { type: 'datetime-local', lock: true })}{T('closeAt', '报名截止', { type: 'datetime-local' })}</div>
    <div className="f2"><div className="fld"><label className="lab" htmlFor="mpr">都道府县<em>*</em></label><select id="mpr" className="inp" disabled={locked} value={f.pref} onChange={(e) => set({ ...f, pref: e.target.value })}>{Object.keys(dict.prefs).map((p) => <option key={p}>{p}</option>)}</select></div>{T('area', '大致位置', { max: 40, o: '所有人能看到', ph: '例如：新宿站附近' })}</div>
    {T('place', '详细地点', { max: 200, lock: true, o: '只给报名的人看' })}
    <div className="g3">{T('price', '价格（日元，含税）', { n: true, lock: true, o: '0 是免费' })}{T('earlyPrice', '早报价', { n: true, o: '选填' }, false)}{T('earlyUntil', '早报截止', { type: 'datetime-local' }, false)}</div>
    <div className="f2">{T('capM', '男性名额', { n: true })}{T('capF', '女性名额', { n: true })}{T('ageMin', '最小年龄', { n: true, o: '不填就不限' }, false)}{T('ageMax', '最大年龄', { n: true, o: '不填就不限' }, false)}</div>
    <div className="acts"><button className="btn sec" onClick={onClose}>取消</button><button className="btn pri" disabled={b || !ok} onClick={save}>{m ? '保存' : '存为草稿'}</button></div>
  </div></Sheet>;
}
