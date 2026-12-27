import { lang } from './i18n';

/** 接口调用。所有写操作带 X-HL 请求头（服务端用来防跨站请求）。 */
export class ApiError extends Error {
  constructor(public status: number, public code: string, message: string, public data: any) { super(message); }
}

async function run(method: string, path: string, body?: unknown, form?: FormData): Promise<any> {
  const h: Record<string, string> = { 'X-Lang': lang };
  if (method !== 'GET') h['X-HL'] = '1';
  if (body !== undefined) h['Content-Type'] = 'application/json';
  let r: Response;
  try {
    r = await fetch('/api' + path, { method, headers: h, body: form ?? (body === undefined ? undefined : JSON.stringify(body)), credentials: 'same-origin' });
  } catch {
    throw new ApiError(0, 'offline', '网络连接失败，请检查网络后重试', {});
  }
  const text = await r.text();
  let j: any = {};
  try { j = text ? JSON.parse(text) : {}; } catch { /* 非 JSON 响应 */ }
  if (!r.ok) {
    if (r.status === 401) window.dispatchEvent(new Event('hl:logout'));
    throw new ApiError(r.status, j.code ?? 'error', j.message ?? (r.status >= 500 ? '服务暂时出了问题，请稍后再试' : '操作没有成功'), j);
  }
  return j;
}

export const api = {
  get: (p: string) => run('GET', p),
  post: (p: string, b: unknown = {}) => run('POST', p, b),
  put: (p: string, b: unknown = {}) => run('PUT', p, b),
  del: (p: string) => run('DELETE', p, {}),
  upload: (p: string, fields: Record<string, string | Blob | Blob[]>) => {
    const f = new FormData();
    for (const [k, v] of Object.entries(fields)) for (const x of Array.isArray(v) ? v : [v]) typeof x === 'string' ? f.append(k, x) : f.append(k, x, 'image.jpg');
    return run('POST', p, undefined, f);
  },
};

export const track = (name: 'paywall_viewed' | 'rec_viewed' | 'install_prompt' | 'push_granted') => { api.post('/track', { name }).catch(() => {}); };

/** 上传前在本机缩小图片，省流量；重新编码也会去掉拍摄地点等信息。 */
export async function shrink(file: File, max = 2000): Promise<Blob> {
  if (file.size > 30 * 1024 * 1024) throw new Error('图片太大，请换一张');
  let bmp: ImageBitmap;
  try { bmp = await createImageBitmap(file, { imageOrientation: 'from-image' }); }
  catch { throw new Error('读不了这张图片，请换成 JPG 或 PNG 格式'); }
  const k = Math.min(1, max / Math.max(bmp.width, bmp.height));
  const c = document.createElement('canvas');
  c.width = Math.round(bmp.width * k);
  c.height = Math.round(bmp.height * k);
  c.getContext('2d')!.drawImage(bmp, 0, 0, c.width, c.height);
  bmp.close();
  return new Promise((ok, no) => c.toBlob((b) => (b ? ok(b) : no(new Error('图片处理失败'))), 'image/jpeg', 0.9));
}

/** 粗略判断照片是否模糊（拉普拉斯方差），只用来提醒重拍。 */
export async function isBlurry(b: Blob): Promise<boolean> {
  const bmp = await createImageBitmap(b);
  const w = 320, h = Math.max(1, Math.round((bmp.height / bmp.width) * 320));
  const c = document.createElement('canvas');
  c.width = w; c.height = h;
  const g = c.getContext('2d', { willReadFrequently: true })!;
  g.drawImage(bmp, 0, 0, w, h);
  bmp.close();
  const d = g.getImageData(0, 0, w, h).data, l = (x: number, y: number) => { const i = (y * w + x) * 4; return d[i] * 0.3 + d[i + 1] * 0.59 + d[i + 2] * 0.11; };
  let n = 0, s = 0, s2 = 0;
  for (let y = 1; y < h - 1; y++) for (let x = 1; x < w - 1; x++) { const v = 4 * l(x, y) - l(x - 1, y) - l(x + 1, y) - l(x, y - 1) - l(x, y + 1); n++; s += v; s2 += v * v; }
  return s2 / n - (s / n) ** 2 < 25;
}
