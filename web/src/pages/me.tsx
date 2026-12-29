import { useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { api, ApiError } from '../api';
import { useApp } from '../ctx';
import { dict, label, options, words } from '../dict';
import { L, lang, setLang } from '../i18n';
import { mdhm, when, ymd } from '../format';
import { canPrompt, disablePush, enablePush, install, installed, isIOS, onInstallable, pushState, type PushState } from '../pwa';
import { Avatar, Chips, Confirm, Empty, Err, Field, Group, Head, Ico, Loading, Lock, Range, Row, Sheet, Switch, useBusy, useLoad } from '../ui';
import { Bio, bioBad, CodeInput, useLogout, useTick } from './auth';
import { PhotoGrid } from './photos';
import { PaySheet } from './discover';

/** P01 我的 */
export function MePage() {
  const { me, pub } = useApp(), b = me.badges, beta = me.plan?.beta, t = me.plan?.tier, [p] = useLoad(() => api.get('/profile')), browse = me.stage === 'active' || me.stage === 'need_age', [info, setInfo] = useState<'' | 'age' | 'live'>('');
  const cert: [string, string, boolean, string][] = [['age', '年龄确认', b.age, b.age ? '' : '/age'], ['live', '真人认证', b.live, b.age ? '' : '/age'], ['single', '单身证明', b.single, '/certs'], ['education', '学历认证', b.edu, '/certs'], ['income', '收入认证', b.income, '/certs']];
  const quick = ([['/mm', 'mm', '红娘服务', true], ['/events', 'cal', '线下活动', pub.meetups.enabled], ['/invite', 'gift', '邀请朋友', pub.invite.enabled && me.verified], ['/partners', 'shop', '生活服务', pub.partners.enabled], ['/values', 'heart', '价值观问答', true], ['/story', 'edit', '我们的故事', me.steady && pub.stories.enabled], ['/likes?tab=visitors', 'eye', '谁看过我', true]] as [string, string, string, boolean][]).filter((x) => x[3]);
  return (
    <div className="col mid">
      <Head title="我的" big right={<Link className="ib" to="/notices" aria-label={`通知，${me.unread.notices} 条未读`} style={{ position: 'relative' }}><Ico n="bell" s={24} />{me.unread.notices > 0 && <span className="dot" style={{ left: 22, marginLeft: 0 }}>{me.unread.notices}</span>}</Link>} />
      <div className="pad"><div className="halves eq">
        <div className="stack">
          <div className="card">
            <div style={{ display: 'flex', gap: 14, alignItems: 'center' }}>
              <Avatar id={me.photo?.id} size={72} alt="我的头像" />
              <div style={{ flex: 1, minWidth: 0 }}>
                <div style={{ fontSize: 20, fontWeight: 800 }}>{me.nickname ?? '（昵称审核中）'} <span style={{ fontSize: 15, fontWeight: 600 }}>{me.age}</span></div>
                <div className="mu xs" style={{ margin: '1px 0 7px' }}>{me.memberNo}　资料完整度 {me.completeness}%</div>
                <div className="prog" role="progressbar" aria-valuenow={me.completeness} aria-valuemin={0} aria-valuemax={100} aria-label="资料完整度"><i style={{ width: me.completeness + '%' }} /></div>
              </div>
            </div>
            {p?.missing?.length > 0 && <p className="mu xs" style={{ marginTop: 10 }}>补充“{p.missing[0]}”可以获得更多推荐</p>}
            <div className="two" style={{ marginTop: 14 }}><Link className="btn sec s" to="/me/edit">编辑资料</Link>{browse && <Link className="btn sec s" to={'/u/' + me.id}>别人看到的我</Link>}</div>
          </div>
          {!browse && <Link to="/progress" className="ban"><Ico n="clock" s={18} />{me.stage === 'rejected' ? '有内容没有通过审核，点这里修改' : '资料正在审核，点这里看进度'}</Link>}
          <div className="list certs">{cert.map(([k, n, ok, to]) => { const inner = <><div className="ic"><Ico n="shield" s={20} /></div>{n}<i>{ok ? '已认证' : to ? '去认证' : '未认证'}</i></>, c = ok ? 'ok' : ''; return !to ? <button key={k} className={c} onClick={() => setInfo(k as 'age')}>{inner}</button> : <Link key={k} to={to} className={c}>{inner}</Link>; })}</div>
          {me.plan && <Link className="plancard" to={beta || t !== 'FREE' ? '/membership' : '/plans'}><div style={{ flex: 1 }}><b>{beta ? '内测会员' : t === 'FREE' ? '普通会员' : t + ' 会员'}</b><div className="xs" style={{ opacity: 0.88 }}>{beta ? '内测期间免费使用全部 VIP 权益' : t === 'FREE' ? '开通 VIP，喜欢不限次数、查看谁喜欢我' : me.plan.until ? `${ymd(me.plan.until)} ${me.plan.autoRenew ? '自动续费' : '到期'}` : ''}</div></div><span className="goldb">{t === 'FREE' && !beta ? '开通' : '管理'}</span></Link>}
        </div>
        <div className="stack">
          {browse && <div className="list quick">{quick.map(([to, i, n]) => <Link key={to} to={to}><span className="ic"><Ico n={i} s={23} /></span>{n}{to === '/values' && me.answered < 12 && <span className="mu xs" style={{ display: 'block' }}>{me.answered}/12</span>}{i === 'eye' && t === 'FREE' && !beta && <span style={{ display: 'block' }}><Lock /></span>}</Link>)}</div>}
          <div className="list">
            <Row to="/safety" icon="shield">安全中心</Row>
            <Row to="/settings" icon="gear">设置</Row>
            <Row to="/support" icon="help">帮助与客服</Row>
            {!installed() && <Row to="/install" icon="phone">添加到主屏幕</Row>}
          </div>
          <p className="mu xs c" style={{ padding: '6px 0 10px' }}><Link to="/terms">利用规约</Link>　<Link to="/privacy">隐私政策</Link>　<Link to="/law">特定商取引法表记</Link><br />© HeartLink{pub.dev && ' · 开发环境'}</p>
        </div>
      </div></div>
      {info && <Sheet title={info === 'age' ? '年龄确认' : '真人认证'} onClose={() => setInfo('')}><p className="mu" style={{ fontSize: 14, margin: '6px 0 18px' }}>{info === 'age' ? '已用证件确认你年满 18 岁。' : b.live ? '已核对自拍和证件照片是同一个人。' : '年龄确认时会核对自拍和证件照片。你那次没有核对成功，需要这个标识时请联系客服。'}</p><button className="btn pri" onClick={() => setInfo('')}>知道了</button></Sheet>}
    </div>
  );
}

const HIDE: [string, string][] = [['height', '身高'], ['education', '学历'], ['occupation', '职业'], ['income', '年收入'], ['marriage', '婚史'], ['stay', '在日年限和计划'], ['languages', '语言'], ['hometown', '家乡'], ['smoking', '吸烟和饮酒'], ['acceptChildren', '是否接受对方有子女'], ['marryWhen', '希望何时结婚']];

export function EditProfile() {
  const { me, pub, fail, toast, reload } = useApp(), [o, load, err, setO] = useLoad(() => api.get('/profile')), [p, setP] = useState<any>(null), [b, run] = useBusy(), nav = useNavigate(), [leave, setLeave] = useState(false);
  useEffect(() => { if (o) setP((x: any) => (x ? { ...x, photos: o.photos, review: o.review } : o)); }, [o]);
  if (err) return <div className="col"><Head title="编辑资料" back /><Err e={err} retry={load} /></div>;
  if (!p || !o) return <Loading />;
  const s = (k: string) => (v: any) => setP({ ...p, [k]: v }), val = (k: string) => ({ value: p[k] ?? '', onChange: (e: any) => s(k)(e.target.value) });
  const KEYS = ['nickname', 'occupation', 'bio', 'idealNote', 'hometown', 'height', 'marriage', 'hasChildren', 'education', 'marryWhen', 'income', 'smoking', 'drinking', 'acceptChildren', 'yearsInJapan', 'stayPlan', 'languages', 'japanese', 'tags', 'hiddenFields', 'idealAgeMin', 'idealAgeMax', 'idealPrefs', 'company'];
  const same = (k: string) => JSON.stringify(p[k] ?? '') === JSON.stringify(o[k] ?? ''), dirty = KEYS.filter((k) => !same(k)), text = dirty.some((k) => ['nickname', 'occupation', 'bio', 'idealNote', 'hometown'].includes(k));
  const lo = p.idealAgeMin ?? Math.max(18, me.age - 8), hi = p.idealAgeMax ?? Math.min(80, me.age + 8);
  const save = () => run(async () => {
    try {
      const d: any = Object.fromEntries(dirty.map((k) => [k, p[k] === '' ? null : p[k]]));
      if ('idealAgeMin' in d || 'idealAgeMax' in d) { d.idealAgeMin = lo; d.idealAgeMax = hi; }
      const x = await api.put('/profile', d);
      setP(null); setO(x); await reload();
      toast(text ? '已保存，文字内容审核通过后显示' : '已保存');
      nav(-1);
    } catch (e) { fail(e); }
  });
  const rv = p.review;
  return (
    <div className="col">
      <Head title="编辑资料" back={() => (dirty.length ? setLeave(true) : history.state?.idx > 0 ? nav(-1) : nav('/me'))} />
      <div className="pad">
        {rv && String(rv.status ?? rv).startsWith('rejected') && <div className="ban red" style={{ marginBottom: 14 }}><Ico n="warn" s={18} /><span>文字资料没有通过：{[...(rv.reasons ?? []).filter((r: string) => r !== 'other').map((r: string) => label('rejectReason', r)), rv.note].filter(Boolean).join('；')}。修改后保存会重新提交。</span></div>}
        {rv && (rv.status ?? rv) === 'pending' && <div className="ban" style={{ marginBottom: 14 }}><Ico n="clock" s={18} />新修改的文字正在审核，通过前别人看到的是上一版。</div>}
        <div className="sec2" style={{ marginTop: 0 }}>照片</div>
        <PhotoGrid photos={p.photos} onChange={async () => { await load(); await reload(); }} />
        <div className="sec2" style={{ marginTop: 24 }}>自我介绍</div>
        <Bio p={p} set={s('bio')} />
        <div className="sec2">基本信息</div>
        <Field label="昵称" req hint="2–12 个字" htmlFor="nk"><input id="nk" className="inp" maxLength={12} {...val('nickname')} /></Field>
        <div className="kv" style={{ marginBottom: 14 }}><b>不可修改</b><span>{label('gender', p.gender)} · {p.birthDate} · {L(p.pref)} {L(p.city)}<br /><Link className="sm" to="/support">信息有误？联系客服</Link></span></div>
        <Field label="身高" req htmlFor="ht"><select id="ht" className="inp" value={p.height ?? ''} onChange={(e) => s('height')(+e.target.value)}>{Array.from({ length: 71 }, (_, i) => 140 + i).map((h) => <option key={h} value={h}>{h} cm</option>)}</select></Field>
        <Field label="婚史" req hint={me.badges.single ? '修改后需要重新提交证明' : undefined}><Chips group="marriage" value={p.marriage} onChange={s('marriage')} /></Field>
        <Field label="是否有子女"><Chips group="hasChildren" value={p.hasChildren} onChange={s('hasChildren')} /></Field>
        <Field label="学历" req hint={me.badges.edu ? '修改后需要重新提交证明' : undefined}><Chips group="education" value={p.education} onChange={s('education')} /></Field>
        <Field label="职业" htmlFor="oc"><input id="oc" className="inp" maxLength={20} list="jobs" {...val('occupation')} /><datalist id="jobs">{dict.jobs.map((x) => <option key={x} value={L(x)} />)}</datalist></Field>
        <Field label="年收入" hint={me.badges.income ? '修改后需要重新提交证明' : '单位：日元'}><Chips group="income" value={p.income} onChange={s('income')} /></Field>
        <Field label="家乡" htmlFor="hm"><input id="hm" className="inp" maxLength={20} placeholder="例如：四川成都" list="homes" {...val('hometown')} /><datalist id="homes">{dict.homes.map((x) => <option key={x} value={L(x)} />)}</datalist></Field>
        <Field label="在日年限" htmlFor="yj"><input id="yj" className="inp" type="number" inputMode="numeric" min={0} max={70} value={p.yearsInJapan ?? ''} onChange={(e) => s('yearsInJapan')(e.target.value === '' ? null : +e.target.value)} /></Field>
        <Field label="以后的打算"><Chips group="stayPlan" value={p.stayPlan} onChange={s('stayPlan')} /></Field>
        <Field label="会说的语言" hint="可以多选"><Chips multi group="languages" value={p.languages} onChange={s('languages')} /></Field>
        <Field label="日语水平"><Chips group="japanese" value={p.japanese} onChange={s('japanese')} /></Field>
        <div className="sec2">生活与价值观</div>
        <Field label="希望何时结婚" req><Chips group="marryWhen" value={p.marryWhen} onChange={s('marryWhen')} /></Field>
        <Field label="吸烟"><Chips group="smoking" value={p.smoking} onChange={s('smoking')} /></Field>
        <Field label="饮酒"><Chips group="drinking" value={p.drinking} onChange={s('drinking')} /></Field>
        <Field label="对方有子女"><Chips group="acceptChildren" value={p.acceptChildren} onChange={s('acceptChildren')} /></Field>
        <Field label="兴趣" hint="最多 8 个"><Chips multi max={8} items={words(dict.tags)} value={p.tags} onChange={s('tags')} /></Field>
        <div className="sec2">理想的另一半</div>
        <Field label="年龄范围" value={`${lo}–${hi} 岁`}><Range label="年龄" min={18} max={80} lo={lo} hi={hi} onChange={(a, z) => setP({ ...p, idealAgeMin: a, idealAgeMax: z })} /></Field>
        <Field label="居住地" hint="不选表示都可以"><Chips multi items={words(pub.openPrefs)} value={p.idealPrefs} onChange={s('idealPrefs')} /></Field>
        <Field label="补充说明" hint="最多 200 字" htmlFor="in"><textarea id="in" className="inp" maxLength={200} {...val('idealNote')} /></Field>
        <div className="sec2">不公开的内容</div>
        <Field label="公司名" hint="不会显示给任何会员" htmlFor="co"><input id="co" className="inp" maxLength={60} placeholder="选填，只用于同公司互相隐藏" {...val('company')} /></Field>
        <Field label="在资料里隐藏这些项目" hint="隐藏后别人看不到"><Chips multi items={HIDE} value={p.hiddenFields} onChange={s('hiddenFields')} /></Field>
      </div>
      <div className="foot"><button className="btn pri" disabled={!dirty.length || b || bioBad(p.bio) || !(p.nickname?.trim().length >= 2)} onClick={save}>{dirty.length ? '保存' : '没有修改'}</button></div>
      {leave && <Confirm title="放弃修改？" text="还有没保存的内容。" yes="放弃" no="继续编辑" danger onClose={() => setLeave(false)} onYes={() => { history.state?.idx > 0 ? nav(-1) : nav('/me'); }} />}
    </div>
  );
}

/** P02 设置与隐私 */
export function SettingsPage() {
  const { me, pub, reload, fail, toast } = useApp(), st = me.settings, out = useLogout(), [m, setM] = useState<'' | 'vis' | 'photos' | 'pause' | 'out' | 'svip' | 'city' | 'lang'>(''), [push, setPush] = useState<PushState>('off'), svip = me.plan?.tier === 'SVIP';
  useEffect(() => { pushState(pub.vapid).then(setPush).catch(() => {}); }, [pub.vapid]);
  const put = async (b: any) => { try { await api.put('/settings', b); await reload(); } catch (e) { fail(e); } };
  const togglePush = async (v: boolean) => { try { if (v) { if (!(await enablePush(pub.vapid))) toast('没有开启。可以在浏览器设置里允许通知', true); } else await disablePush(); } catch (e) { fail(e); } setPush(await pushState(pub.vapid)); };
  const beforeOut = async () => { await disablePush().catch(() => {}); await out(); };
  const line = (t: string, e: React.ReactNode, sub?: string) => <div className="li"><div>{t}{sub && <div className="mu xs">{sub}</div>}</div><span className="e">{e}</span></div>;
  return (
    <div className="col mid">
      <Head title="设置" back="/me" />
      <div className="pad"><div className="halves eq"><div>
      <Group t="隐私">
      <Row onClick={() => setM('vis')} e={st.visibility === 'all' ? '所有认证会员' : '仅我喜欢的人'}>资料可见范围</Row>
      <Row onClick={() => setM('photos')} e={st.photos === 'matched' ? '配对后显示' : '全部显示'}>第一张以外的照片</Row>
      {line('隐身浏览', svip ? <Switch label="隐身浏览" on={st.stealth} onChange={(v) => put({ stealth: v })} /> : <button onClick={() => setM('svip')}><Lock t="SVIP" /></button>, '看别人资料时不留下记录')}
      <Row onClick={() => (svip ? setM('city') : setM('svip'))} e={svip ? L(st.travelPref) || '未开启' : <Lock t="SVIP" />}>切换城市</Row>
      <Row to="/settings/companies" e={st.companyCount ? st.companyCount + ' 家' : ''}>不让这些公司的人看到我</Row>
      <Row to="/settings/blocks" e={st.blockCount ? st.blockCount + ' 人' : ''}>屏蔽列表</Row>
      </Group>
      <Group t="通知">
      {push === 'on' || push === 'off' ? line('这台设备接收推送', <Switch label="这台设备接收推送" on={push === 'on'} onChange={togglePush} />) : <div className="li"><div>这台设备接收推送<div className="mu xs">{push === 'need_install' ? '请先把 HeartLink 添加到主屏幕，再从主屏幕打开' : push === 'denied' ? '通知被浏览器拦截，请在浏览器的网站设置里允许' : '这个浏览器或环境不支持推送，会用邮件通知'}</div></div>{push === 'need_install' && <Link className="link e" to="/install">怎么加</Link>}</div>}
      {line('新配对、新消息', <Switch label="新配对、新消息" on={st.notify.match} onChange={(v) => put({ notify: { match: v } })} />)}
      {line('通知里显示消息内容', <Switch label="通知里显示消息内容" on={st.notify.preview} onChange={(v) => put({ notify: { preview: v } })} />, '关闭时只显示“你有新消息”')}
      {line('红娘推荐与见面提醒', <Switch label="红娘推荐与见面提醒" on={st.notify.mm} onChange={(v) => put({ notify: { mm: v } })} />)}
      {line('活动与优惠', <Switch label="活动与优惠" on={st.notify.promo} onChange={(v) => put({ notify: { promo: v } })} />)}
      </Group>
      </div><div>
      <Group t="账号">
      <Row to="/settings/contact/sms" e={me.phone ?? '未绑定'}>手机号</Row>
      <Row to="/settings/contact/email" e={me.email ?? '未绑定'}>邮箱</Row>
      {(me.stage === 'active' || me.stage === 'need_age') && <Row to="/membership">会员管理与自动续费</Row>}
      <Row onClick={() => setM('pause')} e={me.paused ? '已暂停' : ''}>{me.paused ? '恢复展示资料' : '暂停资料（休息一下）'}</Row>
      <Row onClick={() => setM('out')}>退出登录</Row>
      </Group>
      <Group t="关于">
      <Row onClick={() => setM('lang')} e={lang === 'ja' ? '日本語' : '中文'}>界面语言</Row>
      <Row to="/terms">利用规约</Row><Row to="/privacy">隐私政策</Row><Row to="/community">社区准则</Row><Row to="/law">特定商取引法表记</Row>
      </Group>
      <Link className="btn txt badt" style={{ marginTop: 14 }} to="/settings/delete">注销账号</Link><p className="mu xs c" style={{ marginTop: 4 }}>注销后 7 天内可以撤回；有效订阅须先取消自动续费。</p>
      </div></div></div>
      {m === 'vis' && <Sheet title="谁可以看到我的资料" onClose={() => setM('')}><div role="radiogroup" style={{ marginTop: 12 }}>{[['all', '所有认证会员', '会出现在合适的人的推荐里'], ['liked', '仅我喜欢的人', '不会出现在别人的推荐里，只有你喜欢过的人能看到']].map(([k, t, d]) => <button key={k} className="opt" role="radio" aria-checked={st.visibility === k} onClick={async () => { await put({ visibility: k }); setM(''); }}><span className="rad" /><span><b>{t}</b><br /><span className="mu">{d}</span></span></button>)}</div></Sheet>}
      {m === 'photos' && <Sheet title="第一张以外的照片" onClose={() => setM('')}><div role="radiogroup" style={{ marginTop: 12 }}>{[['all', '全部显示', '能看到你资料的人，都能看到全部照片'], ['matched', '配对后显示', '没有互相喜欢的人只能看到第一张；红娘介绍的，双方同意见面后可以看']].map(([k, t, d]) => <button key={k} className="opt" role="radio" aria-checked={st.photos === k} onClick={async () => { await put({ photos: k }); setM(''); }}><span className="rad" /><span><b>{t}</b><br /><span className="mu">{d}</span></span></button>)}</div><p className="mu xs">第一张照片一直显示。担心被熟人看到时，还可以设置“仅我喜欢的人”可见，或指定不让哪些公司的人看到。</p></Sheet>}
      {m === 'lang' && <Sheet title="界面语言" onClose={() => setM('')}><p className="mu" style={{ margin: '4px 0 12px' }}>第一次打开时按手机或浏览器的语言选择。通知和邮件也用这里选的语言；会员自己写的内容不翻译。</p><Chips items={[['zh', '中文'], ['ja', '日本語']]} value={lang} onChange={(v) => (v === lang ? setM('') : setLang(v))} /></Sheet>}
      {m === 'city' && <Sheet title="切换城市" onClose={() => setM('')}><p className="mu" style={{ margin: '4px 0 12px' }}>选择后，从明天起按这个地区推荐。你的资料仍显示真实居住地。</p><Chips items={[['', '不切换'], ...words(pub.openPrefs)]} value={st.travelPref ?? ''} onChange={async (v) => { await put({ travelPref: v || null }); setM(''); }} /></Sheet>}
      {m === 'svip' && <PaySheet title="这是 SVIP 权益" text="开通 SVIP 后，可以隐身浏览、切换城市、查看消息是否已读，每天还有精选推荐。" onClose={() => setM('')} />}
      {m === 'pause' && <Confirm title={me.paused ? '恢复展示资料？' : '暂停展示资料？'} text={me.paused ? '恢复后，你会重新出现在别人的推荐里。' : '暂停后不会出现在别人的推荐里，已有的对话还可以继续。会员订阅不会自动停止扣款，需要时请在会员管理里取消续费。'} yes={me.paused ? '恢复' : '暂停'} onClose={() => setM('')} onYes={async () => { try { await api.post('/account/pause', { paused: !me.paused }); await reload(); toast(me.paused ? '已恢复' : '已暂停'); } catch (e) { fail(e); } setM(''); }} />}
      {m === 'out' && <Confirm title="退出登录？" yes="退出" onClose={() => setM('')} onYes={beforeOut} />}
    </div>
  );
}

export function CompaniesPage() {
  const { fail, reload } = useApp(), [d, load, err, set] = useLoad<any[]>(() => api.get('/settings/companies')), [n, setN] = useState(''), [b, run] = useBusy();
  if (err) return <div className="col"><Head title="隐藏公司" back /><Err e={err} retry={load} /></div>;
  return (
    <div className="col"><Head title="不让这些公司的人看到我" back />
      <div className="pad">
        <p className="mu" style={{ marginBottom: 14 }}>对方在资料里填写了同一家公司时，你们互相看不到对方。没有填写公司名的人无法识别。公司名加密保存，不会显示给任何会员。</p>
        <form className="two" onSubmit={(e) => { e.preventDefault(); run(async () => { try { set(await api.post('/settings/companies', { name: n })); setN(''); reload(); } catch (x) { fail(x); } }); }}><input className="inp w2" aria-label="公司名" placeholder="公司名" maxLength={60} value={n} onChange={(e) => setN(e.target.value)} /><button className="btn pri" disabled={!n.trim() || b}>添加</button></form>
        <div className="list" style={{ marginTop: 14 }}>{(d ?? []).map((c) => <div key={c.key} className="li">{c.name}<button className="link e" onClick={async () => { try { set(await api.del('/settings/companies/' + c.key)); reload(); } catch (x) { fail(x); } }}>删除</button></div>)}</div>
      </div>
    </div>
  );
}

export function BlocksPage() {
  const { fail, reload, toast } = useApp(), [d, load, err] = useLoad<any>(() => api.get('/blocks')), [x, setX] = useState<any>(null), l = Array.isArray(d) ? d : d?.items ?? [];
  if (err) return <div className="col"><Head title="屏蔽列表" back /><Err e={err} retry={load} /></div>;
  return (
    <div className="col"><Head title="屏蔽列表" back />{!d ? <Loading /> : !l.length ? <Empty icon="block" title="没有屏蔽任何人"><p>在资料页或聊天页的菜单里可以屏蔽对方。</p></Empty> : <div className="pad"><div className="list">{l.map((u: any) => <div key={u.id ?? u.userId} className="li"><span>{u.name ?? u.nickname}<span className="mu xs">　{when(u.createdAt ?? u.at)}</span></span><button className="link e" onClick={() => setX(u)}>解除</button></div>)}</div></div>}
      {x && <Confirm title="解除屏蔽？" text="解除后可能会重新互相推荐。以前的对话不会恢复。" yes="解除" onClose={() => setX(null)} onYes={async () => { try { await api.del('/blocks/' + (x.id ?? x.userId)); await load(); reload(); toast('已解除'); } catch (e) { fail(e); } setX(null); }} />}
    </div>
  );
}

export function ContactPage() {
  const ch = useParams().channel === 'email' ? 'email' : 'sms', sms = ch === 'sms', { fail, toast, reload } = useApp(), nav = useNavigate(), [t, setT] = useState(''), [r, setR] = useState<any>(null), [c, setC] = useState(''), [e, setE] = useState(''), [b, run] = useBusy(), [left, start] = useTick();
  const send = () => run(async () => { setE(''); try { setR(await api.post('/contact/otp', { channel: ch, target: t })); setC(''); start(60); } catch (x) { setE((x as Error).message); } });
  const ok = (v: string) => run(async () => { setE(''); try { await api.post('/contact', { channel: ch, target: t, code: v }); await reload(); toast('已绑定'); nav(-1); } catch (x) { setC(''); setE((x as Error).message); if (!(x instanceof ApiError)) fail(x); } });
  return (
    <div className="col"><Head title={sms ? '绑定手机号' : '绑定邮箱'} back />
      <div className="pad">
        {!r ? <form onSubmit={(x) => { x.preventDefault(); send(); }}><Field label={sms ? '新手机号' : '新邮箱'} htmlFor="t" err={e} hint={sms ? '' : '收据和重要通知会发到这里'}><input id="t" className="inp" autoFocus type={sms ? 'tel' : 'email'} autoComplete={sms ? 'tel' : 'email'} value={t} onChange={(x) => setT(x.target.value)} /></Field><button className="btn pri" disabled={b || t.trim().length < 6}>发送验证码</button></form>
          : <><h2>输入验证码</h2><p className="mu">已发送至 {t}</p><CodeInput value={c} onChange={setC} onFull={ok} disabled={b} />{e && <p className="badt sm" role="alert">{e}</p>}{r.devCode && <p className="ban" style={{ margin: '8px 0' }}>开发环境：验证码是 {r.devCode}</p>}<button className="link" disabled={left > 0} onClick={send}>{left > 0 ? `重新发送（${left} 秒）` : '重新发送'}</button></>}
      </div>
    </div>
  );
}

/** 注销账号 */
export function DeletePage() {
  const { reload, toast } = useApp(), nav = useNavigate(), [k, load, err] = useLoad(() => api.get('/account/delete-check')), [rs, setRs] = useState<string[]>([]), [step, setStep] = useState(1), [c, setC] = useState(''), [r, setR] = useState<any>(null), [e, setE] = useState(''), [b, run] = useBusy(), [left, start] = useTick();
  if (err) return <div className="col"><Head title="注销账号" back /><Err e={err} retry={load} /></div>;
  if (!k) return <Loading />;
  const send = () => run(async () => { setE(''); try { setR(await api.post('/account/delete-otp')); setStep(2); setC(''); start(60); } catch (x) { setE((x as Error).message); } });
  const del = (v: string) => run(async () => { try { const x = await api.post('/account/delete', { reasons: rs, code: v }); toast(`账号将在 ${mdhm(x.deleteAt)} 删除，之前登录可以撤回`); nav('/', { replace: true }); await reload(); } catch (x) { setC(''); setE((x as Error).message); } });
  if (k.marriage && !k.contract) return <div className="col"><Head title="注销账号" back /><Empty icon="warn" tone="a" title="成婚费还没有付"><p>{`按照合同，还有成婚费 ${k.marriage.fee.toLocaleString()} 日元没有付。付款后就能注销；记录不对时，请联系红娘。`}</p><Link className="btn pri" to="/mm">去红娘页</Link></Empty></div>;
  if (k.subscription || k.contract) return <div className="col"><Head title="注销账号" back /><Empty icon="warn" tone="a" title={k.contract ? '红娘服务合同还在生效' : '请先取消自动续费'}><p>{k.contract ? `合同 ${k.contract.no} 解约后才能注销，多付的费用会按规则退还。` : `你的 ${k.subscription.plan} 会员还在自动续费。先取消续费，再注销账号，避免继续扣款。`}</p><Link className="btn pri" to={k.contract ? '/mm' : '/membership'}>{k.contract ? '查看合同' : '去会员管理'}</Link></Empty></div>;
  return (
    <div className="col"><Head title="注销账号" back={step === 2 ? () => setStep(1) : true} />
      <div className="pad">{step === 1 ? <>
        <div className="ban red" style={{ marginBottom: 16 }}><Ico n="warn" s={18} /><span>注销后资料立刻对别人隐藏，7 天内登录可以撤回。7 天后资料、照片和聊天记录会永久删除，未用完的会员权益失效且不退款。</span></div>
        <Field label="注销原因" req hint="可以多选"><Chips multi items={options('deleteReason')} value={rs} onChange={setRs} /></Field>
        {rs.includes('busy') && <p className="card soft sm" style={{ marginBottom: 14 }}>只是最近没时间的话，可以先<Link to="/settings">暂停资料</Link>，随时恢复。</p>}
        {e && <p className="badt sm" role="alert">{e}</p>}
        <button className="btn dan" disabled={!rs.length || b} onClick={send}>发送验证码并继续</button>
      </> : <>
        <h2>输入验证码确认注销</h2><p className="mu">验证码已发送到你绑定的{r?.channel === 'email' ? '邮箱' : '手机'}{r?.masked && ' ' + r.masked}</p>
        <CodeInput value={c} onChange={setC} onFull={() => {}} disabled={b} />
        {e && <p className="badt sm" role="alert">{e}</p>}{r?.devCode && <p className="ban" style={{ margin: '8px 0' }}>开发环境：验证码是 {r.devCode}</p>}
        <button className="link" disabled={left > 0} onClick={send}>{left > 0 ? `重新发送（${left} 秒）` : '重新发送'}</button>
        <button className="btn danf" style={{ marginTop: 22 }} disabled={c.length < 6 || b} onClick={() => del(c)}>确认注销账号</button>
      </>}</div>
    </div>
  );
}

export function NoticesPage() {
  const { reload } = useApp(), [d, load, err] = useLoad<any[]>(() => api.get('/notifications').then((r) => { reload(); return r; }));
  return (
    <div className="col"><Head title="通知" back="/me" />{err ? <Err e={err} retry={load} /> : !d ? <Loading /> : !d.length ? <Empty icon="bell" title="没有通知" /> : <div className="pad"><div className="list">{d.map((n) => { const inner = <div style={{ flex: 1, minWidth: 0 }}><div style={{ display: 'flex', gap: 8 }}><b>{n.title}</b>{!n.readAt && <span className="un" style={{ alignSelf: 'center', minWidth: 8, padding: 0, width: 8, height: 8 }} aria-label="未读" />}<span className="mu xs" style={{ marginLeft: 'auto' }}>{when(n.createdAt)}</span></div><div className="sm" style={{ color: 'var(--ink2)', whiteSpace: 'pre-wrap' }}>{n.body}</div></div>; return n.link && n.link !== '/notices' ? <Link className="li" key={n.id} to={n.link}>{inner}</Link> : <div className="li" key={n.id}>{inner}</div>; })}</div></div>}</div>
  );
}

/** 安全中心 */
export function SafetyPage() {
  const { me } = useApp();
  return (
    <div className="col mid"><Head title="安全中心" back="/me" />
      <div className="pad"><div className="halves eq"><div className="stack">
        {me.restrict && <Link to="/safety/appeal" className="ban red"><Ico n="warn" s={18} /><span>你的账号目前受到限制：{me.restrict.reason}{me.restrict.until && `，到 ${mdhm(me.restrict.until)} 为止`}。点这里查看和申诉。</span></Link>}
        <div className="card" style={{ background: '#FFF7F0', borderColor: '#EFCFB2' }}><h2 style={{ fontSize: 16 }}>遇到这些情况，请立刻停止并举报</h2><ul className="sm" style={{ paddingLeft: 18, margin: '8px 0 0' }}><li>劝你投资、买虚拟货币、开户或下载其他 App</li><li>以生病、事故、机票等理由借钱或要求转账</li><li>刚认识就要求离开 HeartLink 用其他软件联系</li><li>索要证件、银行卡、验证码或私密照片</li></ul></div>
        <div className="card"><h2 style={{ fontSize: 16 }}>第一次见面</h2><ul className="sm" style={{ paddingLeft: 18, margin: '8px 0 0' }}><li>白天在人多的公共场所见面，自己安排往返</li><li>把时间地点告诉朋友或家人</li><li>不要去对方家里，也不要让对方送到自己家门口</li><li>饮料不要离开视线；感觉不对随时离开</li></ul></div>
        </div><div className="stack">
        <div className="card"><h2 style={{ fontSize: 16 }}>紧急联系</h2><dl><div className="kv"><dt>紧急危险</dt><dd><a href="tel:110">110</a>（警察）</dd></div><div className="kv"><dt>警察咨询</dt><dd><a href="tel:#9110">#9110</a></dd></div><div className="kv"><dt>消费纠纷</dt><dd><a href="tel:188">188</a>（消费者热线）</dd></div></dl></div>
        <div className="list"><Row to="/settings/blocks" icon="block">屏蔽列表</Row>
        <Row to="/safety/appeal" icon="flag">处理记录与申诉</Row>
        <Row to="/guide" icon="shield">完整安全指南</Row>
        <Row to="/support" icon="help">联系客服</Row></div>
        <p className="mu xs">举报方法：打开对方资料或聊天，点右上角“…”，选择“举报”。</p>
      </div></div></div>
    </div>
  );
}

export function AppealPage() {
  const { me, fail, toast } = useApp(), [d, load, err] = useLoad(() => api.get('/appeal')), [t, setT] = useState(''), [b, run] = useBusy(), a = d?.item;
  const DEC: Record<string, string> = { warn: '警告', restrict: '限制功能', ban: '停用账号', dismiss: '不处理' };
  return (
    <div className="col"><Head title="处理记录与申诉" back />{err ? <Err e={err} retry={load} /> : !d ? <Loading /> : !a && !me.restrict ? <Empty icon="shield" title="没有处理记录"><p>你的账号状态正常。</p></Empty> : <div className="pad stack">
      {me.restrict && <div className="card"><h2 style={{ fontSize: 16 }}>当前限制</h2><dl><div className="kv"><dt>原因</dt><dd>{me.restrict.reason}</dd></div><div className="kv"><dt>内容</dt><dd>{me.restrict.level >= 2 ? '不能发消息、喜欢和发起新对话' : '不能喜欢和发起新对话'}</dd></div><div className="kv"><dt>解除时间</dt><dd>{me.restrict.until ? mdhm(me.restrict.until) : '审核结束后'}</dd></div></dl></div>}
      {a && <div className="card"><h2 style={{ fontSize: 16 }}>最近一次处理</h2><dl><div className="kv"><dt>编号</dt><dd>{a.no}</dd></div><div className="kv"><dt>结果</dt><dd>{DEC[a.decision] ?? a.decision}</dd></div><div className="kv"><dt>说明</dt><dd>{a.note}</dd></div><div className="kv"><dt>时间</dt><dd>{mdhm(a.decidedAt)}</dd></div>{a.appealedAt && <div className="kv"><dt>申诉</dt><dd>{a.result ? (a.result === 'uphold' ? '维持原处理' : '已撤销处理') + (a.resultNote ? '：' + a.resultNote : '') : '已提交，由另一位审核员复核中'}</dd></div>}</dl></div>}
      {a?.can && <div><Field label="提交申诉" hint="7 天内，只能提交一次" htmlFor="ap"><textarea id="ap" className="inp" maxLength={1000} value={t} onChange={(e) => setT(e.target.value)} /></Field><button className="btn pri" disabled={b || t.trim().length < 5} onClick={() => run(async () => { try { await api.post('/appeal', { text: t }); toast('申诉已提交'); await load(); } catch (e) { fail(e); } })}>提交申诉</button></div>}
    </div>}</div>
  );
}

export function InstallPage() {
  const { toast } = useApp(), nav = useNavigate(), [, re] = useState(0);
  useEffect(() => onInstallable(() => re((x) => x + 1)), []);
  const steps = isIOS ? ['用 Safari 打开 HeartLink（LINE、微信里不能添加）', '点屏幕下方（或右上角）的“共享”按钮', '往下找，选“添加到主屏幕”，再点“添加”', '从主屏幕的图标打开 HeartLink 并登录', '在“我的 › 设置 › 通知”里打开推送'] : ['用 Chrome 打开 HeartLink', '点右上角的菜单“⋮”', '选“安装应用”或“添加到主屏幕”', '从桌面的图标打开，在“我的 › 设置 › 通知”里打开推送'];
  return (
    <div className="col"><Head title="添加到主屏幕" back />
      <div className="pad stack">
        <div className="c" style={{ padding: '14px 0' }}><img src="/icons/icon-192.png" alt="HeartLink 图标" width={84} height={84} style={{ borderRadius: 20 }} /><h2 style={{ marginTop: 10 }}>像 App 一样使用</h2><p className="mu">全屏显示，新配对和新消息会推送给你。</p></div>
        {installed() ? <div className="ban" style={{ background: 'var(--light)', borderColor: '#CFE3DF', color: 'var(--dark)' }}><Ico n="check" s={18} />已经添加到主屏幕了</div> : <>
          {canPrompt() && <button className="btn pri" onClick={async () => { if (await install()) { toast('已添加'); nav(-1); } }}>立即安装</button>}
          <div className="card">{steps.map((s, i) => <div className="step" key={s} style={{ marginBottom: i === steps.length - 1 ? 0 : 14 }}><span className="num">{i + 1}</span><span style={{ paddingTop: 2 }}>{s}</span></div>)}</div>
        </>}
      </div>
    </div>
  );
}
