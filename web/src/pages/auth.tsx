import { useEffect, useRef, useState } from 'react';
import { Link, useLocation, useNavigate, useParams } from 'react-router-dom';
import { api, ApiError } from '../api';
import { useApp } from '../ctx';
import { dict, words } from '../dict';
import { L, lang, setLang, type Lang } from '../i18n';
import { mdhm, ymd } from '../format';
import { installed } from '../pwa';
import { Chips, Confirm, Empty, Field, Head, Ico, Range, useBusy } from '../ui';
import { PhotoGrid } from './photos';

/** 切换语言。法务页面只换这一页的正文，传入自己的 l、set。 */
export const LangSwitch = ({ l = lang, set = setLang }: { l?: Lang; set?: (x: Lang) => void }) => <div className="lang"><button lang="zh-CN" aria-pressed={l === 'zh'} onClick={() => set('zh')}>中文</button><button lang="ja" aria-pressed={l === 'ja'} onClick={() => set('ja')}>日本語</button></div>;

/** A01 欢迎页 */
export function Welcome() {
  const { pub } = useApp(), loc = useLocation(), ref = useRef(false);
  useEffect(() => { if (!ref.current) { ref.current = true; api.post('/welcome').catch(() => {}); } }, []);
  return (
    <div className="wel">
      <div className="tp"><div className="logo">HeartLink</div><LangSwitch /></div>
      <div style={{ padding: '26px 22px 20px', flex: 1 }}>
        <h1 style={{ fontSize: 28 }}>在日华人<br />认真找结婚对象</h1>
        <p className="mu" style={{ fontSize: 14, margin: '8px 0 28px' }}>只面向居住在日本、年满 18 岁、以恋爱结婚为目的的单身人士</p>
        {pub.welcome.points.map((p: any, i: number) => (
          <div className="step" key={p.title}><span className="num" style={{ width: 38, height: 38 }}><Ico n={['shield', 'pin', 'mm'][i] ?? 'check'} s={21} /></span><div><b>{p.title}</b><div className="mu">{p.text}</div></div></div>
        ))}
      </div>
      <div className="stack" style={{ padding: '0 22px 26px' }}>
        <Link className="btn pri" to="/login/sms" state={loc.state}>用手机号注册／登录</Link>
        <Link className="btn sec" to="/login/email" state={loc.state}>用邮箱注册／登录</Link>
        <p className="mu xs c">继续即表示同意<Link to="/terms">《利用规约》</Link>和<Link to="/privacy">《隐私政策》</Link>。<br /><Link to="/law">特定商取引法表记</Link>　<Link to="/guide">安全指南</Link>　<a href={lang === 'ja' ? '/ja/how-it-works' : '/how-it-works'}>使用流程</a></p>
      </div>
    </div>
  );
}

export function CodeInput({ value, onChange, onFull, disabled }: { value: string; onChange: (v: string) => void; onFull: (v: string) => void; disabled?: boolean }) {
  return (
    <div className="code">
      <div className="cells" aria-hidden="true">{[0, 1, 2, 3, 4, 5].map((i) => <div key={i} className={i === value.length ? 'f' : ''}>{value[i]}</div>)}</div>
      <input autoFocus value={value} inputMode="numeric" autoComplete="one-time-code" pattern="[0-9]*" aria-label="6 位验证码" disabled={disabled}
        onChange={(e) => { const v = e.target.value.replace(/\D/g, '').slice(0, 6); onChange(v); if (v.length === 6 && v !== value) onFull(v); }} />
    </div>
  );
}
/** 倒计时（秒）。 */
export function useTick(): [number, (n: number) => void] {
  const [end, setEnd] = useState(0), [, re] = useState(0);
  const left = Math.max(0, Math.ceil((end - Date.now()) / 1000));
  useEffect(() => { if (left <= 0) return; const t = setInterval(() => re((x) => x + 1), 1000); return () => clearInterval(t); }, [left > 0, end]); // eslint-disable-line
  return [left, (n) => setEnd(Date.now() + n * 1000)];
}

