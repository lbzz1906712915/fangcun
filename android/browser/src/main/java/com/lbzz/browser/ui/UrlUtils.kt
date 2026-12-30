package com.lbzz.browser.ui

import android.net.Uri
import java.net.URL
import java.net.URLEncoder

private val IP_HOST = Regex("^\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?(/.*)?$")
private val LOCAL_HOST = Regex("^localhost(:\\d+)?(/.*)?$", RegexOption.IGNORE_CASE)
private val DOMAIN_HOST = Regex("^([a-zA-Z0-9-]+\\.)+[a-zA-Z]{2,}(:\\d+)?(/.*)?$")

/** 像不像可以直接打开的网址：http(s)、IP、localhost、裸域名；其它 scheme（file:/javascript:/intent:）一律不认。 */
internal fun httpUrlOrNull(raw: String): String? {
    val s = raw.trim()
    if (s.isEmpty()) return null
    if (s.startsWith("https://") || s.startsWith("http://")) return s
    return when {
        IP_HOST.matches(s) || LOCAL_HOST.matches(s) -> "http://$s"
        DOMAIN_HOST.matches(s) -> "https://$s"
        else -> null
    }
}

/** 输入框口径（2026-11-13 用户定）：像地址就直接跳，否则用设置里选的搜索引擎。 */
internal fun browserUrlFor(raw: String): String {
    val s = raw.trim()
    if (s.isEmpty()) return ""
    return httpUrlOrNull(s) ?: (BrowserTheme.searchEngine.queryPrefix + URLEncoder.encode(s, "UTF-8"))
}

internal fun isHttpUrl(url: String): Boolean = try {
    val scheme = Uri.parse(url).scheme?.lowercase()
    scheme == "http" || scheme == "https"
} catch (_: Exception) {
    false
}

/** 主机名（小写、去掉 www.）：历史/书签显示与密钥库匹配共用这一份口径。 */
internal fun browserHost(url: String): String? = try {
    Uri.parse(url).host?.lowercase()?.removePrefix("www.")
} catch (_: Exception) {
    null
}

/** 站点根（协议＋主机＋端口）：`https://a.com/x?y` → `https://a.com`；图标缓存与 favicon 兜底都按它归并。 */
internal fun siteRootOf(url: String): String? = try {
    val u = URL(url)
    if (u.protocol == "http" || u.protocol == "https") "${u.protocol}://${u.authority}" else null
} catch (_: Exception) {
    null
}

internal fun <T> Set<T>.toggled(item: T): Set<T> = if (item in this) this - item else this + item
