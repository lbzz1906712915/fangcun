# 功能清单（重写期间的对表基准）

规则：**只换界面层，不删功能**。下面每一项在新界面里都要有等价入口与行为。
2026-11-14：旧 `MainActivity.kt`、全部 View 页面、自定义 View 与 `res/layout/*.xml` 已删，
启动入口在 `.ui.GuardComposeActivity`（Compose 外壳 `ui/shell/GuardApp.kt`）；本表转为验收清单。

## 聊天（左页）
- 会话清单：默认打开最近会话、外部删除自检、整段历史全取（2026-11-20 起不再限制三轮）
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
- 环境：首页「服务 / 环境」卡右半进入，运行时版本查看与检查（只读，资产面 `GET /api/v1/units?kind=runtime`、`POST …/actions/check`）；更新/回滚/通道由 AI 在后台操作，App 不再提供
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
  接入 `/api/v1/search/all`（AI 侧的 `/v1/search/all` 同一实现；该接口 2026-11-22 起不进 MCP，AI 定位内容
  用自带 grep）。每组固定顺序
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
- 2026-11-17：抽屉宽度全部改成固定 dp，不再按屏宽比例：手机 280dp / 平板 400dp，就这两档
  （`FathomDrawerWidth.of(屏宽)` 按断点二选一，极窄屏兜底留 40dp 且不低于 160dp）；原先的 `wide` 宽一档取消，
  会话抽屉与其它抽屉同宽。比例在窄屏上只够半句标题、在宽屏上越算越胖；浏览器标签抽屉随之回到组件库默认档（原来在调用点乘 1.1）。
- 2026-11-17 浏览器页头重排：房子挪进标签抽屉左上角（页面顶栏不再占一格），抽屉去掉「标签页 / 无痕标签页」文字；
  「新建标签」改成整排最右一个方框加号（`ic_tab_new`，在刷新右边；书签首页那排同样压在最右）。
- 2026-11-17 浏览器书签首页：每条书签前面加图标位——浏览过或 `/favicon.ico` 抓得到就画图，
  抓不到就用标题第一个字（大写）顶上，不再只有两行文字。
- 2026-11-17 浏览器首页顶栏收成一行：标签数方框 + 地址输入 + 最右新建标签，和打开网页后同一套排布
  （原来上面还多占一行只放方框和加号，地址输入被挤到第二行）。
- 2026-11-17 浏览器三处修：新开标签改载「底色空白页」（`about:blank` 是白底，会白闪）；
  地址输入加候选列表（空输入给最近 6 条、敲字按内容过滤，点一条直接开；超出 6 条丢最旧，存 `browser_input` prefs）；
  点进输入框不再全选内容，光标放末尾，已敲的字留着。
- 2026-11-17 修「换页后图标不刷新」：`onPageStarted` 换站即清空该标签的旧图标，`onReceivedIcon`
  与图标抓取回调都校验站点（`协议://主机:端口`）后才落图，旧页晚到的图标不会盖到新页上；
  同站内跳转仍保留图标，不闪小圆点。
- 2026-11-17 浏览器不再有「空白页」这个界面：`loadBlank`/`loadDataWithBaseURL` 连同页面里的错误文案一起删掉
  （`pageError`／`onError` 通道整条移除）。`url` 与 `pending` 都为空的标签＝空白标签，由书签首页代理：
  `newTab()` 只占一个标签位、界面停在首页；首页上当前页已是空白标签时再点「+」直接返回，不会出现第二个首页；
  `selectTab`/`closeTab` 落到空白标签同样停在首页。主框架 `onReceivedError` 改成 `onNotice("打不开：…") + park()`，
  黑屏与白屏都不再出现，地址栏留着刚输入的地址可重试。
- 2026-11-17 修「访问 B 之后 A 的图标被覆盖、再也换不回来」：抓 favicon 是异步的（轮询
  `window.__fathomIcon` 最多约 2.4s 才退到 `favicon.ico`），旧代码把图无条件写进 `hostIcons[站点]`，
  站点校验只在 `tab.icon` 那一步——慢站点的任务在页面切走后回来，就把新页的图记到了旧站点名下。
  现在轮询连带问 `location.href`，文档站点对不上就整趟作废；统一 `storeIcon()` 落图，写缓存前再核
  `siteRootOf(tab.url)`；`onReceivedIcon` 也不收"正在跳去别的站"时迟到的图标。标签存档升到 v2，
  读档时旧的 v1 图标一律丢弃（可能张冠李戴），地址照常恢复。