/** A02 验证码登录 */
export function Login() {
  const { channel = 'sms' } = useParams(), sms = channel !== 'email', { reload, fail, toast } = useApp(), nav = useNavigate(), loc = useLocation();
  const [target, setTarget] = useState(''), [sent, setSent] = useState<any>(null), [code, setCode] = useState(''), [err, setErr] = useState(''), [b, run] = useBusy(), [left, start] = useTick();
  useEffect(() => { setSent(null); setTarget(''); setCode(''); setErr(''); }, [channel]);
  const send = () => run(async () => {
    setErr('');
    try { const r = await api.post('/auth/otp', { channel: sms ? 'sms' : 'email', target }); setSent(r); setCode(''); start(60); }
    catch (e) { if (e instanceof ApiError && e.code === 'too_soon' && sent) start(e.data.wait ?? 60); setErr((e as Error).message); }
  });
  const verify = (c: string) => run(async () => {
    setErr('');
    try {
      const r = await api.post('/auth/verify', { channel: sms ? 'sms' : 'email', target, code: c, from: sessionStorage.getItem('hl_from') });
      await reload();
      if (r.state === 'open') toast('登录成功');
      nav((loc.state as any)?.next ?? '/', { replace: true });
    } catch (e) { setCode(''); setErr((e as Error).message); if (!(e instanceof ApiError)) fail(e); }
  });
  if (!sent) return (
    <div className="col">
      <Head title={sms ? '手机号注册／登录' : '邮箱注册／登录'} back={installed() ? '/' : () => location.assign('/')} />
      <form className="pad" style={{ paddingTop: 26 }} onSubmit={(e) => { e.preventDefault(); send(); }}>
        <Field label={sms ? '手机号' : '邮箱'} htmlFor="t" err={err} hint={sms ? '日本手机号，也支持 +86' : undefined}>
          <input id="t" key={channel} className={'inp' + (err ? ' err' : '')} autoFocus type={sms ? 'tel' : 'email'} autoComplete={sms ? 'tel' : 'email'} placeholder={sms ? '090-1234-5678' : 'name@example.com'} value={target} onChange={(e) => setTarget(e.target.value)} />
        </Field>
        <button className="btn pri" disabled={b || target.trim().length < 6}>发送验证码</button>
        <p className="mu c" style={{ marginTop: 16 }}>没有注册过的{sms ? '手机号' : '邮箱'}会自动创建账号</p>
        <p className="c" style={{ marginTop: 18 }}><Link className="link" to={sms ? '/login/email' : '/login/sms'} replace>{sms ? '改用邮箱' : '改用手机号'}</Link></p>
      </form>
    </div>
  );
  return (
    <div className="col">
      <Head title={sms ? '验证手机号' : '验证邮箱'} back={() => setSent(null)} />
      <div className="pad" style={{ paddingTop: 26 }}>
        <h2>输入验证码</h2>
        <p className="mu" style={{ fontSize: 14 }}>验证码已发送至 {sent.masked ?? target}，5 分钟内有效</p>
        <CodeInput value={code} onChange={setCode} onFull={verify} disabled={b} />
        {err && <p className="badt sm" role="alert">{err}</p>}
        {sent.devCode && <p className="ban" style={{ margin: '8px 0' }}>开发环境：验证码是 {sent.devCode}（生产环境不会显示）</p>}
        <button className="link" disabled={left > 0 || b} onClick={send} style={{ opacity: left > 0 ? 0.6 : 1 }}>{left > 0 ? `重新发送（${left} 秒）` : '重新发送'}</button>
        <button className="btn pri" style={{ marginTop: 26 }} disabled={b || code.length < 6} onClick={() => verify(code)}>登录</button>
        <p className="c" style={{ marginTop: 18 }}><Link className="link" to={sms ? '/login/email' : '/login/sms'} replace>{sms ? '收不到短信？改用邮箱' : '改用手机号'}</Link></p>
        <div className="card soft sm" style={{ marginTop: 32 }}>连续输错 5 次，30 分钟内不能再试。HeartLink 不会通过电话或私信向你索要验证码。</div>
      </div>
    </div>
  );
}

