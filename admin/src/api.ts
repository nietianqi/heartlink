import { ApiError } from '../../web/src/api';

/** 后台接口：写操作带 X-HL 请求头（服务端用来防跨站请求）。 */
async function run(method: string, path: string, body?: unknown): Promise<any> {
  const h: Record<string, string> = method === 'GET' ? {} : { 'X-HL': '1', 'Content-Type': 'application/json' };
  let r: Response;
  try { r = await fetch('/admin-api' + path, { method, headers: h, body: body === undefined ? undefined : JSON.stringify(body), credentials: 'same-origin' }); }
  catch { throw new ApiError(0, 'offline', '网络连接失败，请检查网络后重试', {}); }
  const t = await r.text();
  let j: any = {};
  try { j = t ? JSON.parse(t) : {}; } catch { /* 非 JSON 响应 */ }
  if (!r.ok) {
    if (r.status === 401 && !['/login', '/totp', '/me'].includes(path)) window.dispatchEvent(new Event('hl:logout'));
    throw new ApiError(r.status, j.code ?? 'error', j.message ?? (r.status >= 500 ? '服务暂时出了问题，请稍后再试' : '操作没有成功'), j);
  }
  return j;
}
export const api = {
  get: (p: string) => run('GET', p),
  post: (p: string, b: unknown = {}) => run('POST', p, b),
  put: (p: string, b: unknown = {}) => run('PUT', p, b),
};
export const img = (p: string) => '/admin-api' + p;
export const qs = (o: Record<string, unknown>) => { const s = new URLSearchParams(); for (const [k, v] of Object.entries(o)) if (v !== '' && v != null) s.set(k, String(v)); const t = s.toString(); return t ? '?' + t : ''; };