- 2026-11-17 修「换到新站还顶着上一站图标」（真机报：从 TokenHub 进 Humble，Humble 抓不到图标，
  抽屉里留着的却是上一次那页的图）：根因是 `load()` 一进来就把 `tab.url` 改成目标地址，
  `onPageStarted` 再比 `next` 与 `tab.url` 永远相等，换站根本清不掉旧图；`ensureIcon` 又因
  `tab.icon != null` 提前返回，新站连抓都不抓。现在 `Tab` 多记一个 `iconSite`（这张图属于哪一站），
  `onPageStarted` 比 `siteRootOf(next) != iconSite` 就清空；`ensureIcon`/`waitIcon` 只认
  `icon == null || iconSite != site`；抽屉与存档只导出 `iconSite == siteRootOf(url)` 的图，
  恢复存档时补写 `iconSite`。**抓不到图的站点宁可显示首字/圆点，也不许顶着别的站的图。**
- 2026-11-17 站点图标加磁盘缓存（`browser_icons` prefs，`站点 -> base64`，上限 120 站按 LRU 丢最旧）：
  标签抽屉与书签列表优先用内存缓存，其次磁盘缓存，都没有才抓 `/favicon.ico`；抓到图统一走
  `cacheIcon()` 落盘，**无痕页抓到的图不写盘**。重启后书签列表、恢复出来的标签直接出图，不再先闪首字/圆点。
- 2026-11-17 侧边栏宽度统一到 `FathomDrawerWidth.of(屏宽)`（手机 280dp / 平板 400dp 固定两档）：
  方寸与浏览器早已照此写；组件库文档自己的「目录」右侧栏还留着 `屏宽×0.62 封顶 280dp`，
  `DocsScreen`、`MdDocScreen` 两处已改成 `FathomDrawerWidth.of(...)`。音乐 App 的设置是底部玻璃卡、练习没有侧边栏，不涉及。
- 2026-11-17 方寸侧边栏单独收窄到固定 200dp（用户指定，手机/平板同宽），`GuardApp` 里直接写 `width = 200.dp`，
  其余 App 仍走组件库两档口径；这是目前唯一的例外，改宽度别把组件库默认值一起动。
- 2026-11-17 平板档从 400dp 加宽到 450dp（用户指定）：`FathomDrawerWidth.tablet = 450.dp`，组件目录与
  `component_doc.py` 的说明同步；手机档 280dp、方寸专属 200dp 不变。
- 2026-11-17 侧边栏宽度最终统一：**手机与平板都 200dp，所有 App 同一口径**。组件库 `FathomDrawerWidth`
  去掉 280/400 两档，只留 `width = 200.dp`（`of(屏宽)` 保留极窄屏兜底）；方寸、浏览器、组件库文档
  （含右侧目录）全部走 `of(屏宽)`，不再有 App 单独写字面量；`component_doc.py` 一并改成「统一 200dp」。
- 2026-11-17 平板会话栏常驻＋新建会话挪到聊天页右上角：`FathomDrawer(docked = true)`（`SessionSidebar`）
  在平板把会话清单钉在窗口最左侧，与抽屉同一份面板与脚栏，不收起、没有开合开关；抽屉标题行的「+」撤掉，
  聊天页顶栏右端新增 `NewChatButton`，手机抽屉开关由 `ChatScreen(showDrawerButton = false)` 在平板隐藏。
- 2026-11-17 开发文档的页内导航挪到右侧（侧边栏仍在左侧）：平板上的目录/接口导航原在正文左边，
  现由新组件 `FathomSideNav(side = FathomDrawerSide.End)` 放到正文右边，分隔线跟着走；
  组件库登记该组件，`side` 默认 `Start`（左侧），需要右侧传 `End`。手机仍是 `FathomDrawer` 右侧抽屉。
- 2026-11-17 抽屉宽度分两档（用户定）：`FathomDrawerWidth.of(屏宽)` 手机 160dp、平板 200dp
  （按 `FathomBreakpoint.tablet` 判），不再是全平台 200dp；方寸、开发文档、浏览器标签抽屉同一口径。