const Steps = ({ n, title, back }: { n: number; title: string; back?: () => void }) => (<><Head title={title} back={back} right={<span className="mu">{n}/5</span>} /><div style={{ padding: '10px 16px 0' }}><div className="prog"><i style={{ width: n * 20 + '%' }} /></div></div></>);

export function useLogout() {
  const { reload } = useApp(), nav = useNavigate();
  return async () => { await api.post('/auth/logout').catch(() => {}); await reload().catch(() => {}); nav('/', { replace: true }); };
}

const age18 = () => { const d = new Date(Date.now() + 9 * 3600e3); d.setUTCFullYear(d.getUTCFullYear() - 18); return d.toISOString().slice(0, 10); };
export const ageOf = (s: string) => { const n = new Date(Date.now() + 9 * 3600e3), [y, m, d] = s.split('-').map(Number); return n.getUTCFullYear() - y - (n.getUTCMonth() + 1 < m || (n.getUTCMonth() + 1 === m && n.getUTCDate() < d) ? 1 : 0); };

/** 第 1 步：三项声明；第 2 步前半：性别、出生日期、居住地。 */
/** 别人发来的邀请码：注册完成前一直记着，中途关掉页面也不会丢。 */
const INV = 'hl_invite';
const invited = () => { try { return localStorage.getItem(INV) ?? ''; } catch { return ''; } };

/** 朋友发来的邀请链接 /invite/邀请码 */
export function InvitedPage() {
  const { pub } = useApp(), code = (useParams().code ?? '').toUpperCase().replace(/[^A-Z0-9-]/g, '').slice(0, 20);
  useEffect(() => { if (code) try { localStorage.setItem(INV, code); } catch { /* 浏览器不允许保存时，注册时手动填写 */ } }, [code]);
  return (
    <div className="wel">
      <div className="tp"><div className="logo">HeartLink</div><LangSwitch /></div>
      <div className="stack" style={{ padding: '26px 22px 20px', flex: 1 }}>
        <h1 style={{ fontSize: 26 }}>朋友邀请你<br />加入 HeartLink</h1>
        <p className="mu" style={{ fontSize: 14 }}>给居住在日本、认真找结婚对象的单身华人。</p>
        {pub.invite.enabled && <div className="card soft"><div className="mu xs">邀请码</div><b style={{ fontSize: 24, letterSpacing: 3 }}>{code}</b>{pub.invite.rewardDays > 0 && <p className="sm" style={{ marginTop: 4 }}>注册并完成资料审核和年龄确认后，你和朋友各得 {pub.invite.rewardDays} 天 VIP。</p>}</div>}
        <div style={{ paddingTop: 10 }}>{pub.welcome.points.map((p: any, i: number) => <div className="step" key={p.title}><span className="num" style={{ width: 38, height: 38 }}><Ico n={['shield', 'pin', 'mm'][i] ?? 'check'} s={21} /></span><div><b>{p.title}</b><div className="mu">{p.text}</div></div></div>)}</div>
      </div>
      <div className="stack" style={{ padding: '0 22px 26px' }}>
        <Link className="btn pri" to="/login/sms">用手机号注册</Link>
        <Link className="btn sec" to="/login/email">用邮箱注册</Link>
        <p className="mu xs c">继续即表示同意<Link to="/terms">《利用规约》</Link>和<Link to="/privacy">《隐私政策》</Link>。</p>
      </div>
    </div>
  );
}

