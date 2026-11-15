/**
 * 配色取自 OpenCode 桌面端的默认主题 pierre-dark / pierre-light（shiki token 色）。
 * 同一套值同时喂给 CodeMirror（编辑器）与 CSS 变量（Markdown 代码块），两端看起来一致。
 */

export type 色板 = {
  暗: boolean;
  背景: string;
  正文: string;
  行高亮: string;
  行号: string;
  行号亮: string;
  选区: string;
  光标: string;
  线: string;
  注释: string;
  字符串: string;
  数字: string;
  常量: string;
  变量: string;
  参数: string;
  关键字: string;
  函数: string;
  类型: string;
  标点: string;
  运算: string;
  标签: string;
  属性: string;
  转义: string;
};

export const 深色板: 色板 = {
  暗: true,
  背景: "#0a0a0a",
  正文: "#fafafa",
  行高亮: "#19283c8c",
  行号: "#737373",
  行号亮: "#a3a3a3",
  选区: "#009fff4d",
  光标: "#009fff",
  线: "#1d1d1d",
  注释: "#737373",
  字符串: "#5ecc71",
  数字: "#68cdf2",
  常量: "#ffd452",
  变量: "#ffa359",
  参数: "#a3a3a3",
  关键字: "#ff678d",
  函数: "#9d6afb",
  类型: "#d568ea",
  标点: "#636363",
  运算: "#08c0ef",
  标签: "#ff855e",
  属性: "#60d199",
  转义: "#61d5c0",
};

export const 浅色板: 色板 = {
  暗: false,
  背景: "#ffffff",
  正文: "#0a0a0a",
  行高亮: "#dfebff8c",
  行号: "#737373",
  行号亮: "#525252",
  选区: "#009fff2e",
  光标: "#009fff",
  线: "#e6e6e6",
  注释: "#737373",
  字符串: "#199f43",
  数字: "#1ca1c7",
  常量: "#d5a910",
  变量: "#d47628",
  参数: "#636363",
  关键字: "#d32a61",
  函数: "#693acf",
  类型: "#a631be",
  标点: "#636363",
  运算: "#08c0ef",
  标签: "#d5512f",
  属性: "#18a46c",
  转义: "#16a994",
};

/** 跟随系统深浅色；预览里拿不到 matchMedia 时按浅色。 */
export function 当前色板(): 色板 {
  const 标 =
    typeof document !== "undefined"
      ? document.documentElement.getAttribute("data-theme")
      : null;
  if (标 === "dark") return 深色板;
  if (标 === "light") return 浅色板;
  const 暗 =
    typeof window !== "undefined" &&
    typeof window.matchMedia === "function" &&
    window.matchMedia("(prefers-color-scheme: dark)").matches;
  return 暗 ? 深色板 : 浅色板;
}
