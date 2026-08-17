package com.melodyflow.app.listentogether

import android.content.Context
import android.content.SharedPreferences
import android.net.wifi.WifiManager
import android.util.Log
import com.melodyflow.app.model.Song
import fi.iki.elonen.NanoWSD
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import kotlin.random.Random

/**
 * 一起听歌同步管理器。
 *
 * 两种连接模式：
 * - LAN：房主内嵌 WebSocket 服务器 + UDP 广播发现（同 WiFi 直连）
 * - REMOTE：通过 Supabase Realtime 同步（异地/互联网，需配置 Supabase URL + anon key）
 *
 * REMOTE 模式（Supabase Realtime，零额外依赖）：
 * - 用 OkHttp WebSocket 直连 Supabase Phoenix Channel 协议
 * - 房间通过 6 位邀请码识别（channel topic = rooms:CODE）
 * - 主机 broadcast state/playlist，从机监听
 * - 从机加入时发 request_sync，主机收到后重播当前 state+playlist
 * - 邮箱注册 supabase.com 即可，不需要 Google 账号
 */
class ListenTogetherManager(private val context: Context) {

    enum class Mode { LAN, REMOTE }

    companion object {
        private const val TAG = "ListenTogether"
        private const val WS_PORT = 9888
        private const val DISCOVERY_PORT = 9889
        private const val PREFS_NAME = "listen_together"
        private const val KEY_SUPABASE_URL = "supabase_url"
        private const val KEY_SUPABASE_KEY = "supabase_anon_key"

        /** 生成 6 位邀请码 */
        fun generateRoomCode(): String {
            return (100000..999999).random().toString()
        }

        /** 读取 Supabase URL — 优先 BuildConfig 内置，其次用户在设置页的覆盖配置 */
        fun getSupabaseUrl(ctx: Context): String {
            val builtIn = com.melodyflow.app.BuildConfig.SUPABASE_URL.trim()
            if (builtIn.isNotBlank()) return builtIn
            val prefs = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return prefs.getString(KEY_SUPABASE_URL, "") ?: ""
        }

        /** 读取 Supabase anon key — 优先 BuildConfig 内置，其次用户配置 */
        fun getSupabaseAnonKey(ctx: Context): String {
            val builtIn = com.melodyflow.app.BuildConfig.SUPABASE_ANON_KEY.trim()
            if (builtIn.isNotBlank()) return builtIn
            val prefs = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return prefs.getString(KEY_SUPABASE_KEY, "") ?: ""
        }

        /** 是否已内置 Supabase 配置（用于 UI 判断是否开箱即用） */
        fun hasBuiltInSupabaseConfig(): Boolean =
            com.melodyflow.app.BuildConfig.SUPABASE_URL.trim().isNotBlank() &&
            com.melodyflow.app.BuildConfig.SUPABASE_ANON_KEY.trim().isNotBlank()

        /** 远程模式是否已配置（URL + Key 都有） */
        fun isRemoteConfigured(ctx: Context): Boolean =
            getSupabaseUrl(ctx).isNotBlank() && getSupabaseAnonKey(ctx).isNotBlank()

        /** 保存 Supabase URL */
        fun saveSupabaseUrl(ctx: Context, url: String) {
            val prefs = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_SUPABASE_URL, url.trimEnd('/')).apply()
        }

