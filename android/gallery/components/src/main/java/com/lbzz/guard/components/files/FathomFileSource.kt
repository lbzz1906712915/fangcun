package com.lbzz.guard.components.files

import org.json.JSONObject

/**
 * 文件打开的数据面：组件只认这一份接口，各 App 用自己的连接层实现它。
 *
 * 三条腿各管一件事：
 * - [json] / [post]：内容、目录、写回这类 JSON 接口（相对路径，带查询串）；失败直接抛，文案保留服务端 message；
 * - [baseUrl]：raw / 预览位图 / MediaPlayer 只认绝对地址，给一个当前真能通的基址，连不上返回 null；
 * - [deviceId]：管理面按设备白名单校验，raw 与预览请求都要带。
 *
 * 方寸与 AI资产各有一套基址解析（探活换档口径不同），所以不在组件里统一实现。
 */
interface FathomFileSource {
    /** GET 一条 JSON 接口；`path` 是相对路径（含查询串）。 */
    suspend fun json(path: String): JSONObject

    /** POST 一段 JSON（写回文件正文用）；回包仍是 JSON。 */
    suspend fun post(path: String, body: JSONObject): JSONObject

    /** 字节流与媒体播放用的绝对基址；连不上守护时返回 null。 */
    suspend fun baseUrl(): String?

    /** 设备标识：raw / 预览请求带 `X-Device-ID`，MediaPlayer 带 `device_id` 查询参数。 */
    val deviceId: String

    /** 配对令牌：普通请求带 Authorization 头；MediaPlayer 这类发不了头的客户端带 token 查询参数。 */
    val authToken: String get() = ""
}
