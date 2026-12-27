import { useEffect, useRef, useState } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { api, isBlurry, shrink } from '../api';
import { useApp } from '../ctx';
import { label, options } from '../dict';
import { Head, Ico, useBusy } from '../ui';
import { useLogout } from './auth';

export function Shot({ file, onPick, title, hint, selfie }: { file: Blob | null; onPick: (b: Blob) => void; title: string; hint: string; selfie?: boolean }) {
  const { fail } = useApp(), [url, setUrl] = useState(''), [soft, setSoft] = useState(false), ref = useRef<HTMLInputElement>(null);
  useEffect(() => { if (!file) { setUrl(''); return; } const u = URL.createObjectURL(file); setUrl(u); isBlurry(file).then(setSoft).catch(() => setSoft(false)); return () => URL.revokeObjectURL(u); }, [file]);
  return (
    <>
      <label className="shot">
        {url ? <img src={url} alt="已选择的照片预览" /> : <><Ico n="cam" s={32} /><b style={{ marginTop: 6 }}>{title}</b><span className="mu xs">{hint}</span></>}
        <input ref={ref} className="vh" type="file" accept="image/*" {...(selfie ? { capture: 'user' as const } : {})} onChange={async (e) => { const f = e.target.files?.[0]; if (f) try { onPick(await shrink(f)); } catch (x) { fail(x); } e.target.value = ''; }} />
      </label>
      {url && <p className="c" style={{ marginTop: 8 }}><button className="link" onClick={() => ref.current?.click()}>重新拍摄或选择</button></p>}
      {url && soft && <div className="ban" style={{ marginTop: 8 }}><Ico n="warn" s={18} />照片好像有点模糊。请确认文字能看清楚，看不清时请重拍。</div>}
    </>
  );
}

/** A05 年龄确认 */
export function AgePage() {
  const { me, reload, fail, toast } = useApp(), nav = useNavigate(), first = !!(useLocation().state as any)?.first, [b, run] = useBusy();
  const [doc, setDoc] = useState('residence'), [front, setFront] = useState<Blob | null>(null), [selfie, setSelfie] = useState<Blob | null>(null), [step, setStep] = useState(1);
  const st = me.progress?.age.status;
  if (st === 'reviewing' || st === 'approved') return <div className="col"><Head title="年龄确认" back /><div className="empty"><div className={'ring' + (st === 'approved' ? '' : ' a')}><Ico n={st === 'approved' ? 'shield' : 'clock'} s={34} /></div><h2>{st === 'approved' ? '年龄确认已完成' : '正在审核'}</h2><p>{st === 'approved' ? '你可以喜欢、配对和聊天了。' : '通常在 24 小时内完成，结果会通知你。'}</p><Link className="btn pri" to="/">返回首页</Link></div></div>;
  const submit = () => run(async () => {
    try { await api.upload('/age-check', { docType: doc, front: front!, selfie: selfie! }); await reload(); toast('已提交，通常在 24 小时内完成审核'); nav('/progress', { replace: true }); } catch (e) { fail(e); }
  });
  return (
    <div className="col">
      <Head title="年龄确认" back={step === 2 ? () => setStep(1) : first ? undefined : true} right={first && step === 1 ? <button className="link sm" onClick={() => nav('/progress')}>稍后</button> : null} />
      <div className="pad">
        <div className="ban" style={{ marginBottom: 16 }}><Ico n="warn" s={18} />按照日本法律，发送和查看消息前须确认你已年满 18 岁。</div>
        {st === 'resubmit' && <div className="ban red" style={{ marginBottom: 16 }}><Ico n="warn" s={18} />需要重新提交：{me.progress.age.reason}</div>}
        {step === 1 ? <>
          <div className="lab" id="dt">选择证件</div>
          <div role="radiogroup" aria-labelledby="dt">{options('docType').map(([k, t]) => <button key={k} className="opt" role="radio" aria-checked={doc === k} onClick={() => setDoc(k)}><span className="rad" />{t}</button>)}</div>
          <div className="lab" style={{ marginTop: 16 }}>拍摄证件正面</div>
          <Shot file={front} onPick={setFront} title="拍照或从相册选择" hint={doc === 'mynumber' ? '只拍正面，不要拍背面的 12 位号码' : '出生日期、姓名和证件类型要清晰；住址等可以遮住'} />
        </> : <>
          <h2>拍摄自拍</h2><p className="mu" style={{ marginBottom: 12 }}>用来确认证件是你本人的。请正对镜头，光线充足，不要戴口罩和墨镜。</p>
          <Shot file={selfie} onPick={setSelfie} title="拍摄自拍" hint={'将与' + label('docType', doc).replace(/（.*/, '') + '上的照片核对'} selfie />
        </>}
        <p className="mu xs" style={{ marginTop: 12 }}>证件图像加密保存，只用于确认年龄和本人，核验后按<Link to="/privacy">隐私政策</Link>规定的期限删除。</p>
      </div>
      <div className="foot">{step === 1 ? <button className="btn pri" disabled={!front} onClick={() => { setStep(2); scrollTo(0, 0); }}>下一步：拍摄自拍</button> : <button className="btn pri" disabled={!selfie || b} onClick={submit}>{b ? '正在上传…' : '提交'}</button>}</div>
    </div>
  );
}

