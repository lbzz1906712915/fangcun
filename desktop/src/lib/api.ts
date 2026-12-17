/**
 * 方寸后端客户端。
 * 基址来自设置里选中的那台守护（见 lib/后端.ts）：默认本机 8888，
 * 也可以指到家里 Mac 的局域网地址或公网隧道。回环管理面免校验，
 * 但非回环来源要过 X-Android-ID 白名单。
 */

import { 报 } from "./诊断";
import { 当前地址, 候选地址, 是本机, 设备ID } from "./后端";

export const BASE = 当前地址();

/** 设备标识：固定常量（见 后端.ts 的 设备ID固定），两端白名单已内置，不再按安装随机生成。 */
export const DEVICE = 设备ID();

export type Envelope<T> = {
  ok: boolean;
  data: T;
  message?: string;
};

export type SessionMeta = {
  id: string;
  name: string;
  updatedAt: string;
  messageCount: number;
  contextPct?: number;
};

export type Message = {
  role: string;
  text: string;
  createdAt?: string;
};

export type SessionDetail = {
  session: { id: string; name?: string };
  messages: Message[];
  totalMessages: number;
  olderMessages: number;
  hasMore: boolean;
};

export type Entry = {
  name: string;
  path: string;
  dir: boolean;
  size?: number;
  sizeText?: string;
  suffix?: string;
  hidden?: boolean;
};

export type DirListing = {
  ok: boolean;
  path: string;
  parent: string;
  roots: { name: string; path: string }[];
  entries: Entry[];
};

export type FileContent = {
  ok: boolean;
  path: string;
  name: string;
  kind: string;
  size: number;
  sizeText: string;
  text: string;
  /** kind=docx 时守护摊好的整页 HTML（.docx 二进制没法在本机直接渲染）。 */
  html?: string;
  /** 不预览时的原因（例如旧版 .doc、加密的 docx）。 */
  message?: string;
  truncated: boolean;
  shownBytes: number;
  limit: number;
};

/**
 * 设备标识走查询参数而不是 X-Android-ID 头：
 * 守护的 CORS 预检只放行 Content-Type / X-Request-Id，带自定义头会被浏览器拦掉。
 */
export function withDevice(path: string): string {
  const 分隔 = path.includes("?") ? "&" : "?";
  return `${path}${分隔}android_id=${DEVICE}`;
}

/** 是否跑在 Tauri 原生窗口里（浏览器预览没有这个标记）。 */
export const 原生 = () => "__TAURI_INTERNALS__" in window;

/**
 * 原生窗口走 Tauri 的 HTTP 客户端（Rust 侧发请求，不过 WebView 的跨站闸门）。
 * 打包后页面来源是 tauri://，守护只放行本机 http 来源，用浏览器 fetch 会被
 * CORS 403 挡死——这就是之前打包后白屏/空列表的根因。浏览器预览仍用 fetch。
 */
export async function 发请求(url: string, init: RequestInit, 来源 = BASE): Promise<Response> {
  if (原生()) {
    try {
      const { fetch: 原生取 } = await import("@tauri-apps/plugin-http");
      // 插件默认把 WebView 来源写成 `Origin: tauri://localhost`（见 Cargo.toml 的
      // unsafe-headers 注释），守护只认 http(s) 本机来源，会整片 403。
      // 方寸就是这台机器的本地客户端，Origin 写目标后端地址即被当作自有来源；
      // 添加新设备时目标还不是当前后端，由调用方把目标地址传进来。
      return await 原生取(url, {
        ...init,
        headers: { Origin: 来源, ...(init.headers as Record<string, string>) },
      });
    } catch (e) {
      报(`fetch-fail ${url} :: ${(e as Error)?.message ?? e}`);
      throw e;
    }
  }
  return fetch(url, init);
}

/** 最近一次连通的基址：请求成功后复用，免得每轮都从表头探。 */
let 可用基址: string | null = null;

/**
 * 按候选表逐条试：刚验证通过的地址在前，discovery 的路由在后。
 * 只对网络层错误换下一条——HTTP 4xx/5xx 是服务端已经答复的业务错误，换地址重发
 * 只会掩盖原因、甚至重复写操作（与 Android ControlLink 同口径）。
 */