export function Register() {
  const { pub, reload, fail } = useApp(), out = useLogout();
  const [step, setStep] = useState(1), [d, setD] = useState([false, false, false]);
  const [f, setF] = useState<any>({ gender: null, birthDate: '', pref: Object.keys(dict.prefs)[0], city: '' }), [b, run] = useBusy(), [ask, setAsk] = useState(false);
  const [inv, setInv] = useState(invited), [ist, setIst] = useState<{ ok: boolean; days?: number; text?: string } | null>(null);
  useEffect(() => {
    const c = inv.trim();
    setIst(null);
    if (!pub.invite.enabled || c.length < 4) return;
    const t = setTimeout(() => api.post('/invites/check', { code: c }).then((r) => setIst({ ok: true, days: r.days })).catch((e) => setIst({ ok: false, text: e.message })), 400);
    return () => clearTimeout(t);
  }, [inv, pub.invite.enabled]);
  const cities = dict.prefs[f.pref] ?? [], open = pub.openPrefs.includes(f.pref);
  if (step === 1) return (
    <div className="col">
      <Steps n={1} title="注册声明" back={out} />
      <div className="pad stack">
        <h2>请先确认以下三项</h2>
        <p className="mu">HeartLink 只为认真寻找结婚对象的单身人士服务，三项都符合才能注册。</p>
        <div className="card">{['我已年满 18 岁', '我目前单身，没有配偶或交往对象', '我居住在日本，以恋爱结婚为目的使用本服务'].map((t, i) => <label className="chk" key={t}><input type="checkbox" checked={d[i]} onChange={(e) => setD(d.map((x, k) => (k === i ? e.target.checked : x)))} /><span>{t}</span></label>)}</div>
        <p className="mu xs">如发现虚假声明，账号会被停用。</p>
      </div>
      <div className="foot"><button className="btn pri" disabled={!d.every(Boolean)} onClick={() => setStep(2)}>确认并继续</button></div>
    </div>
  );
  const ok = f.gender && f.birthDate && f.pref && (!open || f.city) && (!pub.invite.enabled || (inv.trim() ? ist?.ok : !pub.invite.required)), young = f.birthDate && f.birthDate > age18();
  const submit = async () => {
    try { await api.post('/auth/register', { adult: true, single: true, resident: true, gender: f.gender, birthDate: f.birthDate, pref: f.pref, city: f.city || null, invite: pub.invite.enabled && inv.trim() ? inv.trim() : undefined }); try { localStorage.removeItem(INV); } catch { /* 不影响注册 */ } await reload(); }
    catch (e) { fail(e); setAsk(false); }
  };
  return (
    <div className="col">
      <Steps n={2} title="填写资料" back={() => setStep(1)} />
      <div className="pad">
        <h2>基本信息</h2><p className="mu" style={{ marginBottom: 14 }}>性别和出生日期提交后不能自行修改。</p>
        <Field label="性别" req><div className="seg" role="radiogroup" aria-label="性别">{[['m', '男'], ['f', '女']].map(([k, t]) => <button key={k} role="radio" aria-checked={f.gender === k} onClick={() => setF({ ...f, gender: k })}>{t}</button>)}</div></Field>
        <Field label="出生日期" req htmlFor="bd" value={f.birthDate && !young ? ageOf(f.birthDate) + ' 岁' : ''} err={young ? '未满 18 岁不能注册' : null}><input id="bd" className="inp" type="date" min="1930-01-01" max={age18()} value={f.birthDate} onChange={(e) => setF({ ...f, birthDate: e.target.value })} /></Field>
        <Field label="居住地" req hint="对别人只显示到区市" htmlFor="pf">
          <div className="two">
            <select id="pf" className="inp" value={f.pref} onChange={(e) => setF({ ...f, pref: e.target.value, city: '' })}>{words(Object.keys(dict.prefs)).map(([p, t]) => <option key={p} value={p}>{t}</option>)}</select>
            {open && <select className="inp" aria-label="区市" value={f.city} onChange={(e) => setF({ ...f, city: e.target.value })}><option value="">请选择区市</option>{words(cities).map(([c, t]) => <option key={c} value={c}>{t}</option>)}</select>}
          </div>
        </Field>
        {pub.invite.enabled && <Field label="邀请码" req={pub.invite.required} hint={pub.invite.required ? '目前凭邀请码注册' : '没有可以不填'} htmlFor="iv" err={ist && !ist.ok ? ist.text : null}><input id="iv" className="inp" maxLength={20} autoCapitalize="characters" autoComplete="off" value={inv} onChange={(e) => setInv(e.target.value.toUpperCase())} />{ist?.ok && <p className="xs okt" style={{ marginTop: 4 }}>{ist.days ? `邀请码有效，完成认证后你和朋友各得 ${ist.days} 天 VIP` : '邀请码有效'}</p>}</Field>}
        {!open && <div className="ban"><Ico n="pin" s={18} />{L(f.pref)}还没有开放。你可以先进入候补名单，开放后按顺序通知你。</div>}
      </div>
      <div className="foot"><button className="btn pri" disabled={!ok || !!young || b} onClick={() => setAsk(true)}>下一步</button></div>
      {ask && <Confirm title="请核对，提交后不能修改" yes="确认" no="返回修改" onClose={() => setAsk(false)} onYes={() => run(submit)} text={<><p>性别：{f.gender === 'm' ? '男' : '女'}</p><p>出生日期：{f.birthDate}（{ageOf(f.birthDate)} 岁）</p></>} />}
    </div>
  );
}

