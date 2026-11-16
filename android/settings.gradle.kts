pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "GuardServiceManager"
include(":app")
include(":components")
include(":gallery")
// 「浏览器」独立 App（2026-11-17 用户定）：浏览页从方寸整体搬出，各自装机
include(":browser")