- 2026-11-17 侧边栏开合入口两种形态并存，由参数选：`FathomDrawer(toggle = FathomDrawerToggle.External)`
  是原来的「页面顶栏放按钮」；`Handle` 把按钮做成挂在面板外沿顶部的小把手，随面板一起滑进滑出，
  收起时贴在屏幕边上当入口、点它开合（`onToggle` 翻转 visible）。方寸手机档已改用 `Handle`，
  聊天页顶栏的抽屉按钮撤掉；平板常驻栏照旧无开关。
- 2026-11-17 平板侧栏也改成把手开合（与手机统一）：`docked = true + toggle = Handle`，默认展开、可收起，
  收起后只占一条把手宽（`FathomDrawerHandleWidth` = 22dp），正文自己补满；把手字形三横线＝展开、
  转 90° 成三竖线＝收起，位置始终在聊天页标题左侧（手机由 `handleInset` 让位）。
  组件样例补「常驻可收起」一档，登记与索引同步。
- 2026-11-17 把手去掉左侧边框：靠面板那一侧不描线，只画外侧三条边（`drawBehind` 路径），
  线条从左端 `Color.Transparent` 渐隐到 `FathomColors.BorderSoft`，与侧栏连成一整块。
- 2026-11-17 把手加长：竖直方向 44dp → 64dp（`DrawerHandleLength`），贴边更好按中；宽度仍 22dp
  （`FathomDrawerHandleWidth`，页面让位口径不变）。
- 2026-11-17 把手只加宽水平方向：`FathomDrawerHandleWidth` 22dp → 30dp，竖直长度回到最初的 44dp。
  侧栏底部两个图标统一 22dp（`SidebarIconSize`），整行左右留白 8dp → 16dp，两个图标往中间靠一靠。
- 2026-11-18 把手横向加宽到 40dp（`FathomDrawerHandleWidth`，竖直仍 44dp）。新增 `FathomDrawer(showHandle = false)`
  ：手机工具页（pager 页 1）不显示把手，只有聊天页给入口；平板常驻栏不受此限制。切到工具页时抽屉自动收起。
- 2026-11-18 外壳重排成「一张纸、左右两模块」：页 0 ＝ 聊天（内部先是一栏会话侧栏，再是聊天正文），
  页 1 ＝ 工具（整页宽、没有侧栏）。手机与平板的侧栏都放进聊天页内部，滑到工具页时跟着一起滑走，
  不再挂在外壳上；`showHandle` 参数撤销（用位置解决，不用开关）。平板侧栏依旧默认展开、可收起。
- 2026-11-18 修平板侧栏收起后把手消失：常驻栏收起时外层只剩一条把手宽，里面的整条侧栏（面板＋把手）
  被这层宽度约束压扁，把手被挤出裁切区。改成 `requiredWidth(面板宽 + 把手宽)` 按整条量，把手位置不再受裁剪影响。
- 2026-11-18 常驻栏把手改为独立定位：面板与把手各用一层 `offset` 摆放（把手贴在当前栏宽的外沿：
  展开在面板右边、收起回屏幕最左），不再靠一行布局推算；`requiredWidth` 量面板本体，外层只负责裁切。
- 2026-11-18 修侧栏开合导致聊天内容上跳：侧栏开合会改列表宽度，文字重排后每项高度都变，旧的像素偏移
  放进新高度里就偏位。`ChatScreen` 盯 `listState.layoutInfo.viewportSize.width`，宽度停稳 80ms 后重排一次：
  跟随中重新落底，翻历史时把贴顶那一项放回视口顶。
- 2026-11-18 侧栏开合时的文字重排加过渡：宽度动画期间聊天列表轻微淡出到 0.55（120ms），宽度停稳后
  再亮回 1（200ms），重排的那几帧藏在淡出里；淡出结束的同时做位置重排（落底或放回贴顶项）。
- 2026-11-18 组件库把「把手形态」立为侧栏标准并重写文档：平板 docked 常驻、默认展开、与正文同一层级；
  手机浮层、默认收起、不占正文宽度。底部动作行记为标准件（两图标 22dp、点区 38dp、左右 16dp、贴左下角）。
  「注意」新增：平板开合会改右侧正文宽度导致文字重排、列表偏移失效而内容上跳，宿主必须锚定＋淡出过渡；
  手机浮层不改正文宽度，没有这个问题。
