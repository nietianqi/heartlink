import { useState } from 'react';
import { Link } from 'react-router-dom';
import { api, shrink } from '../api';
import { useApp } from '../ctx';
import { label } from '../dict';
import { ymd } from '../format';
import { Chips, Err, Field, Head, Ico, Loading, useBusy, useLoad } from '../ui';
import { Shot } from './verify';

type Kind = 'single' | 'education' | 'income';
const DOCS: Record<Kind, string> = { single: 'certSingle', education: 'certEducation', income: 'certIncome' };

/** A07 资格证明：单身、学历、收入，都是选填。 */
export function CertsPage() {
  const { fail, toast, reload } = useApp(), [d, load, err] = useLoad(() => api.get('/certs')), [k, setK] = useState<Kind | ''>(''), [doc, setDoc] = useState(''), [fs, setFs] = useState<Blob[]>([]), [id, setId] = useState<Blob | null>(null), [b, run] = useBusy();
  if (err) return <div className="col"><Head title="资格证明" back="/me" /><Err e={err} retry={load} /></div>;
  if (!d) return <Loading />;
  const open = (x: Kind) => { setK(x); setDoc(''); setFs([]); setId(null); scrollTo(0, 0); };
  const submit = () => run(async () => { try { await api.upload('/certs', { kind: k, docType: doc, files: fs, idImage: id! }); await load(); await reload(); setK(''); toast('已提交，通常在 3 天内完成审核'); } catch (e) { fail(e); } });
  if (k) return (
    <div className="col">
      <Head title={label('certKind', k)} back={() => setK('')} />
      <div className="pad">
        {k === 'single' && <div className="ban" style={{ marginBottom: 16 }}><Ico n="cal" s={18} />请提交最近 3 个月内开具的文件。标识从开具日期起显示 1 年。</div>}
        <Field label="证明的种类" req><Chips group={DOCS[k]} value={doc} onChange={setDoc} /></Field>
        <Field label="证明的照片" req hint="1–3 张，文字要能看清">
          {fs.map((f, i) => <div key={i} style={{ marginBottom: 10 }}><Shot file={f} onPick={(x) => setFs(fs.map((o, n) => (n === i ? x : o)))} title="" hint="" /></div>)}
          {fs.length < 3 && <label className="btn sec s" style={{ cursor: 'pointer' }}><Ico n="cam" s={18} />{fs.length ? '再加一张' : '拍照或选择照片'}<input className="vh" type="file" accept="image/*" onChange={async (e) => { const f = e.target.files?.[0]; if (f) try { setFs([...fs, await shrink(f)]); } catch (x) { fail(x); } e.target.value = ''; }} /></label>}
        </Field>
        <Field label="身份证件正面" req hint="用来核对是同一个人"><Shot file={id} onPick={setId} title="拍照或从相册选择" hint="姓名和出生日期要清晰；在留卡号码、住址可以遮住" /></Field>
        <p className="mu xs">不要拍到个人编号（My Number）的 12 位号码，源泉徴収票上有的话请遮住。图片加密保存，审核结束后 {d.days} 天内删除，不会给任何会员看。</p>
      </div>
      <div className="foot"><button className="btn pri" disabled={!doc || !fs.length || !id || b} onClick={submit}>{b ? '正在上传…' : '提交审核'}</button></div>
    </div>
  );
  const WHY: Record<Kind, [string, string]> = {
    single: ['说明开具那天你没有婚姻关系。日本的“独身证明书”由本籍地的市区町村开具，外国籍一般用使领馆或国内公证处的文件。', '婚史'],
    education: ['毕业证书、学位证书或学信网的报告。通过后，学历后面会显示“已认证”。', '学历'],
    income: ['源泉徴収票、课税证明书等。通过后，年收入后面会显示“已认证”，不会显示具体金额。', '年收入'],
  };
  return (
    <div className="col">
      <Head title="资格证明" back="/me" />
      <div className="pad stack">
        <p className="mu">都是选填。工作人员核对原件照片后，在你的资料上显示标识，让对方更放心。标识只表示核对过这些文件，不代表我们为任何人担保。</p>
        {!d.ready && <Link to="/age" className="ban"><Ico n="shield" s={18} />请先完成年龄确认，再提交其他证明</Link>}
        {d.items.map((c: any) => {
          const st = c.status, field = WHY[c.kind as Kind][1];
          return (
            <div className="card" key={c.kind}>
              <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}><span style={{ color: st === 'approved' ? 'var(--ok)' : 'var(--mu)', display: 'flex' }}><Ico n="shield" /></span><h2 style={{ fontSize: 16 }}>{label('certKind', c.kind)}</h2><span className={'sm ' + (st === 'approved' ? 'okt' : st === 'rejected' ? 'badt' : 'mu')} style={{ marginLeft: 'auto' }}>{{ approved: '已通过', reviewing: '审核中', rejected: '没有通过', none: '还没有提交' }[st as 'none']}</span></div>
              <p className="sm" style={{ margin: '8px 0', color: 'var(--ink2)' }}>{WHY[c.kind as Kind][0]}</p>
              {c.reason && <p className="badt sm">{c.reason}</p>}
              {c.until && <p className="mu xs">标识显示到 {ymd(c.until + 'T00:00:00+09:00')}</p>}
              {(st === 'none' || st === 'rejected') && (c.claim ? <button className="btn sec s" disabled={!d.ready} onClick={() => open(c.kind)}>{st === 'rejected' ? '重新提交' : '提交证明'}</button> : <Link className="link sm" to="/me/edit">请先在资料里填写{field}</Link>)}
            </div>
          );
        })}
      </div>
    </div>
  );
}

/** P05 价值观问答 */
export function ValuesPage() {
  const { fail, reload } = useApp(), [d, load, err, set] = useLoad(() => api.get('/values'));
  if (err) return <div className="col"><Head title="价值观问答" back /><Err e={err} retry={load} /></div>;
  if (!d) return <Loading />;
  const answer = async (id: string, a: string | null) => {
    set({ ...d, items: d.items.map((q: any) => (q.id === id ? { ...q, answer: a } : q)) }); // 先显示选中，保存失败再恢复
    try { set(await api.put('/values', { id, a })); reload().catch(() => {}); } catch (e) { set(d); fail(e); }
  };
  const left = d.min - d.done;
  return (
    <div className="col">
      <Head title="价值观问答" back right={<span className="mu">{d.done}/{d.items.length}</span>} />
      <div style={{ padding: '10px 16px 0' }}><div className="prog"><i style={{ width: (d.done / d.items.length) * 100 + '%' }} /></div></div>
      <div className="pad">
        <p className="mu" style={{ marginBottom: 18 }}>{left > 0 ? `再回答 ${left} 题，就能看到和别人的合拍度。` : '已经可以看到合拍度了。回答得越多越准。'}没有标准答案，选最接近你想法的。对方只会看到你们相同的答案；不同的地方只提示话题，不显示你选了什么。</p>
        {d.items.map((q: any, i: number) => <Field key={q.id} label={`${i + 1}. ${q.q}`}><Chips items={q.options.map((o: any) => [o.k, o.label])} value={q.answer} onChange={(v) => answer(q.id, v === q.answer ? null : v)} /></Field>)}
      </div>
      <div className="foot"><Link className="btn pri" to="/">去看今日推荐</Link></div>
    </div>
  );
}