/** A03、A04 和后续步骤 */
export function Onboarding() {
  const { reload, fail, toast, pub } = useApp(), [b, run] = useBusy();
  const [p, setP] = useState<any>(null), [step, setStep] = useState(2), out = useLogout();
  const load = async () => {
    const x = await api.get('/profile');
    setP(x);
    return x;
  };
  useEffect(() => { load().then((x) => { if (x.nickname && x.height && x.marriage && x.education && x.marryWhen) setStep(x.photos.length ? 4 : 3); }).catch(fail); }, []); // eslint-disable-line
  if (!p) return <div className="boot"><div className="spin" /></div>;
  const s = (k: string) => (v: any) => setP({ ...p, [k]: v });
  const back = () => (step > 2 ? setStep(step - 1) : out());
  const save = (keys: string[], next: () => Promise<void> | void) => run(async () => {
    try { const x = await api.put('/profile', Object.fromEntries(keys.map((k) => [k, p[k]]))); setP({ ...x }); await next(); scrollTo(0, 0); } catch (e) { fail(e); }
  });
  const kids = p.marriage && p.marriage !== 'single';
  if (step === 2) return (
    <div className="col">
      <Steps n={2} title="填写资料" back={back} />
      <div className="pad">
        <h2>基本信息</h2><p className="mu" style={{ marginBottom: 14 }}>{p.gender === 'm' ? '男' : '女'} · {p.age} 岁 · {L(p.pref)} {L(p.city)}</p>
        <Field label="昵称" req hint="2–12 个字，不要写联系方式" htmlFor="nk"><input id="nk" className="inp" maxLength={12} value={p.nickname ?? ''} onChange={(e) => s('nickname')(e.target.value)} /></Field>
        <Field label="身高" req htmlFor="ht"><select id="ht" className="inp" value={p.height ?? ''} onChange={(e) => s('height')(e.target.value ? +e.target.value : null)}><option value="">请选择</option>{Array.from({ length: 71 }, (_, i) => 140 + i).map((h) => <option key={h} value={h}>{h} cm</option>)}</select></Field>
        <Field label="婚史" req><Chips group="marriage" value={p.marriage} onChange={(v) => setP({ ...p, marriage: v, hasChildren: v === 'single' ? p.hasChildren ?? 'no' : p.hasChildren })} /></Field>
        {kids && <Field label="是否有子女"><Chips group="hasChildren" value={p.hasChildren} onChange={s('hasChildren')} /></Field>}
        <Field label="学历" req><Chips group="education" value={p.education} onChange={s('education')} /></Field>
        <Field label="希望何时结婚" req><Chips group="marryWhen" value={p.marryWhen} onChange={s('marryWhen')} /></Field>
      </div>
      <div className="foot"><button className="btn pri" disabled={b || !(p.nickname?.trim().length >= 2 && p.height && p.marriage && p.education && p.marryWhen)} onClick={() => save(['nickname', 'height', 'marriage', 'hasChildren', 'education', 'marryWhen'], () => setStep(3))}>下一步</button></div>
    </div>
  );
  if (step === 3) return (
    <div className="col">
      <Steps n={3} title="上传照片" back={back} />
      <div className="pad">
        <h2>至少上传 1 张本人照片</h2><p className="mu" style={{ marginBottom: 12 }}>照片审核通过后才会展示给其他会员，通常在 12 小时内完成。</p>
        <PhotoGrid photos={p.photos} onChange={load} />
      </div>
      <div className="foot"><button className="btn pri" disabled={!p.photos.some((x: any) => x.status !== 'rejected')} onClick={() => setStep(4)}>下一步</button></div>
    </div>
  );
  if (step === 4) return (
    <div className="col">
      <Steps n={4} title="生活与价值观" back={back} />
      <div className="pad">
        <Field label="职业" htmlFor="oc"><input id="oc" className="inp" maxLength={20} placeholder="例如：IT 工程师" value={p.occupation ?? ''} onChange={(e) => s('occupation')(e.target.value)} /></Field>
        <Field label="吸烟"><Chips group="smoking" value={p.smoking} onChange={s('smoking')} /></Field>
        <Field label="饮酒"><Chips group="drinking" value={p.drinking} onChange={s('drinking')} /></Field>
        <Field label="对方有子女"><Chips group="acceptChildren" value={p.acceptChildren} onChange={s('acceptChildren')} /></Field>
        <Field label="兴趣" hint="最多 8 个"><Chips multi max={8} items={words(dict.tags)} value={p.tags} onChange={s('tags')} /></Field>
        <Bio p={p} set={s('bio')} />
      </div>
      <div className="foot"><button className="btn pri" disabled={b || bioBad(p.bio)} onClick={() => save(['occupation', 'smoking', 'drinking', 'acceptChildren', 'tags', 'bio'], () => setStep(5))}>下一步</button></div>
    </div>
  );
  const lo = p.idealAgeMin ?? Math.max(18, p.age - 8), hi = p.idealAgeMax ?? Math.min(80, p.age + 8);
  const finish = () => run(async () => {
    try {
      await api.put('/profile', { idealAgeMin: lo, idealAgeMax: hi, idealPrefs: p.idealPrefs, idealNote: p.idealNote });
      await api.post('/profile/submit');
      toast('资料已提交审核');
      await reload(); // 状态变为审核中后，路由会转到年龄确认
    } catch (e) { fail(e); }
  });
  return (
    <div className="col">
      <Steps n={5} title="理想的另一半" back={back} />
      <div className="pad">
        <p className="mu" style={{ marginBottom: 16 }}>用来推荐合适的人，以后可以随时修改。</p>
        <Field label="年龄范围" value={`${lo}–${hi} 岁`}><Range label="年龄" min={18} max={80} lo={lo} hi={hi} onChange={(a, z) => setP({ ...p, idealAgeMin: a, idealAgeMax: z })} /></Field>
        <Field label="居住地" hint="不选表示都可以"><Chips multi items={words(pub.openPrefs)} value={p.idealPrefs} onChange={s('idealPrefs')} /></Field>
        <Field label="补充说明" hint="选填，最多 200 字" htmlFor="in"><textarea id="in" className="inp" maxLength={200} value={p.idealNote ?? ''} onChange={(e) => s('idealNote')(e.target.value)} placeholder="例如：希望对方情绪稳定，愿意长期在日本生活" /></Field>
      </div>
      <div className="foot"><button className="btn pri" disabled={b} onClick={finish}>提交审核</button></div>
    </div>
  );
}
export const bioLen = (s: string | null) => [...(s ?? '').trim()].length;
export const bioBad = (s: string | null) => { const n = bioLen(s); return n > 0 && n < 30 || n > 500; };
export function Bio({ p, set }: { p: any; set: (v: string) => void }) {
  const n = bioLen(p.bio);
  return <Field label="自我介绍" hint="30–500 字，可以以后再写" htmlFor="bio" value={<span className="mu">{n}/500</span>} err={n > 0 && n < 30 ? `还差 ${30 - n} 个字` : null}><textarea id="bio" className="inp" style={{ minHeight: 140 }} maxLength={520} value={p.bio ?? ''} onChange={(e) => set(e.target.value)} placeholder="可以写：在日本的生活、工作和作息、周末喜欢做什么、想和什么样的人在一起" /></Field>;
}

