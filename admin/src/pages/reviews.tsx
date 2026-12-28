import { useCallback, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { api, img } from '../api';
import { ago, Ask, Card, Chips, dict, ymd, KV, label, md, mdhm, Nothing, Page, PSTAT, St, Stat, Tag, useAct, useEvery, useLoad, useQ, who, Zoom, Err, Loading, useA } from '../kit';

const FIELD: [string, string][] = [['nickname', '昵称'], ['occupation', '职业'], ['bio', '自我介绍'], ['idealNote', '理想对象的补充'], ['hometown', '家乡']];
const CHECK: Record<string, string> = { face: '人脸', duplicate: '重复照片', qr: '二维码', metadata: '拍摄地点等信息', sensitive: '联系方式与敏感词' };
const typing = (e: KeyboardEvent) => e.ctrlKey || e.metaKey || e.altKey || /^(INPUT|TEXTAREA|SELECT)$/.test((e.target as HTMLElement).tagName) || !!document.querySelector('[role=dialog]');

export function Reviews() {
  const [q, setQ] = useQ(), kind = q('kind', 'photo'), age = kind === 'age', cert = kind === 'cert';
  const [d, reload, err] = useLoad(() => api.get('/reviews?kind=' + kind), [kind]);
  const [cur, setCur] = useState<number | null>(null), items: any[] = d?.items ?? [], idx = items.findIndex((x) => x.id === cur);
  useEvery(60, reload);
  // 从菜单进来、还没有选类型时，先打开有待审内容的那一类
  useEffect(() => { if (d && !q('kind') && !items.length) { const k = ['photo', 'profile', 'note', 'cert', 'age'].find((x) => d.stats[x] > 0); if (k) setQ({ kind: k }); } }, [d]); // eslint-disable-line
  useEffect(() => { if (d && idx < 0) setCur(items[0]?.id ?? null); }, [d]); // eslint-disable-line
  const move = useCallback((n: number) => { const x = items[Math.min(items.length - 1, Math.max(0, idx + n))]; if (x) { setCur(x.id); document.getElementById('q' + x.id)?.scrollIntoView({ block: 'nearest' }); } }, [items, idx]);
  useEffect(() => {
    const f = (e: KeyboardEvent) => { if (typing(e)) return; const k = e.key.toLowerCase(); if (k === 'j') move(1); else if (k === 'k') move(-1); };
    window.addEventListener('keydown', f); return () => window.removeEventListener('keydown', f);
  }, [move]);
  // 处理完一张后停在队列的同一位置，也就是下一张
  const done = async () => { const next = items[idx + 1] ?? items[idx - 1]; setCur(next?.id ?? null); await reload(); };
  if (err && !d) return <Err e={err} retry={reload} />;
  const s = d?.stats ?? {};
  return (
    <Page t={age ? '证件审核' : cert ? '证明审核' : '资料审核'} sub={<>快捷键 <span className="key">A</span> 通过 <span className="key">R</span> 驳回 <span className="key">J</span> 下一张 <span className="key">K</span> 上一张</>}>
      <div className="qs">
        {([['photo', '待审照片'], ['profile', '待审资料'], ['note', '待审附言'], ['cert', '待审证明'], ['age', '待审证件']] as const).map(([k, l]) => <Stat key={k} l={l} v={s[k] ?? '–'} on={k === kind} go={() => setQ({ kind: k })} />)}
        <Stat l="已超过处理时限" v={s.late ?? '–'} red={!!s.late} />
      </div>
      {!d ? <Loading /> : (
        <div className="cols">
          <div className="card p0 queue"><div className="qh">待审队列 · 按提交时间</div>
            {items.length === 0 && <Nothing>全部审完了</Nothing>}
            {items.map((x) => <button key={x.id} id={'q' + x.id} className={'it' + (x.id === cur ? ' on' : '')} onClick={() => setCur(x.id)}><div><b>{x.user.no}</b><span className={x.late ? 'badt' : 'mu'}>{ago(x.at)}</span></div><span className="mu">{age ? label('docType', x.docType) + (x.attempt > 1 ? ` · 第 ${x.attempt} 次` : '') : cert ? label('certKind', x.certKind) : kind === 'photo' ? '照片' : kind === 'note' ? '附言' : '文字资料'} · {who(x.user)}</span>{x.supervisor && <Tag c="a">须主管处理</Tag>}</button>)}
          </div>
          <div style={{ flex: 1 }}>{cur == null ? <Card><Nothing>没有待审内容</Nothing></Card> : age ? <AgeCheck key={cur} id={cur} done={done} /> : cert ? <Cert key={cur} id={cur} done={done} /> : <Review key={cur} id={cur} done={done} />}</div>
        </div>
      )}
    </Page>
  );
}

const Top = ({ u, t, at }: { u: any; t: string; at: string }) => <>
  <div className="ct" style={{ marginBottom: 2 }}><h2><Link to={'/members/' + u.id}>{u.no}</Link> · {t}</h2><div className="ce"><Tag c="a">待审 {ago(at)}</Tag></div></div>
  <p className="mu" style={{ marginBottom: 12 }}>{who(u)} · 注册 {u.days} 天 · 年龄确认{PSTAT[u.ageStatus]?.[0]} · 历史驳回 {u.rejects} 次</p></>;

function Review({ id, done }: { id: number; done: () => Promise<void> }) {
  const [d, , e] = useLoad(() => api.get('/reviews/' + id), [id]), { toast } = useA();
  const [reasons, setR] = useState<string[]>([]), [note, setN] = useState(''), [b, act] = useAct(), box = useRef<HTMLDivElement>(null);
  const decide = (action: string) => {
    if (action !== 'approve' && !reasons.length) { toast('请先选驳回原因'); box.current?.querySelector('button')?.focus(); return; }
    if (action !== 'approve' && reasons.includes('other') && !note.trim()) { toast('选“其他”时须填写说明'); return; }
    act(async () => { await api.post(`/reviews/${id}/decide`, { action, reasons: action === 'approve' ? [] : reasons, note: action === 'approve' ? null : note.trim() || null }); await done(); }, action === 'approve' ? '已通过' : '已驳回，并通知了会员');
  };
  const fn = useRef(decide); fn.current = decide;
  const ready = !!d;
  useEffect(() => {
    if (!ready) return;
    const f = (e: KeyboardEvent) => { if (typing(e) || e.repeat) return; const k = e.key.toLowerCase(); if (k === 'a') fn.current('approve'); else if (k === 'r') fn.current('reject'); };
    window.addEventListener('keydown', f); return () => window.removeEventListener('keydown', f);
  }, [ready]);
  if (e) return <Card><Err e={e} /></Card>;
  if (!d) return <Card><Loading /></Card>;
  const photo = d.kind === 'photo', words = d.kind === 'note', no = d.photos.findIndex((p: any) => p.id === d.photoId) + 1;
  return (
    <Card>
      <div className="cols" style={{ gap: 20 }}>
        {photo && <div style={{ width: 320, flex: 'none' }}><Zoom src={img('/photos/' + d.photoId)} alt="待审照片" style={{ width: '100%', height: 400 }} /><div className="strip">{d.photos.map((p: any) => <Zoom key={p.id} src={img('/photos/' + p.id)} alt={'照片 ' + (PSTAT[p.status]?.[0] ?? '')} cls={p.id === d.photoId ? 'on' : ''} />)}</div></div>}
        <div style={{ flex: 1 }}>
          <Top u={d.user} t={photo ? `照片（第 ${no} 张）` : words ? '超级喜欢的附言' : '文字资料'} at={d.at} />
          {words && <><div className="box" style={{ fontSize: 16, color: 'var(--ink)' }}><small>写给 {d.to ? <Link to={'/members?q=' + d.to.no}>{d.to.no}</Link> : '对方（已注销）'} 的一句话</small>{d.payload.note}</div>{d.to && <p className="mu" style={{ marginBottom: 12 }}>{mdhm(d.to.at)} 发出的超级喜欢，{{ active: '对方还没有回应', matched: '已经配对', declined: '对方已跳过', expired: '已过期', removed: '已经失效' }[d.to.status as string] ?? '已结束'}。通过后对方才能看到这句话；没有通过不影响这次超级喜欢。</p>}</>}
          {!photo && !words && <>{FIELD.filter(([k]) => d.payload[k] || d.before[k]).map(([k, l]) => { const a = d.before[k], n = d.payload[k]; return <div className="diff" key={k} style={a !== n && a ? { borderColor: '#E3C27A' } : undefined}><small>{l}{a && a !== n ? '（有修改）' : ''}</small>{a && a !== n && <del>{a}<br /></del>}{n ?? <span className="mu">已清空</span>}</div>; })}
            <div className="strip" style={{ marginBottom: 12 }}>{d.photos.map((p: any) => <Zoom key={p.id} src={img('/photos/' + p.id)} alt="会员照片" />)}</div></>}
          {Object.keys(CHECK).some((k) => d.checks?.[k]) && <h3 style={{ marginBottom: 4 }}>自动检测</h3>}
          {Object.entries(CHECK).filter(([k]) => d.checks?.[k]).map(([k, l]) => { const v = d.checks[k]; return <div className="kv" key={k}><b>{l}</b><span>{v === 'pass' ? (k === 'metadata' ? '已删除' : '没有发现问题') : v === 'manual' ? '没有自动检测，请人工确认是本人、看得清脸' : k === 'duplicate' ? <>与其他账号的照片相同{d.checks.duplicateOf && <>（<Link to={'/members?q=' + d.checks.duplicateOf}>{d.checks.duplicateOf}</Link>）</>}</> : '发现可疑内容，请仔细看'}</span><Tag c={v === 'pass' ? 'g' : 'a'}>{v === 'pass' ? '通过' : '人工看'}</Tag></div>; })}
          <h3 style={{ margin: '16px 0 8px' }}>驳回原因 <span className="mu" style={{ fontWeight: 400 }}>会显示给会员</span></h3>
          <div ref={box}><Chips items={[...d.reasons.map((x: string) => [x, x]), ['other', '其他']]} multi value={reasons} onChange={setR} /></div>
          {(reasons.length > 0) && <input className="inp" style={{ marginTop: 8 }} maxLength={300} value={note} onChange={(e) => setN(e.target.value)} placeholder={reasons.includes('other') ? '请写明原因（必填）' : '补充说明（选填，会显示给会员）'} aria-label="补充说明" />}
          <div className="acts l"><button className="btn pri" disabled={b} onClick={() => decide('approve')}>通过<span className="key">A</span></button><button className="btn dan" disabled={b} onClick={() => decide('reject')}>驳回<span className="key">R</span></button><button className="btn sec" style={{ color: 'var(--bad)' }} disabled={b} onClick={() => decide('reject_restrict')}>驳回并限制账号</button></div>
          {d.history.length > 0 && <><h3 style={{ margin: '18px 0 4px' }}>以前的审核</h3>{d.history.map((h: any, i: number) => <div className="kv" key={i}><b>{md(h.decidedAt)}</b><span>{h.kind === 'photo' ? '照片' : h.kind === 'note' ? '附言' : '资料'} {h.reasons?.length ? '：' + h.reasons.map((r: string) => label('rejectReason', r)).join('、') : ''} {h.note}</span><St m={PSTAT} v={h.status} /></div>)}</>}
        </div>
      </div>
    </Card>
  );
}

function AgeCheck({ id, done }: { id: number; done: () => Promise<void> }) {
  const [d, , e] = useLoad(() => api.get('/age-checks/' + id), [id]), { me, toast } = useA(), [b, act] = useAct();
  const [f, set] = useState({ birthOnDoc: '', docExpiry: '', docNo: '', liveMatch: false }), [ask, setAsk] = useState<'resubmit' | 'fail' | null>(null);
  const send = (action: string, reason?: string) => act(async () => { await api.post(`/age-checks/${id}/decide`, { action, reason, birthOnDoc: f.birthOnDoc || null, docExpiry: f.docExpiry || null, docNo: f.docNo.trim() || null, liveMatch: f.liveMatch }); await done(); }, action === 'approve' ? '已通过' : action === 'resubmit' ? '已请会员补拍' : '已停用账号');
  const ok = f.birthOnDoc && f.docNo.trim();
  const approve = () => { if (!ok) toast('请填写证件上的出生日期和证件号码'); else send('approve'); };
  const fn = useRef({ approve, back: () => setAsk('resubmit') }); fn.current.approve = approve;
  useEffect(() => { const k = (e: KeyboardEvent) => { if (typing(e) || e.repeat) return; if (e.key.toLowerCase() === 'a') fn.current.approve(); if (e.key.toLowerCase() === 'r') fn.current.back(); }; window.addEventListener('keydown', k); return () => window.removeEventListener('keydown', k); }, []);
  if (e) return <Card><Err e={e} /></Card>;
  if (!d) return <Card><Loading /></Card>;
  const blocked = d.supervisor && !me.lead && me.role !== 'admin', diff = f.birthOnDoc && f.birthOnDoc !== d.declaredBirth;
  return (
    <Card>
      <Top u={d.user} t={`${label('docType', d.docType)}（第 ${d.attempt} 次提交）`} at={d.at} />
      <div className="cols" style={{ gap: 20 }}>
        <div style={{ flex: 1.2, minWidth: 300 }}>
          <div style={{ display: 'grid', gridTemplateColumns: '1.35fr 1fr', gap: 10 }}>
            <div><p className="mu">证件正面</p><Zoom src={img(`/age-checks/${id}/front`)} alt="证件正面" style={{ width: '100%', height: 270 }} /></div>
            <div><p className="mu">本人自拍</p><Zoom src={img(`/age-checks/${id}/selfie`)} alt="本人自拍" style={{ width: '100%', height: 270 }} /></div>
          </div>
          <p className="mu" style={{ marginTop: 10 }}>资料照片</p><div className="strip" style={{ marginTop: 2 }}>{d.photos.map((p: any) => <Zoom key={p.id} src={img('/photos/' + p.id)} alt="资料照片" />)}</div>
          <p className="mu" style={{ marginTop: 12 }}>查看证件会记入操作日志。处理完成后这里就看不到证件图片了。</p>
        </div>
        <div style={{ flex: 1, minWidth: 270 }}>
          <KV k="会员填写的生日">{ymd(d.declaredBirth)}</KV>
          <div style={{ height: 12 }} />
          <div className="fld"><label className="lab" htmlFor="bd">证件上的出生日期<em>*</em></label><input id="bd" type="date" className="inp" value={f.birthOnDoc} onChange={(e) => set({ ...f, birthOnDoc: e.target.value })} />{diff && <p className="help ambt">与会员填写的不同，通过后以证件为准。</p>}</div>
          <div className="fld"><label className="lab" htmlFor="ex">证件有效期<span className="o">没有写就留空</span></label><input id="ex" type="date" className="inp" value={f.docExpiry} onChange={(e) => set({ ...f, docExpiry: e.target.value })} /></div>
          <div className="fld"><label className="lab" htmlFor="no">证件号码<em>*</em></label><input id="no" className="inp" maxLength={40} autoComplete="off" value={f.docNo} onChange={(e) => set({ ...f, docNo: e.target.value })} /><p className="help">只用来查重，不保存原文。</p></div>
          <label className="ckl"><input type="checkbox" checked={f.liveMatch} onChange={(e) => set({ ...f, liveMatch: e.target.checked })} /><span>自拍、证件、资料照片是同一个人<br /><span className="mu">勾选后会员会得到“真人认证”标记</span></span></label>
          {blocked && <p className="err">第 4 次及以后的提交须由审核主管处理。</p>}
          <div className="acts l"><button className="btn pri" disabled={b || blocked} onClick={approve}>通过<span className="key">A</span></button><button className="btn sec" disabled={b || blocked} onClick={() => setAsk('resubmit')}>需补件<span className="key">R</span></button><button className="btn dan" disabled={b || blocked} onClick={() => (ok ? setAsk('fail') : toast('请先填写证件上的出生日期和证件号码'))}>未通过</button></div>
        </div>
      </div>
      {ask === 'resubmit' && <Ask title="请会员补拍" label="哪里需要补拍（会显示给会员）" yes="发送" picks={d.reasons} placeholder="点上面的常用原因，或自己写，例如：证件右上角反光，看不清出生日期" onYes={(v) => send('resubmit', v)} onClose={() => setAsk(null)} max={300} />}
      {ask === 'fail' && <Ask title="年龄确认未通过" danger text="会停用账号，并禁止这张证件再次使用。只在未满 18 岁、冒用他人证件或伪造证件时使用。" label="原因（内部记录）" yes="停用账号" onYes={(v) => send('fail', v)} onClose={() => setAsk(null)} max={300} />}
    </Card>
  );
}

/** 单身、学历、收入证明。 */
function Cert({ id, done }: { id: number; done: () => Promise<void> }) {
  const [d, , e] = useLoad(() => api.get('/certs/' + id), [id]), { toast } = useA(), [b, act] = useAct();
  const [on, setOn] = useState(''), [match, setMatch] = useState(false), [ask, setAsk] = useState(false);
  const send = (action: string, reason?: string) => act(async () => { await api.post(`/certs/${id}/decide`, { action, reason, issuedOn: on || null, match }); await done(); }, action === 'approve' ? '已通过' : '已驳回，并通知了会员');
  const approve = () => { if (!on || !match) toast('请填写开具日期，并确认内容一致'); else send('approve'); };
  const fn = useRef(approve); fn.current = approve;
  useEffect(() => { const k = (x: KeyboardEvent) => { if (typing(x) || x.repeat) return; if (x.key.toLowerCase() === 'a') fn.current(); if (x.key.toLowerCase() === 'r') setAsk(true); }; window.addEventListener('keydown', k); return () => window.removeEventListener('keydown', k); }, []);
  if (e) return <Card><Err e={e} /></Card>;
  if (!d) return <Card><Loading /></Card>;
  return (
    <Card>
      <Top u={d.user} t={label('certKind', d.kind)} at={d.at} />
      <div className="cols" style={{ gap: 20 }}>
        <div style={{ flex: 1.2, minWidth: 300 }}>
          <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 10 }}>
            <div><p className="mu">身份证件</p><Zoom src={img(`/certs/${id}/0`)} alt="身份证件" style={{ width: '100%', height: 240 }} /></div>
            {Array.from({ length: d.files }, (_, i) => <div key={i}><p className="mu">证明 {d.files > 1 ? i + 1 : ''}</p><Zoom src={img(`/certs/${id}/${i + 1}`)} alt={'证明 ' + (i + 1)} style={{ width: '100%', height: 240 }} /></div>)}
          </div>
          <p className="mu" style={{ marginTop: 12 }}>查看证明会记入操作日志。处理完成后这里就看不到图片了。</p>
        </div>
        <div style={{ flex: 1, minWidth: 270 }}>
          <KV k="会员选择的种类">{d.docLabel}</KV>
          <KV k="资料里填写的">{d.claimLabel}</KV>
          <KV k="出生日期">{ymd(d.declaredBirth)}</KV>
          <div style={{ height: 12 }} />
          <div className="fld"><label className="lab" htmlFor="on">证明的开具日期<em>*</em></label><input id="on" type="date" className="inp" value={on} onChange={(x) => setOn(x.target.value)} />{d.kind === 'single' && <p className="help">须在最近 3 个月内。标识从这一天起显示 1 年。</p>}{d.kind === 'education' && <p className="help">毕业证书填毕业日期。</p>}{d.kind === 'income' && <p className="help">须是最近一年的收入。只有年份时，填那一年的 12 月 31 日。</p>}</div>
          <label className="ckl"><input type="checkbox" checked={match} onChange={(x) => setMatch(x.target.checked)} /><span>证明上的姓名、出生日期和证件一致，内容和资料里填写的一致</span></label>
          <div className="acts l"><button className="btn pri" disabled={b} onClick={approve}>通过<span className="key">A</span></button><button className="btn dan" disabled={b} onClick={() => setAsk(true)}>驳回<span className="key">R</span></button></div>
        </div>
      </div>
      {ask && <Ask title="驳回证明" label="原因（会显示给会员）" yes="驳回" picks={d.reasons} onYes={(v) => send('reject', v)} onClose={() => setAsk(false)} max={300} />}
    </Card>
  );
}
