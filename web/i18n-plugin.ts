import { readFileSync, writeFileSync } from 'node:fs';
import { parseSync } from 'rolldown/utils';
import type { Plugin } from 'vite';

/**
 * 把源码里的中文换成可以翻译的调用，写页面时照常写中文就行：
 *   '保存' → t("保存")　　`还差 ${n} 个字` → t("还差 {0} 个字", n)　　<p>已发送至 {x}</p> → <p>{j("已发送至 {0}", x)}</p>
 * 一个元素里的文字连同中间的变量、链接合成一句，日文可以调整语序。
 * 构建时核对 src/ja.json：缺翻译就停止构建，多余的会提示。环境变量 I18N_OUT=文件名 时把用到的句子写出来。
 */
const HAN = /\p{Script=Han}|[\u3040-\u30ff]/u;
type N = { type: string; start: number; end: number; [k: string]: any };
type Edit = { s: number; e: number; t: string };

export function transform(code: string, id: string, keys: Set<string>): string {
  const r = parseSync(id, code, { lang: 'tsx', range: true } as any);
  if (r.errors.length) throw new Error(id + '：' + r.errors[0].message);

  const kids = (n: N): N[] => Object.entries(n).flatMap(([k, v]) => (k === 'parent' ? [] : Array.isArray(v) ? v.filter((x) => x && typeof x.type === 'string') : v && typeof v.type === 'string' ? [v] : []));
  const apply = (s: number, e: number, l: Edit[]) => { let o = '', p = s; for (const x of l.filter((x) => x.s >= s && x.e <= e).sort((a, b) => a.s - b.s)) { o += code.slice(p, x.s) + x.t; p = x.e; } return o + code.slice(p, e); };
  const src = (n: N) => apply(n.start, n.end, walk(n));
  const call = (fn: string, key: string, args: string[]) => { keys.add(key); return `${fn}(${[JSON.stringify(key), ...args].join(', ')})`; };
  const str = (n: N) => n.type === 'Literal' && typeof n.value === 'string' || n.type === 'TemplateLiteral';
  const hasJsx = (n: N): boolean => n.type.startsWith('JSX') || kids(n).some(hasJsx);
  /** 'a' + b + 'c' 拆成一项项；只有出现过字符串之后的 + 才是拼接，前面的按原样算一项。 */
  const chain = (n: N): N[] => (n.type === 'BinaryExpression' && n.operator === '+' ? [...chain(n.left), n.right] : [n]);

  /** 文字和变量交替的一段 → 句子和参数。 */
  function text(parts: (string | N)[]): { key: string; args: string[]; jsx: boolean } {
    let key = '', jsx = false;
    const args: string[] = [];
    for (const p of parts) {
      if (typeof p === 'string') key += p;
      else if (p.type === 'Literal' && typeof p.value === 'string') key += p.value;
      else if (p.type === 'TemplateLiteral') p.quasis.forEach((q: N, i: number) => { key += q.value.cooked; if (p.expressions[i]) { key += `{${args.length}}`; args.push(src(p.expressions[i])); } });
      else { key += `{${args.length}}`; args.push(src(p)); jsx ||= hasJsx(p); }
    }
    return { key, args, jsx };
  }

  function walk(n: N): Edit[] {
    const t = n.type;
    if (t === 'ImportDeclaration' || t === 'ExportAllDeclaration') return [];
    if (t === 'TaggedTemplateExpression') return n.quasi.expressions.flatMap(walk); // String.raw`…` 里的文字不处理
    if (t.startsWith('TS')) return ['TSAsExpression', 'TSNonNullExpression', 'TSSatisfiesExpression'].includes(t) ? walk(n.expression) : [];
    if (str(n) && HAN.test(code.slice(n.start, n.end))) {
      const { key, args } = text([n]);
      return [{ s: n.start, e: n.end, t: HAN.test(key) ? call('_t', key, args) : apply(n.start, n.end, kids(n).flatMap(walk)) }];
    }
    if (t === 'BinaryExpression' && n.operator === '+') {
      const l = chain(n), at = l.findIndex(str);
      if (at >= 0 && l.some((x) => str(x) && HAN.test(text([x]).key))) {
        const head: N[] = at > 1 ? [{ type: 'Raw', start: l[0].start, end: l[at - 1].end, l: l.slice(0, at) }] : l.slice(0, at);
        const { key, args } = text([...head, ...l.slice(at)]);
        return [{ s: n.start, e: n.end, t: call('_t', key, args) }];
      }
    }
    if (t === 'Raw') return n.l.flatMap(walk);
    if (t === 'Property' || t === 'MethodDefinition' || t === 'PropertyDefinition') return [...(n.computed ? walk(n.key) : []), ...(n.value ? walk(n.value) : [])];
    if (t === 'JSXAttribute') {
      if (n.value?.type === 'Literal' && HAN.test(n.value.value)) return [{ s: n.value.start, e: n.value.end, t: `{${call('_t', n.value.value, [])}}` }];
      return n.value ? walk(n.value) : [];
    }
    if ((t === 'JSXElement' || t === 'JSXFragment') && n.children.some((c: N) => c.type === 'JSXText' && HAN.test(c.value))) {
      const open = t === 'JSXElement' ? walk(n.openingElement) : [];
      const c: { n: N; p: string | N | null }[] = n.children.map((x: N) => ({ n: x, p: x.type === 'JSXText' ? tidy(x.value) || null : x.type === 'JSXExpressionContainer' ? (x.expression.type === 'JSXEmptyExpression' ? null : x.expression) : x })).filter((x: any) => x.p !== null);
      const words = (p: string | N | null) => typeof p === 'string' || !!p && str(p);
      // 句子两头的元素（图标、按钮等）留在外面，句子只包含文字和夹在中间的内容
      let a = 0, b = c.length;
      while (!words(c[a].p) && hasJsx(c[a].p as N)) a++;
      while (!words(c[b - 1].p) && hasJsx(c[b - 1].p as N)) b--;
      const { key, args, jsx } = text(c.slice(a, b).map((x) => x.p!));
      const m = key.match(/^\s*|\s*$/g)!, lead = m[0], tail = m[1] ?? '';
      const body = `${lead ? `{" "}` : ''}{${call(jsx || args.length ? '_j' : '_t', key.trim(), args)}}${tail ? `{" "}` : ''}`;
      return [...open, ...c.slice(0, a).flatMap((x) => walk(x.n)), { s: c[a].n.start, e: c[b - 1].n.end, t: body }, ...c.slice(b).flatMap((x) => walk(x.n))];
    }
    return kids(n).flatMap(walk);
  }

  const out = apply(0, code.length, walk(r.program as unknown as N));
  return out === code ? code : `import { t as _t, j as _j } from ${JSON.stringify(id.replace(/\/src\/.*$/, '/src/i18n.ts'))};\n` + out;
}

