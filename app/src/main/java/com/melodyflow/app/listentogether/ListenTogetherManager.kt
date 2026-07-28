package com.melodyflow.app.listentogether

import android.content.Context
import android.content.SharedPreferences
import android.net.wifi.WifiManager
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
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
 * - FIREBASE：通过 Firebase Realtime Database 同步（异地/互联网，需用户配置 Firebase URL）
 *
 * Firebase 模式：
 * - 房间通过 6 位邀请码识别
 * - 主机推送 state/playlist 到 Firebase，从机监听变化
 * - 房间 24 小时自动过期
 * - 无需 google-services.json，代码初始化 FirebaseOptions
 */
class ListenTogetherManager(private val context: Context) {

    enum class Mode { LAN, FIREBASE }

    companion object {
        private const val TAG = "ListenTogether"
        private const val WS_PORT = 9888
        private const val DISCOVERY_PORT = 9889
        private const val PREFS_NAME = "listen_together"
        private const val KEY_FIREBASE_URL = "firebase_url"

        /** 生成 6 位邀请码 */
        fun generateRoomCode(): String {
            return (100000..999999).random().toString()
        }

        /** 读取用户配置的 Firebase URL */
        fun getFirebaseUrl(ctx: Context): String {
            val prefs = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return prefs.getString(KEY_FIREBASE_URL, "") ?: ""
        }

        /** 保存 Firebase URL */
        fun saveFirebaseUrl(ctx: Context, url: String) {
            val prefs = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_FIREBASE_URL, url.trimEnd('/')).apply()
        }

