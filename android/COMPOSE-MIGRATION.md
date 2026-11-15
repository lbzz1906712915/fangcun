# 原生 Compose 重写计划（守护 服务管理器）

## 现状

- 旧界面：`app/src/main/java/com/lbzz/servicemanager/MainActivity.kt`，11375 行，纯命令式 View（LinearLayout/FrameLayout 手工搭），XML 布局 + 42 处零散 `animate()`。
- 业务逻辑分散在同一文件内（接口请求、页面栈、手势、相机、浏览器、番茄钟壳）。
- 现有契约（不可丢）：平板三栏、导航纯滑动（聊天页左 / 首页右）、滑动与点按隔离、共享组件唯一入口、图标一律矢量、动态词典与诚实状态、首页卡片长按排序。

## 工具链（已就位，2026-11-13）

| 项 | 升级前 | 现在 |
| --- | --- | --- |
| AGP | 8.10.1 | 8.12.3 |
| Kotlin | 2.1.0 | 2.4.21 + compose 插件 |
| Gradle | 8.13 | 8.14.4 |
| compileSdk | 34 | 36（platform 36 已装） |
| Compose | — | BOM 2026.03.01（Compose 1.10.6，compileSdk 36 能用的最后一档稳定版） |

`gradle.properties` 加 `org.gradle.jvmargs=-Xmx4g`：Compose 依赖进来后 D8 合 dex 在默认 512MB 堆上 OOM。

## 动效口径（`ui/GuardMotion.kt`，全 App 一处生效）

- `Motion.spatial`：位移/尺寸主弹簧，damping 0.86 / stiffness 620（≈260ms 稳定）。
- `Motion.spatialFast`：按下反馈、开关，damping 0.9 / stiffness 1400。
- `Motion.fade`：仅透明度/颜色，160ms。
- 按压统一 `Modifier.pressFeedback()`：只改 `graphicsLayer` 缩放（0.972），不触发重排。
- 触觉统一走 `Haptics`：tap / confirm / reject / longPress / grab。

## 结构

```
ui/
  GuardTheme.kt        颜色照抄 res/values/colors.xml；Typography 紧一档
  GuardMotion.kt       弹簧、按压、触觉
  components/          卡片、胶囊按钮、行、开关行、展开卡、进度条（唯一共享入口）
  MotionSampleActivity 动效样板间（迁移期临时 launcher 入口，迁完删）
  shell/               应用外壳（ViewPager2 等效的两页横滑 + 页面栈）——待建
  feature/             按页面拆：chat / home / files / practice / models / browser / vault / quota / tunnel / mac / pomodoro
```

## 迁移顺序（每次提交都能装机跑）

1. **外壳**：单 Activity + Compose，横向两页（聊天页在左、首页在右）用 `HorizontalPager` 复刻纯滑动语义，页面栈用 `AnimatedContent` + 返回手势预测。
2. **首页服务卡**：卡片列表 → 三栏 `LazyVerticalGrid`（栏宽门槛 250dp）→ 长按排序（`detectDragGesturesAfterLongPress` + 开洞让位预览）。
3. **聊天页**：消息流 + composer（附件条、+ 号菜单、Markdown 表格）。
4. 文件页 / 实践页 / 模型页 / 扩展容器（WebView 保留原生壳）/ 额度 / 隧道 / Mac 快照 / 番茄钟。
5. 旧 `MainActivity` 与 `res/layout/*.xml` 删除，`MotionSampleActivity` 删除。

## 待确认

- 动效样板间手感（弹簧参数、按压缩放幅度）需要在真机上看一眼再定，之后不凭理论换算改。
- 聊天页与首页的横滑用 `HorizontalPager` 还是自定义 `anchoredDraggable`：取决于是否要保留"跟手过半才换页"的旧判定（旧口径见 `guard-app-interaction-contract`）。
