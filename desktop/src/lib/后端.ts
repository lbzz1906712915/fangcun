/**
 * 后端：方寸可以连多台守护（家里 Mac、公司那台、Windows 子机、公网隧道），手动选一台。
 *
 * 设备身份取 discovery 的 instanceId（装机的稳定标识），名字取 host（机器名）；
 * 一台机器可能同时有局域网与公网隧道两条路由，所以设备下面再挂路由，局域网在前。
 * 这张表与 Android 的 GuardChannel 同语义：切设备只是换「当前设备」指针，
 * 整页重载让 SSE、会话清单、模型库一次性重连。
 *
 * 不做自动探活——两台都可达的时候自动挑会挑错机器，用户点哪台就是哪台。
 */

const 列表键 = "fangcun-backends";
const 当前键 = "fangcun-backend";

export type 路由 = {
  baseUrl: string;
  /** lan=局域网直连，frp=公网隧道；局域网优先 */
  transport: "lan" | "frp" | string;
  priority?: number;
};

export type 后端 = {
  /** 设备身份：discovery 的 instanceId，装机后稳定；旧记录退回地址 */
  id: string;
  /** 主路由地址，同时当旧版的唯一键 */
  地址: string;
  /** 显示名，列表里一眼认出是哪台 */
  名: string;
  platform?: string;
  /** full=本机全量，lite=Windows 精简版 */
  edition?: string;
  routes?: 路由[];
};

export const 本机地址 = "http://127.0.0.1:8888";

/**
 * 桌面客户端标识：固定一条，写进两端守护的 DEVICE_TOKENS（state/device-allowlist
 * 每次启动按它重建，光往文件里 append 会被覆盖）。
 *
 * 不读也不写 localStorage：早先版本在这里随机生成并落盘，留下的旧值会盖住固定值，
 * 守护看到的是个不在白名单里的 ID（401）。身份必须两端一致，就一条常量。
 */
const 设备ID固定 = "d35c70a1b2e4f689";

// 清掉旧版本写进的随机值：现在身份固定，留着只会误导排查。
try {
  localStorage.removeItem("fangcun-device");
} catch {
  /* 无痕模式禁用存储，忽略 */
}

export function 设备ID(): string {
  return 设备ID固定;
}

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

/** 判断某个地址是不是局域网：只看地址本身，不依赖缓存顺序。 */
export function 是局域网(地址: string): boolean {
  try {
    const 主 = new URL(地址).hostname;
    const 二段 = 主.split(".")[1] ?? "";
    return (
      主 === "127.0.0.1" ||
      主 === "localhost" ||
      主 === "[::1]" ||
      主.endsWith(".local") ||
      主.startsWith("192.168.") ||
      主.startsWith("10.") ||
      (主.startsWith("172.") && Number(二段) >= 16 && Number(二段) <= 31)
    );
  } catch {
    return false;
  }
}

function 排序路由(routes: 路由[]): 路由[] {
  return [...routes].sort((a, b) => {
    const 先 = a.transport === "lan" ? 0 : 1;
    const 后 = b.transport === "lan" ? 0 : 1;
    return 先 - 后 || (a.priority ?? 100) - (b.priority ?? 100);
  });
}

/** 从 discovery 回包取路由；取不到就用刚连通的地址兜底（Windows 只有一条路由）。 */
function 解析路由(发现: any, 地址: string): 路由[] {
  const 原始 = 发现?.services?.["daemon-gateway"]?.routes;
  const routes: 路由[] = [];
  if (Array.isArray(原始)) {
    for (const 项 of 原始) {
      const base = 规范化(String(项?.baseUrl ?? ""));
      if (!base) continue;
      routes.push({
        baseUrl: base,
        transport: String(项?.transport || (是局域网(base) ? "lan" : "frp")),
        priority: Number(项?.priority ?? 100),
      });
    }
  }
  if (routes.length === 0) routes.push({ baseUrl: 地址, transport: 是局域网(地址) ? "lan" : "frp" });
  return 排序路由(routes);
}

function 归一(项: any): 后端 | null {
  const 地址 = 规范化(String(项?.地址 ?? 项?.baseUrl ?? ""));
  if (!地址) return null;
  const routes: 路由[] = Array.isArray(项?.routes)
    ? 项.routes
        .map((r: any) => {
          const base = 规范化(String(r?.baseUrl ?? ""));
          return base
            ? { baseUrl: base, transport: String(r?.transport || (是局域网(base) ? "lan" : "frp")) }
            : null;
        })
        .filter((r: 路由 | null): r is 路由 => r !== null)
    : [];
  // 已存的地址是用户当初验证通过的那条，不能被「局域网优先」重新排序顶掉——
  // 否则从隧道添加的设备一刷新就退回局域网地址，本机根本连不上它。
  // 只对后面的回落候选排序；首选那条按地址本身判定 lan/frp，不再沿用 discovery 的标注。
  const 回落 = 排序路由(routes.filter((r) => r.baseUrl !== 地址));
  const 规范路由 = [{ baseUrl: 地址, transport: 是局域网(地址) ? "lan" : "frp" }, ...回落];
  return {
    id: String(项?.id || 地址),
    地址,
    名: String(项?.名 || 项?.name || "").trim() || 默认名(地址),
    platform: String(项?.platform || ""),
    edition: String(项?.edition || ""),
    routes: 规范路由,
  };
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
      const 设备 = 归一(项);
      if (!设备 || 干净.some((b) => b.id === 设备.id)) continue;
      干净.push(设备);
    }
  }
  if (!干净.some((b) => b.地址 === 本机地址)) {
    干净.unshift({ id: 本机地址, 地址: 本机地址, 名: "本机", routes: [{ baseUrl: 本机地址, transport: "lan" }] });
  }
  return 干净;
}

