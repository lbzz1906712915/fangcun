/**
 * 字号：设置里两个滑块，各存 localStorage，落到 <html> 的两个 CSS 变量上。
 * --字号 管聊天正文、目录树等界面文字；--代码字号 只管代码面板与消息里的代码块，
 * 两者互不牵连，改一处不会把另一处带着变。
 */

const 正文键 = "fangcun-font";
const 代码键 = "fangcun-code-font";

export const 字号最小 = 11;
export const 字号最大 = 17;
export const 字号默认 = 13;

export const 代码字号最小 = 10;
export const 代码字号最大 = 20;
export const 代码字号默认 = 12;

/** 读存盘值：脏数据或越界一律夹回范围内，不让滑块把界面撑爆。 */
function 读数(键: string, 默认: number, 最小: number, 最大: number): number {
  const n = Number(localStorage.getItem(键));
  if (!Number.isFinite(n) || n <= 0) return 默认;
  return Math.min(最大, Math.max(最小, Math.round(n)));
}

export function 读字号(): number {
  return 读数(正文键, 字号默认, 字号最小, 字号最大);
}

export function 应用字号(n: number = 读字号()) {
  document.documentElement.style.setProperty("--字号", `${n}px`);
}

export function 存字号(n: number) {
  localStorage.setItem(正文键, String(n));
  应用字号(n);
}

export function 读代码字号(): number {
  return 读数(代码键, 代码字号默认, 代码字号最小, 代码字号最大);
}

export function 应用代码字号(n: number = 读代码字号()) {
  document.documentElement.style.setProperty("--代码字号", `${n}px`);
}

export function 存代码字号(n: number) {
  localStorage.setItem(代码键, String(n));
  应用代码字号(n);
}