export async function 取响应(path: string, 方法: string, init: RequestInit): Promise<Response> {
  const 候选 = 候选地址();
  const 命中 = 可用基址 ? 候选.indexOf(可用基址) : -1;
  const 起点 = 命中 >= 0 ? 命中 : 0;
  let 最后错误: unknown = null;
  for (let i = 0; i < 候选.length; i++) {
    const base = 候选[(起点 + i) % 候选.length];
    const url = base + (方法 === "GET" ? withDevice(path) : path);
    try {
      const res = await 发请求(
        url,
        {
          ...init,
          headers: {
            ...(init.body ? { "Content-Type": "application/json" } : {}),
            ...(原生() ? { "X-Android-ID": DEVICE } : {}),
            ...(init.headers ?? {}),
          },
        },
        base,
      );
      可用基址 = base;
      return res;
    } catch (e) {
      最后错误 = e;
    }
  }
  throw 最后错误 ?? new Error("连不上守护程序");
}

async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  const 方法 = (init.method ?? "GET").toUpperCase();
  const res = await 取响应(path, 方法, init);
  const raw = await res.text();
  let json: any = {};
  try {
    json = raw ? JSON.parse(raw) : {};
  } catch {
    throw new Error(`返回不是 JSON（HTTP ${res.status}）`);
  }
  if (!res.ok || json.ok === false) {
    报(`bad ${方法} ${path} :: HTTP ${res.status} ${json.message ?? ""}`);
    throw new Error(json.message ?? `请求失败 HTTP ${res.status}`);
  }
  return json as T;
}

/** 会话当前模型选择：{provider, model}；后端老版本可能回 [provider, model] 二元组。 */
export type 模型选择 = { provider: string; model: string };

/** 模型库里的一条模型（与手机端方寸同源）：只有 enabled 的算「库里可用」。 */
export type 库模型 = { id: string; name: string; enabled: boolean };

/** 模型库的一个供应商分组：id 是分组 id，守护侧负责翻成 Bridge 侧 provider。 */
export type 库分组 = { id: string; name: string; models: 库模型[] };

export type 模型库 = { 分组: 库分组[]; 默认: 模型选择 | null };

function 归一选择(raw: any): 模型选择 | null {
  if (!raw) return null;
  if (Array.isArray(raw) && typeof raw[0] === "string" && typeof raw[1] === "string") {
    return { provider: raw[0], model: raw[1] };
  }
  if (typeof raw.provider === "string" && typeof raw.model === "string") {
    return { provider: raw.provider, model: raw.model };
  }
  return null;
}