- 2026-11-18 开发文档与浏览器两个 App 的侧栏按方寸标准迁移（把手形态）：平板 `docked` 常驻、默认展开、
  与正文同一层级，点把手收起后只留一条把手宽；手机同一套把手但是浮层、默认收起。
  两处页头都不再放菜单/标签页按钮，手机页头按 `FathomDrawerHandleWidth + FathomSpace.sm` 让位。
  开发文档用 `DocsChrome`（CompositionLocal）统一页头口径；浏览器把标签数从顶栏方框挪到抽屉标题行，
  原 `TabCountButton` 与 `AnimatedNumber` 依赖一并删除。
- 2026-11-18 把手改为悬浮层，不再占列宽（取代上面两条「只留一条把手宽 / 独立定位」的做法）：
  常驻栏 `occupied` 只算面板（展开＝`width`、收起＝0），把手用 `offset` 浮在面板外沿——展开时贴正文那侧，
  收起时贴屏幕边；外层去掉 `clipToBounds`、加 `zIndex` 压在正文之上。收起后正文直接铺满，不影响右侧布局。
  因把手收起后仍压在最左，方寸 `handleInset = true`、开发文档/浏览器 `startInset` 两端都让位
  （`FathomDrawerHandleWidth + FathomSpace.sm`），不再只给手机让。
- 2026-11-18 侧栏底部动作行统一成唯一形态（删除居中/整条可点两种旧做法）：`FathomDrawer` 删掉
  `footerAlign`、`footer`、`onFooterClick` 与 `FathomDrawerFooterAlign`，改为 `onSettings`（左下角设置，
  为 null 时整行不出现）＋ `footerActions`（右侧同一行的扩展动作）。图标 22dp
  （`FathomDrawerActionIconSize`）、点区 38dp（`FathomDrawerActionSize`）、整行左右 16dp，
  无分隔线、与面板同色、不做整行可点。方寸右端扩展放模式切换（`AgentModeIcon`，其 Build/Plan 属方寸自留，不进组件库）。
  组件库登记与「注意」同步补两条口径：把手悬浮不占列宽、底部动作行只有这一种形态。
- 2026-11-18 修常驻栏收起后把手消失：收起时外层宽度动画到 0，把手跟着父约束量就被压成 0 宽（不是被裁掉，
  是根本没量出尺寸）。把手外层改用 `requiredWidth(FathomDrawerHandleWidth)` 忽略父约束，始终按把手宽摆放，
  悬浮在屏幕边仍可点。
- 2026-11-18 修收起后把手只露一半（截图实测约 18dp 在屏幕内）：外层宽度收到 0 后，用 Box 的 `align` 摆把手
  会被这个 0 宽居中（居中偏移正好半宽），不是被裁切。`DockedHandleDrawer` 改用 `Layout` 自己量自己摆——
  面板按面板宽量、放在 `shift`，把手按内容量、放在 `handleShift`，外层尺寸仍只报 occupied。
- 2026-11-18 组件库 `FathomDrawer` 条目重写成完整口径：11 个参数（含 `modifier`）逐条说明，15 条「注意」
  按形态/开合/手机/平板/宽度/页头让位/结构/底部动作行/内边距/重排/归属/右侧目录/把手画法/入口存量/禁止手写分条。
  方寸、开发文档、浏览器三处侧栏核对一致：模块侧栏 Handle（平板 docked、手机浮层）＋ `onSettings`；
  页内右侧目录仍 End + External、不传 `onSettings`（无底部行）。
- 2026-11-18 把手短一截：竖直 44dp → 38dp（`DrawerHandleLength`），三横线 11dp → 10dp，和 40dp 宽度基本成方块。
  组件库登记与「注意」里的尺寸口径同步改。
- 2026-11-18 浏览器平板侧栏默认收起（`sidebarOpen` 初值 true → false，用户定）：网页优先吃满宽度，
  要切标签再点把手。方寸与开发文档平板仍默认展开；把手形态与让位口径三个 App 一致。
- 2026-11-18 浏览器地址输入框高度定死 38dp（`AddressFieldHeight`，与侧栏把手同高）：去掉垂直内边距撑高，
  文字上下居中，改字号不再带着框高变。
