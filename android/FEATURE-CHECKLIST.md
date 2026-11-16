# 功能清单（重写期间的对表基准）

规则：**只换界面层，不删功能**。下面每一项在新界面里都要有等价入口与行为。
2026-11-14：旧 `MainActivity.kt`、全部 View 页面、自定义 View 与 `res/layout/*.xml` 已删，
启动入口在 `.ui.GuardComposeActivity`（Compose 外壳 `ui/shell/GuardApp.kt`）；本表转为验收清单。

## 聊天（左页）
- 会话清单：默认打开最近会话、外部删除自检、只看最近三轮、加载更早翻页
- 输入框：草稿跟会话走、+ 号附件菜单（图片/文件）、附件 chip 条、引用文件按 Mac 绝对路径直挂
- 消息流：Markdown（含表格真渲染、同列等宽、格线与外框、可横滑）、工作过程抽屉、工具行、思考行
- 提问卡片（permission/question）、停止本轮、模型切换（provider 分组 + 价格）、压缩水位

## 首页（右页）
- 守护卡：状态、启停、自愈放弃提示、日志入口
- 服务卡：按 `/status.servicesOrder` 渲染，端口不写死；启停/重启/日志/详情弹窗
- 设备卡：型号、连接方式、busy、调试入口；无线调试设置
- 工具坞：核心三格（文件 / 定时任务 / 书签）＋ 下面接 H5 扩展工具（四格一行，点击直开），右上「管理」进扩展页（文档 2026-11-16 整体搬到独立「开发文档」APP）
- 额度卡：TokenHub、DeepSeek、b.ai、OpenCode Go
- 余额/隧道卡、Mac 快照卡（进程清单、占用、关闭进程）
- 扩展（H5 工具）：坞里只留一格「扩展」，点击直接进扩展页；下载离线、更新、移除都在那里
- 首页卡片长按排序：抖动、跟手、开洞让位、跨栏、落盘、平板三栏

## 其它页面
- 文件页：列目录/快捷入口、文本与网页预览、图片预览、SVG、zip 内预览、重命名、删除（废纸篓）、下载到手机、多选分享/引用、上传
- 模型页：分组卡、开关、增删改、价格
- 实践页（Practice）
- 定时任务：清单、详情、启停、改时间、立即跑
- 文档已不在方寸：接口文档与 `Document/*.md`（开发规范等）整体搬进独立「开发文档」APP（`gallery` 模块，包名 `com.lbzz.componentlibrary`）
- 股票行情卡与详情
- 内置浏览器：地址栏、书签增删、首页、下载、cookie/localStorage 跨设备同步、暗色注入、系统默认浏览器（点链接直接进内置浏览页，返回退回原 App）
- 密钥库（vault）：清单、取值（会话令牌）、保存、删除、导入
- 扩展 H5 容器：离线包、全屏开关、相机桥、倾斜桥
- 番茄钟：开始/暂停/重置/跳过、前台服务、通知
- 脚本音频：录制/编辑/合成/试听
- 系统集成：分享到「AI·传到电脑」（SEND/SEND_MULTIPLE）、OPEN_FILE、APK 下载安装、相机推流（MJPEG）、本地缓存清扫
- 通用：页面栈与返回、下拉刷新、统一加载/空态、动态词典、错误如实文案、平板三栏（每页默认适配平板，见开发文档「设计规范·排布」）、装机包不许走调试解释器（isDebuggable=false，见开发文档「工程细则·设备与装机」）

## 已完成的界面层变化
- 2026-11-16：**右侧抽屉宽度回退**：上一版（0.5.0）把文档页目录、接口页目录放宽到屏宽 68%、上限 300dp，
  用户确认要改的是方寸 App 的左侧会话抽屉，本次回退到屏宽 62%、上限 280dp，观感与 0.4.9 一致（0.5.1 / versionCode 28）。
- 2026-11-16：**搜索命中接口文档直接进菜单里那一页接口**：不再停在一段截断 md 的片段页，
  点开就是「接口」页并定位到那条接口（模块展开、接口选中，正文仍按 `METHOD path` 取同一份
  `/api/v1/api-docs/md`，与 AI 调 `api_doc.get(module)` 拿到的一致）。服务端接口命中加
  `module/method/path` 三个字段、单条 `body` 上限从 1200 放宽到 4000 字（参数表不截半截）；
  App 侧 `DocHit.apiTarget` + `DevSection.Api(target)`，侧边栏进「接口」看总览（0.4.9 / versionCode 26）。