/** 当前该连哪台：存盘值（id 或旧版地址）在列表里就用它，否则回本机。 */
export function 读当前(): 后端 {
  const 列表 = 读列表();
  const 存 = (localStorage.getItem(当前键) || "").trim();
  const 规范 = 规范化(存);
  return (
    列表.find((b) => b.id === 存 || b.地址 === 存 || (规范 && b.地址 === 规范)) ?? 列表[0]
  );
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

/**
 * 加一台：只登记地址，身份等第一次连上再补（discovery 不通也不阻塞）。
 * 新设备优先走 [加后端并识别]。
 */
export function 加后端(地址: string, 名?: string): 后端 | null {
  const 规范 = 规范化(地址);
  if (!规范) return null;
  const 列表 = 读列表();
  const 已有 = 列表.find((b) => b.地址 === 规范);
  if (已有) return 已有;
  const 新: 后端 = {
    id: 规范,
    地址: 规范,
    名: (名 || "").trim() || 默认名(规范),
    routes: [{ baseUrl: 规范, transport: 是局域网(规范) ? "lan" : "frp" }],
  };
  写列表([...列表, 新]);
  return 新;
}

/**
 * 加一台并当场读 discovery 认身份：这是 Windows 子机第一次接进来的唯一入口。
 * 地址写错、白名单没放行、防火墙没开都在这里当场报错，不静默吞掉。
 *
 * @throws 地址不通或不是守护
 */
export async function 加后端并识别(输入: string): Promise<后端> {
  const 规范 = 规范化(输入);
  if (!规范) throw new Error(`地址格式不对：${输入}`);
  // 设备标识走查询参数：浏览器预览里带自定义头会触发跨站预检，预检不认 X-Android-ID。
  const url = `${规范}/api/v1/discovery?android_id=${encodeURIComponent(设备ID())}`;
  const { 发请求 } = await import("./api");
  const res = await 发请求(url, { headers: { Accept: "application/json" } }, 规范);
  if (!res.ok) throw new Error(`连不上 ${规范}（HTTP ${res.status}）`);
  let 发现: any = null;
  try {
    发现 = await res.json();
  } catch {
    throw new Error(`${规范} 返回的不是 JSON，不像是守护地址`);
  }
  const 路由表 = 解析路由(发现, 规范);
  const 新: 后端 = {
    id: String(发现?.instanceId || 规范),
    // 首选一定是刚验证通过的输入地址：discovery 里的局域网地址在本机可能根本不可达，
    // 直接拿 routes[0] 会把能用的隧道地址顶掉。routes 只作为后续回落候选。
    地址: 规范,
    名: String(发现?.host || "").trim() || 默认名(规范),
    platform: String(发现?.platform || ""),
    edition: String(发现?.edition || ""),
    routes: 路由表,
  };
  const 列表 = 读列表().filter((b) => b.id !== 新.id && b.地址 !== 新.地址);
  写列表([...列表, 新]);
  return 新;
}

/**
 * 当前设备的候选地址：刚验证通过的地址在前，discovery 的 routes 在后（局域网优先）。
 * 请求层按这个顺序逐个试，只有网络错误才换下一条；HTTP 4xx/5xx 是业务答复，不重发。
 */
export function 候选地址(): string[] {
  const 当前 = 读当前();
  const 全部 = [当前.地址, ...(当前.routes ?? []).map((r) => r.baseUrl)];
  const 去重: string[] = [];
  for (const 址 of 全部) {
    const 规范 = 规范化(址);
    if (规范 && !去重.includes(规范)) 去重.push(规范);
  }
  return 去重.length ? 去重 : [本机地址];
}

/** 删掉一台；删的是当前设备时退回第一台。 */
export function 删后端(地址: string) {
  const 目标 = 规范化(地址);
  const 当前 = 读当前();
  const 列表 = 读列表().filter((b) => b.地址 !== 目标 && b.id !== 地址);
  写列表(列表);
  if (当前.地址 === 目标 || 当前.id === 地址) localStorage.setItem(当前键, 读列表()[0].id);
}

/**
 * 切到某台后端并重载窗口。
 * 只在设备真的变了才重载，重复点当前这台不做无谓的刷新。
 */
export function 切后端(地址: string) {
  const 目标 = 规范化(地址);
  const 当前 = 读当前();
  const 命中 = 读列表().find((b) => b.地址 === 目标 || b.id === 地址);
  if (!命中) return;
  const 变了 = 命中.id !== 当前.id;
  localStorage.setItem(当前键, 命中.id);
  if (变了) location.reload();
}
