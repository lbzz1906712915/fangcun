# 原生 Compose 重写（已完成，留档）

2026-11-14 迁完：旧 `MainActivity.kt`（11375 行命令式 View）、全部 View 页面、自定义 View 与
`res/layout/*.xml` 已删除，启动入口在 `.ui.GuardComposeActivity`，外壳 `ui/shell/GuardApp.kt` 是
ViewPager2 两页横滑（聊天页在左、首页在右）。

- 迁移规则（什么算真迁移、四步顺序、启动入口什么时候切）见开发文档「工程细则·View → Compose 迁移」。
- 动效参数与按压反馈见 `components/.../FathomMotion.kt`，组件用法见开发文档「组件库」。
- 迁移期保留的契约（平板三栏、纯滑动切页、滑动与点按隔离、共享组件唯一入口、图标一律矢量、动态词典与诚实状态、首页卡片长按排序）都已在新界面里落实，验收清单见 `FEATURE-CHECKLIST.md`。

## 工具链留档

| 项 | 迁移前 | 迁移后 |
| --- | --- | --- |
| AGP | 8.10.1 | 8.12.3 |
| Kotlin | 2.1.0 | 2.4.21 + compose 插件 |
| Gradle | 8.13 | 8.14.4 |
| compileSdk | 34 | 36 |
| Compose | — | BOM 2026.03.01（Compose 1.10.6） |

当前真值看 `gradle/libs.versions.toml` 与各模块 `build.gradle.kts`，不抄到别处。
`gradle.properties` 的 `org.gradle.jvmargs=-Xmx4g` 是 Compose 依赖进来后 D8 合 dex 的硬要求，别调小。