- 2026-11-16：**搜索页空白处加了空态标记**：取 App 图标里那三根横线的形状（三根左对齐、整体居中，不带图标黑底），
  颜色走 `FathomColors.Accent/FgSoft/Muted`，搜索框下方不再是一片空（0.4.8 / versionCode 25）。
- 2026-11-16：**搜索支持多标签同时匹配**：`/api/v1/search/all` 与 `/v1/search/all` 新增 `tags`（逗号分隔，
  命中项必须带齐全部标签，AND）；搜索框里直接写 `#标签` 与 `tags=` 等价、可混用。标签登记在
  `assets/search-tags.json`（`<source>:<id>` → 标签数组，守护热读，改文件即生效），命中条目回 `tags`；
  请求的标签完全不存在只写 `warnings`，只给标签不给检索词回 400。同时**搜索框去掉 placeholder**
  （用户要求，空态不再显示提示语），本地组件兜底检索先剥掉 `#标签` 词（0.4.6 / versionCode 23）。
- 2026-11-16：**首页搜索改成一把搜全**：六源统一检索（文档、记忆、组件、技能、接口文档、工具清单）
  接入 `/api/v1/search/all`（AI 侧同一实现的 `/v1/search/all`，MCP `guard_search_all`）。每组固定顺序
  文档→记忆→组件→技能→接口→工具，结果按来源插表头、每条只给命中的那一段（`body` 超 1200 字截断）
  与 `ref`；组件仍先用本地登记表摆出来（断网可搜），网络回来换成服务端结果。点组件进组件页，
  其余来源进新的片段页（`DocSnippetScreen`）只渲染这一段，不取整份文件（0.4.5 / versionCode 22）。
- 2026-11-16：**组件库不再有一份 md**（重复的第二份真相，用户拍板删）。组件本体只在 `FathomCatalog.kt` 与
  生成物 `assets/components.json` 各一份；原 md 的规则段落拆成 `Document/设计规范.md`（配色/Token/字体/
  排布/草稿口径/入库流程）。首页搜索改成两源合一：组件直接查本地登记表（`componentHits()`，空白拆词 AND，
  断网也能搜），文档走 `/api/v1/documents/search`，组件命中排前面；侧边栏恢复「组件库」一项，点开是组件页
  （真样品），命中组件直接进组件页，不再经过任何文档。AI 侧新增 `/v1/components`、`/v1/components/search`、
  `/v1/components/{name}`（MCP: `guard_components_list/search/get`），读的是同一份索引，逐条给参数表、
  现成 kotlin 用法与注意事项（0.4.4 / versionCode 21）。
- 2026-11-16：修「组件库.md 是幽灵文档」——它之前被侧边栏按 id 过滤掉，只在搜索结果里冒头：
  现在清单项照常出现、点开落组件库页（搜索点名某一段才摊 md），文档清单不再过滤任何文件；
  闸门加第五条「文档清单按 id 过滤就报错」。同时把 `组件库.md` 里的 `@@组件名` / `@c(#RRGGBB)`
  这些 App 专有标记清掉（`MarkdownView` 改为裸 `#RRGGBB` 直接画色块，守护出口再兜一层剥离），
  AI 读到的组件库不再夹界面语法（0.4.3 / versionCode 20）。
- 2026-11-16：首页搜索命中组件库里的组件时，直接进**组件页**（真样品 + 参数 + 用法），不再摊 `组件库.md` 的段：
  `DocHit.component` 由 `FathomCatalog.entry(段标题)` 对上登记项，行标题用中文名、副标题「组件 · FathomXxx」、
  正文用用途；`DevSection.Component` 走 `ComponentDetailScreen`，返回回首页、搜索列表照旧保留（0.4.2 / versionCode 19）。
- 2026-11-16：组件库清单改成中文名当主标题、英文 `FathomXxx` 降为次要标题（`FathomComponentEntry.zh`，
  详情页页头同口径）；`组件库.md` 每节补上「用法」代码块——生成器现在解析登记表里的 `usage`（逐行 Kotlin
  字面量还原成多行代码），搜索接口的 `body` 与 MCP 拿到的是同一段，AI 不用回源码猜参数怎么填。
  顺带修好 `AnimatedNumber` 一直没进文档：`purpose` 用 `+` 拼多行的条目以前被整块正则漏掉，改成按条目块取字段（0.4.1 / versionCode 18）。
