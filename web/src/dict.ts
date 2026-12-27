import raw from '../../shared/dict.json';
import { L } from './i18n';

type Group = Record<string, string>;
export const dict = raw as unknown as { prefs: Record<string, string[]>; tags: string[]; jobs: string[]; homes: string[] } & Record<string, Group>;
export const label = (g: string, k: string | null | undefined) => (k ? L((dict[g] as Group)[k] ?? k) : '');
export const options = (g: string) => Object.entries(dict[g] as Group).map(([k, v]) => [k, L(v)] as [string, string]);
/** 值本身就是中文词的选项（地区、兴趣）：存中文，显示时按界面语言。 */
export const words = (l: string[]) => l.map((x) => [x, L(x)] as [string, string]);
