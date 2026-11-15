# 功能清单（重写期间的对表基准）

规则：**只换界面层，不删功能**。下面每一项在新界面里都要有等价入口与行为。
2026-11-14：旧 `MainActivity.kt`、全部 View 页面、自定义 View 与 `res/layout/*.xml` 已删，
启动入口在 `.ui.GuardComposeActivity`（Compose 外壳 `ui/shell/GuardApp.kt`）；本表转为验收清单。

## 聊天（左页）
- 会话清单：默认打开最近会话、外部删除自检、只看最近三轮、加载更早翻页
- 输入框：草稿跟会话走、+ 号附件菜单（图片/文件）、附件 chip 条、引用文件按 Mac 绝对路径直挂
- 消息流：Markdown（含表格真渲染、列宽自适应、可横滑）、工作过程抽屉、工具行、思考行
- 提问卡片（permission/question）、停止本轮、模型切换（provider 分组 + 价格）、压缩水位

## 首页（右页）
- 守护卡：状态、启停、自愈放弃提示、日志入口
- 服务卡：按 `/status.servicesOrder` 渲染，端口不写死；启停/重启/日志/详情弹窗
- 设备卡：型号、连接方式、busy、调试入口；无线调试设置
- 核心坞：文件 / 定时任务 / 接口文档 / 股票
- 额度卡：TokenHub、DeepSeek、b.ai、OpenCode Go
- 余额/隧道卡、Mac 快照卡（进程清单、占用、关闭进程）
- 扩展（H5 工具）卡：清单、体积、下载离线、删除
- 首页卡片长按排序：抖动、跟手、开洞让位、跨栏、落盘、平板三栏

## 其它页面
- 文件页：列目录/快捷入口、文本与网页预览、图片预览、SVG、zip 内预览、重命名、删除（废纸篓）、下载到手机、多选分享/引用、上传
- 模型页：分组卡、开关、增删改、价格
- 实践页（Practice）
- 定时任务：清单、详情、启停、改时间、立即跑
- 接口文档：模块/路由、复制；详情按「调用地址 → 入参格式 → 出参格式 → 调用示例 → 接口基本说明 → 调用情况」六段（见 README「接口文档书写规范」），正文是守护生成的静态 md，端上不解析字段表
- 股票行情卡与详情
- 内置浏览器：地址栏、书签增删、首页、下载、cookie/localStorage 跨设备同步、暗色注入、系统默认浏览器（点链接直接进内置浏览页，返回退回原 App）
- 密钥库（vault）：清单、取值（会话令牌）、保存、删除、导入
- 扩展 H5 容器：离线包、全屏开关、相机桥、倾斜桥
- 番茄钟：开始/暂停/重置/跳过、前台服务、通知
- 脚本音频：录制/编辑/合成/试听
- 系统集成：分享到「AI·传到电脑」（SEND/SEND_MULTIPLE）、OPEN_FILE、APK 下载安装、相机推流（MJPEG）、本地缓存清扫
- 通用：页面栈与返回、下拉刷新、统一加载/空态、动态词典、错误如实文案、平板三栏（每页默认适配平板，见 README「布局与平板适配规范」）、装机包不许走调试解释器（isDebuggable=false，见 README「构建与装机规范」）

## 已完成的界面层变化
- 2026-11-15：文档页接口详情改成六段书写顺序，调用频率档位移到标题行右侧，地址行只留行尾小号「复制」；
  入参/出参/示例改由守护 `guard/api_spec.py` 解析两份 `openapi.yaml` 生成（`/api/v1/api-docs` 的 `spec` 键），App 只渲染。
- 2026-11-15：接口文档正文改为静态文件（`guard/api_doc_md.py` 生成 `Document/api-docs/<模块>.md`，`GET /api/v1/api-docs/md` 取用），
  端上删掉 `ApiSpec`/`parseSpec` 一律不解析规格；文档页与其余 md 大类统一走组件库 `DocArticle`（正文 + 可选标题行 + 文末数据块），
  「调用情况」由 `/api/v1/api-docs` 的用量数据拼成数据块，改文档内容不用重装 App。
