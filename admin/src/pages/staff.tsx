import { useState } from 'react';
import { api, qs } from '../api';
import { Card, Load, mdhm, Nothing, Page, Pager, ROLE, Sheet, Tabs, Tag, useA, useAct, useQ } from '../kit';

export function Staff() {
  const [q, setQ] = useQ(), tab = q('tab', 'staff');
  return <Page t="权限与日志"><Tabs value={tab} onChange={(v) => setQ({ tab: v, q: null, page: null })} items={[['staff', '后台账号'], ['audit', '操作日志'], ['roles', '角色说明']]} />{tab === 'staff' ? <List /> : tab === 'audit' ? <Audit /> : <Roles />}</Page>;
}
function List() {
  const [x, setX] = useState<any>(null);
  return <Load<any[]> f={() => api.get('/staff')}>{(l, reload) => <>
    <div className="bar"><span className="mu">每个人用自己的账号。离职当天停用。</span><button className="btn pri" style={{ marginLeft: 'auto' }} onClick={() => setX({ role: 'reviewer', active: true, isNew: true })}>新增账号</button></div>
    <div className="card p0 tw"><table><thead><tr><th>账号</th><th>姓名</th><th>角色</th><th>状态</th><th>两步验证</th><th>最近登录</th><th /></tr></thead><tbody>{l.map((s) => <tr key={s.id}><td className="b">{s.login}</td><td>{s.name}</td><td>{ROLE[s.role]}{s.isLead && '（主管）'}</td><td>{s.active ? <Tag c="g">使用中</Tag> : <Tag>已停用</Tag>}</td><td>{s.totpReady ? '已绑定' : <span className="ambt">下次登录时绑定</span>}</td><td className="nw">{s.lastLoginAt ? mdhm(s.lastLoginAt) : '还没有登录过'}</td><td><button className="link" onClick={() => setX(s)}>修改</button></td></tr>)}</tbody></table></div>
    {x && <Edit s={x} onClose={() => setX(null)} done={reload} />}
  </>}</Load>;
}
function Edit({ s, onClose, done }: { s: any; onClose: () => void; done: () => Promise<void> }) {
  const { me } = useA(), [f, set] = useState({ login: s.login ?? '', name: s.name ?? '', role: s.role, lead: !!s.isLead, active: s.active, password: '', resetTotp: false }), [b, act] = useAct(), self = s.id === me.id;
  const ok = f.name.trim() && (s.isNew ? f.login.trim() && f.password.length >= 10 : !f.password || f.password.length >= 10);
  const save = async () => { if (await act(async () => { const body = { ...f, password: f.password || null }; if (s.isNew) await api.post('/staff', body); else await api.put('/staff/' + s.id, body); await done(); }, '已保存')) onClose(); };
  return <Sheet title={s.isNew ? '新增后台账号' : '修改 ' + s.login} onClose={onClose}>
    {s.isNew && <div className="fld"><label className="lab" htmlFor="sl">账号<em>*</em></label><input id="sl" className="inp" maxLength={40} autoComplete="off" value={f.login} onChange={(e) => set({ ...f, login: e.target.value })} /></div>}
    <div className="fld"><label className="lab" htmlFor="sn">姓名<em>*</em><span className="o">红娘的姓名会显示给会员</span></label><input id="sn" className="inp" maxLength={40} value={f.name} onChange={(e) => set({ ...f, name: e.target.value })} /></div>
    <div className="fld"><label className="lab" htmlFor="sr">角色</label><select id="sr" className="inp" disabled={self} value={f.role} onChange={(e) => set({ ...f, role: e.target.value, lead: false })}>{Object.entries(ROLE).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</select></div>
    {f.role === 'reviewer' && <label className="ckl"><input type="checkbox" checked={f.lead} onChange={(e) => set({ ...f, lead: e.target.checked })} />审核主管（可以处理第 4 次及以后的证件提交）</label>}
    <div className="fld"><label className="lab" htmlFor="sp">{s.isNew ? '初始密码' : '重设密码'}{s.isNew && <em>*</em>}<span className="o">至少 10 位{!s.isNew && '；不改就留空'}</span></label><input id="sp" type="password" className="inp" autoComplete="new-password" value={f.password} onChange={(e) => set({ ...f, password: e.target.value })} /></div>
    {!s.isNew && <label className="ckl"><input type="checkbox" checked={f.resetTotp} onChange={(e) => set({ ...f, resetTotp: e.target.checked })} />重设两步验证（换手机时使用）</label>}
    {!s.isNew && !self && <label className="ckl"><input type="checkbox" checked={!f.active} onChange={(e) => set({ ...f, active: !e.target.checked })} />停用这个账号</label>}
    <div className="acts"><button className="btn sec" onClick={onClose}>取消</button><button className="btn pri" disabled={b || !ok} onClick={save}>保存</button></div>
  </Sheet>;
}
function Audit() {
  const [q, setQ] = useQ(), [t, setT] = useState(q('q')), page = +q('page', '0'), key = qs({ q: q('q'), page });
  return <><form className="bar" onSubmit={(e) => { e.preventDefault(); setQ({ q: t.trim(), page: null }); }}><input className="inp" style={{ width: 280 }} type="search" value={t} onChange={(e) => setT(e.target.value)} placeholder="操作人、操作或对象（如 M-10001）" aria-label="搜索操作日志" /><button className="btn sec">查询</button><span className="mu">日志只能追加，不能修改或删除</span></form>
    <Load f={() => api.get('/audit' + key)} deps={[key]}>{(d) => <><div className="card p0 tw">{d.items.length ? <table><thead><tr><th>时间</th><th>操作人</th><th>操作</th><th>对象</th><th>内容</th><th>IP</th></tr></thead><tbody>{d.items.map((l: any) => <tr key={l.id}><td className="nw">{mdhm(l.createdAt)}</td><td className="nw">{l.staffName ?? '系统'}</td><td className="nw">{l.action}</td><td className="nw">{l.target ?? '—'}</td><td style={{ maxWidth: 420, overflowWrap: 'anywhere' }}>{Object.keys(l.detail ?? {}).length ? <span className="mu">{JSON.stringify(l.detail).slice(0, 400)}</span> : ''}</td><td className="nw mu">{l.ip}</td></tr>)}</tbody></table> : <Nothing>没有找到日志</Nothing>}</div><Pager page={page} total={d.total} onPage={(p) => setQ({ page: p })} /></>}</Load></>;
}
const R: [string, string, string][] = [
  ['审核', '资料、证件、举报、会员处理（限制、封禁、重置）', '证件图片只在审核时可见；看不到订单和完整聊天'],
  ['红娘', '自己客户的合同、候选人、推荐、见面、消息', '看不到证件图片、会员之间的聊天、其他红娘的客户'],
  ['客服', '客服消息、会员查询、更正性别生日、申请退款', '不能审批退款，不能封禁'],
  ['运营', '内容与配置、数据看板、会员查询、订单、退款审批', '看不到证件图片和聊天内容'],
  ['财务', '订单、退款审批、对账导出、数据看板', '看不到会员资料'],
  ['管理员', '全部功能，管理后台账号', '也不能查看会员之间的完整聊天；操作同样记入日志'],
];
const Roles = () => <div className="card p0 tw"><table><thead><tr><th>角色</th><th>能做什么</th><th>限制</th></tr></thead><tbody>{R.map((r) => <tr key={r[0]}><td className="b nw">{r[0]}</td><td>{r[1]}</td><td>{r[2]}</td></tr>)}</tbody></table></div>;
