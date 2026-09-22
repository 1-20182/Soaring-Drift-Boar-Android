package com.melodyflow.app.sync

import android.content.Context
import android.content.SharedPreferences
import android.net.wifi.WifiManager
import android.util.Log
import com.melodyflow.app.data.MusicRepository
import com.melodyflow.app.data.NeteaseAuthManager
import com.melodyflow.app.data.QqAuthManager
import com.melodyflow.app.db.FavoriteEntity
import com.melodyflow.app.db.HistoryEntity
import com.melodyflow.app.listentogether.ListenTogetherManager
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.IHTTPSession
import fi.iki.elonen.NanoHTTPD.Method
import fi.iki.elonen.NanoHTTPD.Response
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * 多端同步管理器（局域网，对齐桌面端 electron/sync.js 协议）。
 *
 * - UDP 广播发现（端口 9891）：手机/桌面互相广播在线，并监听对端
 * - HTTP 推送服务（端口 9890，NanoHTTPD）：接收对端 POST 的「同步包」
 * - 设备 ID 持久化（SharedPreferences），用于去重 + 校验推送目标
 *
 * 协议（与桌面端一致）：
 *   广播 announce: { t:"mf-sync", id, name, type:"phone"|"desktop", port, ver }
 *   推送 POST /mf-sync/push: { from:{id,name,type}, toId, payload:{netease,qq,favorites,history} }
 *   握手 GET  /mf-sync/ping -> { ok, id, name, type, port }
 *
 * 方向：谁发起谁推送。手机点桌面 -> 手机把数据推到桌面；桌面点手机 -> 桌面推到手机。
 * 接收方落盘：cookies 写入 NeteaseAuthManager/QqAuthManager，收藏/历史按 id 合并进 Room。
 */
class LanSyncManager(private val context: Context) {

    companion object {
        const val SYNC_PORT = 9890
        const val DISCOVERY_PORT = 9891
        const val PROTOCOL = "mf-sync"
        const val VER = 1
        private const val PREFS_NAME = "mf_lan_sync"
        private const val KEY_DEVICE_ID = "device_id"
        private const val STALE_MS = 12000L

        fun getDeviceId(ctx: Context): String {
            val prefs = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            var id = prefs.getString(KEY_DEVICE_ID, "")
            if (id.isNullOrBlank()) {
                id = UUID.randomUUID().toString()
                prefs.edit().putString(KEY_DEVICE_ID, id).apply()
            }
            return id
        }

        fun getDeviceName(ctx: Context): String {
            val prefs = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            var name = prefs.getString("device_name", "")
            if (name.isNullOrBlank()) {
                name = android.os.Build.MODEL ?: "MelodyFlow手机"
                prefs.edit().putString("device_name", name).apply()
            }
            return name
        }

        /** 局域网 IP（复用一起听歌的成熟实现，处理双卡/Android12+ 退化） */
        fun getLocalIpAddress(ctx: Context): String = ListenTogetherManager.getLocalIpAddress(ctx)
    }

    data class Device(
        val id: String,
        val name: String,
        val type: String,        // "phone" | "desktop"
        val ip: String,
        val port: Int
    )

    private data class DeviceRec(val device: Device, val last: Long)

    private val TAG = "LanSync"
    private val myId = getDeviceId(context)
    private val myName = getDeviceName(context)

    private val deviceMap = ConcurrentHashMap<String, DeviceRec>()
    private var server: SyncHttpServer? = null
    private var broadcastThread: Thread? = null
    private var listenThread: Thread? = null
    private var listenSocket: DatagramSocket? = null

    var onDeviceFound: ((Device) -> Unit)? = null

    // ===================== HTTP 推送服务（常驻接收对端） =====================
    fun startServer() {
        if (server != null) return
        try {
            server = SyncHttpServer()
            server?.start(0)   // 0 = 无限超时，避免长连接被 SO_TIMEOUT 掐断
            Log.d(TAG, "sync http server on :$SYNC_PORT")
        } catch (e: Exception) {
            Log.e(TAG, "startServer failed", e)
        }
    }

