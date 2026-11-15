/**
 * 外观主题：auto 跟随系统，light/dark 手动锁定。
 * 解析后的结果写到 <html data-theme>，CSS 变量与代码配色都读这一个标记，
 * 所以「跟随系统」和「手动选」走的是同一条渲染路径，不会出现两套逻辑。
 */

export type 主题模式 = "auto" | "light" | "dark";

const 存储键 = "fangcun-theme";

const 系统暗 = () =>
  typeof window !== "undefined" &&
  typeof window.matchMedia === "function" &&
  window.matchMedia("(prefers-color-scheme: dark)").matches;

export function 读主题(): 主题模式 {
  const v = localStorage.getItem(存储键);
  return v === "light" || v === "dark" ? v : "auto";
}

export function 解析主题(模式: 主题模式 = 读主题()): "light" | "dark" {
  if (模式 !== "auto") return 模式;
  return 系统暗() ? "dark" : "light";
}

/** 把解析结果落到 DOM 上，返回实际生效的明暗。 */
export function 应用主题(模式: 主题模式 = 读主题()): "light" | "dark" {
  const 实际 = 解析主题(模式);
  document.documentElement.setAttribute("data-theme", 实际);
  // 通知还在用旧主题渲染的组件（走 CodeMirror 的代码视图）
  window.dispatchEvent(new Event("fangcun-theme"));
  return 实际;
}

export function 存主题(模式: 主题模式): "light" | "dark" {
  if (模式 === "auto") localStorage.removeItem(存储键);
  else localStorage.setItem(存储键, 模式);
  return 应用主题(模式);
}

/** 跟随系统期间，系统换肤要跟着变；手动锁定则不动。 */
export function 监听系统主题(回调: () => void) {
  const mq = window.matchMedia("(prefers-color-scheme: dark)");
  const 变 = () => {
    if (读主题() !== "auto") return;
    应用主题("auto");
    回调();
  };
  mq.addEventListener("change", 变);
  return () => mq.removeEventListener("change", 变);
}