export const api = {
  async sessions(limit = 40) {
    const env = await request<Envelope<{ sessions: SessionMeta[] }>>(
      `/api/v1/bridge/sessions?limit=${limit}`,
    );
    return env.data.sessions ?? [];
  },

  /** 会话此刻谁在跑：切会话时补一次，SSE 只管后续变化，不重放历史状态。 */
  async chatSnapshot(): Promise<{ sessionId: string; status: string }[]> {
    const env = await request<Envelope<{ sessions?: { sessionId?: string; status?: string }[] }>>(
      `/api/v1/chat/snapshot`,
    );
    return (env.data.sessions ?? []).filter(
      (s): s is { sessionId: string; status: string } =>
        typeof s.sessionId === "string" && typeof s.status === "string",
    );
  },

  async session(id: string, rounds = 3) {
    const env = await request<Envelope<SessionDetail>>(
      // 不带 keepRunning：那个旗标会在轮次未跑完时把尾部的 assistant 正文裁掉，
      // 而正文是夹在多次工具调用之间发出的——正在跑的时候整段中间正文都看不见，
      // 界面上就只剩一坨 thought/tool，看着像被并进了执行过程。
      `/api/v1/bridge/session?id=${encodeURIComponent(id)}&rounds=${rounds}`,
    );
    return env.data;
  },

  prompt(body: {
    text: string;
    sessionId?: string;
    provider?: string;
    model?: string;
    agent?: string;
  }) {
    return request<Envelope<{ sessionId: string }>>(`/api/v1/bridge/prompt`, {
      method: "POST",
      body: JSON.stringify(body),
    });
  },

  /** 模型库（GET /api/v1/models，手机端方寸用的同一份）：分组名与启用状态都以后端为准。 */
  async catalog(): Promise<模型库> {
    const raw = await request<{
      providers?: { id?: string; name?: string; models?: { id?: string; name?: string; enabled?: boolean }[] }[];
      default?: { provider?: string; model?: string };
    }>(`/api/v1/models`);
    const 分组: 库分组[] = (raw.providers ?? []).map((g) => ({
      id: String(g.id ?? ""),
      name: String(g.name || g.id || ""),
      // 与手机端同口径：字段缺失按未启用算
      models: (g.models ?? []).map((m) => ({
        id: String(m.id ?? ""),
        name: String(m.name || m.id || ""),
        enabled: m.enabled === true,
      })),
    }));
    const d = raw.default;
    const 默认 =
      d && typeof d.provider === "string" && typeof d.model === "string" && d.provider && d.model
        ? { provider: d.provider, model: d.model }
        : null;
    return { 分组, 默认 };
  },

  /** 用户当前聊天模型选择（已被别的端改过也以这里为准）。 */
  async modelSelection(): Promise<模型选择 | null> {
    const env = await request<Envelope<{ selection: unknown }> & { selection?: unknown }>(
      `/api/v1/bridge/model`,
    );
    return 归一选择(env.data?.selection ?? env.selection);
  },

  /** 记录模型选择：持久化在守护侧，提炼等无人值守任务跟着它走。 */
  setModel(sel: 模型选择) {
    return request<Envelope<unknown>>(`/api/v1/bridge/model`, {
      method: "POST",
      body: JSON.stringify(sel),
    });
  },

  /** 打断正在跑的轮次（幂等：没有在跑也回 200）。 */
  abort(sessionId: string) {
    return request<Envelope<unknown>>(`/api/v1/bridge/abort`, {
      method: "POST",
      body: JSON.stringify({ sessionId }),
    });
  },

  /** 删会话（幂等：会话已不在也回 deleted=false）。 */
  async removeSession(id: string) {
    const env = await request<Envelope<{ deleted?: boolean }>>(
      `/api/v1/bridge/session/delete`,
      { method: "POST", body: JSON.stringify({ id }) },
    );
    return env.data?.deleted ?? false;
  },

  list(path: string) {
    return request<DirListing>(
      `/api/v1/files?path=${encodeURIComponent(path)}&limit=600`,
    );
  },

  content(path: string, limit = 400000) {
    return request<FileContent>(
      `/api/v1/files/content?path=${encodeURIComponent(path)}&limit=${limit}`,
    );
  },

  /**
   * 原始字节（图片等二进制预览）：/api/v1/files/raw 按真实 MIME 下发，
   * 这里取回 Blob 交给 <img>，不经过 JSON 那一层（二进制塞不进 JSON）。
   */
  async bytes(path: string): Promise<Blob> {
    const res = await 取响应(`/api/v1/files/raw?path=${encodeURIComponent(path)}`, "GET", {});
    if (!res.ok) throw new Error(`读取文件失败 HTTP ${res.status}`);
    return await res.blob();
  },

  /**
   * 整篇覆盖回原文件。
   * 连的是本机守护、原生窗口：走 Rust 命令直接落盘（/api/v1/files/write 要 X-Android-ID
   * 头，WebView 加自定义头会触发跨站预检，预检不认这个头，保存必然被拒）。
   * 连的是远端守护时文件根本不在本机磁盘上，只能走后端接口——此时由 Rust 侧 HTTP 客户端发，
   * 不经过 WebView 的预检闸门，自定义头能带过去。
   */
  async write(path: string, content: string): Promise<void> {
    if (原生() && 是本机()) {
      const { invoke } = await import("@tauri-apps/api/core");
      await invoke("write_text_file", { path, content });
      return;
    }
    await request<{ ok?: boolean; bytes?: number }>(`/api/v1/files/write`, {
      method: "POST",
      body: JSON.stringify({ path, content }),
    });
  },
};
