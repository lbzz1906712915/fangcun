import { BASE, DEVICE, 发请求, 原生, withDevice } from "./api";

export type SseEvent = { event: string; data: string };

/**
 * 手工解析 SSE：EventSource 不能带请求头，而方寸的事件流要 X-Android-ID。
 * 返回的函数用于主动断开。
 */
export function openSse(
  path: string,
  onEvent: (e: SseEvent) => void,
  onError?: (msg: string) => void,
): () => void {
  const controller = new AbortController();

  (async () => {
    try {
      const res = await 发请求(BASE + withDevice(path), {
        headers: {
          Accept: "text/event-stream",
          ...(原生() ? { "X-Android-ID": DEVICE } : {}),
        },
        signal: controller.signal,
        cache: "no-store",
      });
      if (!res.ok || !res.body) {
        throw new Error(`事件流连不上（HTTP ${res.status}）`);
      }

      const reader = res.body.getReader();
      const decoder = new TextDecoder();
      let buffer = "";

      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        buffer += decoder.decode(value, { stream: true });

        // 事件之间用空行分隔
        let cut = buffer.indexOf("\n\n");
        while (cut >= 0) {
          const block = buffer.slice(0, cut);
          buffer = buffer.slice(cut + 2);
          parseBlock(block, onEvent);
          cut = buffer.indexOf("\n\n");
        }
      }
    } catch (e) {
      if (controller.signal.aborted) return;
      onError?.((e as Error).message);
    }
  })();

  return () => controller.abort();
}

function parseBlock(block: string, onEvent: (e: SseEvent) => void) {
  let event = "message";
  const data: string[] = [];
  for (const line of block.split("\n")) {
    if (line.startsWith(":")) continue; // 心跳
    if (line.startsWith("event:")) event = line.slice(6).trim();
    else if (line.startsWith("data:")) data.push(line.slice(5).trimStart());
  }
  if (data.length) onEvent({ event, data: data.join("\n") });
}