- 2026-11-16：搜索列表不再被清空——词、命中、列表滚动位置提到根页面（`DocSearchState`，词可存盘），
  从文档页按系统返回回首页时原样还在，只有清空输入框才清列表；文档页加系统返回回首页（不用先开侧边栏）。
  修「搜到的组件库点不进去」：侧边栏清单排除了 `组件库.md`，搜索结果里点到它会落回首页，
  现在按 id 直接打开那份 md 的段页（0.4.0 / versionCode 17）。
- 2026-11-16：全局搜索只给「一段」，不再摊开整份文件：搜结果点一条进**段页**（`MdDocScreen(sectionOnly=true)`，
  按段标题从全文里切出这一段渲染，顶栏一个「全文」再摊开整份）；接口同一份 `hits[]` 里的 `body` 就是这一段正文
  （超 1200 字截断），AI 调它不必再取整份 md。命中行的 `snippet` 改成「命中的那一行」而不是东拼西凑的字符窗口；
  同一段只回一条，只有标题没有正文的父标题不回。侧边栏第一项固定「搜索」回到首页；组件库去掉自己的搜索框，
  整页改成组件清单（`ComponentListScreen`），找组件统一回首页搜（0.3.9 / versionCode 16）。
- 2026-11-16：开发文档首页重做成**只有一个搜索框**（`docs/DocSearchScreen.kt`）：不摆热门、目录与说明文字；
  搜的是全部文档板块（工程细则、开发规范、组件库含字体），走新接口 `GET /api/v1/documents/search?q=`——
  守护按 1–3 级标题切段、空白拆词全都要命中、按命中密度排序（最多 60 条），回 `doc/title/heading/line/snippet`；
  点一条打开对应文档并滚到那一段（`MdDocScreen(anchor=)` + `MarkdownView.onHeadingOffset`），侧边栏照旧直达单份文档/组件库/接口/字体，
  选侧边栏时清锚点。搜索框抽成 `DocsSearchField`（`docs/DocsChrome.kt`），全 App 只此一处（0.3.8 / versionCode 15）。
- 2026-11-16：开发文档「设置」改成两页——设置首页列出接口地址（点进去才是地址编辑页）、主题（跟随 / 浅色 / 深色）、
  字体大小（后改连续滑条，见下条）；主题深浅走 `FathomThemeState`，系统栏图标跟着切；
  三项偏好存 `dev_docs`（`ui_theme` / `ui_font`），启动即生效（0.3.1 / versionCode 8）。
- 2026-11-16：侧边栏收窄到屏宽 41%（上限 160dp），标题下不再带副标题、清单失败也不显示错误行；
  底部脚栏改成压暗面板 + 内缩细线，只留一个设置图标（0.3.1）。
- 2026-11-16：侧边栏提成组件 `FathomDrawer` / `FathomDrawerItem`（放 `:components`，已登记组件库）：
  参数有左右侧（`FathomDrawerSide.Start/End`）、宽度（宿主按屏宽算）、脚栏对齐（`Start`/`Center`，
  靠边那侧自动多让一档内边距避开曲面屏）；左抽屉顶部不再有「开发文档」标题。
  宽度再缩 1/3：屏宽 27%、上限 120dp。文档页右上角的手机目录、接口页目录都改成右侧抽屉
  （屏宽 62%、上限 280dp），不再在内容里挤一条内联目录（0.3.2 / versionCode 9）。
- 2026-11-16：字号分级统一（全 App 一套，不再逐页各写一档）：页面顶栏 `titleMedium` 15 SemiBold、
  卡片标题 `titleSmall` 13.5 SemiBold、正文与说明 `bodyMedium` 13.5、次要信息（路径/时间/计数）`bodySmall` 12、
  分组小标题 `labelMedium` 12 SemiBold、角标 `labelSmall` 11。清掉了组件库页用 `bodyLarge` 15 当正文、
  接口页与地址页用 `bodySmall` 12 当说明、设置页两个小标题一档 11 一档 12 的错位（0.3.3 / versionCode 10）。
- 2026-11-16：侧边栏新增「字体」模块（`docs/FontScreen.kt`）：字族四选一（Inter / 系统字体 / 衬线 / 等宽，
  `LocalFathomFontFamily` 一处切换、全 App typography 跟着换，存 `dev_docs` 的 `ui_family`）；
  页面给出五档字号的实样预览与用法规则。Inter + IBM Plex Mono 就是 OpenCode 桌面端那套
  （`/Applications/OpenCode.app` 的 CSS 变量确认：`--font-family-sans:"Inter"`、`--font-family-mono:"IBM Plex Mono"`），
  中文一直回落系统黑体，所以「中英不像同一套」要靠切「系统字体」解决（0.3.4 / versionCode 11）。