- 2026-11-15：设置页「字体大小」从四档按钮改成连续滑条（`GuardSlider`，5% 取整，0.9–1.3）：
  拖动只更新预览百分比，松手才落盘并 `recreate()`，避免手势被重建打断。聆（music）同口径改了两组滑条。
- 2026-11-15：卡片「检查更新」简化成一行——左边「版本」、右边版本号，整张卡点一下就检查；结果不再写在卡片里，
  改由屏幕下侧提示条弹一句（新增共享组件 `GuardNoticeHost` + `rememberGuardNotice()`，已登记并发画廊样品；
  聆复用 `AppState.showToast()`）。
- 2026-11-15：余额页从卡片墙改为分段列表（对齐 opencode.ai 控制台用量页：段标题 + 逐行细条 + 右对齐等宽数字），
  b.ai 只报余额；平板（≥600dp）三段并排三列，手机单列。断点取 `GuardBreakpoint`，口径见 README「布局与平板适配规范」。
- 2026-11-13：全部边框（卡片/按钮/开关）去掉，改用底色深浅分层。
- 2026-11-14：新版首页接上核心坞——按 `/api/v1/tools` 里 `core=true` 渲染（文件/定时任务/文档/书签），
  点击带 `open_tool` 跳旧外壳同一套 `openTool` 分派；条目与顺序仍然清单驱动，App 不写死。
  `/api/v1/tools` 的解析在 `ui/data/GuardApi.kt`（`GuardTool`），校验栅门与装机包 11-14 01:04 通过。
- 2026-11-14：组件库入口收进「文档 → 组件库」板块：点进去分「文档 / UI」两页，
  文档走文档页同一套 md 渲染，UI 直接嵌 `ComponentGallery`；首页不再提供「新版界面」入口。
- 2026-11-14：组件库两页改成纯 Compose（`ui/feature/library/ComponentLibraryScreen.kt`
  + `ui/components/MarkdownView.kt`），旧外壳只剩一句 `ComposeView` 托管，
  `paintLibTabs / paintLibContent / renderLibDoc` 三段 View 实现已删。
  Compose 版 Markdown 只实现文档真用到的语法（标题/段落/列表/引用/代码块/表格 + 行内粗体、代码、链接）。
- 2026-11-14：子页面迁移开始。新增 `ui/components/SubPage.kt` 统一页头（返回 + 标题 + 副横条），
  `openPage(..., bare = true)` 让 Compose 页自带页头、不再注入旧标题栏。
  第一页「Mac 进程」整页改 Compose（`ui/feature/mac/MacProcessesScreen.kt`），
  程序/进程两种粒度、占用降序、关闭二次确认、下拉刷新全部照旧，旧 View 实现已删。
- 2026-11-14：Compose 外壳长出自己的一套导航（`ui/shell/GuardNav.kt`）：子页面走 Compose 栈，
  不再 `ComposeView` 包 View、也不再跳回旧 App；首页补上「Mac 快照」卡（取占用前三），
  进「Mac 进程」页就在 Compose 内完成。未迁页面在 Compose 壳里落占位页并如实写"迁移中"。
- 2026-11-14：外壳收口。MAIN/LAUNCHER、SEND/SEND_MULTIPLE、OPEN_FILE 全部挂到
  `.ui.GuardComposeActivity`；旧 `MainActivity.kt`、`GalleryActivity`、`MotionSampleActivity`、
  13 个自定义 View（PullRefreshLayout / SwipeOverlay / GestureGateLayout / InputScrollView /
  ChatInput / RingView / WaterMotion / WaveFillDrawable / LineChartView / SpinnerDrawable /
  PomodoroRingView / ImageZoomView / MjpegServer）与 `res/layout/*.xml` 全部删除，
  `FontScaleActivity` 随之退场（字号缩放由 `GuardFonts` 负责）。装机包通过。
