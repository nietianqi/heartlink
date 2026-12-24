import raw from '../../shared/dict.json';

type Group = Record<string, string>;
export const dict = raw as unknown as { prefs: Record<string, string[]>; tags: string[] } & Record<string, Group>;
export const label = (g: string, k: string | null | undefined) => (k ? (dict[g] as Group)[k] ?? k : '');
export const options = (g: string) => Object.entries(dict[g] as Group);
