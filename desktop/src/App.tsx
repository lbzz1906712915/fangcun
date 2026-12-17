import { useEffect, useLayoutEffect, useRef, useState, type MouseEvent as 鼠标事件 } from "react";
import "./App.css";
import ChatPane from "./modules/chat/ChatPane";
import CodePane, { type 定位请求 } from "./modules/code/CodePane";
import { api, type SessionMeta } from "./lib/api";
import { 存主题, 读主题, type 主题模式 } from "./lib/主题";
import 方寸标 from "./components/方寸标";
import 滑杆 from "./components/滑杆";
import {
  读列表,
  读当前,
  加后端并识别,
  删后端,
  切后端,
  规范化,
  本机地址,
  设备ID,
  type 后端,
} from "./lib/后端";
import {
  存字号,
  读字号,
  字号最小,
  字号最大,
  存代码字号,
  读代码字号,
  代码字号最小,
  代码字号最大,
} from "./lib/字号";

/** 会话标签只露前 5 个字，超了打省略号。 */
function 短名(名: string) {
  const 净 = (名 || "").trim() || "新会话";
  const 字 = [...净];
  return 字.length > 5 ? 字.slice(0, 5).join("") + "…" : 净;
}

/** 设备卡片第二行：平台 + 版本 + 主路由，与 Android GuardChannel.subtitle 同口径。 */
function 设备描述(b: 后端) {
  const 平台 =
    b.platform === "windows" ? "Windows" : b.platform === "darwin" ? "Mac" : b.platform || "";
  return [平台, b.edition === "lite" ? "精简版" : null, b.地址].filter(Boolean).join(" · ");
}

/** 置顶开关存在本地，重开窗口还是原来的状态。 */
const 置顶键 = "fangcun-pin";
const 读置顶 = () => localStorage.getItem(置顶键) === "1";

// 聊天固定宽度，开不开代码面板都一样，正文不重排
const 聊天宽 = 400;
// 展开代码面板时给它的宽度（目录树 256 + 预览区）；上限就是聊天宽的两倍，
// 窗口被拉得更宽时面板不再跟着长（见 App.css 的 .右.开 max-width）
const 代码宽 = 800;
/** 面板展开时窗口最窄留多少给代码区（再窄就只剩一条缝） */
const 面板最窄 = 200;