- 2026-11-14：文件页补上原缺的三件事——「分享」把电脑侧文件拉到 `cacheDir/share/` 再走
  FileProvider 交系统面板；「下载到手机」走 `MediaStore.Downloads`（Android 9- 落外部私有目录）；
  「引用到聊天」直接往 `ChatAttachments` 挂绝对路径，并 `GuardShell.goChat()` 退回聊天页。
  点 `.apk` 不再进阅读器：拉原始字节落缓存后调系统安装器，未授权先跳「未知来源」设置页。
- 2026-11-14：工具页顶栏去掉标题与副标题，右上角加齿轮进「设置」子页（`ui/feature/settings/SettingsScreen.kt`）：
  字号四档（小/标准/大/特大，0.9–1.3 倍）走 `GuardSettings` 持久化。状态栏固定浅色图标——
  `enableEdgeToEdge()` 的 auto 样式在浅色系统下会选深色图标，压在纯黑背景上看起来像没显示。
- 2026-11-14：字号方案换到资源层（第二次修）。原先用 Compose `LocalDensity` 只盖 Compose 树，
  聊天页「工作过程」的原生 `ProcessPanelView`、WebView 容器不跟，出现"子页面和聊天页字号不对称"。
  现改为 `GuardComposeActivity.attachBaseContext` 里 `conf.fontScale = 系统档位 × App 倍率`
  （`GuardSettings.scaled`），Compose 的 LocalDensity、原生 TextView、WebView 一起变；
  改档位必须 `recreate()`，重建后由 `requestReopenSettings/consumeReopenSettings` 把 pager 放回
  工具页并压回设置页。原先钉死 1.1 的 `FontScaleActivity` 口径作废，现在默认完全跟随系统。
  同时把几处固定高度改成最小高度（文件页 root 胶囊、番茄钟按钮、子页返回 chip），大字号不裁字。
- 2026-11-14：断线重连改成「真等待」。SSE 握手只算连上，撤「正在重连」要等真数据：
  守护回一份快照（闲置会话不会再有事件）或事件流首条事件。`GuardApi.sseLines` 的 `onOpen`
  退回纯"握手成功"语义，判恢复的活交给聊天页 `ChatScreen` 里那次探活/首条事件。
- 2026-11-14：聊天页滚动卡顿性能审计。相位一是"每来一个 token 重组整页"，已改成：
  流式正文按 90ms 合批落盘（`ChatSession.bufferDelta/flushDeltas`，收尾与静默刷新前先 flush）、
  `Line` 查找走 `HashMap` 索引不再扫全表、分组结果 `derivedStateOf` 只随行结构变化、
  自动滚底与「回到底部」按钮的滚动状态读取搬出组合、四个边缘渐隐 Brush 常量化。
  相位二是死代码：删 `MdTableView.kt`、`GuardType.kt`、`rememberCurrentView`，以及
  `ChatApi.sessions/history/prompt` 与 `ChatSessionInfo/parseSessions`（`ChatApi.history` 硬编码
  `keepRunning=1`，与"只在本轮确实在跑时才带"的口径冲突，实际在用的是 `ChatExtras.historyPage`）。
- 2026-11-14：加载状态收进组件库（`components/.../LoadingComponents.kt`，已登记 `GuardCatalog`
  并进画廊「加载组件」小节）：`LoadingHint` 行内（12dp 转圈 + `labelSmall` 灰字，跟着被加载的那一行走）、
  `LoadingBlock` 整块（居中，空内容区占位）。全 App 十一个页面 + 外壳参数页的加载态统一换成这两件，
  页面不再自己拼转圈和灰字；加载提示落在内容将来占的位置，不写「标题 + 一行正在读取」。
  两处"永远在加载"一并修掉：文件页根因是 `listState.scrollToItem(0)` 在页面未测量时永久挂起，
  把 `loading` 卡在 true，改成非挂起的 `requestScrollToItem(0)` 并把复位挪进 `finally`；
  首页根因是 `LaunchedEffect(active)` 被翻页取消后 `tools`/`catalog` 停在 null，返回时 else 分支
  只拉 `/status`，现在补拉清单；余额转发隧道实测 25–390 秒，读取加 15 秒超时、被取消也把卡面
  改成「读取被中断，点开余额重试」，不再让「读取中…」长驻。
