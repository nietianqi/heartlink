import { useState, type ReactNode } from 'react';
import { api } from '../api';
import { Card, Chips, Confirm, dict, Load, mdhm, Nothing, Page, Switch, Tabs, Tag, useAct, useQ } from '../kit';

type F = { p: string; l: string; u?: string; h?: string };
const get = (o: any, p: string) => p.split('.').reduce((a, k) => a?.[k], o);
const put = (o: any, p: string, v: unknown) => { const c = structuredClone(o), ks = p.split('.'); let a = c; for (const k of ks.slice(0, -1)) a = a[k]; a[ks.at(-1)!] = v; return c; };
/** 数字输入：编辑中允许空和小数点，保存前必须是数字。 */
const Num = ({ v, on, label, w = 96, min = 0 }: { v: any; on: (v: any) => void; label: string; w?: number; min?: number }) => { const [t, set] = useState(String(v)); return <input className="inp n" style={{ width: w, borderColor: typeof v === 'number' ? undefined : 'var(--bad)' }} inputMode="decimal" aria-label={label} value={t} onChange={(e) => { const s = e.target.value.replace(/[^\d.-]/g, ''), n = Number(s); set(s); on(s.trim() !== '' && Number.isFinite(n) && n >= min ? n : null); }} />; };
const show = (v: any): string => (v === true ? '开' : v === false ? '关' : v === '' || v == null ? '（空）' : v === -1 ? '不限' : Array.isArray(v) ? v.map(show).join('、') || '（空）' : typeof v === 'object' ? JSON.stringify(v) : String(v));
function diff(a: any, b: any, path = ''): [string, any, any][] {
  if (JSON.stringify(a) === JSON.stringify(b)) return [];
  const obj = (x: any) => x && typeof x === 'object' && !Array.isArray(x);
  if (obj(a) || obj(b)) return [...new Set([...Object.keys(a ?? {}), ...Object.keys(b ?? {})])].flatMap((k) => diff(a?.[k], b?.[k], path ? path + '.' + k : k));
  if (Array.isArray(a) && Array.isArray(b) && (obj(a[0]) || obj(b[0]))) return Array.from({ length: Math.max(a.length, b.length) }, (_, i) => i).flatMap((i) => { const n = b[i]?.label ?? a[i]?.label ?? `第 ${i + 1} 项`; return !a[i] ? [[n, null, '新增']] : !b[i] ? [[n, '原有', '删除']] : diff(a[i], b[i], n); }) as any;
  return [[path, a, b]];
}
const NAMES: Record<string, string> = { words: '关键词', patterns: '正则', kind: '类型', label: '名称', title: '标题', text: '说明', body: '正文', recs: '每日推荐', select: '每日精选', likes: '每日喜欢', newchats: '每日新开聊', supers: '每月超级喜欢', weight: '曝光权重', FREE: '普通会员', VIP: 'VIP', SVIP: 'SVIP', points: '卖点', photo: '照片', profile: '文字资料', age: '证件补拍', cert: '证明', note: '附言', rules: '规则', meetWords: '见面相关的词' };
/** 每个配置项的标题、说明和字段。编辑页和修改记录都从这里取名称。 */
const SPEC: Record<string, { t: string; sub?: string; fields?: F[] }> = {
  billing: { t: '付费功能', sub: '关闭时，会员端不显示任何付费入口。打开前须先填写经营者信息。', fields: [{ p: 'enabled', l: '开放付费' }] },
  seller: { t: '经营者信息', sub: '显示在特定商取引法表记和收据上，须与登记信息一致。', fields: [{ p: 'name', l: '销售经营者' }, { p: 'representative', l: '运营负责人' }, { p: 'address', l: '地址' }, { p: 'phone', l: '电话' }, { p: 'email', l: '邮箱' }, { p: 'invoiceNo', l: '适格请求书发行编号', h: '没有就留空' }, { p: 'datingNo', l: '网络异性介绍业届出编号' }] },
  prices: { t: '价格（含税，日元）', sub: '只影响新开通的会员。已订阅的会员按原价续费，涨价须提前通知并重新取得同意。', fields: [{ p: 'VIP', l: 'VIP 1 个月' }, { p: 'VIP3', l: 'VIP 3 个月' }, { p: 'VIP6', l: 'VIP 6 个月' }, { p: 'SVIP', l: 'SVIP 1 个月' }, { p: 'SVIP3', l: 'SVIP 3 个月' }, { p: 'SVIP6', l: 'SVIP 6 个月' }, { p: 'MM', l: '红娘基础套餐，每月' }] },
  terms: { t: '3 个月、6 个月会员', sub: '到期自动续同样的月数。找到对象提前离开的，退回还没有开始的月份。', fields: [{ p: 'enabled', l: '开放购买' }, { p: 'remindDays', l: '续费前几天提醒', u: '天' }, { p: 'leaveMonths', l: '提前离开退款的间隔', u: '个月', h: '同一位会员在这段时间里只能退一次' }] },
  super: { t: '超级喜欢', fields: [{ p: 'enabled', l: '开放单独购买' }, { p: 'price', l: '单价', u: '日元 / 次' }, { p: 'validDays', l: '有效期', u: '天' }, { p: 'dailyMax', l: '每天最多使用', u: '次' }, { p: 'note', l: '可以附一句话', h: '附言要在“资料审核”里通过后，对方才能看到' }] },
  quotas: { t: '会员权益', sub: '-1 表示不限。' },
  invite: { t: '邀请有礼', sub: '被邀请的朋友完成认证后，双方都得到 VIP 天数。付费功能打开之前送出的，等打开后才开始计时。', fields: [{ p: 'enabled', l: '开放' }, { p: 'required', l: '注册必须有邀请码', h: '内测期用；打开后没有邀请码不能注册' }, { p: 'rewardDays', l: '双方各得', u: '天 VIP' }, { p: 'perMember', l: '每人最多邀请', u: '位' }] },
  mm: { t: '红娘基础套餐', sub: '月费在“付费与权益”的价格里改。', fields: [{ p: 'quota', l: '每月有效推荐', u: '次' }, { p: 'months', l: '默认签约期', u: '个月' }, { p: 'replyDays', l: '推荐回复期限', u: '天' }, { p: 'carryOver', l: '未用完的次数顺延', h: '打开后，当月没用完的有效推荐次数可以在合同期内继续用' }, { p: 'needSingle', l: '签约须有单身证明', h: '打开后，客户通过单身证明才能签约' }, { p: 'maxClients', l: '每位红娘最多客户', u: '位' }] },
  single: { t: '单次牵线', sub: '对方同意后，发起人才付款；对方取消时全额退款。', fields: [{ p: 'enabled', l: '开放' }, { p: 'price', l: '价格', u: '日元 / 次' }, { p: 'replyDays', l: '对方的回复期限', u: '天' }, { p: 'payDays', l: '发起人的付款期限', u: '天' }, { p: 'openMax', l: '每人同时进行', u: '次' }, { p: 'freeTotal', l: '付费打开前免费试做', u: '次', h: '全部会员合计，用完后不再接受新的请求' }] },
  trial: { t: '红娘体验', sub: '1 个月，不自动续约；只限第一次使用红娘服务的会员。', fields: [{ p: 'enabled', l: '开放' }, { p: 'price', l: '价格', u: '日元' }, { p: 'quota', l: '有效推荐', u: '次' }] },
  target: { t: '定向寻偶', sub: '按客户的条件去找人，另有成婚费。只影响新签的合同。', fields: [{ p: 'enabled', l: '开放' }, { p: 'price', l: '月费', u: '日元 / 月' }, { p: 'months', l: '签约期', u: '个月' }, { p: 'quota', l: '每月有效推荐', u: '次' }, { p: 'reportDays', l: '沟通进展', u: '天一次' }, { p: 'successFee', l: '成婚费', u: '日元' }, { p: 'payDays', l: '成婚费付款期限', u: '天', h: '从会员确认成婚那天算起' }, { p: 'refundDays', l: '成婚费退还期限', u: '天', h: '会员确认后，在这个期限内没有登记并分手的，全额退还' }] },
  meetups: { t: '线下活动', sub: '每场的价格和名额在“线下活动”里填；男女同价。', fields: [{ p: 'enabled', l: '在会员端显示' }, { p: 'price', l: '默认价格', u: '日元' }, { p: 'cancelDays', l: '全额退款的取消期限', u: '天前' }, { p: 'pickHours', l: '活动后可以选人', u: '小时内' }, { p: 'pickMax', l: '每人最多选', u: '位' }] },
  steady: { t: '认真交往', sub: '两个人在聊天里互相确认以后，双方都不再出现在推荐里，任何一方可以随时结束。', fields: [{ p: 'enabled', l: '开放' }, { p: 'checkDays', l: '问候间隔', u: '天', h: '交往期间每隔这些天问候一次，并提醒可以恢复推荐' }] },
  stories: { t: '幸福故事', sub: '双方同意、审核通过后公开在官网；一篇都没有时，官网不出现这个页面。', fields: [{ p: 'enabled', l: '开放' }, { p: 'minDays', l: '认真交往满多久才能写', u: '天' }] },
  partners: { t: '合作方', fields: [{ p: 'enabled', l: '在会员端显示' }] },
  openPrefs: { t: '开放地区', sub: '只有居住在这些地区的人能注册。' },
  ratio: { t: '男女比例控制', sub: '某一性别超过上限时，新注册的人进入候补名单，比例恢复后按先后顺序邀请。', fields: [{ p: 'enabled', l: '启用' }, { p: 'max', l: '比例上限', u: ': 1' }, { p: 'minBase', l: '启用人数', u: '位认证会员', h: '认证会员达到这个人数后才开始限制' }] },
  recs: { t: '推荐规则', sub: '前四项是推荐分的构成，合计应为 100。', fields: [{ p: 'match', l: '条件匹配', u: '分' }, { p: 'active', l: '最近活跃', u: '分' }, { p: 'complete', l: '资料完整', u: '分' }, { p: 'newcomer', l: '新会员', u: '分' }, { p: 'exposureCap', l: '每人每天最多被推荐', u: '次' }, { p: 'skipDays', l: '跳过后多久不再推荐', u: '天' }, { p: 'likeDays', l: '喜欢的有效期', u: '天' }, { p: 'rematchDays', l: '解除配对后多久不再推荐', u: '天' }] },
  review: { t: '审核', fields: [{ p: 'femaleFirst', l: '女性会员优先审核' }, { p: 'photoHours', l: '资料审核时限', u: '小时' }, { p: 'ageHours', l: '证件审核时限', u: '小时' }, { p: 'idImageDays', l: '证件图片保留', u: '天', h: '审核结束后保留的天数，到期自动删除' }] },
  rejects: { t: '驳回原因', sub: '审核员从这里选，原文会显示给会员。每行一条，每条最多 40 字；“其他”一直都有，不用写。' },
  risk: { t: '聊天风险规则', sub: '“诈骗类”的消息会照常送达，并给收到的人显示风险提示；“联系方式类”在自己发满 3 条消息之前不能发送。关键词和正则每行一个，不分大小写。', fields: [{ p: 'hitLimit', l: '自动限制：24 小时内命中', u: '人' }, { p: 'reportLimit', l: '自动限制：30 天内举报', u: '人' }] },
  welcome: { t: '欢迎页卖点' },
  templates: { t: '通知模板', sub: '花括号里的内容由系统填写，请保留。改回原文就恢复默认。' },
};
const nice = (p: string, fs: F[]) => fs.find((f) => f.p === p)?.l ?? p.split('.').filter(Boolean).map((x) => NAMES[x] ?? x).join(' · ');

