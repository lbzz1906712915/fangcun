/**
 * 后端：方寸可以连多台守护（家里 Mac、公司那台、公网隧道），手动选一台。
 *
 * 不做自动探活——两台都可达的时候自动挑会挑错机器，用户点哪台就是哪台。
 * 选中的地址存 localStorage，切换后整页重载：SSE、会话清单、模型库一次性重连，
 * 比在运行中逐个改连接可靠得多。
 */

const 列表键 = "fangcun-backends";
const 当前键 = "fangcun-backend";

export type 后端 = {
  /** 规范化后的地址，同时当唯一键 */
  地址: string;
  /** 显示名，列表里一眼认出是哪台 */
  名: string;
};

export const 本机地址 = "http://127.0.0.1:8888";

/** 地址规范化：补 http://、去掉尾部斜杠、去掉路径，只留 origin。 */
export function 规范化(输入: string): string {
  let s = (输入 || "").trim();
  if (!s) return "";
  if (!/^https?:\/\//i.test(s)) s = "http://" + s;
  try {
    return new URL(s).origin;
  } catch {
    return "";
  }
}

/** 名字从地址里推：回环叫「本机」，其余用主机名。 */
export function 默认名(地址: string): string {
  try {
    const 主 = new URL(地址).hostname;
    if (主 === "127.0.0.1" || 主 === "localhost" || 主 === "[::1]") return "本机";
    return 主;
  } catch {
    return 地址;
  }
}

export function 读列表(): 后端[] {
  let 存: unknown = null;
  try {
    存 = JSON.parse(localStorage.getItem(列表键) || "null");
  } catch {
    存 = null;
  }
  const 干净: 后端[] = [];
  if (Array.isArray(存)) {
    for (const 项 of 存) {
      const 地址 = 规范化(String((项 as 后端)?.地址 ?? ""));
      if (!地址 || 干净.some((b) => b.地址 === 地址)) continue;
      干净.push({ 地址, 名: String((项 as 后端)?.名 || "").trim() || 默认名(地址) });
    }
  }
  if (!干净.some((b) => b.地址 === 本机地址)) {
    干净.unshift({ 地址: 本机地址, 名: "本机" });
  }
  return 干净;
}

/** 当前该连哪台：存盘值在列表里就用它，否则回本机。 */
export function 读当前(): 后端 {
  const 列表 = 读列表();
  const 存 = 规范化(localStorage.getItem(当前键) || "");
  return 列表.find((b) => b.地址 === 存) ?? 列表[0];
}

/** 当前基址，给 api / sse 用。 */
export function 当前地址(): string {
  return 读当前().地址;
}

/** 是不是连自己这台机器：决定文件保存走本地落盘还是走后端接口。 */
export function 是本机(地址: string = 当前地址()): boolean {
  try {
    const 主 = new URL(地址).hostname;
    return 主 === "127.0.0.1" || 主 === "localhost" || 主 === "[::1]";
  } catch {
    return false;
  }
}

function 写列表(列表: 后端[]) {
  localStorage.setItem(列表键, JSON.stringify(列表));
}

export function 加后端(地址: string, 名?: string): 后端 | null {
  const 规范 = 规范化(地址);
  if (!规范) return null;
  const 列表 = 读列表();
  const 已有 = 列表.find((b) => b.地址 === 规范);
  if (已有) return 已有;
  const 新 = { 地址: 规范, 名: (名 || "").trim() || 默认名(规范) };
  写列表([...列表, 新]);
  return 新;
}

export function 删后端(地址: string) {
  const 目标 = 规范化(地址);
  if (目标 === 本机地址) return; // 本机是兜底，不给删
  const 列表 = 读列表().filter((b) => b.地址 !== 目标);
  写列表(列表);
  if (读当前().地址 === 目标) localStorage.setItem(当前键, 本机地址);
}

/**
 * 切到某台后端并重载窗口。
 * 只在地址真的变了才重载，重复点当前这台不做无谓的刷新。
 */
export function 切后端(地址: string) {
  const 目标 = 规范化(地址);
  if (!目标) return;
  const 变了 = 目标 !== 当前地址();
  localStorage.setItem(当前键, 目标);
  if (变了) location.reload();
}
