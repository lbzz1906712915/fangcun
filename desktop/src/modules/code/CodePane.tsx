import { type ReactNode, useCallback, useEffect, useRef, useState } from "react";
import ReactMarkdown from "react-markdown";
import remarkGfm from "remark-gfm";
import rehypeHighlight from "rehype-highlight";
import { EditorView, basicSetup } from "codemirror";
import { HighlightStyle, syntaxHighlighting } from "@codemirror/language";
import { tags as 语法 } from "@lezer/highlight";
import { Compartment, EditorState } from "@codemirror/state";
import { keymap } from "@codemirror/view";
import { javascript } from "@codemirror/lang-javascript";
import { python } from "@codemirror/lang-python";
import { rust } from "@codemirror/lang-rust";
import { json } from "@codemirror/lang-json";
import { css } from "@codemirror/lang-css";
import { html } from "@codemirror/lang-html";
import { markdown } from "@codemirror/lang-markdown";
import { java } from "@codemirror/lang-java";
import { cpp } from "@codemirror/lang-cpp";
import { go } from "@codemirror/lang-go";
import { xml } from "@codemirror/lang-xml";
import { sql } from "@codemirror/lang-sql";
import { yaml } from "@codemirror/lang-yaml";
import { php } from "@codemirror/lang-php";
import { StreamLanguage } from "@codemirror/language";
import {
  kotlin,
  csharp,
  scala,
  dart,
  objectiveC,
} from "@codemirror/legacy-modes/mode/clike";
import { shell } from "@codemirror/legacy-modes/mode/shell";
import { toml } from "@codemirror/legacy-modes/mode/toml";
import { properties } from "@codemirror/legacy-modes/mode/properties";
import { dockerFile } from "@codemirror/legacy-modes/mode/dockerfile";
import { ruby } from "@codemirror/legacy-modes/mode/ruby";
import { perl } from "@codemirror/legacy-modes/mode/perl";
import { lua } from "@codemirror/legacy-modes/mode/lua";
import { powerShell } from "@codemirror/legacy-modes/mode/powershell";
import { api, type DirListing, type Entry, type FileContent } from "../../lib/api";
import { 当前色板, type 色板 } from "../../theme/pierre";
import 方寸标 from "../../components/方寸标";

const 默认根 = "/Users/mac/Project";

/** 聊天里点文件路径时传进来的定位请求；序每点一次变一次，同一个文件也能再跳。 */
export type 定位请求 = { 路径: string; 序: number };