- 2026-11-14：下拉刷新位置收口 + 数字过渡进组件库。
  原先每个页面自己把 `PullToRefreshBox` 包在列表外面，指示器从内容容器顶部冒出来，看着像从卡片里长出来的。
  现在刷新只有两个入口：组件层 `GuardPullRefresh`（`components/.../RefreshComponents.kt`，仍包 `PullToRefreshBox`），
  以及子页壳 `GuardSubPage(refreshing, onRefresh)`——壳把**整页（含页头）**包进刷新层，指示器从页面最上方滑出。
  首页不走子页壳，`HomeScreen` 直接把 header + 内容一起包进 `GuardPullRefresh`。
  `ApiDocsBody` 因为被「接口文档」和「文档 → 接口」共用，改成宿主驱动的 `refreshToken` / `onRefreshed`，
  自己不再挂刷新容器。全 App 已无页面手写 `PullToRefreshBox`。
  数字读数新增 `AnimatedNumber`（`components/.../NumberComponents.kt`，已登记并进画廊「动效组件」）：
  `AnimatedContent` 上下滑 + 淡入淡出，时长取 `GuardDuration.fade`，方向按数值大小判定（非数字文本按"新值从下方进"）。
  先落在两类离散跳变读数上：余额/总额/总消耗/滚动窗口/周月额度百分比，首页 CPU/内存/电量、余额、服务"x% 运行中"、
  额度条百分比。倒计时与进度条不套（那本来就在连续变化）。
- 2026-11-14：聊天输入行的两个钮按用户点名重做。发送/停止改成扁平单色圆钮：去掉外层描边，
  停止图标换成只剩一个实心圆角方块的 `ic_stop_plain`（旧的 `ic_stop_square` 是"红圈+方块"，
  叠在圆钮上成了三层圈）；空闲=强调色实底+深色箭头，忙碌=红色微底+红方块。
  左下角附件钮展开菜单时只把加号图标转 45°（`animateFloatAsState` + `Modifier.rotate`）变成叉，
  圆钮本体不转。
- 2026-11-14：过程窗口字号对齐聊天正文 + 会话 chip 选中态与运行点。
  「工作过程」面板（原生 View 层 `ProcessPanelView`）原先工具名 14sp 半粗、参数 13.5sp、头部 12.5sp，
  比聊天正文（`GuardText.body` 13.5sp）明显大一档；现在工具名回到 13.5sp（Inter Medium 白色）、
  参数与头部取 `GuardText.caption`（12sp），字号一律从 `GuardText` 取，不再写裸数字。
  会话 chip 不再画描边（选中只保留字体变强调色，其余永远灰色，等待/运行靠前面的点区分）；
  运行中的点在前面做呼吸（缩放 0.72→1 + 透明度 0.45→1，一个来回 `GuardDuration.breath`，新增 token 1200ms），
  等待中的点常亮琥珀。水位罐填充保留，选中不再换底色。
- 2026-11-14：用户消息气泡按内容自适应宽度。`MessageBubble(mine=true)` 原先固定 `fillMaxWidth(0.88f)`，
  两个字的短句也撑成一条 88% 宽的实底；现在改成 `BoxWithConstraints` 取可用宽度 ×0.88 作为上限，
  气泡 `widthIn(max=…)` 跟着文字收放，短句只占文字宽度 + 内边距，长句到上限后照常换行。