        /** 保存 Supabase anon key */
        fun saveSupabaseAnonKey(ctx: Context, key: String) {
            val prefs = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_SUPABASE_KEY, key.trim()).apply()
        }

        /** 获取本机局域网 IP 地址 */
        fun getLocalIpAddress(ctx: Context): String {
            // 优先用 WiFi IP
            // ponytail: connectionInfo 在缺 ACCESS_WIFI_STATE 时抛 SecurityException（非 null），
            // 用 try-catch 兜底，让下方 NetworkInterface 枚举回退真正生效
            val wifiIp = try {
                val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                wm?.connectionInfo?.ipAddress ?: 0
            } catch (_: SecurityException) { 0 }
            if (wifiIp != 0) {
                return String.format("%d.%d.%d.%d",
                    wifiIp and 0xff, wifiIp shr 8 and 0xff, wifiIp shr 16 and 0xff, wifiIp shr 24 and 0xff)
            }
            // fallback: 遍历网络接口，跳过蜂窝/VPN 虚拟接口，优先返回 WiFi/以太网地址
            // ponytail: 蜂窝接口名通常为 rmnet/ccmni/pdp/eth 数据卡，VPN 为 tun/tap/wlan0 之外虚拟接口
            // Ceiling: 接口名是 OEM 特定的，正则无法 100% 覆盖；客人侧已改用 UDP 源 IP，此处仅防御性兜底
            val cellularPrefixes = arrayOf("rmnet", "ccmni", "pdp", "ppp", "usb", "tun", "tap")
            try {
                val interfaces = NetworkInterface.getNetworkInterfaces()
                while (interfaces.hasMoreElements()) {
                    val intf = interfaces.nextElement()
                    if (!intf.isUp || intf.isVirtual) continue
                    val name = intf.name.lowercase()
                    if (cellularPrefixes.any { name.startsWith(it) }) continue
                    val addresses = intf.inetAddresses
                    while (addresses.hasMoreElements()) {
                        val addr = addresses.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            return addr.hostAddress ?: "0.0.0.0"
                        }
                    }
                }
            } catch (_: Exception) {}
            return "0.0.0.0"
        }
    }

    data class SyncState(
        val songIndex: Int = 0,
        val position: Long = 0,
        val playing: Boolean = false,
        val timestamp: Long = System.currentTimeMillis()
    )

    data class RoomInfo(
        val hostIp: String,
        val playlist: List<Song>,
        val state: SyncState
    )

    data class DiscoveredRoom(
        val name: String,
        val address: String
    )

    // --- 房主：内嵌 WebSocket 服务器 ---
    @Volatile private var wsServer: ListenWSDServer? = null
    @Volatile private var isHost: Boolean = false
    @Volatile private var hostPlaylist: List<Song> = emptyList()
    @Volatile private var hostState: SyncState = SyncState()
    internal var onGuestJoined: ((Int) -> Unit)? = null
    internal var onGuestLeft: ((Int) -> Unit)? = null

    // --- 客人：WebSocket 客户端 ---
    @Volatile private var wsClient: okhttp3.WebSocket? = null
    // K3: OkHttpClient 提升为 lazy 单例——原来每次连接/重连都 new 一个实例，
    // 各带独立 ConnectionPool+Dispatcher，重连路径会持续堆积连接池。
    // 两类连接 pingInterval 不同，故各持一个单例。
    private val guestHttpClient: okhttp3.OkHttpClient by lazy {
        okhttp3.OkHttpClient.Builder()
            .pingInterval(15, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }
    private val supabaseHttpClient: okhttp3.OkHttpClient by lazy {
        okhttp3.OkHttpClient.Builder()
            .pingInterval(30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }
    private var onStateChanged: ((SyncState) -> Unit)? = null
    private var onPlaylistReceived: ((List<Song>) -> Unit)? = null
    private var onDisconnected: (() -> Unit)? = null
    @Volatile private var guestConnected: Boolean = false

    // --- 发现：UDP 广播（房主）/ 监听（客人） ---
    private val discoveryScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var broadcastJob: Job? = null
    private var discoveryJob: Job? = null
    @Volatile private var discoverySocket: DatagramSocket? = null
    private var discoveredRooms = mutableMapOf<String, DiscoveredRoom>()
    internal var onRoomDiscovered: ((DiscoveredRoom) -> Unit)? = null

    // --- Supabase 远程模式 ---
    @Volatile var mode: Mode = Mode.LAN
    @Volatile private var supabaseWs: okhttp3.WebSocket? = null
    @Volatile private var roomCode: String = ""
    private var heartbeatJob: Job? = null
    // ponytail: phoenixRef 的 ++ 非原子（@Volatile 只保证可见性），但 Phoenix 协议 ref 仅用于匹配 reply，
    // 偶发丢号只会让某条 reply 无法匹配，不影响功能。升级路径：AtomicInteger。
    @Volatile private var phoenixRef: Int = 0
    @Volatile private var supabaseConnected: Boolean = false
    // ponytail: channel 是否已 join 成功，初始 broadcast 必须等 join reply 后再发
    @Volatile private var channelJoined: Boolean = false
    // ponytail: best-effort guest count via broadcast (无 Phoenix Presence，diff 最小)
    @Volatile private var guestCount: Int = 0

    /** 房主：启动 WebSocket 服务器 */
    fun startServer(playlist: List<Song>): String {
        if (wsServer != null) stopServer()

        hostPlaylist = playlist
        hostState = SyncState(playing = false)
        isHost = true

        wsServer = ListenWSDServer(context, this)
        // ponytail: NanoHTTPD.start() 默认用 SOCKET_READ_TIMEOUT=5000ms 作为 SO_TIMEOUT。
        // WebSocket 握手后 readThread 复用同一 socket，5 秒收不到客人消息就 SocketTimeoutException → onClose → 踢人。
        // 客人→服务器方向只有 add_song 才有消息，主人广播是反方向，5 秒必超时。
        // 传 0 = 无限超时，让 WebSocket 长连接保持。
        wsServer?.start(0)

        val ip = getLocalIpAddress(context)
        Log.d(TAG, "WS server started on $ip:$WS_PORT")

        // 启动 UDP 广播，让同一 WiFi 下的好友自动发现
        startDiscoveryBroadcast()

        return "$ip:$WS_PORT"
    }

    /** 房主：更新播放状态，广播给所有客人 */
    fun updateState(songIndex: Int, position: Long, playing: Boolean) {
        if (!isHost) return
        hostState = SyncState(songIndex, position, playing, System.currentTimeMillis())
        if (mode == Mode.REMOTE) pushStateToRemote() else broadcastState()
    }

    /** 房主：广播当前状态给所有连接的客人（LAN 模式） */
    fun broadcastState() {
        if (!isHost) return
        val json = JSONObject().apply {
            put("type", "state")
            put("songIndex", hostState.songIndex)
            put("position", hostState.position)
            put("playing", hostState.playing)
            put("ts", hostState.timestamp)
        }
        // ponytail: NanoWSD WebSocket.send 是同步 socket IO，在主线程调用会阻塞 UI 导致卡顿
        val msg = json.toString()
        discoveryScope.launch(Dispatchers.IO) {
            wsServer?.broadcastToGuests(msg)
        }
    }

    /** 房主：广播歌单给所有客人 */
    fun broadcastPlaylist() {
        if (!isHost) return
        if (mode == Mode.REMOTE) {
            pushPlaylistToRemote()
            return
        }
        val songsArray = org.json.JSONArray()
        for (song in hostPlaylist) {
            songsArray.put(JSONObject().apply {
                put("name", song.name)
                put("artist", song.artist)
                put("album", song.album)
                put("source", song.source)
                put("id", song.id)
                put("mid", song.mid ?: "")
                put("pic", song.pic)
                put("duration", song.duration)
            })
        }
        val json = JSONObject().apply {
            put("type", "playlist")
            put("songs", songsArray)
        }
        val msg = json.toString()
        discoveryScope.launch(Dispatchers.IO) {
            wsServer?.broadcastToGuests(msg)
        }
    }

    /** 房主：添加歌曲到歌单 */
    fun addSongToPlaylist(song: Song) {
        if (!isHost) return
        hostPlaylist = hostPlaylist + song
        broadcastPlaylist()
    }

    /** 房主：停止服务器 */
    fun stopServer() {
        stopDiscoveryBroadcast()
        wsServer?.broadcastToGuests(JSONObject().put("type", "close").toString())
        wsServer?.stop()
        wsServer = null
        isHost = false
    }

    /** 客人：连接到房主 */
    fun connectToHost(hostAddress: String, onState: (SyncState) -> Unit,
                      onPlaylist: (List<Song>) -> Unit, onDisconnect: () -> Unit) {
        isHost = false
        onStateChanged = onState
        onPlaylistReceived = onPlaylist
        onDisconnected = onDisconnect

        // ponytail: 如果地址没有 ws:// 前缀，自动添加
        val url = if (hostAddress.startsWith("ws://")) hostAddress else "ws://$hostAddress"
        // K3: 复用单例 client，重连不再堆积连接池
        val client = guestHttpClient
        val request = okhttp3.Request.Builder().url(url).build()

        wsClient = client.newWebSocket(request, object : okhttp3.WebSocketListener() {
            override fun onOpen(ws: okhttp3.WebSocket, response: okhttp3.Response) {
                Log.d(TAG, "Guest connected to $hostAddress")
                guestConnected = true
            }

            override fun onMessage(ws: okhttp3.WebSocket, text: String) {
                try {
                    val json = JSONObject(text)
                    val type = json.optString("type")

                    when (type) {
                        "state" -> {
                            val state = SyncState(
                                songIndex = json.optInt("songIndex"),
                                position = json.optLong("position"),
                                playing = json.optBoolean("playing"),
                                timestamp = json.optLong("ts")
                            )
                            onStateChanged?.invoke(state)
                        }
                        "playlist" -> {
                            val songsArray = json.optJSONArray("songs") ?: return
                            val songs = mutableListOf<Song>()
                            for (i in 0 until songsArray.length()) {
                                val s = songsArray.getJSONObject(i)
                                songs.add(Song(
                                    name = s.optString("name"),
                                    artist = s.optString("artist"),
                                    album = s.optString("album", ""),
                                    source = s.optString("source"),
                                    id = s.optString("id"),
                                    mid = s.optString("mid"),
                                    pic = s.optString("pic"),
                                    duration = s.optLong("duration", 0)
                                ))
                            }
                            onPlaylistReceived?.invoke(songs)
                        }
                        "close" -> {
                            Log.d(TAG, "Host closed the room")
                            onDisconnected?.invoke()
                            guestConnected = false
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Guest parse message error", e)
                }
            }

            override fun onClosing(ws: okhttp3.WebSocket, code: Int, reason: String) {
                ws.close(1000, null)
            }

            override fun onFailure(ws: okhttp3.WebSocket, failure: Throwable, response: okhttp3.Response?) {
                Log.e(TAG, "Guest connection failure: ${failure.message}")
                guestConnected = false
                onDisconnected?.invoke()
            }

            override fun onClosed(ws: okhttp3.WebSocket, code: Int, reason: String) {
                Log.d(TAG, "Guest connection closed: $reason")
                guestConnected = false
                onDisconnected?.invoke()
            }
        })
    }

    /** 客人：请求添加歌曲（发给房主） */
    fun requestAddSong(song: Song) {
        if (isHost || wsClient == null) return
        val json = JSONObject().apply {
            put("type", "add_song")
            put("name", song.name)
            put("artist", song.artist)
            put("album", song.album)
            put("source", song.source)
            put("id", song.id)
            put("mid", song.mid ?: "")
            put("pic", song.pic)
            put("duration", song.duration)
        }
        wsClient?.send(json.toString())
    }

    /** 客人：断开连接 */
    fun disconnectFromHost() {
        wsClient?.close(1000, "guest leaving")
        wsClient = null
        guestConnected = false
    }

    /** 房主：开始广播房间信息（UDP，每 2 秒） */
    fun startDiscoveryBroadcast(roomName: String = "${android.os.Build.MODEL}的房间") {
        stopDiscoveryBroadcast()
        val address = getLocalIpAddress(context)
        val msg = JSONObject().apply {
            put("type", "room_announce")
            put("name", roomName)
            put("address", "$address:$WS_PORT")
        }.toString()
        broadcastJob = discoveryScope.launch {
            val socket = DatagramSocket()
            val data = msg.toByteArray()
            val packet = DatagramPacket(data, data.size,
                InetAddress.getByName("255.255.255.255"), DISCOVERY_PORT)
            try {
                while (isActive) {
                    socket.send(packet)
                    delay(2000)
                }
            } finally {
                socket.close()
            }
        }
    }

    /** 房主：停止广播 */
    fun stopDiscoveryBroadcast() {
        broadcastJob?.cancel()
        broadcastJob = null
    }

    /** 客人：开始扫描附近房间 */
    fun startDiscovery(onRoomFound: (DiscoveredRoom) -> Unit) {
        stopDiscovery()
        onRoomDiscovered = onRoomFound
        discoveredRooms.clear()
        discoveryJob = discoveryScope.launch {
            try {
                // ponytail: 用 DatagramSocket(null)+bind，让 reuseAddress 在 bind 前生效
                // Ceiling: 若上一实例 socket 未及时 close，bind 仍可能失败；外层 stopDiscovery 已尽量规避
                val socket = DatagramSocket(null).apply {
                    reuseAddress = true
                    soTimeout = 1000
                    bind(java.net.InetSocketAddress(DISCOVERY_PORT))
                }
                discoverySocket = socket
                val buf = ByteArray(1024)
                while (isActive) {
                    try {
                        val packet = DatagramPacket(buf, buf.size)
                        socket.receive(packet)
                        val json = JSONObject(String(packet.data, 0, packet.length))
                        if (json.optString("type") == "room_announce") {
                            val name = json.optString("name")
                            // ponytail: 优先用 UDP 包源 IP（网络栈填的，永远是正确 WiFi 子网地址）
                            // JSON 内 address 依赖房主 getLocalIpAddress，在双卡/Android12+ 上可能返回蜂窝 IP 或 0.0.0.0
                            val sourceIp = packet.address?.hostAddress
                            val addr = if (!sourceIp.isNullOrBlank()) "$sourceIp:$WS_PORT"
                                       else json.optString("address")
                            if (addr.isNotBlank() && !discoveredRooms.containsKey(addr)) {
                                val room = DiscoveredRoom(name, addr)
                                discoveredRooms[addr] = room
                                withContext(Dispatchers.Main) {
                                    onRoomDiscovered?.invoke(room)
                                }
                            }
                        }
                    } catch (_: java.net.SocketTimeoutException) {
                        // 正常超时，继续监听
                    }
                }
            } finally {
                discoverySocket?.close()
                discoverySocket = null
            }
        }
    }

    /** 客人：停止扫描 */
    fun stopDiscovery() {
        discoveryJob?.cancel()
        discoveryJob = null
        discoverySocket?.close()
        discoverySocket = null
        discoveredRooms.clear()
    }

    // ============ Supabase Realtime 远程模式 ============

    /** 从 Supabase REST URL 构建 Realtime WebSocket URL */
    private fun buildRealtimeWsUrl(): String {
        val baseUrl = getSupabaseUrl(context).trimEnd('/')
        val key = getSupabaseAnonKey(context)
        // https://xxx.supabase.co → wss://xxx.supabase.co/realtime/v1/websocket
        val wsBase = baseUrl.replace("https://", "wss://").replace("http://", "ws://")
        return "$wsBase/realtime/v1/websocket?apikey=$key&vsn=1.0.0"
    }

    /** 下一个 Phoenix 消息 ref */
    private fun nextRef(): String = (++phoenixRef).toString()

    // ponytail: Supabase Realtime v2 要求 channel topic 以 "realtime:" 开头，
    // 旧代码用 "rooms:CODE" 在 v1 时代有效，v2 服务器回 {"reason":"unmatched topic"} 直接拒掉 phx_join。
    // 统一通过 roomTopic() 拼 topic，避免散落字符串不一致。
    private fun roomTopic(): String = "realtime:rooms:$roomCode"

    /** 发送 Phoenix Channel 消息 */
    private fun sendPhxMessage(topic: String, event: String, payload: JSONObject) {
        val msg = JSONObject().apply {
            put("topic", topic)
            put("event", event)
            put("payload", payload)
            put("ref", nextRef())
        }
        supabaseWs?.send(msg.toString())
    }

    /** 在房间频道广播事件（其他客户端会收到） */
    private fun sendBroadcast(event: String, data: JSONObject) {
        // ponytail: 调试期记录每次广播发送
        Log.d(TAG, "sendBroadcast: event=$event isHost=$isHost channelJoined=$channelJoined connected=$supabaseConnected")
        val payload = JSONObject().apply {
            put("event", event)
            put("payload", data)
        }
        sendPhxMessage(roomTopic(), "broadcast", payload)
    }

    /** 启动心跳（25 秒一次，Supabase 30 秒超时） */
    private fun startHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = discoveryScope.launch {
            while (isActive) {
                delay(25000)
                sendPhxMessage("phoenix", "heartbeat", JSONObject())
            }
        }
    }

    private fun stopHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = null
    }

    /** 连接 Supabase Realtime WebSocket 并加入房间频道 */
    private fun connectSupabaseWebSocket(host: Boolean) {
        val url = buildRealtimeWsUrl()
        // K3: 复用单例 client，重连不再堆积连接池
        val client = supabaseHttpClient
        val request = okhttp3.Request.Builder().url(url).build()

        supabaseWs = client.newWebSocket(request, object : okhttp3.WebSocketListener() {
            override fun onOpen(ws: okhttp3.WebSocket, response: okhttp3.Response) {
                Log.d(TAG, "Supabase WS connected, joining room:$roomCode")
                supabaseConnected = true
                channelJoined = false
                phoenixRef = 0
                // 加入房间频道
                // ponytail: broadcast.self=false 必须在 join 时配置，且后续 broadcast 必须等 join reply 后再发。
                // 旧代码在 onOpen 里立即发 broadcast，此时 channel 尚未 join 完成，Supabase 只回显给发送者不分发给其他客户端。
                val config = JSONObject().apply {
                    put("broadcast", JSONObject().put("self", false))
                }
                sendPhxMessage(roomTopic(), "phx_join", JSONObject().put("config", config))
                startHeartbeat()
            }

            override fun onMessage(ws: okhttp3.WebSocket, text: String) {
                handleSupabaseMessage(text)
            }

            override fun onFailure(ws: okhttp3.WebSocket, failure: Throwable, response: okhttp3.Response?) {
                Log.e(TAG, "Supabase WS failure: ${failure.message}")
                supabaseConnected = false
                stopHeartbeat()
                if (!isHost) onDisconnected?.invoke()
            }

            override fun onClosed(ws: okhttp3.WebSocket, code: Int, reason: String) {
                Log.d(TAG, "Supabase WS closed: $reason")
                supabaseConnected = false
                stopHeartbeat()
                if (!isHost) onDisconnected?.invoke()
            }
        })
    }

    /** 处理 Supabase Realtime 消息 */
    private fun handleSupabaseMessage(text: String) {
        try {
            val json = JSONObject(text)
            val event = json.optString("event")
            val payload = json.optJSONObject("payload") ?: return
            // ponytail: 调试期打印所有非心跳消息，确认 broadcast 是否到达
            if (event != "phx_reply" || json.optString("topic") != "phoenix") {
                Log.d(TAG, "Supabase recv: event=$event topic=${json.optString("topic")} isHost=$isHost")
            }

            when (event) {
                "phx_reply" -> {
                    // ponytail: 频道加入确认——记录 status 便于排查 join 失败
                    val status = payload.optString("status", "")
                    val topic = json.optString("topic", "")
                    Log.d(TAG, "phx_reply: topic=$topic status=$status channelJoined=$channelJoined isHost=$isHost")
                    // join 成功后发初始 broadcast（必须在 join reply 之后，否则 Supabase 不分发）
                    // 只处理房间频道的 join reply，忽略 phoenix heartbeat reply
                    if (status == "ok" && !channelJoined && topic == roomTopic()) {
                        channelJoined = true
                        Log.d(TAG, "channel joined, sending initial broadcast")
                        if (isHost) {
                            pushPlaylistToRemote()
                            pushStateToRemote()
                        } else {
                            sendBroadcast("guest_join", JSONObject())
                            sendBroadcast("request_sync", JSONObject())
                        }
                    }
                }
                // ponytail: Supabase Realtime broadcast 到达客户端时外层 event 恒为 "broadcast"，
                // 自定义事件名（sync_state/sync_playlist/guest_join 等）在 payload.event 里。
                // 旧代码直接匹配 "sync_state" 等自定义名，永远命中不了 → 远程模式完全失效。
                "broadcast" -> {
                    val innerEvent = payload.optString("event")
                    val innerData = payload.optJSONObject("payload") ?: JSONObject()
                    handleBroadcastEvent(innerEvent, innerData)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Parse Supabase message error", e)
        }
    }

    /** 处理 Supabase broadcast 自定义事件 */
    private fun handleBroadcastEvent(event: String, data: JSONObject) {
        when (event) {
            "sync_state" -> {
                if (!isHost) {
                    val state = SyncState(
                        songIndex = data.optInt("songIndex"),
                        position = data.optLong("position"),
                        playing = data.optBoolean("playing"),
                        timestamp = data.optLong("ts")
                    )
                    onStateChanged?.invoke(state)
                }
            }
            "sync_playlist" -> {
                if (!isHost) {
                    val songsArray = data.optJSONArray("songs") ?: return
                    val songs = mutableListOf<Song>()
                    for (i in 0 until songsArray.length()) {
                        val s = songsArray.getJSONObject(i)
                        songs.add(Song(
                            name = s.optString("name"),
                            artist = s.optString("artist"),
                            album = s.optString("album", ""),
                            source = s.optString("source"),
                            id = s.optString("id"),
                            mid = s.optString("mid"),
                            pic = s.optString("pic"),
                            duration = s.optLong("duration", 0)
                        ))
                    }
                    onPlaylistReceived?.invoke(songs)
                }
            }
            "request_sync" -> {
                // 客人请求同步，主机重播当前歌单+状态
                if (isHost) {
                    pushPlaylistToRemote()
                    pushStateToRemote()
                }
            }
            "guest_join" -> {
                if (isHost) {
                    guestCount++
                    onGuestJoined?.invoke(guestCount)
                }
            }
            "guest_leave" -> {
                if (isHost) {
                    guestCount = (guestCount - 1).coerceAtLeast(0)
                    onGuestLeft?.invoke(guestCount)
                }
            }
        }
    }

    /** 房主：创建远程房间，返回 6 位邀请码 */
    fun startRemoteRoom(playlist: List<Song>): String {
        if (!isRemoteConfigured(context)) throw IllegalStateException("请先配置 Supabase 地址和密钥")
        mode = Mode.REMOTE
        isHost = true
        hostPlaylist = playlist
        hostState = SyncState(playing = false)
        roomCode = generateRoomCode()
        guestCount = 0
        connectSupabaseWebSocket(host = true)
        Log.d(TAG, "Remote room created: $roomCode")
        return roomCode
    }

    /** 房主：推送播放状态到 Supabase */
    private fun pushStateToRemote() {
        val data = JSONObject().apply {
            put("songIndex", hostState.songIndex)
            put("position", hostState.position)
            put("playing", hostState.playing)
            put("ts", hostState.timestamp)
        }
        sendBroadcast("sync_state", data)
    }

    /** 房主：推送歌单到 Supabase */
    private fun pushPlaylistToRemote() {
        val songsArray = org.json.JSONArray()
        for (song in hostPlaylist) {
            songsArray.put(JSONObject().apply {
                put("name", song.name)
                put("artist", song.artist)
                put("album", song.album)
                put("source", song.source)
                put("id", song.id)
                put("mid", song.mid ?: "")
                put("pic", song.pic)
                put("duration", song.duration)
            })
        }
        val data = JSONObject().apply {
            put("songs", songsArray)
        }
        sendBroadcast("sync_playlist", data)
    }

    /** 客人：通过邀请码加入远程房间 */
    fun joinRemoteRoom(code: String, onState: (SyncState) -> Unit,
                       onPlaylist: (List<Song>) -> Unit, onDisconnect: () -> Unit) {
        if (!isRemoteConfigured(context)) throw IllegalStateException("请先配置 Supabase 地址和密钥")
        mode = Mode.REMOTE
        isHost = false
        roomCode = code
        onStateChanged = onState
        onPlaylistReceived = onPlaylist
        onDisconnected = onDisconnect
        guestConnected = true
        connectSupabaseWebSocket(host = false)
    }

    /** 房主：关闭远程房间 */
    fun stopRemoteRoom() {
        if (supabaseConnected) {
            sendPhxMessage(roomTopic(), "phx_leave", JSONObject())
        }
        stopHeartbeat()
        supabaseWs?.close(1000, "host closing room")
        supabaseWs = null
        supabaseConnected = false
        guestCount = 0
        roomCode = ""
        isHost = false
    }

    /** 客人：离开远程房间 */
    fun leaveRemoteRoom() {
        if (supabaseConnected) {
            sendBroadcast("guest_leave", JSONObject())
            sendPhxMessage(roomTopic(), "phx_leave", JSONObject())
        }
        stopHeartbeat()
        supabaseWs?.close(1000, "guest leaving")
        supabaseWs = null
        supabaseConnected = false
        roomCode = ""
        guestConnected = false
    }

    /** 获取当前房间码 */
    fun getRoomCode(): String = roomCode

    /** 房主：设置回调 */
    fun setHostCallbacks(onGuestJoin: (Int) -> Unit, onGuestLeave: (Int) -> Unit) {
        onGuestJoined = onGuestJoin
        onGuestLeft = onGuestLeave
    }

    /** 获取当前歌单（房主） */
    fun getPlaylist(): List<Song> = hostPlaylist

    /** 是否是房主 */
    fun isHosting(): Boolean = isHost

    /** 是否已连接（客人） */
    fun isConnected(): Boolean = guestConnected

    /** 获取服务器地址（房主） */
    fun getServerAddress(): String? {
        if (!isHost) return null
        return "${getLocalIpAddress(context)}:$WS_PORT"
    }

    /** 总清理 */
    fun destroy() {
        stopDiscovery()
        if (mode == Mode.REMOTE) {
            if (isHost) stopRemoteRoom() else leaveRemoteRoom()
        } else {
            if (isHost) stopServer() else disconnectFromHost()
        }
        discoveryScope.cancel()
    }
}

/**
 * NanoWSD 服务器 — 房主手机上运行，接受客人 WebSocket 连接。
 * 接收客人消息（add_song），广播状态和歌单给所有客人。
 */
internal class ListenWSDServer(
    private val ctx: Context,
    private val manager: ListenTogetherManager
) : NanoWSD(WS_PORT) {

    companion object {
        private const val WS_PORT = 9888
        private const val TAG = "ListenWSD"
    }

    private val guestConnections = mutableListOf<NanoWSD.WebSocket>()

    override fun openWebSocket(handshake: fi.iki.elonen.NanoHTTPD.IHTTPSession): NanoWSD.WebSocket {
        return ListenWebSocket(handshake, this, manager)
    }

    fun broadcastToGuests(message: String) {
        val dead = mutableListOf<NanoWSD.WebSocket>()
        for (ws in guestConnections) {
            try {
                ws.send(message)
            } catch (e: Exception) {
                Log.e(TAG, "Broadcast failed, removing dead connection", e)
                dead.add(ws)
            }
        }
        guestConnections.removeAll(dead)
    }

    fun addGuest(ws: NanoWSD.WebSocket) {
        guestConnections.add(ws)
        manager.onGuestJoined?.invoke(guestConnections.size)
        // ponytail: 新客人加入时发送当前歌单+状态，避免客人空等
        manager.broadcastPlaylist()
        manager.broadcastState()
    }

    fun removeGuest(ws: NanoWSD.WebSocket) {
        guestConnections.remove(ws)
        manager.onGuestLeft?.invoke(guestConnections.size)
    }

    fun getGuestCount(): Int = guestConnections.size
}

internal class ListenWebSocket(
    handshake: fi.iki.elonen.NanoHTTPD.IHTTPSession,
    private val server: ListenWSDServer,
    private val manager: ListenTogetherManager
) : NanoWSD.WebSocket(handshake) {

    companion object { private const val TAG = "ListenWS" }

    override fun onOpen() {
        Log.d(TAG, "Guest connected")
        server.addGuest(this)
    }

    override fun onClose(code: NanoWSD.WebSocketFrame.CloseCode?, reason: String?, initiatedByRemote: Boolean) {
        Log.d(TAG, "Guest disconnected: $reason (remote=$initiatedByRemote)")
        server.removeGuest(this)
    }

    override fun onMessage(webSocketFrame: NanoWSD.WebSocketFrame) {
        try {
            val message = webSocketFrame.textPayload
            val json = JSONObject(message)
            val type = json.optString("type")

            if (type == "add_song") {
                val song = Song(
                    name = json.optString("name"),
                    artist = json.optString("artist"),
                    album = json.optString("album", ""),
                    source = json.optString("source"),
                    id = json.optString("id"),
                    mid = json.optString("mid"),
                    pic = json.optString("pic"),
                    duration = json.optLong("duration", 0)
                )
                manager.addSongToPlaylist(song)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Parse guest message error", e)
        }
    }

    override fun onPong(pong: NanoWSD.WebSocketFrame?) {}

    override fun onException(exception: java.io.IOException?) {
        Log.e(TAG, "WebSocket exception", exception)
        server.removeGuest(this)
    }
}
