pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "GuardServiceManager"
include(":app")
// 公共组件归属组件库 App（2026-11-18 用户定）：设计系统与共享组件是 :gallery:components，
// 方寸和浏览器只是消费者，不许再把组件放回工程根
include(":gallery")
include(":gallery:components")
// 「浏览器」独立 App（2026-11-17 用户定）：浏览页从方寸整体搬出，各自装机
include(":browser")
// 「扫描」独立 App（2026-12-24 用户定）：3D 建模从浏览器 H5 拆成原生 App，不走 WebView
include(":scan")