- 2026-11-16：字体页改成「预览 → 字体族 → 使用方式」三段，删掉开头的描述段：预览放最上面（五档字号实样 + 一行等宽路径），
  字族选择挪到下面，「使用方式」用代码块给出常规文本、代码/路径两段调用写法与加新字族的三步（等宽内凹底、横滑不换行），
  末尾一句说明字体随 APK 内置、不走接口（0.3.5 / versionCode 12）。
- 2026-11-16：`组件库.md` 新增「字体」一节（生成器从 `FathomTheme.kt` 的 typography 块解析槽位，配用途说明），
  口径以该节为准；接口 `/api/v1/documents/组件库` 已返回新内容（0.3.6 / versionCode 13）。
- 2026-11-16：Markdown 表格改成真表格——每列宽度取该列所有单元格的最大估计宽度（同列等宽，不再各格各宽参差不齐），
  格线画在整行容器上（竖线按列宽累加定位、横线按行高拉通），格内文字换行时同一行高度不同也不会让线错位，容器另加同色外框；
  表头沿用弱化色文字，仍可横滑，长文本在格内换行。
- 2026-11-16：开发文档 App 改成「侧边栏 + 单页」——左上角改侧边栏开关，侧边栏依次是 `Document/` 文档（首项开发规范）、组件库、接口，最下方「设置」改接口地址；
  文档页保留标题跳转（手机右上角「目录」抽屉上限 200dp，平板左侧常驻目录栏）；接口页顶部只留侧边栏开关与手机目录开关，
  正文按「调用地址 / 入参 / 出参 / 调用示例 / 说明 / 调用情况」一段一张卡片、每张都能点标头收起，空段不摆空卡，
  标题行只露路径（「复制地址」也只复制路径），全篇不显示基址 IP（正文与示例里的 `{{base}}` 抹空），基址只在侧边栏「设置」里配；入参/出参只留字段表、不写叙述句；
  复制按钮点后变蓝「已复制」，1.5 秒复原；接口地址不再写进文档正文（守护生成 md 用 `{{base}}` 占位符），换域名只改设置（0.2.2 / versionCode 4）。
- 2026-11-16：首页「扩展」入口卡退役，H5 工具整体并入工具坞——坞内核心三格下方加分隔线、「扩展 / 管理」行与扩展工具四格；
  扩展工具直开 `h5:<name>`，下载/更新/移除仍走「管理」进原扩展页；原有卡片排序里的 `h5_tools_entry` 自动丢弃，无需迁移。
- 2026-11-16：开发文档页不再显示「组件库」大类（顶部 Tab 已承担），手机目录抽屉上限 300dp → 200dp。
- 2026-11-16：文档功能整体搬进独立「开发文档」APP（`gallery` 模块，`com.lbzz.componentlibrary`，versionCode 2）：
  接口文档与 `Document/*.md` 大类（含开发规范）连同左栏/手机目录、接口详情六段一体迁入，顶部「文档 / 组件库」切换；
  方寸删掉 `ui/feature/docs/` 两个文件与 `api_docs` 路由、守护清单里的 `api_docs` 条目（核心坞回到 文件/定时任务/书签 三格）。
- 2026-11-16：聊天页键盘整页上抬——根 Column 的 `imePadding()` 只保证输入框不被挡，列表还停在原偏移、末尾几行被顶到输入区下；
  现在 IME 可见且跟随中时补一次落底（`WindowInsets.isImeVisible` + `scrollToBottom()`，键盘动画结束后再补一次）。
- 2026-11-16：设置页主题从「深色模式」开关改成三档（跟随 / 浅色 / 深色，`GuardSettings.themeMode`）：跟随档按系统
  `uiMode` 判定深浅、系统换深浅重建 Activity 时重新取一次；旧布尔键 `dark_theme` 自动迁移。同页「默认浏览器」卡片整块删掉。
- 2026-11-16：抽屉底部脚栏整条可点进设置（`FathomDrawer` 新增 `onFooterClick`，点击区含内边距），不再要求点中间的小齿轮。
- 2026-11-15：文档页接口详情改成六段书写顺序，调用频率档位移到标题行右侧，地址行只留行尾小号「复制」；
  入参/出参/示例改由守护 `guard/api_spec.py` 解析两份 `openapi.yaml` 生成（`/api/v1/api-docs` 的 `spec` 键），App 只渲染。
