import React from "react";
import ReactDOM from "react-dom/client";
import "./theme/hljs.css";
import App from "./App";
import { 应用主题, 监听系统主题 } from "./lib/主题";
import { 应用字号, 应用代码字号 } from "./lib/字号";
import { 装诊断 } from "./lib/诊断";

装诊断();

// 先把主题落到 <html data-theme>，再渲染，避免第一帧闪成另一套配色
应用主题();
应用字号();
应用代码字号();
监听系统主题(() => {
  /* CSS 变量已跟着 data-theme 换，CodeMirror 自己监听 fangcun-theme */
});

ReactDOM.createRoot(document.getElementById("root") as HTMLElement).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>,
);
