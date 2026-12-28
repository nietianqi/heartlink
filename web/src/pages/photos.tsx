import { useRef, useState } from 'react';
import { api, shrink } from '../api';
import { useApp } from '../ctx';
import { label } from '../dict';
import { photo } from '../format';
import { Confirm, Ico, Sheet, useBusy } from '../ui';

export interface Ph { id: number; status: 'pending' | 'approved' | 'rejected'; reasons: string[]; note: string | null }
export const why = (p: Ph) => [...p.reasons.filter((r) => r !== 'other').map((r) => label('rejectReason', r)), p.note].filter(Boolean).join('；');

/** A04 照片格子：上传、删除、拖动排序（也可以在菜单里设为主照片）。 */
export function PhotoGrid({ photos, onChange }: { photos: Ph[]; onChange: () => Promise<unknown> }) {
  const { fail, toast } = useApp(), [b, run] = useBusy(), [menu, setMenu] = useState<Ph | null>(null), [del, setDel] = useState<Ph | null>(null), [over, setOver] = useState<number | null>(null);
  const drag = useRef<number | null>(null), input = useRef<HTMLInputElement>(null);
  const add = (files: FileList | null) => run(async () => {
    for (const f of [...(files ?? [])].slice(0, 6 - photos.length)) {
      try { const r = await api.upload('/photos', { file: await shrink(f, 2400) }); if (r.status === 'rejected') toast('照片里有二维码，没有通过', true); } catch (e) { fail(e); break; }
    }
    if (input.current) input.current.value = '';
    await onChange();
  });
  const order = (ids: number[]) => run(async () => { try { await api.put('/photos/order', { ids }); await onChange(); } catch (e) { fail(e); } });
  const drop = (to: number) => { const from = drag.current; drag.current = null; setOver(null); if (from === null || from === to) return; const l = photos.map((p) => p.id), [x] = l.splice(from, 1); l.splice(to, 0, x); order(l); };
  return (
    <>
      <div className="phs">
        {photos.map((p, i) => (
          <button key={p.id} className={'slot' + (over === i ? ' over' : '')} draggable onDragStart={() => { drag.current = i; }} onDragOver={(e) => { e.preventDefault(); setOver(i); }} onDragLeave={() => setOver(null)} onDrop={() => drop(i)} onClick={() => setMenu(p)} aria-label={`第 ${i + 1} 张照片，点击管理`}>
            <img src={photo(p.id, 'thumb')} alt="" />
            {i === 0 && <span className="st g s1">主照片</span>}
            {p.status !== 'approved' && <span className={'s2' + (p.status === 'rejected' ? ' d' : '')}>{p.status === 'pending' ? '审核中' : '未通过'}</span>}
          </button>
        ))}
        {photos.length < 6 && <label className="slot add" aria-label="添加照片">{b ? <span className="spin" /> : <Ico n="plus" s={28} />}<input ref={input} className="vh" type="file" accept="image/*" multiple disabled={b} onChange={(e) => add(e.target.files)} /></label>}
        {Array.from({ length: Math.max(0, 5 - photos.length) }, (_, i) => <div key={'e' + i} className="slot" style={{ background: '#E6EDEA' }} />)}
      </div>
      <div className="card" style={{ marginTop: 14 }}>
        {[['check', '本人近 1 年内的清晰正脸'], ['check', '可以加生活照，最多 6 张'], ['x', '合照、他人、明星或网图'], ['x', '二维码、LINE ID 等联系方式']].map(([i, t]) => <div key={t} className="sm" style={{ display: 'flex', gap: 8, lineHeight: '26px' }}><span className={i === 'x' ? 'badt' : 'okt'} style={{ display: 'flex', alignItems: 'center' }}><Ico n={i} s={16} w={2.4} /></span><span><span className="vh">{i === 'x' ? '不可以：' : '可以：'}</span>{t}</span></div>)}
      </div>
      <p className="mu xs" style={{ marginTop: 8 }}>上传时会自动删除照片里的拍摄地点等信息。拖动照片可以调整顺序。</p>
      {menu && (
        <Sheet onClose={() => setMenu(null)} title="管理照片">
          {menu.status === 'rejected' && <div className="ban red" style={{ marginBottom: 8 }}><Ico n="warn" s={18} />没有通过：{why(menu)}</div>}
          <div className="menu">
            {photos[0]?.id !== menu.id && menu.status !== 'rejected' && <button onClick={() => { const l = photos.map((p) => p.id).filter((x) => x !== menu.id); setMenu(null); order([menu.id, ...l]); }}><Ico n="star" />设为主照片</button>}
            <button className="badt" onClick={() => { setDel(menu); setMenu(null); }}><Ico n="x" />删除这张照片</button>
          </div>
        </Sheet>
      )}
      {del && <Confirm title="删除这张照片？" text="删除后不能恢复。" yes="删除" danger onClose={() => setDel(null)} onYes={async () => { try { await api.del('/photos/' + del.id); await onChange(); } catch (e) { fail(e); } setDel(null); }} />}
    </>
  );
}