/** 一个配置项：改动后才能保存，保存前列出改动前后的值让人确认。 */
function Sect({ k, t, v, sub, fields = [], children, reload }: { k: string; t: string; v: any; sub?: ReactNode; fields?: F[]; children?: (d: any, set: (d: any) => void) => ReactNode; reload: () => Promise<void> }) {
  const [d, set] = useState<any>(() => structuredClone(v)), [ask, setAsk] = useState(false), [n, setN] = useState(0), [, act] = useAct();
  const ch = diff(v, d), bad = fields.some((f) => get(d, f.p) === null) || JSON.stringify(d).includes(':null');
  return <Card t={t} e={ch.length > 0 && <><Tag c="a">有 {ch.length} 处改动</Tag><button className="link" onClick={() => { set(structuredClone(v)); setN(n + 1); }}>还原</button><button className="btn pri s" disabled={bad} onClick={() => setAsk(true)}>保存</button></>}>
    {sub && <p className="mu" style={{ marginBottom: 10 }}>{sub}</p>}
    <div key={n}>
      {fields.length > 0 && <div className="cfg">{fields.map((f) => { const x = get(v, f.p), cur = get(d, f.p); return [<span key={f.p}>{f.l}</span>, <div key={f.p + '_'}><div style={{ display: 'flex', gap: 8, alignItems: 'center' }}>{typeof x === 'boolean' ? <Switch on={cur} label={f.l} onChange={(y) => set(put(d, f.p, y))} /> : typeof x === 'number' ? <Num v={cur} label={f.l} on={(y) => set(put(d, f.p, y))} /> : <input className="inp" style={{ maxWidth: 460 }} maxLength={300} aria-label={f.l} value={cur} onChange={(e) => set(put(d, f.p, e.target.value))} />}{f.u && <span className="mu">{f.u}</span>}</div>{f.h && <p className="help">{f.h}</p>}</div>]; })}</div>}
      {children?.(d, set)}
    </div>
    {ask && <Confirm title={`保存“${t}”？`} yes="确认保存" text={<><p style={{ marginBottom: 8 }}>保存后立刻生效，改动会记入操作日志。</p>{ch.slice(0, 20).map(([p, a, b], i) => <div className="kv" key={i}><b style={{ width: 150 }}>{nice(p, fields)}</b><span><del className="mu">{show(a)}</del> → <b>{show(b)}</b></span></div>)}{ch.length > 20 && <p>还有 {ch.length - 20} 处</p>}</>} onYes={async () => { const ok = await act(async () => { await api.put('/config/' + k, { value: d, confirm: true }); await reload(); }, '已保存'); if (ok) setAsk(false); else setAsk(false); }} onClose={() => setAsk(false)} />}
  </Card>;
}
const lines = (s: string) => s.split('\n').map((x) => x.trim()).filter(Boolean);
/** 每行一项的文字框：失去焦点时再整理空行。 */
function Lines({ v, on, label, rows = 3, mono }: { v: string[]; on: (v: string[]) => void; label: string; rows?: number; mono?: boolean }) {
  const [t, set] = useState(v.join('\n'));
  return <textarea className="inp" rows={rows} aria-label={label} spellCheck={false} style={mono ? { fontFamily: 'Consolas,monospace', fontSize: 12.5 } : undefined} value={t} onChange={(e) => { set(e.target.value); on(lines(e.target.value)); }} />;
}