- 2026-11-18 修工具页所有工具点不进去：改成侧栏结构时把页 1 的外层 `Box` 去掉了，`HomeScreen` 与
  `GuardNavHost` 直接并列成两个根节点。Pager 按根节点数认页，页序号整体错位，压进来的子页面被摆到
  视口外，看起来就是点了没反应。补回 `Box(Modifier.fillMaxSize())`，一页只留一个根节点。
- 2026-11-18 修聊天输入框两行就糊：`fathomOverflowFade` 判据用 `value > 0 / < maxValue`，两行时滚动范围
  有 1~2px 舍入误差就判成溢出，16dp 渐隐带正好盖住第二行字。改为留 4dp 余量、渐隐带收到 6dp（落在
  12dp 内边距里），并把可见行数 2 → 3：两行还留一行余量，不再顶到渐隐带。
- 2026-11-18 工具页卡片编排抽成组件库 `FathomReorderGrid`：平板三列、手机单列同一套（长按进编辑态、
  抖动、拖动换位、跨列落点按列判定）。`HomeScreen` 改用组件，删掉本地的 HomeSlotView / dropTarget /
  moveSlot / 抖动动画；顺序仍由宿主存 `home_order`（id + column），组件不写偏好。
  登记表加条目（7 参数 + 8 条注意）、补互动样品，`tools/component_doc.py` 逐条镜像。
- 2026-11-18 输入框行数回到 2 行（用户定；上一版为修两行糊临时放到 3 行）。模糊仍由渐隐余量
  4dp + 渐隐带 6dp（落在 12dp 内边距里）解决，不再靠加行数。
- 2026-11-19 服务与环境合成一张「服务 / 环境」卡（1.2.5 / versionCode 25）：左右分区同工具坞，
  左半显示正常/全部服务数，下方写「正常 x · 异常 y」，点了展开服务清单；右半显示运行时个数，
  点了进环境页。宫格里的「环境」入口撤掉，环境统一从这张卡进。
  卡片首次出现自动插在服务清单前面。
- 2026-11-19 服务/环境卡向「文件」卡看齐（1.2.6 / versionCode 26）：数字与说明同一行
  （「6/6 全部正常」「10 个运行时」），不再多占一行；无线设备保活不再是服务，
  回到定时任务页展示（它是挂在排班里的运维脚本，无监听端口、无独立进程）。
- 2026-11-19 首页汇总卡改 2×2（1.2.7 / versionCode 27）：文件 / 定时任务 / 服务 / 环境四格同卡，
  服务格点进新的「服务」子页面（守护行 + 逐条服务 + 隧道 + 启停 + 日志），首页不再留服务折叠栏；
  设备卡的折叠栏撤掉，Mac 指标常驻展示。定时任务卡把「每 1.5 小时」这类周期与「每天 03:40」
  分开表达：巡检任务大字写周期、不显示改时刻入口，每日任务仍写时刻。
- 2026-11-19 子页面只留一层（1.2.8 / versionCode 28）：任何子页面里再点开别的页面都顶掉当前页，
  返回一下即回首页；修掉快速连点首页不同格子时子页面叠成多层、要连按几次返回才能退干净的问题。
  设备卡不再有「设备 / Mac」标题行，六格指标直接从卡顶开始。
- 2026-11-21 组件库输入框上下溢出渐隐加强（用户定：现在看不出）：浓度 0.55 → 0.9，渐隐带 8dp → 16dp
  （越过 12dp 内边距压到第一行字上）。之前「压到六成」是因为把浓度和渐隐带一起想成脏斑，实际渐隐带只铺在
  内边距里就等于卡面叠卡面，什么都没画出来。`FathomOverflowFade` 样品、登记表与 `tools/component_doc.py`
  的浓度口径同步改；其余调用方（信息流、正文滚动区）仍是满浓度 1，不动。
- 2026-11-21 环境页页头右上角加「检查全部」（1.2.9 / versionCode 29）：逐个串行检查已安装的运行时，
  跑完自动恢复；未安装的没有检查对象直接跳过、清单为空时按钮置灰。底部的
  「这里只做检查；升级由后台 AI 执行…」说明删掉（用户定），口径仍留在文件头注释与本清单第 28 行。