        /** 获取本机局域网 IP 地址 */
        fun getLocalIpAddress(ctx: Context): String {
            // 优先用 WiFi IP
            val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val wifiIp = wm?.connectionInfo?.ipAddress ?: 0
            if (wifiIp != 0) {
                return String.format("%d.%d.%d.%d",
                    wifiIp and 0xff, wifiIp shr 8 and 0xff, wifiIp shr 16 and 0xff, wifiIp shr 24 and 0xff)
            }
            // fallback: 遍历网络接口
            try {
                val interfaces = NetworkInterface.getNetworkInterfaces()
                while (interfaces.hasMoreElements()) {
                    val intf = interfaces.nextElement()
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
    private var wsServer: ListenWSDServer? = null
    private var isHost: Boolean = false
    private var hostPlaylist: List<Song> = emptyList()
    private var hostState: SyncState = SyncState()
    internal var onGuestJoined: ((Int) -> Unit)? = null
    internal var onGuestLeft: ((Int) -> Unit)? = null

    // --- 客人：WebSocket 客户端 ---
    private var wsClient: okhttp3.WebSocket? = null
    private var onStateChanged: ((SyncState) -> Unit)? = null
    private var onPlaylistReceived: ((List<Song>) -> Unit)? = null
    private var onDisconnected: (() -> Unit)? = null
    private var guestConnected: Boolean = false

    // --- 发现：UDP 广播（房主）/ 监听（客人） ---
    private val discoveryScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var broadcastJob: Job? = null
    private var discoveryJob: Job? = null
    private var discoverySocket: DatagramSocket? = null
    private var discoveredRooms = mutableMapOf<String, DiscoveredRoom>()
    internal var onRoomDiscovered: ((DiscoveredRoom) -> Unit)? = null

    // --- Firebase 模式 ---
    var mode: Mode = Mode.LAN
    private var firebaseDb: FirebaseDatabase? = null
    private var roomCode: String = ""
    private var firebaseListener: ValueEventListener? = null

    /** 房主：启动 WebSocket 服务器 */
    fun startServer(playlist: List<Song>): String {
        if (wsServer != null) stopServer()

        hostPlaylist = playlist
        hostState = SyncState(playing = false)
        isHost = true

        wsServer = ListenWSDServer(context, this)
        wsServer?.start()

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
        if (mode == Mode.FIREBASE) pushStateToFirebase() else broadcastState()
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
        wsServer?.broadcastToGuests(json.toString())
    }

    /** 房主：广播歌单给所有客人 */
    fun broadcastPlaylist() {
        if (!isHost) return
        if (mode == Mode.FIREBASE) {
            pushPlaylistToFirebase()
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
        wsServer?.broadcastToGuests(json.toString())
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
        val client = okhttp3.OkHttpClient.Builder()
            .pingInterval(15, java.util.concurrent.TimeUnit.SECONDS)
            .build()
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
                discoverySocket = DatagramSocket(DISCOVERY_PORT).apply {
                    reuseAddress = true
                    soTimeout = 1000
                }
                val buf = ByteArray(1024)
                while (isActive) {
                    try {
                        val packet = DatagramPacket(buf, buf.size)
                        discoverySocket?.receive(packet)
                        val json = JSONObject(String(packet.data, 0, packet.length))
                        if (json.optString("type") == "room_announce") {
                            val addr = json.optString("address")
                            val name = json.optString("name")
                            if (!discoveredRooms.containsKey(addr)) {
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

    // ============ Firebase 模式 ============

    /** 初始化 Firebase（代码配置，无需 google-services.json） */
    private fun ensureFirebase(): FirebaseDatabase? {
        if (firebaseDb != null) return firebaseDb
        val url = getFirebaseUrl(context)
        if (url.isBlank()) return null
        return try {
            val app = FirebaseApp.initializeApp(context, FirebaseOptions.Builder()
                .setDatabaseUrl(url)
                .setApplicationId("melodyflow-listentogether")
                .build(), "listen-together")
            FirebaseDatabase.getInstance(app).also {
                it.setPersistenceEnabled(false)
                firebaseDb = it
            }
        } catch (e: IllegalStateException) {
            // ponytail: 二次 initializeApp 同名会抛异常，直接取已有实例
            FirebaseApp.getInstance("listen-together")?.let { app ->
                FirebaseDatabase.getInstance(app).also { firebaseDb = it }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Firebase init failed", e)
            null
        }
    }

    /** 房主：创建 Firebase 房间，返回 6 位邀请码 */
    fun startFirebaseRoom(playlist: List<Song>): String {
        val db = ensureFirebase() ?: throw IllegalStateException("请先在设置中配置 Firebase 数据库地址")
        mode = Mode.FIREBASE
        isHost = true
        hostPlaylist = playlist
        hostState = SyncState(playing = false)
        roomCode = generateRoomCode()

        val ref = db.getReference("rooms/$roomCode")
        // 写入房间元信息
        ref.child("host").setValue("${android.os.Build.MODEL}的房间")
        // 设置 24 小时过期
        ref.child("expiresAt").setValue(System.currentTimeMillis() + 24 * 3600 * 1000)
        // 推送歌单和初始状态
        pushPlaylistToFirebase()
        pushStateToFirebase()

        // 监听客人加入
        ref.child("guests").addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val count = snapshot.childrenCount.toInt()
                onGuestJoined?.invoke(count)
            }
            override fun onCancelled(error: DatabaseError) {}
        })

        Log.d(TAG, "Firebase room created: $roomCode")
        return roomCode
    }

    /** 房主：推送播放状态到 Firebase */
    private fun pushStateToFirebase() {
        val db = firebaseDb ?: return
        db.getReference("rooms/$roomCode/state").setValue(mapOf(
            "songIndex" to hostState.songIndex,
            "position" to hostState.position,
            "playing" to hostState.playing,
            "ts" to hostState.timestamp
        ))
    }

    /** 房主：推送歌单到 Firebase */
    private fun pushPlaylistToFirebase() {
        val db = firebaseDb ?: return
        val songsList = hostPlaylist.map { song ->
            mapOf(
                "name" to song.name, "artist" to song.artist, "album" to (song.album ?: ""),
                "source" to song.source, "id" to song.id, "mid" to (song.mid ?: ""),
                "pic" to song.pic, "duration" to song.duration
            )
        }
        db.getReference("rooms/$roomCode/playlist").setValue(songsList)
    }

    /** 客人：通过邀请码加入 Firebase 房间 */
    fun joinFirebaseRoom(code: String, onState: (SyncState) -> Unit,
                         onPlaylist: (List<Song>) -> Unit, onDisconnect: () -> Unit) {
        val db = ensureFirebase() ?: throw IllegalStateException("请先在设置中配置 Firebase 数据库地址")
        mode = Mode.FIREBASE
        isHost = false
        roomCode = code
        onStateChanged = onState
        onPlaylistReceived = onPlaylist
        onDisconnected = onDisconnect
        guestConnected = true

        val ref = db.getReference("rooms/$roomCode")

        // 注册自己为客人
        val guestId = android.provider.Settings.Secure.getString(
            context.contentResolver, android.provider.Settings.Secure.ANDROID_ID
        ) ?: "guest_${System.currentTimeMillis()}"
        ref.child("guests/$guestId").setValue(true)

        // 监听状态变化
        firebaseListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (!snapshot.exists()) {
                    // 房间已被删除
                    onDisconnected?.invoke()
                    return
                }
                // 读取 state
                val stateSnap = snapshot.child("state")
                if (stateSnap.exists()) {
                    val state = SyncState(
                        songIndex = (stateSnap.child("songIndex").value as? Long)?.toInt() ?: 0,
                        position = (stateSnap.child("position").value as? Long) ?: 0L,
                        playing = stateSnap.child("playing").value as? Boolean ?: false,
                        timestamp = (stateSnap.child("ts").value as? Long) ?: System.currentTimeMillis()
                    )
                    onStateChanged?.invoke(state)
                }
                // 读取 playlist
                val playlistSnap = snapshot.child("playlist")
                if (playlistSnap.exists()) {
                    val songs = mutableListOf<Song>()
                    for (songSnap in playlistSnap.children) {
                        songs.add(Song(
                            name = songSnap.child("name").value as? String ?: "",
                            artist = songSnap.child("artist").value as? String ?: "",
                            album = songSnap.child("album").value as? String ?: "",
                            source = songSnap.child("source").value as? String ?: "",
                            id = songSnap.child("id").value as? String ?: "",
                            mid = songSnap.child("mid").value as? String,
                            pic = songSnap.child("pic").value as? String ?: "",
                            duration = (songSnap.child("duration").value as? Long) ?: 0L
                        ))
                    }
                    onPlaylistReceived?.invoke(songs)
                }
            }
            override fun onCancelled(error: DatabaseError) {
                Log.e(TAG, "Firebase listener cancelled: ${error.message}")
                onDisconnected?.invoke()
            }
        }
        ref.addValueEventListener(firebaseListener!!)
    }

    /** 房主：关闭 Firebase 房间 */
    fun stopFirebaseRoom() {
        val db = firebaseDb ?: return
        db.getReference("rooms/$roomCode").removeValue()
        firebaseListener?.let { db.getReference("rooms/$roomCode").removeEventListener(it) }
        firebaseListener = null
        roomCode = ""
        isHost = false
    }

    /** 客人：离开 Firebase 房间 */
    fun leaveFirebaseRoom() {
        val db = firebaseDb ?: return
        val guestId = android.provider.Settings.Secure.getString(
            context.contentResolver, android.provider.Settings.Secure.ANDROID_ID
        ) ?: return
        db.getReference("rooms/$roomCode/guests/$guestId").removeValue()
        firebaseListener?.let { db.getReference("rooms/$roomCode").removeEventListener(it) }
        firebaseListener = null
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
        if (mode == Mode.FIREBASE) {
            if (isHost) stopFirebaseRoom() else leaveFirebaseRoom()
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