- 2026-11-15：接口文档正文改为静态文件（`guard/api_doc_md.py` 生成 `Document/api-docs/<模块>.md`，`GET /api/v1/api-docs/md` 取用），
  端上删掉 `ApiSpec`/`parseSpec` 一律不解析规格；文档页与其余 md 大类统一走组件库 `DocArticle`（正文 + 可选标题行 + 文末数据块），
  「调用情况」由 `/api/v1/api-docs` 的用量数据拼成数据块，改文档内容不用重装 App。
- 2026-11-15：设置页「字体大小」从四档按钮改成连续滑条（`FathomSlider`，取值口径见开发文档「组件库·字体」）：
  拖动只更新预览百分比，松手才落盘并 `recreate()`，避免手势被重建打断。聆（music）同口径改了两组滑条。
- 2026-11-15：卡片「检查更新」简化成一行——左边「版本」、右边版本号，整张卡点一下就检查；结果不再写在卡片里，
  改由屏幕下侧提示条弹一句（新增共享组件 `GuardNoticeHost` + `rememberGuardNotice()`，已登记并发画廊样品；
  聆复用 `AppState.showToast()`）。
- 2026-11-15：余额页从卡片墙改为分段列表（对齐 opencode.ai 控制台用量页：段标题 + 逐行细条 + 右对齐等宽数字），
  b.ai 只报余额；平板（≥600dp）三段并排三列，手机单列。断点取 `FathomBreakpoint`，口径见开发文档「组件库·排布」。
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
  `FontScaleActivity` 随之退场（字号缩放口径见开发文档「组件库·字体」）。装机包通过。
- 2026-11-14：文件页补上原缺的三件事——「分享」把电脑侧文件拉到 `cacheDir/share/` 再走
  FileProvider 交系统面板；「下载到手机」走 `MediaStore.Downloads`（Android 9- 落外部私有目录）；
  「引用到聊天」直接往 `ChatAttachments` 挂绝对路径，并 `GuardShell.goChat()` 退回聊天页。
  点 `.apk` 不再进阅读器：拉原始字节落缓存后调系统安装器，未授权先跳「未知来源」设置页。
- 2026-11-14：工具页顶栏去掉标题与副标题，右上角加齿轮进「设置」子页（`ui/feature/settings/SettingsScreen.kt`），
  字体大小落 `GuardSettings` 持久化。状态栏固定浅色图标——`enableEdgeToEdge()` 的 auto 样式在浅色系统下
  会选深色图标，压在纯黑背景上看起来像没显示。
- 2026-11-14：字号方案换到资源层（第二次修）。原先用 Compose `LocalDensity` 只盖 Compose 树，
  聊天页「工作过程」的原生 `ProcessPanelView`、WebView 容器不跟，出现"子页面和聊天页字号不对称"；
  现改在 `GuardComposeActivity.attachBaseContext` 里按 `GuardSettings.scaled` 落地，三处一起变。
  改档位必须 `recreate()`，重建后由 `requestReopenSettings/consumeReopenSettings` 把 pager 放回
  工具页并压回设置页。原先钉死 1.1 的 `FontScaleActivity` 口径作废。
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
  「工作过程」面板（原生 View 层 `ProcessPanelView`）原先工具名比聊天正文明显大一档；
  现在各槽位与聊天正文同级，字号一律取 `FathomText`，不再写裸数字。
  会话 chip 不再画描边（选中只保留字体变强调色，其余永远灰色，等待/运行靠前面的点区分）；
  运行中的点在前面做呼吸（缩放 0.72→1 + 透明度 0.45→1，一个来回 `GuardDuration.breath`，新增 token 1200ms），
  等待中的点常亮琥珀。水位罐填充保留，选中不再换底色。
- 2026-11-14：用户消息气泡按内容自适应宽度。`MessageBubble(mine=true)` 原先固定 `fillMaxWidth(0.88f)`，
  两个字的短句也撑成一条 88% 宽的实底；现在改成 `BoxWithConstraints` 取可用宽度 ×0.88 作为上限，
  气泡 `widthIn(max=…)` 跟着文字收放，短句只占文字宽度 + 内边距，长句到上限后照常换行。
- 2026-11-16：过程前面的 `WorkingOrb` 在浅色模式下改整球单色黑（取 `FathomColors.White`，浅色即 `#121719`）；
  停止钮的红保留语义色不跟主题走。shader 缓存键带上主题位，切主题重建后不会复用旧色（1.1.3 / versionCode 6）。