export function WaitlistPage() {
  const { me, reload, fail } = useApp(), w = me.waitlist, out = useLogout(), [b, run] = useBusy();
  return (
    <div className="col"><Head title="候补名单" right={<button className="link sm" onClick={out}>退出</button>} />
      <Empty icon="clock" tone="a" title={w.invited ? '你的名额已经开放' : `你排在第 ${w.position} 位`}>
        {w.invited ? <><p>请在 {mdhm(w.expiresAt)} 前继续完成注册，过期后需要重新排队。</p><button className="btn pri" disabled={b} onClick={() => run(async () => { try { await api.post('/auth/resume'); await reload(); } catch (e) { fail(e); } })}>继续注册</button></>
          : <><p>{w.reason === 'city' ? `${L(w.pref)}还没有开放。` : '为了保持男女比例平衡，目前需要排队。'}名额开放后，会用短信或邮件按顺序通知你。</p><button className="btn sec" onClick={() => reload()}>刷新状态</button></>}
      </Empty>
    </div>
  );
}

export function BannedPage() {
  const { me, reload, fail, toast } = useApp(), a = me.appeal, out = useLogout(), [t, setT] = useState(''), [b, run] = useBusy();
  return (
    <div className="col"><Head title="账号已停用" right={<button className="link sm" onClick={out}>退出</button>} />
      <div className="pad stack">
        <div className="c" style={{ padding: '20px 0' }}><div className="ring d" style={{ margin: '0 auto 12px' }}><Ico n="block" s={34} /></div><h2>你的账号已停用</h2></div>
        {a && <div className="card"><dl><div className="kv"><dt>处理编号</dt><dd>{a.no}</dd></div><div className="kv"><dt>原因</dt><dd>{a.note}</dd></div>{a.decidedAt && <div className="kv"><dt>处理时间</dt><dd>{ymd(a.decidedAt)}</dd></div>}{a.appealedAt && <div className="kv"><dt>申诉</dt><dd>{a.result ? (a.result === 'uphold' ? '维持原处理' : '已撤销') + (a.resultNote ? '：' + a.resultNote : '') : '已提交，由另一位审核员复核中'}</dd></div>}</dl></div>}
        {a?.can && <>
          <Field label="提交申诉" hint="只能提交一次" htmlFor="ap"><textarea id="ap" className="inp" maxLength={1000} value={t} onChange={(e) => setT(e.target.value)} placeholder="请说明情况，并写明能证明的事实" /></Field>
          <button className="btn pri" disabled={b || t.trim().length < 5} onClick={() => run(async () => { try { await api.post('/appeal', { text: t }); await reload(); toast('申诉已提交'); } catch (e) { fail(e); } })}>提交申诉</button>
        </>}
      </div>
    </div>
  );
}

export function RestorePage() {
  const { me, reload, fail, toast } = useApp(), out = useLogout(), [b, run] = useBusy();
  return (
    <div className="col"><Head title="账号注销中" right={<button className="link sm" onClick={out}>退出</button>} />
      <Empty icon="clock" tone="a" title="账号正在注销">
        <p>资料已经对其他会员隐藏。{mdhm(me.deleteAt)} 之后，资料、照片和聊天记录会永久删除，不能恢复。</p>
        <button className="btn pri" disabled={b} onClick={() => run(async () => { try { await api.post('/account/restore'); await reload(); toast('已撤回注销，欢迎回来'); } catch (e) { fail(e); } })}>撤回注销</button>
      </Empty>
    </div>
  );
}