    fun stopServer() {
        try { server?.stop() } catch (_: Exception) {}
        server = null
    }

    private inner class SyncHttpServer : NanoHTTPD(SYNC_PORT) {
        override fun serve(session: IHTTPSession): Response {
            val uri = session.uri
            if (session.method === Method.GET && uri == "/mf-sync/ping") {
                return json(Response.Status.OK, JSONObject().apply {
                    put("ok", true); put("id", myId); put("name", myName); put("type", "phone"); put("port", SYNC_PORT)
                }.toString())
            }
            if (session.method === Method.POST && uri == "/mf-sync/push") {
                val body = try { readBody(session) } catch (e: Exception) { "" }
                val json = try { JSONObject(body) } catch (e: Exception) { JSONObject() }
                if (json.optString("toId") != myId) {
                    return json(Response.Status.FORBIDDEN, "{\"ok\":false,\"error\":\"not_target\"}")
                }
                val summary = applyPayload(json.optJSONObject("payload") ?: JSONObject())
                return json(Response.Status.OK, JSONObject().apply {
                    put("ok", true)
                    put("netease", summary.netease)
                    put("qq", summary.qq)
                    put("favorites", summary.favorites)
                    put("history", summary.history)
                }.toString())
            }
            return json(Response.Status.NOT_FOUND, "{\"ok\":false,\"error\":\"not_found\"}")
        }
    }

    private fun readBody(session: IHTTPSession): String {
        val input = session.inputStream
        val bytes = input.readBytes()
        return String(bytes, Charsets.UTF_8)
    }

    private fun json(status: Response.Status, text: String): Response {
        val r = NanoHTTPD.newFixedLengthResponse(status, "application/json; charset=utf-8", text)
        r.addHeader("Access-Control-Allow-Origin", "*")
        return r
    }

    /** 接收对端推送并落盘：cookies 写认证管理器，收藏/历史按 id 合并进 Room */
    private fun applyPayload(pl: JSONObject): Summary {
        var netease = false; var qq = false; var fav = 0; var hist = 0
        try {
            val repo = MusicRepository.getInstance(context)
            val neObj = pl.optJSONObject("netease")
            if (neObj != null && neObj.optString("cookie").isNotBlank()) {
                NeteaseAuthManager.saveLogin(
                    neObj.optString("cookie"),
                    neObj.optLong("uid", 0L),
                    neObj.optString("nickname", ""),
                    "",
                    "synced"
                )
                netease = true
            }
            val qqObj = pl.optJSONObject("qq")
            if (qqObj != null && qqObj.optString("cookie").isNotBlank()) {
                QqAuthManager.saveLogin(
                    qqObj.optString("cookie"),
                    qqObj.optString("uin", ""),
                    qqObj.optString("nickname", ""),
                    "",
                    "synced"
                )
                qq = true
            }
            val favList = mutableListOf<FavoriteEntity>()
            val favArr = pl.optJSONArray("favorites") ?: JSONArray()
            for (i in 0 until favArr.length()) {
                val o = favArr.getJSONObject(i)
                favList.add(FavoriteEntity(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    artist = o.optString("artist"),
                    album = o.optString("album"),
                    pic = o.optString("pic"),
                    url = o.optString("url", ""),
                    vid = o.optString("vid", ""),
                    source = o.optString("source", "netease"),
                    mid = o.optString("mid", "")
                ))
            }
            val histList = mutableListOf<HistoryEntity>()
            val histArr = pl.optJSONArray("history") ?: JSONArray()
            val now = System.currentTimeMillis()
            for (i in 0 until histArr.length()) {
                val o = histArr.getJSONObject(i)
                histList.add(HistoryEntity(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    artist = o.optString("artist"),
                    album = o.optString("album"),
                    pic = o.optString("pic"),
                    url = o.optString("url", ""),
                    playedAt = o.optLong("playedAt", now),
                    playCount = o.optInt("playCount", 1),
                    lastPlayedAt = o.optLong("lastPlayedAt", now),
                    vid = o.optString("vid", ""),
                    source = o.optString("source", "netease"),
                    mid = o.optString("mid", "")
                ))
            }
            runBlocking(Dispatchers.IO) {
                if (favList.isNotEmpty()) repo.storeSyncedFavorites(favList)
                if (histList.isNotEmpty()) repo.storeSyncedHistory(histList)
            }
            fav = favList.size; hist = histList.size
        } catch (e: Exception) {
            Log.e(TAG, "applyPayload error", e)
        }
        return Summary(netease, qq, fav, hist)
    }

