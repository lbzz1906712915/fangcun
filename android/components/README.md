# components · 守护 App 组件库

这是 守护 服务管理器（守护 App）的设计系统与共享组件，Android library 模块（`:components`）。
目的不是"多一个目录"，而是把 AI 写界面的自由度收窄到可审查的范围：颜色、字号、间距、
圆角、动效时长只有一套取值，基础交互只有一个实现，新组件必须先登记才能被页面引用。

```
components/src/main/java/com/lbzz/guard/components/
├── GuardTokens.kt        # 间距/圆角/字号/时长 token（唯一取值来源）
├── GuardTheme.kt         # GuardColors + MaterialTheme 装配
├── GuardFonts.kt         # Inter / IBM Plex Mono（字体资源在本模块 res/font）
├── GuardMotion.kt        # 动效参数、触觉反馈、按压缩放
├── GuardType.kt          # View 层的字号别名（数值来自 GuardTokens）
├── GuardComponents.kt    # 基础组件：卡片/行/按钮/开关/展开卡/进度条
├── AnimatedHeightLayout.kt # View 层换块/折叠的高度弹簧（骨架→真值、展开收起）
├── WorkingOrb.kt         # 点阵球（自定义 View + Compose 包装）
├── GuardCatalog.kt       # 组件登记表（机械闸门的数据源）
└── gallery/ComponentGallery.kt  # 组件画廊，改完先在这里看
```

## 规则（构建前自动检查）

`tools/check-design-rules.py` 接在 `preBuild` 上，任何模块构建都会先跑：

1. `app/**/ui/**` 不许裸写颜色 `Color(0x…)`，取 `GuardColors`；
2. `app/**/ui/**` 不许裸写字号 `13.5.sp`，取 `GuardText` 或 `MaterialTheme.typography`；
3. `ui/feature/**`、`ui/shell/**` 不许 import `android.widget.*` / `android.view.View`；
4. 本模块每个公开 `@Composable` 必须在 `GuardCatalog.kt` 登记（`gallery/` 与设计系统本体除外）。

检查不过就不出包——这是"约定"和"约束"的区别。

## 新增一个组件

1. 在 `GuardComponents.kt`（或新建同包文件）里实现，复用 `GuardSpace/GuardRadius/GuardText/GuardMotion`；
2. 在 `GuardCatalog.kt` 加一条：函数名、一句话用途、关键参数、源文件路径；
3. 在 `gallery/ComponentGallery.kt` 摆一个真实样品（能点的要能点）；
4. 跑一次构建：闸门过 + 画廊里看效果，再让页面引用。

## 页面侧怎么用

```kotlin
import com.lbzz.guard.components.*
import com.lbzz.guard.components.gallery.ComponentGallery
```

`app` 模块已 `implementation(project(":components"))`，字体资源也随模块合并，
页面不必再自己加载 ttf，也不要在页面里写 `R.font.*`。

画廊入口：新版外壳 `GuardComposeActivity` → 聊天占位页「组件库」按钮 → `GalleryActivity`。
