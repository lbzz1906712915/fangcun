# components · 组件库公共模块

Android library 模块（`:gallery:components`），挂在这个工程里由「组件库 App」**拥有**，放设计系统与共享组件；
方寸和浏览器只是消费者（2026-11-18 用户定：公共模块放组件库，方寸只承担调试宿主）。
**取值、规则、入库流程都不在这里写**——权威口径是 `FathomCatalog.kt` 本体（AI资产 App 的组件页与 AI 的
`assets/components.json` 都从它来），查组件用 `python3 tools/component-lookup.py <关键词>`。

```
gallery/components/src/main/java/com/lbzz/guard/components/
├── FathomTokens.kt          # 间距/圆角/字号/时长/断点 token（唯一取值来源）
├── FathomTheme.kt           # 调色板、FathomColors、MaterialTheme 装配
├── FathomFonts.kt           # Inter / IBM Plex Mono（字体资源在本模块 res/font）
├── FathomMotion.kt          # 弹簧、按压反馈、触觉
├── FathomComponents.kt      # 基础组件：卡片/行/按钮/开关/展开卡/进度条
├── FathomCatalog.kt         # 组件登记表（机械闸门与文档生成的数据源）
├── gallery/FathomSamples.kt # 组件样品，改完先在这里看
└── 其余 *.kt                # 按场景分包：Chat / Doc / Drawer / Loading / Markdown / Notice / Number / Refresh / Orb
```

## 机械闸门

`tools/check-design-rules.py` 接在 `preBuild`，任何模块构建都会先跑：裸写颜色与字号、在
`ui/feature/**` 直接 import 平台 View、新组件未登记、玻璃雾面写死（页面一律 `Auto` 跟主题：
浅色白雾、深色黑雾），任一命中就不过。
`tools/gen-component-doc.py --check` 另外保证「组件库」文档与登记表一致。

页面侧只需 `implementation(project(":gallery:components"))`，字体资源随模块合并，页面不写 `R.font.*`。