export default function CodePane({ 打开 }: { 打开?: 定位请求 | null }) {
  const [根, set根] = useState(默认根);
  const [子项, set子项] = useState<Record<string, Entry[]>>({});
  const [展开, set展开] = useState<Set<string>>(new Set());
  const [文件, set文件] = useState<FileContent | null>(null);
  const [选中, set选中] = useState<string>("");
  const [根信息, set根信息] = useState<DirListing | null>(null);
  const [错误, set错误] = useState("");
  const [载入中, set载入中] = useState(false);
  const [脏, set脏] = useState(false);
  /** 位图文件的预览地址（object URL）：文本文件为 null */
  const [图片, set图片] = useState<string | null>(null);
  const 图址 = useRef<string | null>(null);
  /** Markdown 文件切到渲染视图：编辑器留在下面不动，预览盖在上面。 */
  const [预览, set预览] = useState(false);
  const [预览稿, set预览稿] = useState("");
  const [存中, set存中] = useState(false);
  /** 编辑器把「取当前正文」挂进来，保存时不用把整篇文档往上抬成 state。 */
  const 取正文 = useRef<null | (() => string)>(null);

  /** 撤掉上一张图的 object URL：不撤会一直占着内存，换文件越多次越明显。 */
  const 清图 = useCallback(() => {
    if (图址.current) URL.revokeObjectURL(图址.current);
    图址.current = null;
    set图片(null);
  }, []);

  // 关面板会卸载整个组件：预览地址一起回收
  useEffect(() => () => {
    if (图址.current) URL.revokeObjectURL(图址.current);
  }, []);

  /** 目录子项缓存：展开过的不再请求，刷新时整体重取。 */
  const 缓存 = useRef<Record<string, Entry[]>>({});
  /** 候选项目根：第一次定位时探一次，之后复用。 */
  const 项目根缓存 = useRef<string[] | null>(null);

  const 取目录 = useCallback(async (path: string, 强制 = false) => {
    if (!强制 && 缓存.current[path]) return 缓存.current[path];
    const d = await api.list(path);
    缓存.current[path] = d.entries;
    set子项({ ...缓存.current });
    return d.entries;
  }, []);

  /** 换根：清空展开态与缓存，只加载新根。 */
  const 换根 = useCallback(async (path: string) => {
    set载入中(true);
    set错误("");
    set根(path);
    set展开(new Set());
    缓存.current = {};
    set子项({});
    set文件(null);
    set脏(false);
    set预览(false);
    清图();
    set选中("");
    try {
      const d = await api.list(path);
      缓存.current = { [path]: d.entries };
      set子项({ [path]: d.entries });
      set根信息(d);
    } catch (e) {
      set错误((e as Error).message);
    } finally {
      set载入中(false);
    }
  }, []);

  /** 刷新：重取已展开的每个目录，保留展开状态和正在看的文件。 */
  const 刷新 = useCallback(async () => {
    set错误("");
    try {
      const 路径们 = [根, ...展开];
      for (const p of 路径们) await 取目录(p, true);
    } catch (e) {
      set错误((e as Error).message);
    }
  }, [根, 展开, 取目录]);

  useEffect(() => {
    换根(默认根);
  }, [换根]);

  const 点目录 = async (path: string) => {
    set错误("");
    if (展开.has(path)) {
      const 下一 = new Set(展开);
      下一.delete(path);
      set展开(下一);
      return;
    }
    try {
      await 取目录(path);
      const 下一 = new Set(展开);
      下一.add(path);
      set展开(下一);
    } catch (e) {
      set错误((e as Error).message);
    }
  };

  /** 整篇写回后端：Cmd/Ctrl+S、切文件、换根、关面板都走这一条。 */
  const 保存 = async () => {
    const 取 = 取正文.current;
    const 路径 = 文件?.path;
    if (!取 || !路径) return true;
    const 内容 = 取();
    if (内容 === 文件?.text) {
      set脏(false);
      return true;
    }
    set存中(true);
    try {
      await api.write(路径, 内容);
      set文件((f) => (f && f.path === 路径 ? { ...f, text: 内容 } : f));
      set脏(false);
      set错误("");
      return true;
    } catch (e) {
      set错误(`保存失败：${(e as Error).message}`);
      return false;
    } finally {
      set存中(false);
    }
  };

  /** 有未保存改动就先写回，成功再走下一步（切文件、换根、关面板共用）。 */
  const 存后 = async (下一: () => void | Promise<void>) => {
    if (脏 && 文件) {
      const 成 = await 保存();
      if (!成) return;
    }
    await 下一();
  };

  // 关面板会卸载整个组件：走之前把未保存的改动写回去
  const 撤离存 = useRef<null | (() => Promise<boolean>)>(null);
  撤离存.current = 脏 && 文件 ? 保存 : null;
  useEffect(() => () => {
    void 撤离存.current?.();
  }, []);

  const 开文件 = async (path: string) => {
    // 切文件先把上一篇写回去；存不下就停在这儿，不能把改动扔了
    if (脏 && 文件 && 文件.path !== path) {
      const 成 = await 保存();
      if (!成) return;
    }
    set选中(path);
    set错误("");
    set载入中(true);
    set脏(false);
    set预览(false);
    清图();
    try {
      if (是位图(path)) {
        // 位图：走 raw 字节，直接给 <img>，不读文本
        const 团 = await api.bytes(path);
        const 址 = URL.createObjectURL(团);
        图址.current = 址;
        set图片(址);
        set文件({
          ok: true,
          path,
          name: path.split("/").pop() || path,
          kind: "image",
          size: 团.size,
          sizeText: "",
          text: "",
          truncated: false,
          shownBytes: 团.size,
          limit: 0,
        });
      } else {
        set文件(await api.content(path));
      }
    } catch (e) {
      set文件(null);
      set错误((e as Error).message);
    } finally {
      set载入中(false);
    }
  };

  /** 候选项目根（按试的顺序）：AI 根、agents、Project 下各工程，再下一层的嵌套工程。探一次记住。 */
  const 项目根们 = useCallback(async () => {
    if (项目根缓存.current) return 项目根缓存.current;
    const 一级: string[] = [];
    const 二级: string[] = [];
    const 跳过 = new Set(["node_modules", "__pycache__", "build", "dist", "target", "out", ".git"]);
    try {
      const 顶层 = await api.list(`${默认根}/Project`);
      for (const e of 顶层.entries) {
        if (!e.dir) continue;
        一级.push(e.path);
        try {
          const 子 = await api.list(e.path);
          for (const x of 子.entries) {
            if (!x.dir || x.name.startsWith(".") || 跳过.has(x.name)) continue;
            二级.push(x.path);
          }
        } catch {
          /* 读不动就不当候选 */
        }
      }
    } catch {
      /* 没有 Project 目录就只试 AI 根 */
    }
    // 顺序即优先级：AI 根最像「项目内相对路径」的基准，工程目录随后
    项目根缓存.current = Array.from(
      new Set([默认根, `${默认根}/agents`, ...一级, ...二级]),
    );
    return 项目根缓存.current;
  }, []);

  /** 路径 → 磁盘文件与它所在的项目根：绝对路径直接用，相对路径按项目根逐个试。 */
  const 定位 = useCallback(
    async (原: string) => {
      const 净 = (原 || "")
        .trim()
        .replace(/^file:\/\//, "")
        .replace(/[#?].*$/, "")
        .replace(/:\d+(-\d+)?$/, "");
      if (!净) return null;
      const 绝对 = 净.startsWith("~/") ? "/Users/mac" + 净.slice(1) : 净;
      const 根们 = await 项目根们();
      if (绝对.startsWith("/")) {
        const 命中根 =
          根们
            .filter((b) => 绝对.startsWith(b + "/"))
            .sort((a, b) => b.length - a.length)[0] ?? 默认根;
        try {
          await api.content(绝对, 1);
          return { 文件: 绝对, 根: 命中根 };
        } catch {
          return null;
        }
      }
      // 相对路径：当前面板的根优先，其余按项目根的既有顺序（AI 根 → Project 各工程）
      const 候选 = Array.from(new Set([根, ...根们]));
      for (const b of 候选) {
        const 文 = `${b}/${绝对}`.replace(/\/{2,}/g, "/");
        try {
          await api.content(文, 1);
          return { 文件: 文, 根: b };
        } catch {
          /* 这个基准下没有，换下一个 */
        }
      }
      return null;
    },
    [根, 项目根们],
  );

  /** 跳到某个文件：换根 → 逐级展开到文件所在目录 → 读内容。 */
  const 跳转 = useCallback(
    async (原: string) => {
      set错误("");
      const 命中 = await 定位(原);
      if (!命中) {
        set错误(`找不到这个文件：${原}`);
        return;
      }
      set载入中(true);
      try {
        if (命中.根 !== 根) await 换根(命中.根);
        const 段们 = 命中.文件.slice(命中.根.length).split("/").filter(Boolean).slice(0, -1);
        let 当前目录 = 命中.根;
        const 新展开 = new Set<string>();
        for (const 段 of 段们) {
          当前目录 += "/" + 段;
          await 取目录(当前目录);
          新展开.add(当前目录);
        }
        set展开(新展开);
        await 开文件(命中.文件);
      } catch (e) {
        set错误((e as Error).message);
      } finally {
        set载入中(false);
      }
    },
    [定位, 根, 换根, 取目录, 开文件],
  );

  const 上次序 = useRef(0);
  useEffect(() => {
    if (!打开?.路径 || 打开.序 === 上次序.current) return;
    上次序.current = 打开.序;
    跳转(打开.路径);
  }, [打开, 跳转]);

  const 根项们 = 子项[根] ?? [];

  return (
    <div className="代码">
      <aside className="树">
        <div className="树头">
          <div className="根签">
            {(根信息?.roots ?? []).map((r) => (
              <button
                key={r.path}
                className={r.path === 根 ? "选" : ""}
                onClick={() => 存后(() => 换根(r.path))}
                title={r.path}
              >
                {r.name}
              </button>
            ))}
          </div>
          {(脏 || 存中) && (
            <span
              className={存中 ? "脏点 存" : "脏点"}
              title={存中 ? "保存中…" : "未保存（⌘S / Ctrl+S 保存）"}
            />
          )}
          <button className="刷新" onClick={刷新} title="重新读取已展开的目录">
            ⟳
          </button>
        </div>

        <div className="树体">
          <树层
            项们={根项们}
            深={0}
            子项={子项}
            展开={展开}
            选中={选中}
            点目录={点目录}
            开文件={开文件}
          />
          {根项们.length === 0 && !载入中 && <div className="树空">空目录</div>}
          {载入中 && <div className="树空">读取中…</div>}
        </div>
      </aside>

      <section className="阅读">
        {错误 && <div className="错误">{错误}</div>}

        {文件 ? (
          文件.kind === "image" && 图片 ? (
            <div className="图区">
              <img src={图片} alt={文件.name} draggable={false} />
              <div className="图注">
                {文件.name} · {尺寸文(文件.size)}
              </div>
            </div>
          ) : 文件.kind === "docx" ? (
            // Word：守护把 .docx 摊成自洽 HTML，iframe 里关掉脚本单独排版，不污染编辑器样式
            <div className="文档区">
              <iframe
                className="文档帧"
                title={文件.name}
                srcDoc={文件.html ?? ""}
                sandbox=""
              />
            </div>
          ) : 文本类(文件.kind) ? (
            <div className="码区">
              <源码
                文本={文件.text}
                名={文件.name}
                路径={文件.path}
                取={取正文}
                改={() => set脏(true)}
                存={保存}
              />
              {是MD(文件.name) && (
                <button
                  className="预览钮"
                  onClick={() => {
                    // 切成预览前先把编辑器里的当前正文取出来，改过也能看到最新的
                    if (!预览) set预览稿(取正文.current?.() ?? 文件.text);
                    set预览(!预览);
                  }}
                >
                  {预览 ? "源码" : "预览"}
                </button>
              )}
              {预览 && (
                <div className="md预览">
                  <div className="条 assistant">
                    <ReactMarkdown remarkPlugins={[remarkGfm]} rehypePlugins={[rehypeHighlight]}>
                      {预览稿}
                    </ReactMarkdown>
                  </div>
                </div>
              )}
            </div>
          ) : (
            <div className="空态">这种文件不预览（{文件.kind}）</div>
          )
        ) : (
          <div className="空态 空标">
            <方寸标 size={54} />
          </div>
        )}
      </section>
    </div>
  );
}

/** 树的一层：目录渲染成「一行 + 可折叠子树」，文件就是一行。 */
type 层参 = {
  项们: Entry[];
  深: number;
  子项: Record<string, Entry[]>;
  展开: Set<string>;
  选中: string;
  点目录: (path: string) => void;
  开文件: (path: string) => void;
};

function 树层({ 项们, 深, 子项, 展开, 选中, 点目录, 开文件 }: 层参) {
  return (
    <>
      {项们.map((e) =>
        e.dir ? (
          <目录枝
            key={e.path}
            项={e}
            深={深}
            子项={子项}
            展开={展开}
            选中={选中}
            点目录={点目录}
            开文件={开文件}
          />
        ) : (
          <文件行 key={e.path} 项={e} 深={深} 选中={选中} 开文件={开文件} />
        ),
      )}
    </>
  );
}

function 目录枝({
  项,
  深,
  子项,
  展开,
  选中,
  点目录,
  开文件,
}: {
  项: Entry;
  深: number;
  子项: Record<string, Entry[]>;
  展开: Set<string>;
  选中: string;
  点目录: (path: string) => void;
  开文件: (path: string) => void;
}) {
  const 开 = 展开.has(项.path);
  return (
    <>
      <button
        className="行 目录"
        // 缩进封顶：再深的目录也不再往里挤，名字始终留在可视区里
        style={{ paddingLeft: 8 + Math.min(深, 8) * 12 }}
        onClick={() => 点目录(项.path)}
        title={项.path}
      >
        <Chevron 开={开} />
        <文件图标 名={项.name} 目录 />
        <span className="名">{项.name}</span>
      </button>
      <枝体 开={开 && 子项[项.path] !== undefined}>
        <树层
          项们={子项[项.path] ?? []}
          深={深 + 1}
          子项={子项}
          展开={展开}
          选中={选中}
          点目录={点目录}
          开文件={开文件}
        />
      </枝体>
    </>
  );
}

function 文件行({
  项,
  深,
  选中,
  开文件,
}: {
  项: Entry;
  深: number;
  选中: string;
  开文件: (path: string) => void;
}) {
  return (
    <button
      className={"行" + (项.path === 选中 ? " 选中" : "")}
      style={{ paddingLeft: 8 + Math.min(深, 8) * 12 }}
      onClick={() => 开文件(项.path)}
      title={项.path}
    >
      <span className="占位" />
      <文件图标 名={项.name} 目录={false} />
      <span className="名">{项.name}</span>
      {项.sizeText && <span className="尺寸">{项.sizeText}</span>}
    </button>
  );
}

/**
 * 子树的折叠壳：0fr→1fr 做高度过渡，收起来也留在 DOM 里。
 * 刚展开时先按收起渲染一帧、下一帧再置「开」，否则首次展开没有起点，会直接跳出来。
 */
function 枝体({ 开, children }: { 开: boolean; children: ReactNode }) {
  const [张, set张] = useState(开);
  useEffect(() => {
    if (!开) {
      set张(false);
      return;
    }
    const 帧 = requestAnimationFrame(() => set张(true));
    return () => cancelAnimationFrame(帧);
  }, [开]);
  return (
    <div className={张 ? "枝体 开" : "枝体"}>
      <div className="枝内">{children}</div>
    </div>
  );
}

function Chevron({ 开 }: { 开: boolean }) {
  return (
    <svg
      className={开 ? "箭头 开" : "箭头"}
      width="10"
      height="10"
      viewBox="0 0 10 10"
      aria-hidden="true"
    >
      <path d="M3.2 1.4 6.8 5 3.2 8.6" fill="none" stroke="currentColor" strokeWidth="1.4" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}

/**
 * 目录图标：暗色＝深灰配黑、浅色＝浅灰配白，两个色块都吃 CSS 变量，换肤自动跟。
 * 文件图标另走 文件图标()，按扩展名分字形。
 */
function 夹图标() {
  return (
    <svg className="图标 夹" width="14" height="14" viewBox="0 0 16 16" aria-hidden="true">
      <path
        d="M1.5 4.6c0-.6.5-1.1 1.1-1.1h3.3l1.4 1.6h6.1c.6 0 1.1.5 1.1 1.1v6.1c0 .6-.5 1.1-1.1 1.1H2.6c-.6 0-1.1-.5-1.1-1.1V4.6Z"
        fill="var(--夹-身)"
        stroke="var(--夹-边)"
        strokeWidth=".7"
        strokeLinejoin="round"
      />
      <path
        d="M1.5 6.4V4.6c0-.6.5-1.1 1.1-1.1h3.3l1.4 1.6h6.1c.6 0 1.1.5 1.1 1.1v.2H1.5Z"
        fill="var(--夹-盖)"
      />
    </svg>
  );
}

/** 文本类才有编辑器；位图另走 <img> 预览。 */
function 文本类(kind: string) {
  return kind === "text" || kind === "html";
}

/** 能直接交给 <img> 的位图。SVG 不进这里：它是文本，留给编辑器改。 */
const 位图后缀 = /^(png|jpe?g|gif|webp|ico|bmp|avif)$/i;

function 是位图(path: string) {
  return 位图后缀.test(path.split(".").pop() || "");
}

/** 字节数写成人话：预览图注只用到这一档。 */
function 尺寸文(n: number) {
  if (!n) return "";
  const 单 = ["B", "KB", "MB", "GB"];
  let 值 = n;
  let i = 0;
  while (值 >= 1024 && i < 单.length - 1) {
    值 /= 1024;
    i++;
  }
  return `${值 < 10 && i > 0 ? 值.toFixed(1) : Math.round(值)} ${单[i]}`;
}

/** Markdown 才有「预览」这个视图，其余文件只能看源码。 */
function 是MD(名: string) {
  return /^(md|markdown|mdx)$/i.test(名.split(".").pop() || "");
}

/** 按扩展名分family，只认常见的；认不出就走通用文档。 */
type 文件类 = "码" | "样式" | "数据" | "文档" | "图片" | "其他";

function 文件类(名: string): 文件类 {
  const 尾 = (名.split(".").pop() || "").toLowerCase();
  if (!名.includes(".")) return "其他";
  if (
    /^(ts|tsx|js|jsx|mjs|cjs|py|rs|go|java|kt|kts|swift|c|h|m|mm|cc|cpp|hpp|cs|rb|php|sh|bash|zsh|lua|sql|vue|svelte|dart|scala|gradle)$/.test(
      尾,
    )
  )
    return "码";
  if (/^(css|scss|sass|less|styl)$/.test(尾)) return "样式";
  if (/^(json|jsonc|yaml|yml|toml|ini|conf|env|xml|plist|csv|lock)$/.test(尾)) return "数据";
  if (/^(md|mdx|txt|rst|log)$/.test(尾)) return "文档";
  if (/^(png|jpg|jpeg|gif|svg|webp|ico|bmp|avif|tiff)$/.test(尾)) return "图片";
  return "其他";
}

function 码图标() {
  return (
    <svg className="图标 码" width="14" height="14" viewBox="0 0 16 16" aria-hidden="true">
      <path
        d="M6.2 3.8 2.6 8l3.6 4.2M9.8 3.8 13.4 8l-3.6 4.2"
        fill="none"
        stroke="currentColor"
        strokeWidth="1.35"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

function 样式图标() {
  return (
    <svg className="图标 样式" width="14" height="14" viewBox="0 0 16 16" aria-hidden="true">
      <path
        d="M6.6 2.6 5.2 13.4M11 2.6 9.6 13.4M2.8 5.8h10.4M2.2 10.2h10.4"
        fill="none"
        stroke="currentColor"
        strokeWidth="1.25"
        strokeLinecap="round"
      />
    </svg>
  );
}

function 数据图标() {
  return (
    <svg className="图标 数据" width="14" height="14" viewBox="0 0 16 16" aria-hidden="true">
      <path
        d="M6.1 3.1c-1.3 0-1.7.8-1.7 1.7v1.3c0 .8-.4 1.4-1.2 1.9.8.5 1.2 1.1 1.2 1.9v1.3c0 .9.4 1.7 1.7 1.7M9.9 3.1c1.3 0 1.7.8 1.7 1.7v1.3c0 .8.4 1.4 1.2 1.9-.8.5-1.2 1.1-1.2 1.9v1.3c0 .9-.4 1.7-1.7 1.7"
        fill="none"
        stroke="currentColor"
        strokeWidth="1.25"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

function 图片图标() {
  return (
    <svg className="图标 图片" width="14" height="14" viewBox="0 0 16 16" aria-hidden="true">
      <rect
        x="2"
        y="3.4"
        width="12"
        height="9.2"
        rx="1.6"
        fill="none"
        stroke="currentColor"
        strokeWidth="1.25"
      />
      <circle cx="5.9" cy="6.6" r="1.1" fill="currentColor" />
      <path
        d="M3.2 11.6 6.6 8.6l2.1 1.9 1.7-1.5 2.6 2.6"
        fill="none"
        stroke="currentColor"
        strokeWidth="1.25"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

function 文档图标() {
  return (
    <svg className="图标" width="14" height="14" viewBox="0 0 16 16" aria-hidden="true">
      <path
        d="M3.8 2.2h4.9l3.5 3.5v8.1c0 .6-.5 1.1-1.1 1.1H3.8c-.6 0-1.1-.5-1.1-1.1V3.3c0-.6.5-1.1 1.1-1.1Z"
        fill="none"
        stroke="currentColor"
        strokeWidth="1.15"
        strokeLinejoin="round"
      />
      <path
        d="M8.6 2.4v3.4h3.4M5.2 9h5M5.2 11.4h3.4"
        fill="none"
        stroke="currentColor"
        strokeWidth="1.15"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

/** 目录走夹图标，文件按格式给不同字形和配色。 */
function 文件图标({ 名, 目录 }: { 名: string; 目录: boolean }) {
  if (目录) return <夹图标 />;
  switch (文件类(名)) {
    case "码":
      return <码图标 />;
    case "样式":
      return <样式图标 />;
    case "数据":
      return <数据图标 />;
    case "图片":
      return <图片图标 />;
    default:
      return <文档图标 />;
  }
}

/** CodeMirror 外观 + 语法色：取 OpenCode 桌面端 pierre 主题，深浅跟随系统。 */
function 编辑器扩展(板: 色板) {
  const 外观 = EditorView.theme(
    {
      "&": {
        height: "100%",
        color: 板.正文,
        backgroundColor: 板.背景,
      },
      ".cm-content": { caretColor: 板.光标 },
      ".cm-cursor, .cm-dropCursor": { borderLeftColor: 板.光标 },
      ".cm-selectionBackground, ::selection": { backgroundColor: 板.选区 },
      ".cm-activeLine": { backgroundColor: 板.行高亮 },
      ".cm-gutters": {
        backgroundColor: 板.背景,
        color: 板.行号,
        border: "none",
        borderRight: `1px solid ${板.线}`,
      },
      ".cm-activeLineGutter": {
        backgroundColor: 板.行高亮,
        color: 板.行号亮,
      },
      ".cm-lineNumbers .cm-gutterElement": { padding: "0 8px 0 12px" },
      ".cm-foldGutter .cm-gutterElement": { color: 板.行号 },
      ".cm-selectionMatch": { backgroundColor: 板.行高亮 },
      ".cm-tooltip": {
        backgroundColor: 板.暗 ? "#171717" : "#ffffff",
        border: `1px solid ${板.线}`,
        color: 板.正文,
      },
    },
    { dark: 板.暗 },
  );

  const 染色 = HighlightStyle.define([
    { tag: [语法.comment, 语法.lineComment, 语法.blockComment, 语法.docComment], color: 板.注释 },
    { tag: [语法.keyword, 语法.controlKeyword, 语法.moduleKeyword, 语法.definitionKeyword], color: 板.关键字 },
    { tag: [语法.modifier, 语法.operatorKeyword, 语法.self, 语法.null, 语法.bool], color: 板.关键字 },
    { tag: [语法.string, 语法.special(语法.string), 语法.character], color: 板.字符串 },
    { tag: [语法.regexp], color: 板.字符串 },
    { tag: [语法.escape], color: 板.转义 },
    { tag: [语法.number, 语法.integer, 语法.float], color: 板.数字 },
    { tag: [语法.atom, 语法.literal, 语法.unit], color: 板.常量 },
    { tag: [语法.constant(语法.variableName), 语法.standard(语法.variableName)], color: 板.变量 },
    { tag: [语法.variableName, 语法.propertyName], color: 板.变量 },
    { tag: [语法.definition(语法.variableName)], color: 板.变量 },
    { tag: [语法.function(语法.variableName), 语法.function(语法.propertyName), 语法.macroName], color: 板.函数 },
    { tag: [语法.typeName, 语法.className, 语法.namespace, 语法.standard(语法.typeName)], color: 板.类型 },
    { tag: [语法.tagName, 语法.angleBracket], color: 板.标签 },
    { tag: [语法.attributeName], color: 板.属性 },
    { tag: [语法.punctuation, 语法.bracket, 语法.brace, 语法.squareBracket, 语法.paren], color: 板.标点 },
    { tag: [语法.operator], color: 板.运算 },
    { tag: [语法.meta, 语法.annotation], color: 板.函数 },
    { tag: [语法.invalid], color: 板.关键字 },
  ]);

  // 长行折行：窄窗口下不丢内容，也不出现横向滚动条
  return [外观, syntaxHighlighting(染色), EditorView.lineWrapping];
}

/** CodeMirror 6 编辑器：可改，Cmd/Ctrl+S 存盘；只有换文件才重建实例，主题走 Compartment 重配。 */
function 源码({
  文本,
  名,
  路径,
  取,
  改,
  存,
}: {
  文本: string;
  名: string;
  路径: string;
  /** 让外层随时取到当前正文（保存用） */
  取: { current: null | (() => string) };
  改: () => void;
  存: () => void | Promise<unknown>;
}) {
  const 容器 = useRef<HTMLDivElement>(null);
  const 视图 = useRef<EditorView | null>(null);
  const [板, set板] = useState<色板>(当前色板);
  const 主题位 = useRef(new Compartment()).current;
  const 最新 = useRef({ 改, 存 });
  最新.current = { 改, 存 };

  // 主题切换（含手动锁定的深浅）后重上色
  useEffect(() => {
    const 变 = () => set板(当前色板());
    变();
    window.addEventListener("fangcun-theme", 变);
    return () => window.removeEventListener("fangcun-theme", 变);
  }, []);

  useEffect(() => {
    if (!容器.current) return;
    const view = new EditorView({
      state: EditorState.create({
        doc: 文本,
        extensions: [
          basicSetup,
          语言插件(名),
          keymap.of([
            {
              key: "Mod-s",
              preventDefault: true,
              run: () => {
                void 最新.current.存();
                return true;
              },
            },
          ]),
          EditorView.updateListener.of((u) => {
            if (u.docChanged) 最新.current.改();
          }),
          主题位.of(编辑器扩展(板)),
        ],
      }),
      parent: 容器.current,
    });
    视图.current = view;
    取.current = () => view.state.doc.toString();
    return () => {
      取.current = null;
      视图.current = null;
      view.destroy();
    };
    // 只按文件身份重建；保存后正文变化不重建，光标/选区/撤销栈都留着。
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [路径, 名]);

  // 换肤：只重配主题，文档一个字都不动
  useEffect(() => {
    视图.current?.dispatch({ effects: 主题位.reconfigure(编辑器扩展(板)) });
  }, [板, 主题位]);

  return <div className="编辑器" ref={容器} />;
}

/** 这些后缀直接用旧模式表驱动，省一个官方包也不影响高亮质量。 */
const 旧模式: Record<string, Parameters<typeof StreamLanguage.define>[0]> = {
  sh: shell,
  bash: shell,
  zsh: shell,
  fish: shell,
  kt: kotlin,
  kts: kotlin,
  cs: csharp,
  scala: scala,
  dart: dart,
  m: objectiveC,
  mm: objectiveC,
  toml: toml,
  ini: properties,
  conf: properties,
  env: properties,
  rb: ruby,
  pl: perl,
  lua: lua,
  ps1: powerShell,
};

/**
 * 按文件名挑语法高亮：能上官方包的走官方包（带缩进/补全这类结构能力），
 * 剩下的常见后缀退到 legacy stream mode。认不出就不上色，纯文本照看。
 */
function 语言插件(名: string) {
  const 小 = 名.toLowerCase();
  if (小 === "dockerfile") return StreamLanguage.define(dockerFile);

  const 后缀 = 小.includes(".") ? 小.split(".").pop()! : "";
  switch (后缀) {
    case "ts":
      return javascript({ typescript: true });
    case "tsx":
      return javascript({ typescript: true, jsx: true });
    case "js":
    case "jsx":
    case "mjs":
    case "cjs":
      return javascript({ jsx: 后缀 === "jsx" });
    case "py":
    case "pyi":
      return python();
    case "rs":
      return rust();
    case "json":
    case "jsonl":
      return json();
    case "css":
    case "scss":
    case "less":
      return css();
    case "html":
    case "htm":
    case "vue":
    case "svelte":
      return html();
    case "xml":
    case "svg":
    case "plist":
      return xml();
    case "md":
    case "markdown":
    case "mdx":
      return markdown();
    case "java":
      return java();
    case "c":
    case "h":
    case "cc":
    case "cpp":
    case "hpp":
    case "cxx":
      return cpp();
    case "go":
      return go();
    case "sql":
      return sql();
    case "yml":
    case "yaml":
      return yaml();
    case "php":
      return php();
    default: {
      const 旧 = 旧模式[后缀];
      return 旧 ? StreamLanguage.define(旧) : [];
    }
  }
}