- 2026-11-16：浅色模式强调色压深（`#1F7FB8` → `#18669A`，`AccentHi` → `#14567C`）：它兼作链接、行内代码、按钮字，
  浅底上只有 3.7:1 发灰看不清，现在 5.2:1。深色模式不动（1.1.4 / versionCode 7）。
- 2026-11-16：聊天页与工具页左上角统一换成抽屉入口，会话 chip 行退场（会话都在抽屉里，不再显示上下文水位罐）；
  抽屉底部是「设置」，工具页右上角齿轮随之删掉。抽屉宽度走 `FathomDrawerWidth.of(屏宽)`：手机屏宽三成、平板固定 320dp。
  设置页新增「自动压缩阀值」滑条（30–90%，默认 55%，5% 一格），当前会话占用到线自动请求压缩（1.1.5 / versionCode 8）。
- 2026-11-16 收尾：抽屉内容自己让开状态栏与手势条（底色仍铺满）；底部脚栏不再写「设置」两个字、只留居中图标；
  聊天页右上角的加号删掉，新建会话改到抽屉右上角（1.1.6 / versionCode 9）；开发文档 App 脚栏同步居中（0.3.7 / versionCode 14）。
- 2026-11-16：工具页顶栏常态整条退场——去掉 App 图标与侧边栏开关，只在编辑排序时露出右端「完成」；
  抽屉入口自此只在聊天页左上角（1.1.7 / versionCode 10）。
- 2026-11-16：聊天输入框最多长到两行（`maxLines = 2`），再长在框内自己滚，不再无限撑高把消息流挤没（1.1.8 / versionCode 11）。
- 2026-11-16 修问答：旧版一个请求里的多道题各出一张卡、每张只提交自己那题的答案，守护按题序取就只剩第一题，
  看着像"点完第一题后面全跳过"。现在同请求的题合成一卡按序过：单选点选项即答、立刻进下一题，
  多选加「确定」，自定义回答输入后才出现「回答」，整组答完一次性按题序交回；「跳过」只跳本题，全空才转成拒绝（1.1.9 / versionCode 12）。
- 2026-11-16 修「后台跑完切回来没有最后一段」：Compose 迁移时聊天页丢了旧 View 版 `onResume` 的补数分支——
  后台冻结期间 SSE 与合批一起停摆，轮次在后台结束，本地 `busy` 却残留为真，`refreshHistoryQuiet()`
  进来就早退，最终正文因此不渲染。现在回前台（`LifecycleEventEffect(ON_RESUME)`）先问守护快照：
  不在跑就 `finishTurn()` 再按已装页数静默重拉正文与会话清单；仍在跑就不动忙闲、交给事件流。
  无论哪种都重建一次事件流（`streamGen` 键，首趟取数只在 `booting` 时跑），续传从 `lastSeq` 起，
  超出守护环形缓冲由 `resync` 兜底（1.1.10 / versionCode 13）。
- 2026-11-16 修「连接断开，正在重连…」常驻不撤：横幅原先只在收到业务事件或握手后那次快照成功时才撤，
  闲置会话几小时没有事件、快照一失败横幅就挂死，看着像一直在重连其实链路通着。现在 SSE 心跳
  （服务端每 15 秒一行 `: ping`）也算真数据，收到即撤横幅并补一次快照扳回断线期间错过的终态；
  起手那句 `: ok` 不算（它与握手同刻写出，证明不了数据链路已恢复）。顺带把重连循环从 `runCatching`
  改成 try/catch：`CancellationException`（回前台重建流、离开页面）不再算断线；断线原因写 logcat
  `ChatSSE`，下次不用靠猜（1.1.11 / versionCode 14）。
- 2026-11-16：会话抽屉宽一档：`FathomDrawerWidth.of(...)` 加 `wide` 参数（手机 38%、平板 344dp），
  方寸的会话抽屉传 `wide = true`（默认 34%/320dp 不动，开发文档 App 的侧边栏观感不变）；
  会话标题一行放不下就是因为 34% 屏宽只够半句（1.1.12 / versionCode 15）。
- 2026-11-16：会话抽屉手机档定到屏宽 45%（`FathomDrawerWidth.wide` 的 `phoneWideRatio`，平板仍 344dp）；
  38% 还是看半句标题，45% 约多出 27dp 给标题（1.1.13 / versionCode 16）。
