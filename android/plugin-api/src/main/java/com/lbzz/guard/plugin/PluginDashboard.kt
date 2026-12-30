package com.lbzz.guard.plugin

import org.json.JSONArray
import org.json.JSONObject

data class DashService(
    val id: String,
    val name: String,
    val port: Int,
    val running: Boolean,
    val healthy: Boolean,
    val process: String,
    val taskId: String,
    val hasLogs: Boolean,
)

data class DashMetrics(
    val cpu: Double?,
    val memory: Double?,
    val disk: Double?,
    val battery: Double?,
    val uptimeSeconds: Double?,
)

data class DashSnapshot(
    val version: String,
    val autoRelaunch: Boolean?,
    val services: List<DashService>,
    val mac: DashMetrics?,
    val macName: String,
)

data class DashProc(val name: String, val pid: Int, val cpu: Double, val memory: Double)
data class DashVolume(val volume: Int, val muted: Boolean)

private fun JSONObject.optDoubleOrNull(key: String): Double? =
    if (has(key) && !isNull(key)) optDouble(key).takeUnless { it.isNaN() } else null

fun parseSnapshot(root: JSONObject): DashSnapshot {
    val units = root.optJSONArray("units") ?: JSONArray()
    val byId = HashMap<String, JSONObject>()
    for (i in 0 until units.length()) {
        val u = units.optJSONObject(i) ?: continue
        val id = u.optString("id")
        if (id.isNotBlank()) byId[id] = u
    }
    val services = ArrayList<DashService>()
    val order = root.optJSONArray("servicesOrder") ?: JSONArray()
    for (i in 0 until order.length()) {
        val id = order.optString(i)
        val unit = byId[id] ?: continue
        val detail = unit.optJSONObject("detail") ?: JSONObject()
        val status = unit.optString("status")
        services.add(
            DashService(
                id = id,
                name = unit.optString("name").ifBlank { detail.optString("name") }.ifBlank { id },
                port = detail.optInt("port").takeIf { it > 0 } ?: unit.optInt("port"),
                running = status != "stopped" && status != "disabled" &&
                    detail.optBoolean("running", status != "stopped"),
                healthy = unit.optBoolean("healthy"),
                process = detail.optString("process"),
                taskId = unit.optString("taskId").takeUnless { it.isBlank() || it == "null" }.orEmpty(),
                hasLogs = detail.optBoolean("hasLogs", detail.optInt("port") > 0),
            ),
        )
    }
    val macUnit = (root.optJSONArray("devices") ?: JSONArray()).let { arr ->
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .firstOrNull { it.optString("key") == "mac" }
    }
    val m = macUnit?.optJSONObject("metrics")
    return DashSnapshot(
        version = root.optString("version"),
        autoRelaunch = if (root.has("autoRelaunch") && !root.isNull("autoRelaunch")) {
            root.optBoolean("autoRelaunch")
        } else {
            null
        },
        services = services,
        mac = m?.let {
            DashMetrics(
                cpu = it.optDoubleOrNull("cpuPercent"),
                memory = it.optDoubleOrNull("memoryPercent"),
                disk = it.optDoubleOrNull("diskPercent"),
                battery = it.optDoubleOrNull("batteryPercent"),
                uptimeSeconds = it.optDoubleOrNull("uptimeSeconds"),
            )
        },
        macName = macUnit?.optString("name").orEmpty().ifBlank { "我的 Mac" },
    )
}

fun parseVolume(root: JSONObject): DashVolume = DashVolume(
    volume = root.optInt("volume", 0).coerceIn(0, 100),
    muted = root.optBoolean("muted", false),
)

fun parseProcesses(root: JSONObject): List<DashProc> {
    val arr = root.optJSONArray("processes") ?: return emptyList()
    val out = ArrayList<DashProc>(arr.length())
    for (i in 0 until arr.length()) {
        val p = arr.optJSONObject(i) ?: continue
        if (!p.optBoolean("closable", false)) continue
        val cpu = p.optDouble("cpuPercent", 0.0)
        val memory = p.optDouble("memoryPercent", 0.0)
        if (cpu + memory < 1.0) continue
        out.add(
            DashProc(
                name = p.optString("name").ifBlank { "未知进程" },
                pid = p.optInt("pid"),
                cpu = cpu,
                memory = memory,
            ),
        )
    }
    return out.sortedByDescending { it.cpu + it.memory }
}