- 2026-11-21 浏览器「应用」栏的「图表」退役（守护侧改动，App 代码零改动）：架构图现在由 AI 直接出图、
  看图走浏览器自带的图片预览，守护那套图库链路没人用。删登记表 `diagrams` 条目、`Core/h5/diagrams/` 插件页、
  `/api/v1/diagram/list|view|open`、`POST /v1/diagram/render`（含 `guard_diagram_render` MCP 工具）、
  `guard/diagrams.py`、`api/diagrams.py`、`scripts/diagram-svg-export.mjs` 与 `DIAGRAM_ROOT` 配置；
  应用栏剩手指跟踪 / 视线焦点 / 五子棋 / 象棋四格。
- 2026-11-21 环境页「检查全部」改真并发（1.3.0 / versionCode 30）：上一版是逐个串行等回流，
  点位多时排队明显；现在每个运行时各自 async 同时发出，谁先回来谁先落卡，全部回来才把按钮从
  「检查中…」恢复；单个卡片自己点「检查」与批量共用同一路径，同一 id 在跑时跳过，不重复发。
- 2026-11-21 额度页 Command Code 卡片的「本月」一行补上截止时刻（守护侧零改动，App 改 `QuotaDirect`）：
  月度池 `/alpha/billing/credits` 只回 fiveHour/weekly 两个窗口的 resetAt，没有月度重置字段，
  所以此前那一行只有百分比、右边空白。现在多打一跳 `GET /alpha/billing/subscriptions` 取
  `currentPeriodEnd`（本计费周期末，如 2026-12-15 02:15 UTC）写进 monthly.resetsAt；
  取不到就空着不猜，不拿周期起点或订阅创建时间冒充。
- 2026-11-22 AI资产子页面不再挂侧边栏把手（0.6.3 / versionCode 34）：从列表点进去的那一层
  （组件详情、记忆整篇、梦境整篇、搜索命中段、设置与接口地址、梦境列表）连同侧栏一起收掉，
  页头 `startInset` 归零，标题从 `pageEdge` 起；返回上一级后把手与平板常驻栏按离开时的开合状态回来。
  顶层菜单页（搜索、各份文档、组件库清单、功能模块、记忆列表、字体）照旧保留把手。
  组件库的「清单 → 组件页」二级栈由 `ComponentLibraryApp` 自己持有，通过 `onDetail` 回报给
  `DevDocsApp`（`SideEffect`，进详情那一帧就生效，不闪一下把手）。
  文档搜索的 `ref` 解析同时改对：服务端给的是 `GET /v1/docs/{id}`，按路径段取并 URL 解码，
  原先按引号取，接口一改就解析不到板块、命中只能落到片段页。
- 2026-11-22 页面自己的侧栏改回真侧栏、正文两侧边距复原（0.6.4 / versionCode 35）：
  文档目录、记忆分类、功能模块树原先塞在正文区里当兄弟层，左右各让 `pageEdge`，
  于是面板缩进正文、右边空一截、顶栏也没被盖住；现在挂在整页最外层（下拉刷新之外），
  通高贴边、盖住页头，手机统一走 `DocsPageSidePanel`。
  组件库清单页与详情页外层各多包了一条 `DocsPageColumn`，两层边距叠成两侧 40dp，
  正文被往里挤；改成一层只包一条，横向栏由清单页/详情页自己负责。
- 2026-11-23 浏览器加「扫一扫」：桌面图标长按菜单里多一条「扫一扫」（静态快捷方式
  `res/xml/shortcuts.xml` + action `com.lbzz.browser.action.SCAN`），点了直接开扫码页；
  书签首页右上角那颗「新建标签」换成扫描图标，新建标签只留侧栏右上角（侧栏页头不再显示
  「N 个标签页」计数，网页页那一格也去掉、整排让给地址栏）。扫码页相机用 CameraX 出帧、ZXing 纯 Java 解码（不依赖 Play 服务、
  离线可用，约 9 帧/秒），框外压暗、四角取景、可开手电筒，右上角还能从图库挑一张图识别
  （系统照片选择器，不需要存储权限；长边降到 1600px 后先混合二值化、不行再换全局直方图）；
  识别到内容按链接处理、不弹卡片：网页链接（含裸域名）直接在本浏览器打开；`tg://login?token=…`、
  `weixin://`、`mailto:` 这类 App 链接交给系统找对应应用打开（没有应用认领才提示并落到结果卡）；
  其它纯文本才停在结果卡上给「复制」，返回键先收结果卡再退出扫码。
