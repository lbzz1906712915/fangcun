/**
 * 原生窗口启动排查用：把前端异常写进 ~/Project/.tmp/fangcun-diag.log。
 * 打包版没有 devtools，窗口里的报错只能靠这条通道带回文件系统。
 */
export function 报(msg: string): void {
  try {
    const 内核 = (window as unknown as { __TAURI_INTERNALS__?: { invoke?: Function } })
      .__TAURI_INTERNALS__;
    if (!内核?.invoke) return;
    void 内核.invoke("diag", { msg });
  } catch {
    /* 诊断自身不能影响主流程 */
  }
}

/** 挂全局兜底：启动即抛错、未捕获的 Promise 都记一笔。 */
export function 装诊断(): void {
  报(`boot ${location.href}`);
  window.addEventListener("error", (e) => {
    报(`error ${e.message} @ ${e.filename ?? ""}:${e.lineno ?? 0}`);
  });
  window.addEventListener("unhandledrejection", (e) => {
    const r = (e as PromiseRejectionEvent).reason as
      | { stack?: string; message?: string }
      | undefined;
    报(`reject ${String(r?.stack ?? r?.message ?? r)}`);
  });
}