/** A06 审核进度 */
export function ProgressPage() {
  const { me, reload } = useApp(), nav = useNavigate(), out = useLogout(), g = me.progress, st = me.stage;
  useEffect(() => { reload().catch(() => {}); const t = setInterval(() => reload().catch(() => {}), 60000); return () => clearInterval(t); }, [reload]);
  const browse = st === 'active' || st === 'need_age';
  const reasons = (x: any) => [...(x?.reasons ?? []).filter((r: string) => r !== 'other').map((r: string) => label('rejectReason', r)), x?.note].filter(Boolean).join('；');
  const V: Record<string, [string, string, string]> = { none: ['plus', 'var(--mu)', '还没有提交'], pending: ['clock', 'var(--amber)', '审核中，预计 12 小时内'], reviewing: ['clock', 'var(--amber)', '审核中，预计 24 小时内'], approved: ['check', 'var(--ok)', '审核通过'], rejected: ['x', 'var(--bad)', '没有通过'], rejected_restrict: ['x', 'var(--bad)', '没有通过'], resubmit: ['warn', 'var(--bad)', '需要补件'], failed: ['x', 'var(--bad)', '没有通过'] };
  const pst = g.profile.status === 'none' && browse ? 'approved' : g.profile.status;
  const rows: [string, string, string, string][] = [
    ['基本资料', pst, '/me/edit', pst.startsWith('rejected') ? reasons(g.profile) : ''],
    ['照片', g.photos.status, '/me/edit', g.photos.rejected && g.photos.status !== 'approved' ? reasons(g.photos.rejected) : ''],
    ['年龄确认', g.age.status, '/age', g.age.status === 'resubmit' ? g.age.reason : ''],
  ];
  const bad = st === 'rejected', wait = st === 'reviewing';
  return (
    <div className="col">
      <Head title="审核进度" back={browse ? '/me' : undefined} right={browse ? null : <button className="link sm" onClick={out}>退出</button>} />
      <div className="pad c" style={{ paddingTop: 30 }}>
        <div className={'ring ' + (bad ? 'd' : browse && me.verified ? '' : 'a')} style={{ margin: '0 auto 14px' }}><Ico n={bad ? 'warn' : browse ? 'check' : 'clock'} s={36} /></div>
        <h2>{bad ? '有内容没有通过审核' : wait ? '资料已提交，正在审核' : me.verified ? '全部完成' : '资料审核已通过'}</h2>
        <p className="mu" style={{ fontSize: 14 }}>{bad ? '按提示修改后重新提交即可。' : wait ? '审核结果会通过推送和邮件通知你。' : me.verified ? '你可以喜欢、配对和聊天了。' : '完成年龄确认后，就可以喜欢、配对和聊天。'}</p>
      </div>
      <div style={{ padding: '0 6px' }}>
        {rows.map(([t, s, to, why]) => { const v = V[s] ?? V.none, act = s === 'none' || s.startsWith('rejected') || s === 'resubmit'; return (
          <div key={t} className="li" style={{ alignItems: 'flex-start' }}><span style={{ color: v[1], display: 'flex' }}><Ico n={v[0]} w={2.2} /></span><div style={{ flex: 1 }}><div style={{ display: 'flex' }}><b>{t}</b><span style={{ marginLeft: 'auto', color: v[1], fontSize: 13 }}>{v[2]}</span></div>{why && <div className="badt sm">{why}</div>}{act && <Link className="link sm" to={to}>{s === 'none' ? '去提交' : '去修改'}</Link>}</div></div>); })}
      </div>
      <div className="pad stack">
        {!browse && <div className="card soft"><b>审核期间可以做什么</b><p className="sm" style={{ color: 'var(--ink2)', marginTop: 4 }}>可以先提交年龄确认、完善自我介绍。资料审核通过后可以浏览今日推荐；你的资料也要在审核和年龄确认都通过后，才会出现在别人的推荐里。</p></div>}
        <button className="btn pri" disabled={!browse} onClick={() => nav('/')}>先去看看推荐</button>
        <Link className="btn txt" to="/me/edit">完善自我介绍</Link>
      </div>
    </div>
  );
}