/** 顶栏代码面板开关的图标（参考 OpenCode 那种细线条图标）。 */
function 代码图标() {
  return (
    <svg width="18" height="18" viewBox="0 0 24 24" fill="none" aria-hidden="true">
      <path
        d="M9 6.5 3.8 12 9 17.5M15 6.5 20.2 12 15 17.5"
        stroke="currentColor"
        strokeWidth="1.7"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}
/** 顶栏置顶开关的图标：一枚图钉，按下时自己染色。 */
function 固定图标() {
  return (
    <svg width="17" height="17" viewBox="0 0 24 24" fill="none" aria-hidden="true">
      <path
        d="M9.4 3h5.2M10.6 3v6.2L7.2 13h9.6l-3.4-3.8V3M12 13v8"
        stroke="currentColor"
        strokeWidth="1.7"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

export default function App() {
  const [会话, set会话] = useState<SessionMeta[]>([]);
  const [当前, set当前] = useState<string | null>(null);
  const [看代码, set看代码] = useState(false);
  /** 正在收：面板先淡出再卸载（窗口同一时间往回收） */
  const [收中, set收中] = useState(false);
  const [目标, set目标] = useState<定位请求 | null>(null);
  const [错误, set错误] = useState("");
  const [设置开, set设置开] = useState(false);
  const [主题, set主题] = useState<主题模式>(() => 读主题());
  const [字号, set字号] = useState(() => 读字号());
  const [代码字号, set代码字号] = useState(() => 读代码字号());
  /** 窗口置顶：图标高亮，窗口压在别的窗口前面 */
  const [置顶, set置顶] = useState(() => 读置顶());
  /** 后端（守护）：可以有多台，选中的这台决定所有请求打给谁 */
  const [后端们, set后端们] = useState<后端[]>(() => 读列表());
  const [在连, set在连] = useState<后端>(() => 读当前());
  const [后端输入, set后端输入] = useState("");
  /** 添加中：discovery 要等一次网络往返，防连点 */
  const [加中, set加中] = useState(false);
  const 是全屏 = useRef(false);
  /** 全屏态进 React：全屏时红绿灯没了，顶栏左边那 80px 占位要收掉 */
  const [满, set满] = useState(false);

  /**
   * 标签补位动画（FLIP）：删掉一个会话后，后面的标签按旧位置算位移再滑过去。
   * 用 Web Animations 直接动 transform，不新增 DOM 也不进 state。
   */
  const 标签条 = useRef<HTMLElement>(null);
  const 旧标签位 = useRef<Map<string, number>>(new Map());
  const 旧标签滚 = useRef(0);
  useLayoutEffect(() => {
    const 条 = 标签条.current;
    if (!条) return;
    const 慢 = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    // 标签条被横滑过就不补位了：offsetLeft 跟着滚动变，硬做反而会跳
    const 滑过 = Math.abs(条.scrollLeft - 旧标签滚.current) > 1;
    const 新位 = new Map<string, number>();
    for (const el of 条.querySelectorAll<HTMLElement>("[data-sid]")) {
      const id = el.dataset.sid ?? "";
      const 位 = el.offsetLeft;
      新位.set(id, 位);
      const 旧 = 旧标签位.current.get(id);
      if (慢 || 滑过 || 旧 === undefined || 旧 === 位) continue;
      el.animate(
        [{ transform: `translateX(${旧 - 位}px)` }, { transform: "translateX(0)" }],
        { duration: 200, easing: "cubic-bezier(0.23, 1, 0.32, 1)" },
      );
    }
    旧标签位.current = 新位;
    旧标签滚.current = 条.scrollLeft;
  }, [会话]);

  /** 换外观：存盘 + 立刻落到 <html data-theme>，代码面板自己跟着重上色。 */
  const 换主题 = (m: 主题模式) => {
    set主题(m);
    存主题(m);
  };

  /** 换字号：直接落到 <html> 的 --字号，正文跟着变。 */
  const 换字号 = (n: number) => {
    set字号(n);
    存字号(n);
  };

  /** 换代码字号：只动 --代码字号，聊天正文不跟着变。 */
  const 换代码字号 = (n: number) => {
    set代码字号(n);
    存代码字号(n);
  };

  /** 把置顶真的落到窗口上；浏览器预览里没有 Tauri API，直接跳过。 */
  const 用置顶 = async (开: boolean) => {
    if (!("__TAURI_INTERNALS__" in window)) return;
    try {
      const { getCurrentWindow } = await import("@tauri-apps/api/window");
      await getCurrentWindow().setAlwaysOnTop(开);
    } catch (e) {
      set错误(`置顶失败：${(e as Error).message}`);
    }
  };

  const 切置顶 = () => {
    const 下个 = !置顶;
    set置顶(下个);
    localStorage.setItem(置顶键, 下个 ? "1" : "0");
    void 用置顶(下个);
  };

  /** 加一台并立刻连过去：地址写错了就在输入框旁边标红，不静默吞掉。 */
  const 加并连 = async () => {
    if (加中) return;
    set加中(true);
    try {
      const 新 = await 加后端并识别(后端输入);
      set后端输入("");
      set后端们(读列表());
      切后端(新.地址);
    } catch (e) {
      set错误(`加不上：${(e as Error).message}`);
    } finally {
      set加中(false);
    }
  };

  /** 删掉一台：删的正是当前这台就回到本机，界面重载一次。 */
  const 删这台 = (址: string) => {
    const 是当前 = 址 === 在连.地址;
    删后端(址);
    set后端们(读列表());
    set在连(读当前());
    if (是当前) location.reload();
  };

  // 启动时按存盘状态补一次：窗口新建出来默认是不置顶的
  useEffect(() => {
    if (置顶) void 用置顶(true);
    // 只在首帧对齐一次，之后由开关自己处理
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // macOS 菜单「设置…」在 Rust 侧 emit，这里收；点左上角 App 图标开的是同一个面板
  useEffect(() => {
    let 卸: (() => void) | undefined;
    (async () => {
      try {
        const { listen } = await import("@tauri-apps/api/event");
        卸 = await listen("fangcun-settings", () => set设置开(true));
      } catch {
        /* 浏览器预览里没有 Tauri 事件，忽略 */
      }
    })();
    return () => 卸?.();
  }, []);

  // 设置面板打开时 Esc 关掉；顺带锁住后面的键盘操作
  useEffect(() => {
    if (!设置开) return;
    const 按 = (e: globalThis.KeyboardEvent) => {
      if (e.key === "Escape") set设置开(false);
    };
    window.addEventListener("keydown", 按);
    return () => window.removeEventListener("keydown", 按);
  }, [设置开]);

  const 拉列表 = async (选中?: string | null) => {
    try {
      const list = await api.sessions();
      set会话(list);
      set错误("");
      if (选中 !== undefined) set当前(选中);
      // 首屏默认落在最近一个会话上，避免一进来是空页
      else set当前((cur) => cur ?? list[0]?.id ?? null);
    } catch (e) {
      set错误(`连不上后端：${(e as Error).message}`);
    }
  };

  useEffect(() => {
    拉列表();
  }, []);

  // 首屏赶上守护重启会拉不到会话（整片 502），别让列表一直空着：每 8 秒补一次
  useEffect(() => {
    if (!错误.startsWith("连不上后端")) return;
    const 钟 = window.setInterval(() => void 拉列表(), 8000);
    return () => window.clearInterval(钟);
  }, [错误]);

  /**
   * 哪些会话正在跑：标签前面的呼吸点用。
   * 口径与移动端一致（snapshot 里 busy/retry 算在跑），切会话时立刻补一次，
   * 之后 8 秒一轮；后端没起也不吭声，下一轮自然重试。
   */
  const [跑着, set跑着] = useState<string[]>([]);
  useEffect(() => {
    let 活 = true;
    const 查 = async () => {
      try {
        const 们 = await api.chatSnapshot();
        if (活) {
          set跑着(
            们
              .filter((s) => s.status === "busy" || s.status === "retry")
              .map((s) => s.sessionId),
          );
        }
      } catch {
        /* 静默：点验不该被拉快照的失败打断 */
      }
    };
    void 查();
    const 钟 = window.setInterval(查, 8000);
    return () => {
      活 = false;
      window.clearInterval(钟);
    };
  }, [当前]);

  /**
   * 顶栏拖动窗口。
   * WKWebView 不认 -webkit-app-region，必须在 mousedown 里显式调 startDragging；
   * 顶栏上的按钮自己处理点击，不要抢它们的鼠标事件。
   */
  const 拖窗 = async (e: 鼠标事件<HTMLElement>) => {
    if (e.button !== 0) return;
    if ((e.target as HTMLElement).closest("button, input, a")) return;
    try {
      const { getCurrentWindow } = await import("@tauri-apps/api/window");
      await getCurrentWindow().startDragging();
    } catch {
      /* 浏览器预览，忽略 */
    }
  };

  /**
   * 是否在原生全屏。直接看窗口有没有铺满整个屏幕（全屏时菜单栏隐藏，高度也到位），
   * 不去问系统接口——那条路被拒过一次，整段逻辑就哑了。
   */
  const 满屏 = () => {
    // 全屏时宽度可能被锁窄，量尺寸会看错，以 resize 那边问到的状态为准
    if (是全屏.current) return true;
    const s = window.screen;
    if (!s) return false;
    const 根 = document.documentElement;
    return 根.clientWidth >= s.availWidth - 2 && 根.clientHeight >= s.height - 2;
  };

  /**
   * 按 CSS 像素改窗口宽度（高度不动）。
   * 动 = true 时逐帧推过去（200ms，ease-out），开合代码面板用这个；
   * 浏览器里没有 Tauri API，直接忽略；原生窗口里按实测宽度补差，避免边框误差。
   */
  const 设窗宽 = async (目标: number, 动 = false) => {
    if (!("__TAURI_INTERNALS__" in window)) return; // 浏览器预览
    if (满屏()) return;
    try {
      const { getCurrentWindow, LogicalSize } = await import("@tauri-apps/api/window");
      const 窗 = getCurrentWindow();
      const 物理 = await 窗.innerSize();
      const 缩放 = window.devicePixelRatio || 1;
      const 高 = Math.round(物理.height / 缩放);
      const 补差 = async () => {
        // 内容宽和 setSize 的外框宽可能差一两像素，按实测再来一遍
        await 窗.setSize(new LogicalSize(Math.round(目标), 高));
        const 差 = 目标 - document.documentElement.clientWidth;
        if (Math.abs(差) >= 2) {
          await 窗.setSize(new LogicalSize(Math.round(目标 + 差), 高));
        }
      };
      const 慢 = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
      const 起 = document.documentElement.clientWidth;
      if (!动 || 慢 || Math.abs(目标 - 起) < 4) {
        await 补差();
        return;
      }
      // 逐帧改：面板在窗口里是被右侧裁开慢慢露出来的，读起来像推门
      await new Promise<void>((完) => {
        const 始 = performance.now();
        const 步 = (现在: number) => {
          const t = Math.min(1, (现在 - 始) / 200);
          const e = 1 - Math.pow(1 - t, 3);
          void 窗.setSize(new LogicalSize(Math.round(起 + (目标 - 起) * e), 高));
          if (t < 1) requestAnimationFrame(步);
          else 完();
        };
        requestAnimationFrame(步);
      });
      await 补差();
    } catch (e) {
      set错误(`调整窗口宽度失败：${(e as Error).message}`);
    }
  };

  /**
   * 锁/解锁左右缩放。代码面板收着时宽度就是聊天宽，只能上下拉；
   * 面板展开才放开上限，宽度由 设窗宽 按需给。
   * 全屏一律只解锁不上锁——全屏宽度是屏幕，锁 400 会把窗口挤成一条。
   */
  const 锁宽 = async (锁: boolean) => {
    if (!("__TAURI_INTERNALS__" in window)) return;
    try {
      const { getCurrentWindow, LogicalSize } = await import("@tauri-apps/api/window");
      const 窗 = getCurrentWindow();
      if (!锁 || 满屏()) {
        await 窗.setMaxSize(null);
        return;
      }
      // 高度给个够大的值当"不限"，只卡宽度
      await 窗.setMaxSize(new LogicalSize(聊天宽, 100000));
    } catch {
      // 旧版本或权限没给，退化成能自由缩放，不影响使用
    }
  };

  /** 全屏里把窗口顶到屏幕宽（放开上限后，系统不会自己重新铺满）。 */
  const 顶宽 = async () => {
    const s = window.screen;
    if (!s || !("__TAURI_INTERNALS__" in window)) return;
    try {
      const { getCurrentWindow, LogicalSize } = await import("@tauri-apps/api/window");
      const 窗 = getCurrentWindow();
      const 物理 = await 窗.innerSize();
      const 缩放 = window.devicePixelRatio || 1;
      await 窗.setSize(new LogicalSize(s.availWidth, Math.round(物理.height / 缩放)));
    } catch {
      // 顶不动就算了，别影响开面板
    }
  };

  /**
   * 面板展开时给窗口一个宽度下限：至少放得下聊天 + 一条代码区，
   * 否则拖到 400 就把面板挤成一条缝，看着像坏了。
   */
  const 最窄 = async (开: boolean) => {
    if (!("__TAURI_INTERNALS__" in window)) return;
    try {
      const { getCurrentWindow, LogicalSize } = await import("@tauri-apps/api/window");
      const 窗 = getCurrentWindow();
      await 窗.setMinSize(new LogicalSize(开 ? 聊天宽 + 面板最窄 : 聊天宽, 600));
    } catch {
      // 权限没给就退化成能拖到底
    }
  };

  /** 展开代码面板要的窗口宽度：屏幕不够宽就按屏幕来，聊天仍占 400。 */
  const 开面板宽 = () => {
    const 屏宽 = window.screen?.availWidth || 0;
    const 理想 = 聊天宽 + 代码宽;
    return 屏宽 > 0 ? Math.min(理想, 屏宽) : 理想;
  };

  // 开/关代码面板：窗口跟着加宽或收窄，聊天那 400px 一直不变
  const 切代码 = async () => {
    if (看代码) {
      // 先淡出面板，同时窗口往回收到聊天宽；收完再卸载，避免啪一下消失
      set看代码(false);
      set收中(true);
      await 最窄(false); // 先松开下限，否则收窄动画被 600 卡住
      try {
        await 设窗宽(聊天宽, true);
      } finally {
        set收中(false);
      }
      // 收完了再锁：先锁的话收窄动画会被上限卡住
      await 锁宽(true);
      return;
    }

    set看代码(true);
    await 锁宽(false);
    await 设窗宽(开面板宽(), true);
    await 最窄(true);
    // setSize 被拒时别装作没事，至少让人知道
    if (
      "__TAURI_INTERNALS__" in window &&
      !满屏() &&
      document.documentElement.clientWidth < 聊天宽 + 200
    ) {
      set错误(`窗口没能加宽（当前 ${document.documentElement.clientWidth}px）`);
    }
  };

  /**
   * 启动时把窗口宽度对齐到当前面板状态：面板收着就收成聊天宽。
   * 热更新重载后窗口会保留旧宽度，不校一次右边就是一整块空白。
   */
  useEffect(() => {
    const 校 = async () => {
      await 设窗宽(看代码 ? 开面板宽() : 聊天宽);
      if (看代码) {
        await 最窄(true);
        return;
      }
      await 锁宽(true);
      await 最窄(false);
    };
    const 时 = window.setTimeout(() => void 校(), 150);
    return () => window.clearTimeout(时);
    // 只在首帧校一次，之后的开合各有自己的处理
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  /** 点消息里的文件路径：代码面板没开就先开，再让面板定位到那个文件。 */  const 开文件 = async (path: string) => {
    set目标({ 路径: path, 序: Date.now() });
    if (!看代码) {
      set看代码(true);
      await 锁宽(false);
      await 设窗宽(开面板宽(), true);
      await 最窄(true);
    }
  };

  /** 删会话：删的是当前会话就退到最近一个，列表一起刷新。 */
  const 删会话 = async (id: string) => {
    try {
      await api.removeSession(id);
      const list = await api.sessions();
      set会话(list);
      if (当前 === id) set当前(list[0]?.id ?? null);
      set错误("");
    } catch (e) {
      set错误(`删除会话失败：${(e as Error).message}`);
    }
  };

  /**
   * 全屏联动：没展开代码就自动展开，退出全屏后保持展开，
   * 并把窗口宽度补回能放下代码面板的宽度（退出全屏窗口会回到进屏前的尺寸）。
   */
  useEffect(() => {
    let 计时: number | undefined;
    let 补时: number | undefined;

    const 查 = async () => {
      let fs = 满屏();
      if ("__TAURI_INTERNALS__" in window) {
        try {
          // 锁着宽度时窗口铺不满屏幕，量尺寸会一直当成"没全屏"，直接问系统
          const { getCurrentWindow } = await import("@tauri-apps/api/window");
          fs = await getCurrentWindow().isFullscreen();
        } catch {
          // 问不到就退回量尺寸
        }
      }
      // 顶栏左边那 80px 是给红绿灯留的：全屏时系统把它们收走，占位也得跟着收
      set满(fs);
      if (fs === 是全屏.current) return;
      是全屏.current = fs;

      if (fs) {
        await 锁宽(false); // 先放开宽度，否则全屏也被卡在聊天宽
        await 最窄(false); // 下限也放回聊天宽，全屏里不做限制
        // 上限是进全屏之前设的，系统已经按 400 铺好了全屏空间：放开后要再顶一次屏宽
        await 顶宽();
        set看代码(true); // 全屏宽度足够，直接铺开
      } else if (补时 === undefined) {
        // 退出全屏时窗口在动画中，等它落定再补宽度；动画时长不定，补不进去就多试几次
        补时 = window.setTimeout(async () => {
          补时 = undefined;
          if (!document.querySelector(".右.开")) {
            await 锁宽(true); // 面板收着，退出全屏后照样不许左右拉
            await 最窄(false);
            return;
          }
          const 目标 = 开面板宽();
          for (let i = 0; i < 6; i++) {
            await 设窗宽(目标);
            if (document.documentElement.clientWidth >= 目标 - 2) break;
            await new Promise<void>((完) => window.setTimeout(完, 250));
          }
          await 最窄(true); // 至少别比 600 窄，面板不挤成一条
        }, 600);
      }
    };

    const 调度 = () => {
      if (计时) window.clearTimeout(计时);
      计时 = window.setTimeout(() => void 查(), 120);
    };

    window.addEventListener("resize", 调度);
    调度(); // 启动就在全屏（或上次留下的全屏）时也要对一次
    return () => {
      window.removeEventListener("resize", 调度);
      if (计时) window.clearTimeout(计时);
      if (补时) window.clearTimeout(补时);
    };
  }, []);

  return (
    <div className="框">
      <header className={满 ? "顶栏 满" : "顶栏"} onMouseDown={拖窗}>
        <button className="品牌钮" onClick={() => set设置开(true)} title="方寸 · 设置">
          <方寸标 size={22} />
        </button>

        <nav className="会话条" ref={标签条}>
          {会话.map((s) => (
            <div
              key={s.id}
              data-sid={s.id}
              className={s.id === 当前 ? "会话 选中" : "会话"}
              onClick={() => set当前(s.id)}
              title={s.name || "未命名会话"}
              role="button"
              tabIndex={0}
              onKeyDown={(e) => {
                if (e.key === "Enter" || e.key === " ") set当前(s.id);
              }}
            >
              {跑着.includes(s.id) && <i className="跑点" aria-hidden="true" />}
              <span className="会话名">{短名(s.name)}</span>
              <button
                className="关闭"
                title="删除会话"
                onClick={(e) => {
                  e.stopPropagation();
                  删会话(s.id);
                }}
              >
                <svg width="11" height="11" viewBox="0 0 10 10" aria-hidden="true">
                  <path
                    d="M1.6 1.6 8.4 8.4M8.4 1.6 1.6 8.4"
                    stroke="currentColor"
                    strokeWidth="1.6"
                    strokeLinecap="round"
                  />
                </svg>
              </button>
            </div>
          ))}
        </nav>

        <button
          className="加号"
          onClick={() => set当前(null)}
          title="新会话（发出第一条消息时创建）"
        >
          +
        </button>

        {/* 代码开关只在面板开着时出现：面板靠点聊天里的文件路径展开，这个钮只负责收起 */}
        {看代码 && (
          <button className="代码钮 开" onClick={切代码} title="收起代码面板">
            {代码图标()}
          </button>
        )}

        <button
          className={置顶 ? "固定钮 开" : "固定钮"}
          onClick={切置顶}
          title={置顶 ? "取消置顶（不再压在其他窗口前面）" : "置顶窗口"}
          aria-pressed={置顶}
        >
          {固定图标()}
        </button>
      </header>

      {错误 && <div className="错误 顶部">{错误}</div>}

      <div className="主体">
        <section className="左">
          <ChatPane
            sessionId={当前}
            onOpenFile={开文件}
            onCreated={(id) => {
              set当前(id);
              拉列表(id);
            }}
          />
        </section>

        {(看代码 || 收中) && (
          <aside className={收中 ? "右 开 收" : "右 开"}>
            <CodePane 打开={目标} />
          </aside>
        )}
      </div>

      {设置开 && (
        <div
          className="设置蒙层"
          onMouseDown={(e) => {
            if (e.target === e.currentTarget) set设置开(false);
          }}
        >
          <div className="设置卡" role="dialog" aria-label="设置">
            <div className="设置头">
              <span>设置</span>
              <button className="设置关" onClick={() => set设置开(false)} title="关闭">
                <svg width="12" height="12" viewBox="0 0 12 12" aria-hidden="true">
                  <path
                    d="M2 2 10 10M10 2 2 10"
                    stroke="currentColor"
                    strokeWidth="1.6"
                    strokeLinecap="round"
                  />
                </svg>
              </button>
            </div>

            <div className="设置组">
              <div className="设置项">
                <div className="设置名">
                  外观
                  <span className="设置注">跟随系统时，系统换深浅会立刻跟着变</span>
                </div>
                <div className="分段">
                  {(
                    [
                      ["auto", "跟随系统"],
                      ["light", "浅色"],
                      ["dark", "深色"],
                    ] as [主题模式, string][]
                  ).map(([值, 标题]) => (
                    <button
                      key={值}
                      className={主题 === 值 ? "段 选" : "段"}
                      onClick={() => 换主题(值)}
                    >
                      {标题}
                    </button>
                  ))}
                </div>
              </div>

              <滑杆
                名="字体大小"
                值={字号}
                最小={字号最小}
                最大={字号最大}
                onChange={换字号}
              />

              <滑杆
                名="代码字体大小"
                注="只影响代码面板与消息里的代码块"
                值={代码字号}
                最小={代码字号最小}
                最大={代码字号最大}
                onChange={换代码字号}
              />
            </div>

            <div className="设置组">
              <div className="设置项">
                <div className="设置名">
                  后端
                  <span className="设置注">连哪台守护；点一下立刻切过去，界面重连一次</span>
                </div>

                <div className="后端列">
                  {后端们.map((b) => (
                    <div
                      key={b.地址}
                      className={b.地址 === 在连.地址 ? "后端行 选" : "后端行"}
                    >
                      <button
                        className="后端名"
                        onClick={() => 切后端(b.地址)}
                        title={b.地址}
                      >
                        <span className="名">{b.名}</span>
                        <span className="址">{设备描述(b)}</span>
                      </button>
                      {b.地址 !== 本机地址 && (
                        <button
                          className="后端删"
                          onClick={() => 删这台(b.地址)}
                          title="从列表里删掉"
                        >
                          <svg width="10" height="10" viewBox="0 0 10 10" aria-hidden="true">
                            <path
                              d="M1.6 1.6 8.4 8.4M8.4 1.6 1.6 8.4"
                              stroke="currentColor"
                              strokeWidth="1.6"
                              strokeLinecap="round"
                            />
                          </svg>
                        </button>
                      )}
                    </div>
                  ))}
                </div>

                <form
                  className="后端加"
                  onSubmit={(e) => {
                    e.preventDefault();
                    void 加并连();
                  }}
                >
                  <input
                    className="后端输"
                    value={后端输入}
                    onChange={(e) => set后端输入(e.target.value)}
                    placeholder="192.168.1.65:8888 或 8.137.212.122:57313"
                    spellCheck={false}
                    aria-label="后端地址"
                  />
                  <button
                    type="submit"
                    className="后端存"
                    disabled={加中 || !规范化(后端输入)}
                    title="加进列表并连过去"
                  >
                    添加
                  </button>
                </form>
                <div className="设置注">
                  本机标识 {设备ID()}（加进守护的 device-allowlist 才能跨网读写）
                </div>
              </div>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