    private data class Summary(val netease: Boolean, val qq: Boolean, val favorites: Int, val history: Int)

    // ===================== UDP 发现（广播自身 + 监听对端） =====================
    fun startScan() {
        startServer()
        if (broadcastThread != null && listenThread != null) return
        startBroadcast()
        startListen()
    }

    fun stopScan() {
        broadcastThread?.interrupt()
        broadcastThread = null
        listenThread?.interrupt()
        listenThread = null
        try { listenSocket?.close() } catch (_: Exception) {}
        listenSocket = null
    }

    private fun buildAnnounce(): String = JSONObject().apply {
        put("t", PROTOCOL); put("id", myId); put("name", myName); put("type", "phone"); put("port", SYNC_PORT); put("ver", VER)
    }.toString()

    /** 子网广播地址（/24 假设，覆盖绝大多数家庭/办公 LAN）；取不到时回退受限广播 */
    private fun subnetBroadcast(): InetAddress = try {
        val ip = getLocalIpAddress(context)
        val p = ip.split('.')
        if (p.size == 4 && p[0].toIntOrNull() != null) {
            InetAddress.getByName("${p[0]}.${p[1]}.${p[2]}.255")
        } else InetAddress.getByName("255.255.255.255")
    } catch (e: Exception) { InetAddress.getByName("255.255.255.255") }

    private fun startBroadcast() {
        broadcastThread = thread(name = "sync-broadcast", isDaemon = true) {
            try {
                // 不绑定到具体网卡：部分 ROM 绑网卡后会拒绝向 255.255.255.255 受限广播发送（抛异常被吞），
                // 直接 SO_BROADCAST 从默认路由发出；并冗余发送「受限广播 + 子网广播」提升跨接口/双卡命中率
                val socket = DatagramSocket().apply { broadcast = true }
                val data = buildAnnounce().toByteArray(Charsets.UTF_8)
                val targets = listOf(
                    InetAddress.getByName("255.255.255.255"),
                    subnetBroadcast()
                )
                while (!Thread.currentThread().isInterrupted) {
                    for (addr in targets) {
                        try {
                            socket.send(DatagramPacket(data, data.size, addr, DISCOVERY_PORT))
                        } catch (_: Exception) {}
                    }
                    Thread.sleep(3000)
                }
                try { socket.close() } catch (_: Exception) {}
            } catch (e: Exception) {
                Log.e(TAG, "broadcast loop error", e)
            }
        }
    }

