import {
  isValidElement,
  memo,
  useCallback,
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type ComponentProps,
  type ReactNode,
} from "react";
import ReactMarkdown from "react-markdown";
import remarkGfm from "remark-gfm";
import rehypeHighlight from "rehype-highlight";
import {
  api,
  type Message,
  type SessionDetail,
  type 模型库,
  type 模型选择,
} from "../../lib/api";
import { openSse } from "../../lib/sse";

const 轮数 = 3;

/** 库里启用的模型才算可选；一组里一个都没启用就不出现在菜单里。 */
function 可用分组(库: 模型库) {
  return 库.分组
    .map((组) => ({ 组, 模型: 组.models.filter((m) => m.enabled) }))
    .filter((x) => x.模型.length > 0);
}

/** 选择必须落在库里启用的模型上，否则视为无效。 */
function 库里有(库: 模型库 | null, 选: 模型选择 | null) {
  if (!库 || !选) return null;
  const 组 = 库.分组.find((g) => g.id === 选.provider);
  return 组?.models.some((m) => m.id === 选.model && m.enabled) ? 选 : null;
}

type 模式 = "build" | "plan";

const 模式说明: Record<模式, string> = {
  build: "直接改代码、跑命令",
  plan: "只读分析、先出方案",
};

function 读存的模式(): 模式 {
  return localStorage.getItem("fangcun-agent") === "build" ? "build" : "plan";
}