const Q: [string, string][] = [['recs', '每日推荐人数'], ['select', '每日精选人数'], ['likes', '每日喜欢次数'], ['newchats', '每日新开聊人数'], ['supers', '每月赠送超级喜欢'], ['weight', '曝光权重']];
export function Config() {
  const [q, setQ] = useQ(), tab = q('tab', 'pay');
  return <Page t="内容与配置" sub="保存前会列出改动，并记入操作日志"><Tabs value={tab} onChange={(v) => setQ({ tab: v })} items={[['pay', '付费与权益'], ['service', '红娘、邀请和活动'], ['recs', '推荐与城市'], ['risk', '审核与风险词'], ['text', '页面文案与通知'], ['log', '修改记录']]} />
    <Load f={() => api.get('/config')}>{(c, reload) => {
      const v = c.values, S = (k: string, children?: any) => <Sect key={k + JSON.stringify(v[k])} k={k} v={v[k]} reload={reload} {...SPEC[k]}>{children}</Sect>;
      return <>
        {tab === 'pay' && <>
          {S('billing')}
          {S('seller')}
          {S('prices')}
          {S('terms')}
          {S('super')}
          {S('quotas', (d: any, set: any) => <div className="tw"><table className="in"><thead><tr><th>项目</th><th>普通会员</th><th>VIP</th><th>SVIP</th></tr></thead><tbody>{Q.map(([k, l]) => <tr key={k}><td>{l}</td>{['FREE', 'VIP', 'SVIP'].map((p) => <td key={p}><Num v={d[p][k]} min={-1} label={p + l} on={(x) => set(put(d, p + '.' + k, x))} /></td>)}</tr>)}</tbody></table></div>)}
        </>}
        {tab === 'service' && <div className="halves"><div>{S('invite')}{S('single')}{S('trial')}{S('meetups')}</div><div>{S('mm')}{S('target')}{S('steady')}{S('stories')}{S('partners')}</div></div>}
        {tab === 'recs' && <>
          {S('openPrefs', (d: string[], set: any) => <Chips multi items={Object.entries(dict.prefs).filter(([, x]) => x.length).map(([k]) => [k, k])} value={d} onChange={set} />)}
          {S('ratio')}
          {S('recs')}
        </>}
        {tab === 'risk' && <>
          {S('review')}
          {S('rejects', (d: any, set: any) => <div className="g2" style={{ columnGap: 12 }}>{([['photo', '照片'], ['profile', '文字资料'], ['age', '证件补拍'], ['cert', '证明'], ['note', '超级喜欢的附言']] as const).map(([k, l]) => <div key={k}><small>{l}</small><Lines rows={6} v={d[k]} label={l + '的驳回原因'} on={(x) => set(put(d, k, x))} /></div>)}</div>)}
          {S('risk', (d: any, set: any) => <>
            <div style={{ height: 14 }} />
            {d.rules.map((r: any, i: number) => <div className="diff" key={r.code}><div className="bar" style={{ marginBottom: 6 }}><input className="inp" style={{ width: 180 }} aria-label="规则名称" value={r.label} onChange={(e) => set(put(d, `rules.${i}.label`, e.target.value))} /><select className="inp" aria-label="类型" value={r.kind} onChange={(e) => set(put(d, `rules.${i}.kind`, e.target.value))}><option value="fraud">诈骗类</option><option value="contact">联系方式类</option></select><button className="link d" style={{ marginLeft: 'auto' }} onClick={() => set({ ...d, rules: d.rules.filter((_: any, j: number) => j !== i) })}>删除规则</button></div>
              <div className="g2" style={{ columnGap: 12 }}><div><small>关键词</small><Lines v={r.words} label={r.label + '关键词'} on={(x) => set(put(d, `rules.${i}.words`, x))} /></div><div><small>正则表达式</small><Lines mono v={r.patterns} label={r.label + '正则'} on={(x) => set(put(d, `rules.${i}.patterns`, x))} /></div></div></div>)}
            <button className="btn sec s" onClick={() => set({ ...d, rules: [...d.rules, { code: 'r' + Date.now().toString(36), label: '新规则', kind: 'fraud', words: [], patterns: [] }] })}>添加规则</button>
            <h3 style={{ margin: '16px 0 6px' }}>见面相关的词</h3><p className="mu" style={{ marginBottom: 6 }}>第一次出现时，给双方发一条见面安全提示。</p><Lines v={d.meetWords} label="见面相关的词" on={(x) => set(put(d, 'meetWords', x))} />
          </>)}
        </>}
        {tab === 'text' && <>
          {S('welcome', (d: any, set: any) => d.points.map((p: any, i: number) => <div key={i} className="bar"><input className="inp" style={{ width: 160 }} maxLength={20} aria-label={`第 ${i + 1} 条标题`} value={p.title} onChange={(e) => set(put(d, `points.${i}.title`, e.target.value))} /><input className="inp" style={{ flex: 1, minWidth: 260 }} maxLength={80} aria-label={`第 ${i + 1} 条说明`} value={p.text} onChange={(e) => set(put(d, `points.${i}.text`, e.target.value))} /></div>))}
          {S('templates', (d: any, set: any) => <div className="tw"><table className="in"><thead><tr><th style={{ width: '26%' }}>标题</th><th>正文</th><th /></tr></thead><tbody>{Object.entries<any>(c.templates).map(([k, t]) => {
            const cur = { ...t, ...d[k] }, up = (x: any) => { const n = { ...cur, ...x }, o = { ...d }; if (n.title === t.title && n.body === t.body) delete o[k]; else o[k] = n; set(o); };
            const miss = (t.body.match(/\{\w+\}/g) ?? []).filter((x: string) => !cur.body.includes(x));
            return <tr key={k}><td><input className="inp" aria-label={t.title + '标题'} maxLength={60} value={cur.title} onChange={(e) => up({ title: e.target.value })} /></td><td><textarea className="inp" rows={cur.body.length > 60 ? 3 : 1} maxLength={300} aria-label={t.title + '正文'} value={cur.body} onChange={(e) => up({ body: e.target.value })} />{miss.length > 0 && <p className="help err">缺少 {miss.join('、')}</p>}</td><td>{d[k] && <Tag c="b">已修改</Tag>}</td></tr>;
          })}</tbody></table></div>)}
        </>}
        {tab === 'log' && <div className="card p0 tw">{c.changes.length ? <table><thead><tr><th>时间</th><th>操作人</th><th>配置项</th><th>改动</th></tr></thead><tbody>{c.changes.map((x: any, i: number) => <tr key={i}><td className="nw">{mdhm(x.createdAt)}</td><td className="nw">{x.staffName}</td><td className="nw">{SPEC[x.target]?.t ?? x.target}</td><td>{diff(x.detail.before, x.detail.after).slice(0, 8).map(([p, a, b], j) => <div key={j}>{p && nice(p, SPEC[x.target]?.fields ?? []) + '：'}<del className="mu">{show(a)}</del> → {show(b)}</div>)}</td></tr>)}</tbody></table> : <Nothing>还没有改过配置</Nothing>}</div>}
      </>;
    }}</Load>
  </Page>;
}
