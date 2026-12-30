# components · 组件库公共模块

Android library 模块（`:gallery:components`），挂在这个工程里由「AI资产」App（`gallery` 模块，包名
`com.lbzz.componentlibrary`）**拥有**，放设计系统与共享组件，展示也在它的「组件库」板块里——没有独立的
「组件库 App」；方寸和浏览器只是消费者（2026-11-18 用户定：公共模块放组件库，方寸只承担调试宿主）。
**取值、规则、入库流程都不在这里写**——规则只留有闸门的那几条（`tools/check-design-rules.py` 的 R1–R8），
组件本体的口径是 `FathomCatalog.kt`（AI资产 App 的组件页与 AI 的 `assets/components.json` 都从它来），
在 `fangcun/android` 目录下查组件用 `python3 tools/component-lookup.py <关键词>`。

```
gallery/components/src/main/java/com/lbzz/guard/components/
├── FathomTokens.kt          # 间距/圆角/字号/时长/断点 token（唯一取值来源）
├── FathomTheme.kt           # 调色板、FathomColors、MaterialTheme 装配
├── FathomFonts.kt           # Inter / IBM Plex Mono（字体资源在本模块 res/font）
├── FathomMotion.kt          # 弹簧、按压反馈、触觉
├── FathomComponents.kt      # 基础组件：卡片/行/按钮/开关/展开卡/进度条
├── FathomFade.kt            # 通用淡入淡出容器（显隐只改透明度）
├── LoadingComponents.kt     # 加载三档：行内 LoadingHint / 整块 LoadingBlock / 整屏 FathomFullScreenLoading
├── FathomCatalog.kt         # 组件登记表（机械闸门与文档生成的数据源）
├── gallery/FathomSamples.kt # 组件样品，改完先在这里看
└── 其余 *.kt                # 按场景分包：Chat / Doc / Drawer / Markdown / Notice / Number / Refresh
```

## 分组

登记表每条都要填 `group = FathomGroup.X`，组件页按组分段，`assets/components.json` 里另有 `groups` 总览。
组是固定的九个，新组件挑一个现成的组，不要新造：

| 组 | 装什么 |
| --- | --- |
| 按钮与操作 `Action` | 按钮、图标钮、开关、分段、滑条、进度条、芯片 |
| 容器与排版 `Container` | 卡片、列表行、分隔线、展开卡、页面层、表格、宫格排序 |
| 输入 `Input` | 输入框、聊天输入栏 |
| 导航与抽屉 `Navigation` | 抽屉、侧栏、回到顶部、横滑侧滑、拖拽调宽 |
| 浮层与菜单 `Overlay` | 对话框、菜单、气泡菜单、通知条 |
| 玻璃与背景 `Glass` | 玻璃面、玻璃图标钮、背景模糊源 |
| 加载与状态 `Feedback` | 加载三档、整屏折光、进行中球、空态、下拉刷新 |
| 动效与过渡 `Motion` | 淡入淡出容器、溢出渐隐 |
| 内容展示 `Content` | 消息气泡、工具步骤行、Markdown、文档正文、数字滚动 |

两条成体系的口径：

- **加载态三档**：行内 `LoadingHint`、整块 `LoadingBlock`、整屏 `FathomFullScreenLoading`（画面本体是 `FoldLightField`，
  加载完成整屏淡掉、内容同时露脸）。页面不许自己拼转圈 + 灰字。
- **淡入淡出**：显隐一律套 `FathomFade`；整块内容从无到有传 `reveal = true` 走长一档，页面不要自己写 alpha 动画。

## 机械闸门

`tools/check-design-rules.py` 接在 `preBuild`，任何模块构建都会先跑：裸写颜色与字号、在
`ui/feature/**` 直接 import 平台 View、新组件未登记、玻璃雾面写死（页面一律 `Auto` 跟主题：
浅色白雾、深色黑雾），任一命中就不过。
`tools/gen-component-doc.py --check` 另外保证「组件库」文档与登记表一致。

页面侧只需 `implementation(project(":gallery:components"))`，字体资源随模块合并，页面不写 `R.font.*`。