/** 消息里像文件路径的行内代码：可以点进代码面板。只认带目录的路径，避免把普通词当文件。 */
function 像文件(原: string) {
  const s = (原 || "").trim();
  if (!s || s.length > 200 || /\s/.test(s)) return false;
  // 站外链接不做成本地文件；file:// 是文件，留下来
  if (/^[a-z][a-z0-9+.-]*:\/\//i.test(s) && !s.startsWith("file://")) return false;
  const 净 = s
    .replace(/^file:\/\//, "")
    .replace(/[#?].*$/, "")
    .replace(/:\d+(-\d+)?$/, "");
  if (!净.includes("/")) return false;
  return /^[~./]?[\w@%+\-./]+\.[A-Za-z][\w]{0,7}$/.test(净);
}

// ---- 执行过程（照手机端方寸：连续的思考/工具行收成一块，默认收起） ----
type 过程行 = { 名: string; 细节: string; 图标: "终端" | "文件" | "闪电" };

/** 工具正文形如「⚙ 执行命令：cd …」，拆成动作名与参数；思考行整段当正文。 */
function 拆过程(消息: Message): 过程行 {
  const 原文 = (消息.text || "").trim();
  if (消息.role === "thought") {
    return { 名: "思考", 细节: 原文, 图标: "闪电" };
  }
  const 净 = 原文.replace(/^[⚙️\s]+/, "").trim();
  const 位 = 净.search(/[：:]/);
  const 名 = (位 > 0 ? 净.slice(0, 位) : 净.split(/\s/)[0] || "工具").trim();
  const 细节 = 位 > 0 ? 净.slice(位 + 1).trim() : 净;
  const 小写 = 名.toLowerCase();
  const 图标 = /bash|shell|执行|命令|终端|cmd/.test(小写)
    ? "终端"
    : /read|write|edit|grep|find|glob|ls|读|写|改|搜/.test(小写)
      ? "文件"
      : "闪电";
  return { 名, 细节, 图标 };
}

/** 相邻的 thought/tool 行合成一段过程，其他角色各自成条。 */
function 分块(消息们: Message[]) {
  const 结果: ({ 过程: 过程行[] } | { 单条: Message })[] = [];
  let 攒: 过程行[] | null = null;
  for (const m of 消息们) {
    if (m.role === "thought" || m.role === "tool") {
      if (!攒) {
        攒 = [];
        结果.push({ 过程: 攒 });
      }
      攒.push(拆过程(m));
    } else {
      攒 = null;
      结果.push({ 单条: m });
    }
  }
  return 结果;
}

function 过程图标({ 图标 }: { 图标: 过程行["图标"] }) {
  if (图标 === "终端") {
    return (
      <svg width="13" height="13" viewBox="0 0 24 24" fill="none" aria-hidden="true">
        <path
          d="M4 6.5 9 12l-5 5.5M12.5 17.5H20"
          stroke="currentColor"
          strokeWidth="1.8"
          strokeLinecap="round"
          strokeLinejoin="round"
        />
      </svg>
    );
  }
  if (图标 === "文件") {
    return (
      <svg width="13" height="13" viewBox="0 0 24 24" fill="none" aria-hidden="true">
        <path
          d="M13.5 3.5H7.5A1.5 1.5 0 0 0 6 5v14a1.5 1.5 0 0 0 1.5 1.5h9A1.5 1.5 0 0 0 18 19V8zM13.5 3.5V8H18"
          stroke="currentColor"
          strokeWidth="1.7"
          strokeLinecap="round"
          strokeLinejoin="round"
        />
      </svg>
    );
  }
  return (
    <svg width="13" height="13" viewBox="0 0 24 24" fill="none" aria-hidden="true">
      <path
        d="M13.5 3 6 13h5l-.8 8L18 11h-5z"
        stroke="currentColor"
        strokeWidth="1.7"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

/** 工作过程面板：头部「已使用 N 个工具」+ 尖角，展开逐条列（只列最后 5 条）。 */
const 过程块 = memo(
  function 过程块({ 行们, 在跑 }: { 行们: 过程行[]; 在跑: boolean }) {
    const [展开, set展开] = useState(false);
    const 显示 = 行们.slice(-5);
    return (
      <div className={展开 ? "过程 展开中" : "过程"}>
        <button
          className="过程头"
          aria-expanded={展开}
          onClick={() => set展开((v) => !v)}
          title={展开 ? "收起执行过程" : "展开执行过程"}
        >
          <span className="过程数字">已使用 {行们.length} 个工具</span>
          <svg className="尖角" width="12" height="12" viewBox="0 0 24 24" fill="none" aria-hidden="true">
            <path
              d="M9 5.5 15.5 12 9 18.5"
              stroke="currentColor"
              strokeWidth="1.9"
              strokeLinecap="round"
              strokeLinejoin="round"
            />
          </svg>
        </button>

        <div className="过程身">
          <div className="过程裁">
            <div className="过程内">
              {显示.map((行, i) => (
                <div
                  className={在跑 && i === 显示.length - 1 ? "过程行 跑" : "过程行"}
                  key={i}
                  style={{ animationDelay: `${i * 18}ms` }}
                >
                  <span className="过程图标">
                    <过程图标 图标={行.图标} />
                  </span>
                  <span className="过程名">{行.名}</span>
                  <span className="过程细节">{行.细节}</span>
                </div>
              ))}
            </div>
          </div>
        </div>
      </div>
    );
  },
  (前, 后) => {
    if (前.在跑 !== 后.在跑 || 前.行们.length !== 后.行们.length) return false;
    for (let i = 0; i < 前.行们.length; i++) {
      const a = 前.行们[i];
      const b = 后.行们[i];
      if (a.名 !== b.名 || a.细节 !== b.细节 || a.图标 !== b.图标) return false;
    }
    return true;
  },
);

export default function ChatPane({
  sessionId,
  onCreated,
  onOpenFile,
}: {
  /** null = 尚未创建的新会话，发出第一条消息后才拿到后端 id */
  sessionId: string | null;
  onCreated?: (id: string) => void;
  /** 点消息里的文件路径：交给外壳打开代码面板并定位 */
  onOpenFile?: (path: string) => void;
}) {
  const [详情, set详情] = useState<SessionDetail | null>(null);
  const [草稿, set草稿] = useState("");
  const [错误, set错误] = useState("");
  const [发送中, set发送中] = useState(false);
  const [停止中, set停止中] = useState(false);
  const [在跑, set在跑] = useState(false);

  const [库, set库] = useState<模型库 | null>(null);
  const [库错, set库错] = useState("");
  const [库读取中, set库读取中] = useState(false);
  const [选择, set选择] = useState<模型选择 | null>(null);
  const [菜单, set菜单] = useState<null | "模型" | "模式">(null);
  const [模式, set模式] = useState<模式>(读存的模式);

  const 滚动容器 = useRef<HTMLDivElement>(null);
  const 输入框 = useRef<HTMLTextAreaElement>(null);
  const 发送钮 = useRef<HTMLButtonElement>(null);
  const 贴底 = useRef(true);
  /** 程序自己正在落底：这期间的 scroll 事件不代表用户滑走，不拿来关跟随 */
  const 程序落底 = useRef(false);
  const 待刷新 = useRef<number | null>(null);
  /** 这块面板当前显示哪个会话；异步回来的历史不是它就丢掉，别把上一个会话的正文盖过来 */
  const 当前会话 = useRef(sessionId);

  const 读历史 = useCallback(async (id: string) => {
    try {
      const d = await api.session(id, 轮数);
      if (id !== 当前会话.current) return; // 拉取期间已经切走，结果作废
      set详情(d);
      set错误("");
    } catch (e) {
      if (id !== 当前会话.current) return;
      set错误((e as Error).message);
    }
  }, []);

  /**
   * 模型库与当前选择：和手机端方寸同一个数据源（GET /api/v1/models），
   * 选择以守护侧记录为准。
   * 守护重启的那几十秒里这两个接口会整片 502，早先只读一次就把清单永久空在那儿，
   * 所以这里读失败不算终局：留错误标记，界面会自己隔一会儿再试一次，也能手动重读。
   */
  const 拉库 = useCallback(async () => {
    set库读取中(true);
    try {
      const [c, 选] = await Promise.all([api.catalog(), api.modelSelection()]);
      set库(c);
      set选择(库里有(c, 选));
      set库错("");
    } catch (e) {
      set库错((e as Error).message);
    } finally {
      set库读取中(false);
    }
  }, []);

  useEffect(() => {
    void 拉库();
  }, [拉库]);

  // 清单没拿到就每 8 秒补一次（守护重启完自动接上），拿到后彻底停下
  useEffect(() => {
    if (库 || !库错) return;
    const 钟 = window.setInterval(() => void 拉库(), 8000);
    return () => window.clearInterval(钟);
  }, [库, 库错, 拉库]);

  // 点空白处收起菜单
  useEffect(() => {
    if (!菜单) return;
    const 关 = (e: MouseEvent) => {
      if (!(e.target as HTMLElement).closest(".选模型")) set菜单(null);
    };
    document.addEventListener("mousedown", 关);
    return () => document.removeEventListener("mousedown", 关);
  }, [菜单]);

  // 节流刷新：流式期间事件密集，最多 600ms 重读一次（后端是唯一真相源）
  const 安排刷新 = useCallback(() => {
    if (待刷新.current !== null) return;
    待刷新.current = window.setTimeout(() => {
      待刷新.current = null;
      if (sessionId) 读历史(sessionId);
    }, 600);
  }, [sessionId, 读历史]);

  useEffect(() => {
    // 先落定"当前是哪个会话"：正在飞的旧请求和新排的节流刷新都会因此作废
    当前会话.current = sessionId;
    if (待刷新.current !== null) {
      window.clearTimeout(待刷新.current);
      待刷新.current = null;
    }
    if (!sessionId) {
      set详情(null);
      return;
    }
    set详情(null);
    set错误("");
    读历史(sessionId);
  }, [sessionId, 读历史]);

  // 切会话时补一次真实状态：手机上正跑着的会话点进来，按钮就该是「停止」；
  // SSE 只在状态变化时推，不重放历史状态，之后靠流事件 + 断线重连补快照，不再每 8 秒轮询。
  const 对表 = useCallback(async () => {
    if (!sessionId) return;
    try {
      const 们 = await api.chatSnapshot();
      const 我 = 们.find((s) => s.sessionId === sessionId);
      set在跑(!!我 && (我.status === "busy" || 我.status === "retry"));
    } catch {
      /* 取不到就沿用事件流判断 */
    }
  }, [sessionId]);

  useEffect(() => {
    set在跑(false);
    if (!sessionId) return;
    void 对表();
  }, [sessionId, 对表]);

  useEffect(() => {
    if (!sessionId) return;
    let 销毁 = false;
    let 重试 = 1000;
    let 钟: number | undefined;
    let 断开: (() => void) | undefined;
    const 连 = () => {
      if (销毁) return;
      断开 = openSse(
        "/api/v1/chat/events",
        ({ data }) => {
          try {
            const ev = JSON.parse(data);
            if (ev.sessionId && ev.sessionId !== sessionId) return;
            if (ev.type === "status") set在跑(ev.status === "busy" || ev.status === "retry");
            安排刷新();
          } catch {
            /* 非 JSON 心跳之类，忽略 */
          }
        },
        (msg) => {
          if (销毁) return;
          set错误(`事件流断开：${msg}`);
          if (钟 === undefined) {
            钟 = window.setTimeout(() => {
              钟 = undefined;
              连();
            }, 重试);
            重试 = Math.min(重试 * 2, 4000);
          }
        },
        () => {
          重试 = 1000;
          set错误((前) => (前.startsWith("事件流断开") ? "" : 前));
          // 断线期间可能错过事件，重连成功补拉一次当前会话状态与历史。
          void 对表();
          void 读历史(sessionId);
        },
      );
    };
    连();
    return () => {
      销毁 = true;
      if (钟 !== undefined) window.clearTimeout(钟);
      断开?.();
    };
  }, [sessionId, 安排刷新, 读历史, 对表]);

  /**
   * 自动跟随：口径跟手机端一致——贴底锁存开着才跟，用户把内容滑离底部就关，滑回底部又开。
   * 落底要落两次：第一次先到底，隔一帧再补一次，接住这期间又长出来的正文/代码块。
   * 程序化落底自己会触发 scroll，用 程序落底 把它和自己的「用户滑走了」判断分开。
   */
  const 落底 = useCallback(() => {
    const el = 滚动容器.current;
    if (!el || !贴底.current) return;
    程序落底.current = true;
    el.scrollTop = el.scrollHeight;
    requestAnimationFrame(() => {
      el.scrollTop = el.scrollHeight;
      requestAnimationFrame(() => {
        程序落底.current = false;
      });
    });
  }, []);

  // 内容一变就落底：正文是分批来的，光靠 600ms 重读一次的时机兜不住
  useEffect(() => {
    const el = 滚动容器.current;
    if (!el) return;
    const 观 = new MutationObserver(() => 落底());
    观.observe(el, { childList: true, subtree: true, characterData: true });
    return () => 观.disconnect();
  }, [落底]);

  // 换会话落底要在绘制前完成（useLayoutEffect）：等 useEffect 跑完那一帧已经画在屏幕上了，
  // 用户先看到的就是列表最旧的那几条，再一闪跳到最新。
  useLayoutEffect(() => {
    落底();
  }, [详情, 落底]);

  // 换会话从底部开始读（绘制前就摆好，别先画在旧位置）
  useLayoutEffect(() => {
    贴底.current = true;
    const el = 滚动容器.current;
    if (el) el.scrollTop = el.scrollHeight;
  }, [sessionId]);

  /** 输入框随内容长高，到上限后自己滚。 */
  const 调高 = () => {
    const el = 输入框.current;
    if (!el) return;
    el.style.height = "auto";
    el.style.height = Math.min(el.scrollHeight, 158) + "px";
  };

  useEffect(调高, [草稿]);

  const 换模型 = async (provider: string, model: string) => {
    const 新 = { provider, model };
    set选择(新);
    set菜单(null);
    try {
      await api.setModel(新);
    } catch (e) {
      set错误(`模型没能记到守护侧：${(e as Error).message}`);
    }
  };

  const 发送 = async () => {
    const 文本 = 草稿.trim();
    if (!文本 || 发送中 || 在跑) return;
    set发送中(true);
    set错误("");
    try {
      const env = await api.prompt({
        text: 文本,
        sessionId: sessionId ?? undefined,
        provider: 生效?.provider,
        model: 生效?.model,
        agent: 模式,
      });
      set草稿("");
      贴底.current = true;
      // 发出去的一瞬间按键轻轻弹一下：提交有了手感冒
      if (!window.matchMedia("(prefers-reduced-motion: reduce)").matches) {
        发送钮.current?.animate(
          [
            { transform: "scale(0.86)" },
            { transform: "scale(1.06)", offset: 0.55 },
            { transform: "scale(1)" },
          ],
          { duration: 320, easing: "cubic-bezier(0.23, 1, 0.32, 1)" },
        );
      }
      const 新id = env.data?.sessionId;
      if (!sessionId && 新id) {
        // 新会话：id 由后端生成，回传给上层再进入正常历史/事件流
        onCreated?.(新id);
      } else if (sessionId) {
        await 读历史(sessionId);
      }
    } catch (e) {
      set错误((e as Error).message);
    } finally {
      set发送中(false);
    }
  };

  /** 停止本轮：走守护的 abort，轮次随事件流 session.idle 收尾。 */
  const 停止 = async () => {
    if (!sessionId || 停止中) return;
    set停止中(true);
    try {
      await api.abort(sessionId);
    } catch (e) {
      set错误(`停止失败：${(e as Error).message}`);
    } finally {
      set停止中(false);
    }
  };

  const 空会话 = !sessionId;

  // ---- 新到的一条：只在同一个会话里长出新尾巴时给一次入场动画 ----
  const 块们 = useMemo(() => (详情 ? 分块(详情.messages) : []), [详情]);
  const [新尾, set新尾] = useState(-1);
  const 旧块 = useRef<{ 会话: string | null; 数: number }>({ 会话: null, 数: 0 });
  useLayoutEffect(() => {
    const 同会话 = 旧块.current.会话 === sessionId;
    set新尾(同会话 && 块们.length > 旧块.current.数 ? 块们.length - 1 : -1);
    旧块.current = { 会话: sessionId, 数: 块们.length };
  }, [块们, sessionId]);

  // 菜单分组与默认值全程跟模型库走：本地选择有效就用它，否则库里的默认，再否则第一个可用
  const 选项 = 库 ? 可用分组(库) : [];
  const 生效: 模型选择 | null =
    库里有(库, 选择) ??
    库里有(库, 库?.默认 ?? null) ??
    (选项[0] ? { provider: 选项[0].组.id, model: 选项[0].模型[0].id } : null);

  const 组 = 生效 ? 选项.find((x) => x.组.id === 生效.provider) : undefined;
  const 当前模型 = 组?.模型.find((m) => m.id === 生效?.model);
  const 模型名 = 当前模型?.name ?? "默认模型";

  return (
    <div className="聊天">
      <div
        className="消息区"
        ref={滚动容器}
        onScroll={(e) => {
          if (程序落底.current) return;
          const el = e.currentTarget;
          贴底.current = el.scrollHeight - el.scrollTop - el.clientHeight < 60;
        }}
      >
        {空会话 ? (
          <div className="空态" style={{ height: "100%" }}>
            <span>新会话</span>
            <span>发出第一条消息后自动创建</span>
          </div>
        ) : (
          <>
            {块们.map((块, i) =>
              "过程" in 块 ? (
                <过程块
                  key={i}
                  行们={块.过程}
                  在跑={在跑 && i === 块们.length - 1}
                />
              ) : (
                <条 key={i} 消息={块.单条} 新={i === 新尾} onOpenFile={onOpenFile} />
              ),
            )}
            {在跑 && <div className="在跑">生成中…</div>}
          </>
        )}
      </div>

      {错误 && <div className="错误">{错误}</div>}

      <div className="输入区">
        <div className="编辑框">
          <textarea
            ref={输入框}
            rows={1}
            value={草稿}
            placeholder="问点什么…（Enter 发送，Shift+Enter 换行）"
            onChange={(e) => set草稿(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Enter" && !e.shiftKey && !e.nativeEvent.isComposing) {
                e.preventDefault();
                发送();
              }
            }}
          />

          <div className="工具行">
            <div className="左件">
              <div className="选模型">
                <button
                  className="芯片"
                  onClick={() => {
                    const 开 = 菜单 !== "模型";
                    set菜单(开 ? "模型" : null);
                    // 清单是空的就顺带补一次：多半是应用刚起来时守护还在重启
                    if (开 && !库) void 拉库();
                  }}
                  title={`当前模型：${模型名}`}
                >
                  <span className="名字">{模型名}</span>
                  <span className="箭头">▾</span>
                </button>

                {菜单 === "模型" && (
                  <div className="菜单">
                    {选项.length === 0 && (
                      <button
                        className="菜单项"
                        onClick={() => void 拉库()}
                        disabled={库读取中}
                      >
                        <span className="项名">
                          {库读取中
                            ? "正在读模型清单…"
                            : `读不到模型清单${库错 ? `（${库错}）` : ""}，点这里重试`}
                        </span>
                      </button>
                    )}
                    {选项.map(({ 组: g, 模型 }) => (
                      <div key={g.id}>
                        <div className="菜单组">{g.name}</div>
                        {模型.map((m) => {
                          const 选中 =
                            生效?.provider === g.id && 生效?.model === m.id;
                          return (
                            <button
                              key={g.id + m.id}
                              className={选中 ? "菜单项 选中" : "菜单项"}
                              onClick={() => 换模型(g.id, m.id)}
                            >
                              <span className="项名">{m.name}</span>
                              {选中 && <span className="项注">✓</span>}
                            </button>
                          );
                        })}
                      </div>
                    ))}
                  </div>
                )}
              </div>

              <div className="选模型">
                <button
                  className="芯片"
                  onClick={() => set菜单(菜单 === "模式" ? null : "模式")}
                  title={模式说明[模式]}
                >
                  <span className="名字">{模式 === "build" ? "Build" : "Plan"}</span>
                  <span className="箭头">▾</span>
                </button>

                {菜单 === "模式" && (
                  <div className="菜单" style={{ width: 200 }}>
                    {(["build", "plan"] as 模式[]).map((m) => (
                      <button
                        key={m}
                        className={m === 模式 ? "菜单项 选中" : "菜单项"}
                        onClick={() => {
                          set模式(m);
                          localStorage.setItem("fangcun-agent", m);
                          set菜单(null);
                        }}
                      >
                        <span className="项名">{m === "build" ? "Build" : "Plan"}</span>
                        <span className="项注">{模式说明[m]}</span>
                        {m === 模式 && <span className="项注">✓</span>}
                      </button>
                    ))}
                  </div>
                )}
              </div>
            </div>

            {在跑 ? (
              <button
                className="发送 停"
                onClick={停止}
                disabled={停止中}
                title={停止中 ? "正在停止…" : "停止生成"}
              >
                <svg width="12" height="12" viewBox="0 0 24 24" aria-hidden="true">
                  <rect x="5" y="5" width="14" height="14" rx="2.5" fill="currentColor" />
                </svg>
              </button>
            ) : (
              <button
                ref={发送钮}
                className="发送"
                disabled={发送中 || !草稿.trim()}
                onClick={发送}
                title="发送（Enter）"
              >
                <svg width="15" height="15" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                  <path
                    d="M12 19V5M12 5l-6 6M12 5l6 6"
                    stroke="currentColor"
                    strokeWidth="1.9"
                    strokeLinecap="round"
                    strokeLinejoin="round"
                  />
                </svg>
              </button>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}

/** 递归取出代码块里的纯文本：高亮之后还是一棵 span 树。 */
function 取文(节点: ReactNode): string {
  if (节点 == null || typeof 节点 === "boolean") return "";
  if (typeof 节点 === "string" || typeof 节点 === "number") return String(节点);
  if (Array.isArray(节点)) return 节点.map(取文).join("");
  if (isValidElement<{ children?: ReactNode }>(节点)) return 取文(节点.props.children);
  return "";
}

/** 优先用剪贴板 API；Tauri 的 webview 里拿不到权限时退回 execCommand。 */
async function 复制文本(文: string) {
  try {
    await navigator.clipboard.writeText(文);
    return true;
  } catch {
    const 框 = document.createElement("textarea");
    框.value = 文;
    框.style.position = "fixed";
    框.style.top = "-9999px";
    document.body.appendChild(框);
    框.select();
    let 好 = false;
    try {
      好 = document.execCommand("copy");
    } catch {
      好 = false;
    }
    框.remove();
    return 好;
  }
}

/** 块级代码：右上角挂一个小的复制按钮。 */
function 代码块({ children, ...rest }: ComponentProps<"pre">) {
  const [已复制, 设已复制] = useState(false);
  const 计时 = useRef<number | undefined>(undefined);
  useEffect(() => () => window.clearTimeout(计时.current), []);
  const 点复制 = async () => {
    const 好 = await 复制文本(取文(children).replace(/\n$/, ""));
    if (!好) return;
    设已复制(true);
    window.clearTimeout(计时.current);
    计时.current = window.setTimeout(() => 设已复制(false), 1400);
  };
  return (
    <div className="代码块">
      <button
        type="button"
        className="复制码"
        title="复制代码"
        aria-label="复制代码"
        onClick={点复制}
      >
        {已复制 ? "已复制" : "复制"}
      </button>
      <pre {...rest}>{children}</pre>
    </div>
  );
}

const 条 = memo(
  function 条({
    消息,
    onOpenFile,
    新,
  }: {
    消息: Message;
    onOpenFile?: (path: string) => void;
    /** 刚到达：给一次入场动画 */
    新?: boolean;
  }) {
    const 角色 = 消息.role;
    const 入 = 新 ? " 入" : "";
    if (角色 === "user") {
      return (
        <div className={"条 user" + 入}>
          <div className="气泡">{消息.text}</div>
        </div>
      );
    }
    if (角色 === "tool" || 角色 === "system") {
      return <div className={`条 ${角色}${入}`}>{消息.text}</div>;
    }
    return (
      <div className={"条 assistant" + 入}>
        <ReactMarkdown
          remarkPlugins={[remarkGfm]}
          rehypePlugins={[rehypeHighlight]}
          components={{
            pre: ({ node: _块, ...p }) => <代码块 {...p} />,
            a: ({ node: _n, ...p }) => {
              const 目标 = p.href ?? "";
              if (onOpenFile && 像文件(目标)) {
                return (
                  <a
                    href={目标}
                    onClick={(e) => {
                      e.preventDefault();
                      onOpenFile(目标);
                    }}
                  >
                    {p.children}
                  </a>
                );
              }
              return <a {...p} target="_blank" rel="noreferrer" />;
            },
            code: ({ node: _节点, className, children, ...rest }) => {
              const 文 = String(children ?? "").trim();
              // 块级代码带语言 class，不参与链接；行内路径才可点
              if (!className && onOpenFile && 像文件(文)) {
                return (
                  <button
                    type="button"
                    className="文件链"
                    title={`在代码面板打开 ${文}`}
                    onClick={() => onOpenFile(文)}
                  >
                    {children}
                  </button>
                );
              }
              return (
                <code className={className} {...rest}>
                  {children}
                </code>
              );
            },
          }}
        >
          {消息.text}
        </ReactMarkdown>
      </div>
    );
  },
  (前, 后) =>
    前.新 === 后.新 &&
    前.onOpenFile === 后.onOpenFile &&
    前.消息.role === 后.消息.role &&
    前.消息.text === 后.消息.text,
);
