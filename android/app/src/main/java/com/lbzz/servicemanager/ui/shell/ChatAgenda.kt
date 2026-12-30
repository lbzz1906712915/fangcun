package com.lbzz.servicemanager.ui.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lbzz.servicemanager.ui.feature.chat.ChatSessionMeta

/**
 * 会话清单的跨页真源：聊天页写、抽屉读。
 *
 * 抽屉挂在 [GuardApp] 上（聊天页与工具页共用），清单与运行状态仍在聊天页里取，
 * 这里只做搬运：聊天页每帧同步一份，抽屉按住状态高亮、点条目回聊天页。
 * 分支/删除要动聊天页里的状态，所以动作由聊天页注册回来，抽屉只负责触发。
 */
object ChatAgenda {
    var sessions by mutableStateOf<List<ChatSessionMeta>>(emptyList())
    var currentId by mutableStateOf<String?>(null)
    /** 当前设备 id：区分 running/peerRunning 两套状态属于哪台机器。 */
    var activeDeviceId by mutableStateOf("")
    var running by mutableStateOf<Set<String>>(emptySet())
    var waiting by mutableStateOf<Map<String, Set<String>>>(emptyMap())
    var compacting by mutableStateOf<Set<String>>(emptySet())
    /** 非当前设备的运行态（设备 id -> 会话 id）：会话清单汇总多机后，呼吸灯要按归属设备取。 */
    var peerRunning by mutableStateOf<Map<String, Set<String>>>(emptyMap())
    var peerWaiting by mutableStateOf<Map<String, Map<String, Set<String>>>>(emptyMap())
    var peerCompacting by mutableStateOf<Map<String, Set<String>>>(emptyMap())
    /** 用户锁住的会话：行首挂锁标，深夜记忆提炼后原文保留。 */
    var locks by mutableStateOf<Set<String>>(emptySet())
    /** 从归档里拉回普通列表的会话：旧会话按日期进归档，取消归档后要先留在这边。 */
    var restored by mutableStateOf<Set<String>>(emptySet())
    var error by mutableStateOf<String?>(null)

    /** 抽屉点了条目："" 表示新建会话，其余是会话 id；聊天页消费后清空。 */
    var openRequest by mutableStateOf<String?>(null)

    /** 聊天页注册的动作。 */
    var fork: (ChatSessionMeta) -> Unit = {}
    var remove: (ChatSessionMeta) -> Unit = {}
    var lock: (ChatSessionMeta, Boolean) -> Unit = { _, _ -> }
    var archive: (ChatSessionMeta, Boolean) -> Unit = { _, _ -> }

    /** 切了设备：清单要按新设备重拉（每台机器的会话各不相干）。 */
    var reload: () -> Unit = {}

    private fun isHost(meta: ChatSessionMeta): Boolean =
        meta.deviceId.isBlank() || meta.deviceId == activeDeviceId

    fun isRunning(meta: ChatSessionMeta): Boolean =
        if (isHost(meta)) meta.id in running else meta.id in peerRunning[meta.deviceId].orEmpty()

    fun isWaiting(meta: ChatSessionMeta): Boolean =
        if (isHost(meta)) {
            waiting[meta.id]?.isNotEmpty() == true
        } else {
            peerWaiting[meta.deviceId]?.get(meta.id)?.isNotEmpty() == true
        }

    fun isCompacting(meta: ChatSessionMeta): Boolean =
        if (isHost(meta)) meta.id in compacting else meta.id in peerCompacting[meta.deviceId].orEmpty()
}
