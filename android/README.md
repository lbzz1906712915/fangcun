# 守护 服务管理器

## 统一构建入口

APK 构建、打包和安装统一走 Guard 的普通 HTTP 接口 `POST /v1/android/build`（`http://127.0.0.1:8888`，仅本机回环可调），项目 ID 为 `service-manager`。该接口不进 MCP，不占模型上下文。

## 独立构建与安装

构建工具不依赖 AI 或 IDE，直接在终端运行：

```bash
./build-install-debug.sh
```

默认工具会构建并安装到已授权设备；仅构建请使用 `--no-install`。工具会：

- 自动使用 Temurin 17 Java
- 自动使用项目配置的 Android SDK
- 执行单元测试任务和 debug 构建
- 输出 `app/build/outputs/apk/debug/app-debug.apk`

构建并安装到所有已授权设备：

```bash
./build-install-debug.sh --install
```

安装到指定设备：

```bash
./build-install-debug.sh --install DEVICE_SERIAL
```

安装只覆盖 APK、校验安装结果，不会启动应用。

## 构建与装机规范

装机包一律 `isDebuggable = false`，理由、默认值位置与验收命令见开发文档「工程细则·设备与装机」；本节只留脚本用法。

- 日常：`./build-install-debug.sh`（或 `POST /v1/android/build`，body `{"project":"service-manager"}`）。
- 临时断点/布局检查：`./gradlew :app:assembleDebug -Pdebuggable=true`，用完立刻按默认参数重装。

## 热更模块与 R8 规范

- 底座 APK 开启 R8（`isMinifyEnabled = true`，规则在 `app/proguard-rules.pro`）；热更模块只做 `d8` 转 DEX，不跑 R8，类名方法名原样保留。
- 底座必须整组保留热更模块按名称调用的共享 ABI：`com.lbzz.guard.plugin.**`、`com.lbzz.guard.components.**`、`androidx.compose.**`、`androidx.activity.compose.**`、`kotlinx.coroutines.**`、`kotlin.**`，不要删减。
- 模块构建对共享依赖一律用 `compileOnly`，运行时从底座加载；模块里新引入底座已打包的第三方库或新共享包时，必须同步在 `app/proguard-rules.pro` 补 `-keep`，否则 R8 会把底座那份改名或裁掉，模块运行时报找不到类。
- 改完 keep 后构建，按 `app/build/outputs/mapping/debug/mapping.txt` 复核模块 DEX 引用的底座类没有被重命名，再装机验证。

## 状态显示约定

异步数据未返回前显示“读取中…”或加载动画，只有收到真实字段后才显示“开/关”“运行中/已停止”这类结论；接口失败与尚未加载分开显示。口径写在开发文档「组件库·草稿口径」。

可通过环境变量覆盖工具路径：

```bash
JAVA_HOME=/path/to/jdk ANDROID_HOME=/path/to/sdk ADB=/path/to/adb ./build-install-debug.sh
```

## 布局与平板适配规范

见开发文档「组件库·排布」（断点、列数、单列最大宽、交互等价一条不落），这里不再重复。

## 接口文档书写规范（2026-11-15 定，改文档页必须先看）

接口详情固定六段，顺序不许换：**① 调用地址 ② 入参格式 ③ 出参格式 ④ 调用示例 ⑤ 接口基本说明 ⑥ 调用情况**。

- 调用频率档位（冰点/过冷/微冷/微热/过热/沸点）跟标题走，放标题行右侧，正文里不再重复报一次。
- 调用地址只放路径与行尾一个小号「复制」，不要在地址下面再摆大色块按钮——那个位置归入参。
- 入参/出参/示例的字段契约全部来自两份 `openapi.yaml`（`openapi.yaml` 与 `toolplane/openapi.yaml`）：守护 `guard/api_doc_md.py` 把每条接口渲染成静态 Markdown（`~/AI/assets/api-docs/<模块>.md`），「开发文档」APP（`Project/fangcun/android/gallery`，包名 `com.lbzz.componentlibrary`）用通用文档组件 `DocArticle` 渲染，端上不解析、不另抄字段表；改字段说明只改规格或那份 md，**不用重装 App**。规格没登记的如实写"未登记，以实际返回为准"，不许编字段。
- 每条接口的「说明」段是规格原文照搬，所以 md 全是生成物：要改语义改 `openapi.yaml`，别手改 md（手改下次 sync 就没了）。
- 静态文件只放前五段；第六段「调用情况」（累计次数、近 7 天、最近一次、调用记录）会随调用变化，由 App 取 `GET /api/v1/api-docs` 在文末拼数据块，写进文件等于每次调用都要改磁盘。
- 取正文的接口是 `GET /api/v1/api-docs/md`：不带参数回模块清单，`module=` 回整篇，`method=`+`path=` 回单条。

## 工具页底座开发规范

### 定位

工具页只做**底座**：渲染并承载 Mac 网关注册的算法模块。APP 不实现任何算法逻辑、不内嵌 Python 运行时。新增算法 APP 端零代码改动。

### 模块来源与渲染

- 模块清单唯一来源是网关管理面（`/status` 的服务列表），字段：`id`、`name`、`port`、状态、启停操作、健康检查。
- 工具页按清单**动态生成卡片**；禁止在 APP 里硬编码服务名、端口或模块数量。清单里没有的卡片不允许存在。
- 未知新增字段忽略不报错，保证网关先扩展、APP 后适配。

### 算法执行位置

- 所有算法进程跑在 Mac 侧（独立解释器 + 仅回环 HTTP，指尖跟踪即此模式），APP 只把帧推给网关转发层，收结果。
- APP 不直连算法端口（算法端口只监听 127.0.0.1，也连不上）。

### 明确不做：APP 内嵌 Python

- 实测对比：当前 APK 5.3 MB；内嵌 Chaquopy（CPython + numpy + opencv-python，arm64 单架构）约增加 80–120 MB，体积翻 20 倍以上。
- 除体积外还有：opencv/onnxruntime 在 Android 轮子残缺、每个算法更新都要重新编译发版、算法与 APP 生命周期强耦合。
- 手机→Mac→回传的延迟问题不由"内嵌 Python"解决；若将来确需端侧推理，走原生方案（如 MediaPipe Hands，约 +10–15 MB），属独立立项，不改变底座定位。

### 新增算法流程（对照现状待改造）

1. 算法产物放 Mac 侧 `guard/modules/<id>/`，含清单（入口解释器或可执行文件、端口、健康检查路径、显示名）。
2. 网关扫描清单动态注册为服务（替代 `config.py` 的 `FIXED_SERVICES` 硬编码字典）。
3. APP 工具页自动出现该卡片。APP 不发版。

## 消息流渲染

口径见 `assets/Document/工程细则.md`「流式 Markdown 与聊天流」（切段、缓存实例、90ms 合批、250ms 判停、跟底、动画），这里不再重复。
参考实现：`components/.../MarkdownView.kt`（解析与块渲染）、`ui/feature/chat/ChatScreen.kt`（流式列表与滚动让位）。
