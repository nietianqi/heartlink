/** 管理后台只有中文，用这个文件代替会员端的 web/src/i18n.ts（见 vite.config.ts），不受会员端语言 Cookie 的影响。 */
export const lang = 'zh';
export const L = (x: string | null | undefined): string => x ?? '';
export const setLang = () => {};