/** 和 JSX 的规则一样处理空白：换行两侧的空白去掉，行与行之间留一个空格。 */
const tidy = (s: string) => { const l = s.split('\n'); return l.length === 1 ? s : l.map((x, i) => (i ? x.trimStart() : x)).map((x, i) => (i < l.length - 1 ? x.trimEnd() : x)).filter(Boolean).join(' '); };

export default function i18n(): Plugin {
  const keys = new Set<string>();
  let build = false;
  return {
    name: 'hl-i18n',
    enforce: 'pre',
    configResolved(c) { build = c.command === 'build'; },
    transform(code, raw) {
      const id = raw.split('?')[0].replace(/\\/g, '/');
      if (!/\/src\/.*\.tsx?$/.test(id) || id.includes('/node_modules/') || id.endsWith('/i18n.ts') || !HAN.test(code)) return null;
      return { code: transform(code, id, keys), map: null };
    },
    buildEnd(e) {
      if (e || !build) return;
      if (process.env.I18N_OUT) writeFileSync(process.env.I18N_OUT, JSON.stringify([...keys], null, 1));
      const ja = JSON.parse(readFileSync(new URL('./src/ja.json', import.meta.url), 'utf8')), miss = [...keys].filter((k) => !(k in ja)), extra = Object.keys(ja).filter((k) => !keys.has(k));
      const holes = (s: string) => [...new Set(s.match(/\{\d+\}/g) ?? [])].sort().join(), bad = [...keys].filter((k) => ja[k] && holes(k) !== holes(ja[k]));
      if (extra.length) this.warn(`src/ja.json 里有 ${extra.length} 句已经用不到：\n${extra.join('\n')}`);
      if (miss.length || bad.length) (process.env.I18N_OUT ? this.warn : this.error).call(this, `src/ja.json 缺 ${miss.length} 句日文，${bad.length} 句的变量对不上：\n${[...miss, ...bad].slice(0, 40).join('\n')}`);
    },
  };
}