    private fun startListen() {
        listenThread = thread(name = "sync-listen", isDaemon = true) {
            try {
                val socket = DatagramSocket(null).apply {
                    reuseAddress = true
                    soTimeout = 1000
                    bind(InetSocketAddress(DISCOVERY_PORT))
                }
                listenSocket = socket
                val buf = ByteArray(1024)
                while (!Thread.currentThread().isInterrupted) {
                    try {
                        val packet = DatagramPacket(buf, buf.size)
                        socket.receive(packet)
                        val j = try { JSONObject(String(packet.data, 0, packet.length)) } catch (_: Exception) { null } ?: continue
                        if (j.optString("t") != PROTOCOL || j.optString("id") == myId) continue
                        val ip = packet.address?.hostAddress ?: j.optString("ip", "")
                        val port = j.optInt("port", SYNC_PORT)
                        val dev = Device(
                            id = j.optString("id"),
                            name = j.optString("name", j.optString("type", "设备")),
                            type = j.optString("type", "desktop"),
                            ip = ip,
                            port = port
                        )
                        val isNew = addDevice(dev)
                        // 回一声，帮助对端更快发现本机（双向发现更稳）
                        try { socket.send(DatagramPacket(buildAnnounce().toByteArray(Charsets.UTF_8), buildAnnounce().toByteArray(Charsets.UTF_8).size, InetAddress.getByName(ip), DISCOVERY_PORT)) } catch (_: Exception) {}
                        if (isNew) onDeviceFound?.invoke(dev)
                    } catch (_: SocketTimeoutException) {
                        // 普通超时，继续监听
                    } catch (e: Exception) {
                        Log.e(TAG, "listen error", e)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "listen socket error", e)
            }
        }
    }

    private fun addDevice(dev: Device): Boolean {
        val now = System.currentTimeMillis()
        val prev = deviceMap[dev.id]
        deviceMap[dev.id] = DeviceRec(dev, now)
        return prev == null
    }

    fun getDevices(): List<Device> {
        val now = System.currentTimeMillis()
        val stale = deviceMap.filter { now - it.value.last > STALE_MS }.keys
        stale.forEach { deviceMap.remove(it) }
        return deviceMap.values.map { it.device }
    }

    // ===================== 主动推送：手机 -> 桌面（手机发起同屏时调用） =====================
    /** 组装推送包：刷新网易云 Cookie 后，打包收藏 / 历史 / 双平台 Cookie */
    suspend fun buildPushPayload(): JSONObject = withContext(Dispatchers.IO) {
        val repo = MusicRepository.getInstance(context)
        val neCookie = NeteaseAuthManager.getCookie()
        val qqCookie = QqAuthManager.getCookie()
        val favArr = JSONArray()
        repo.getAllFavoritesDirect().forEach { f ->
            favArr.put(JSONObject().apply {
                put("id", f.id); put("name", f.name); put("artist", f.artist); put("album", f.album)
                put("pic", f.pic); put("url", f.url ?: ""); put("vid", f.vid ?: ""); put("source", f.source); put("mid", f.mid ?: "")
            })
        }
        val histArr = JSONArray()
        repo.getHistoryOnce().forEach { h ->
            histArr.put(JSONObject().apply {
                put("id", h.id); put("name", h.name); put("artist", h.artist); put("album", h.album)
                put("pic", h.pic); put("url", h.url ?: ""); put("vid", h.vid ?: ""); put("source", h.source); put("mid", h.mid ?: "")
                put("playedAt", h.playedAt); put("playCount", h.playCount)
            })
        }
        val pl = JSONObject()
        if (neCookie.isNotBlank()) pl.put("netease", JSONObject().apply {
            put("cookie", neCookie); put("uid", NeteaseAuthManager.getUid()); put("nickname", NeteaseAuthManager.getNickname())
        })
        if (qqCookie.isNotBlank()) pl.put("qq", JSONObject().apply {
            put("cookie", qqCookie); put("uin", QqAuthManager.getUin()); put("nickname", QqAuthManager.getNickname())
        })
        pl.put("favorites", favArr)
        pl.put("history", histArr)
        pl
    }

    fun pushTo(device: Device, payload: JSONObject, onResult: (JSONObject?) -> Unit) {
        thread(name = "sync-push", isDaemon = true) {
            try {
                val client = OkHttpClient.Builder()
                    .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                    .build()
                val envelope = JSONObject().apply {
                    put("from", JSONObject().apply { put("id", myId); put("name", myName); put("type", "phone") })
                    put("toId", device.id)
                    put("payload", payload)
                }.toString()
                val req = Request.Builder()
                    .url("http://${device.ip}:${device.port}/mf-sync/push")
                    .post(envelope.toRequestBody("application/json".toMediaType()))
                    .build()
                val resp = client.newCall(req).execute()
                val text = resp.body?.string()
                val json = if (text.isNullOrBlank()) JSONObject() else JSONObject(text)
                onResult(json)
            } catch (e: Exception) {
                onResult(JSONObject().apply { put("ok", false); put("error", e.message ?: "network") })
            }
        }
    }

    fun destroy() {
        stopScan()
        stopServer()
    }
}
