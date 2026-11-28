package io.github.yaskorinov.yamusic.connect

import android.content.Context
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import io.github.yaskorinov.yamusic.api.Track
import io.github.yaskorinov.yamusic.playback.PlayContext
import io.github.yaskorinov.yamusic.playback.PlayerConnection
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

@Serializable
data class DiscoveredDevice(
    val id: String,
    val name: String,
    val host: String,
    val port: Int = 43825,
)

data class ConnectRemoteTrack(
    val id: String,
    val title: String,
    val artists: String,
    val album: String,
    val coverUri: String,
    val durationMs: Long,
)

data class ConnectRemoteState(
    val track: ConnectRemoteTrack?,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val volume: Double = 1.0,
    val shuffle: Boolean = false,
    val repeat: String = "off",
)

class ConnectClient(
    private val scope: CoroutineScope,
    private val http: OkHttpClient,
    private val context: Context,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val client = http.newBuilder()
        .connectTimeout(java.time.Duration.ofSeconds(3))
        .readTimeout(java.time.Duration.ofSeconds(4))
        .writeTimeout(java.time.Duration.ofSeconds(3))
        .build()

    private val _discoveredDevices = MutableStateFlow<List<DiscoveredDevice>>(emptyList())
    val discoveredDevices = _discoveredDevices.asStateFlow()

    private val _isDiscovering = MutableStateFlow(false)
    val isDiscovering = _isDiscovering.asStateFlow()

    private val _activeDevice = MutableStateFlow<DiscoveredDevice?>(null)
    val activeDevice = _activeDevice.asStateFlow()

    private val _remoteState = MutableStateFlow<ConnectRemoteState?>(null)
    val remoteState = _remoteState.asStateFlow()

    private var syncJob: Job? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    val isConnected: Boolean get() = _activeDevice.value != null

    /** Сканирование локальной сети через UDP Broadcast на порт 43825. */
    fun startDiscovery() {
        if (_isDiscovering.value) return
        scope.launch {
            _isDiscovering.value = true
            withContext(Dispatchers.IO) {
                var socket: DatagramSocket? = null
                try {
                    val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                    multicastLock = wifi?.createMulticastLock("yamusic_connect_discovery")?.apply {
                        setReferenceCounted(true)
                        acquire()
                    }

                    socket = DatagramSocket().apply {
                        broadcast = true
                        soTimeout = 2500
                    }

                    val msg = "YAMUSIC_DISCOVERY_PING".toByteArray()
                    val packet = DatagramPacket(msg, msg.size, InetAddress.getByName("255.255.255.255"), 43825)
                    socket.send(packet)

                    val buf = ByteArray(2048)
                    val recvPacket = DatagramPacket(buf, buf.size)
                    val found = mutableListOf<DiscoveredDevice>()
                    val startTime = System.currentTimeMillis()

                    while (System.currentTimeMillis() - startTime < 2500) {
                        try {
                            socket.receive(recvPacket)
                            val text = String(recvPacket.data, 0, recvPacket.length)
                            val host = recvPacket.address.hostAddress ?: continue
                            val parsed = json.parseToJsonElement(text).jsonObject
                            val name = parsed["name"]?.jsonPrimitive?.contentOrNull ?: "Компьютер"
                            val id = parsed["id"]?.jsonPrimitive?.contentOrNull ?: host
                            val port = parsed["port"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 43825
                            val dev = DiscoveredDevice(id = id, name = name, host = host, port = port)
                            if (found.none { it.host == dev.host && it.port == dev.port }) {
                                found.add(dev)
                                _discoveredDevices.value = found.toList()
                            }
                        } catch (_: SocketTimeoutException) {
                            break
                        } catch (_: Exception) {}
                    }
                } catch (_: Exception) {
                } finally {
                    try { socket?.close() } catch (_: Exception) {}
                    try { multicastLock?.release() } catch (_: Exception) {}
                }
            }
            _isDiscovering.value = false
        }
    }

    /** Подключение по распознанной ссылке из QR-кода. */
    fun connectFromQr(uriString: String): Boolean {
        try {
            val uri = Uri.parse(uriString)
            val host = uri.getQueryParameter("host") ?: uri.host ?: return false
            val port = uri.getQueryParameter("port")?.toIntOrNull() ?: uri.port.takeIf { it > 0 } ?: 43825
            val name = uri.getQueryParameter("name") ?: "Компьютер"
            val id = uri.getQueryParameter("id") ?: host

            val device = DiscoveredDevice(id = id, name = name, host = host, port = port)
            connect(device)
            return true
        } catch (_: Exception) {
            return false
        }
    }

    /** Подключение к выбранному устройству. */
    fun connect(device: DiscoveredDevice) {
        disconnect()
        _activeDevice.value = device

        syncJob = scope.launch {
            // Уведомляем сервер о подключении
            sendCommand("connect", mapOf("device" to (Build.MODEL ?: "Android Смартфон")))

            // Цикл синхронизации состояния
            while (isActive && _activeDevice.value == device) {
                fetchRemoteState(device)
                delay(600)
            }
        }
    }

    fun disconnect() {
        val dev = _activeDevice.value
        syncJob?.cancel()
        syncJob = null
        _activeDevice.value = null
        _remoteState.value = null

        if (dev != null) {
            scope.launch(Dispatchers.IO) {
                try {
                    val url = "http://${dev.host}:${dev.port}/api/connect/command"
                    val body = """{"action":"disconnect"}""".toRequestBody("application/json".toMediaType())
                    val req = Request.Builder().url(url).post(body).build()
                    client.newCall(req).execute().close()
                } catch (_: Exception) {}
            }
        }
    }

    private suspend fun fetchRemoteState(device: DiscoveredDevice) {
        withContext(Dispatchers.IO) {
            try {
                val url = "http://${device.host}:${device.port}/api/connect/state"
                val req = Request.Builder().url(url).get().build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string() ?: return@use
                    val obj = json.parseToJsonElement(body).jsonObject

                    val trackObj = obj["track"]?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.jsonObject
                    val track = trackObj?.let {
                        ConnectRemoteTrack(
                            id = it["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            title = it["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            artists = it["artists"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            album = it["album"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            coverUri = it["coverUri"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            durationMs = it["durationMs"]?.jsonPrimitive?.longOrNull ?: 0L,
                        )
                    }

                    val newState = ConnectRemoteState(
                        track = track,
                        isPlaying = obj["isPlaying"]?.jsonPrimitive?.booleanOrNull ?: false,
                        isBuffering = obj["isBuffering"]?.jsonPrimitive?.booleanOrNull ?: false,
                        positionMs = obj["positionMs"]?.jsonPrimitive?.longOrNull ?: 0L,
                        durationMs = obj["durationMs"]?.jsonPrimitive?.longOrNull ?: 0L,
                        volume = obj["volume"]?.jsonPrimitive?.doubleOrNull ?: 1.0,
                        shuffle = obj["shuffle"]?.jsonPrimitive?.booleanOrNull ?: false,
                        repeat = obj["repeat"]?.jsonPrimitive?.contentOrNull ?: "off",
                    )
                    _remoteState.value = newState
                    lastStateUpdateTime = System.currentTimeMillis()
                }
            } catch (e: Exception) {
                android.util.Log.d("YaMusicConnect", "fetchRemoteState failed: ${e.message}")
            }
        }
    }

    fun sendPlay() = sendCommand("play")
    fun sendPause() = sendCommand("pause")
    fun sendToggle() = sendCommand("toggle")
    fun sendNext() = sendCommand("next")
    fun sendPrevious() = sendCommand("prev")
    fun sendSeek(positionMs: Long) = sendCommand("seek", mapOf("positionMs" to positionMs))
    fun sendVolume(volume: Double) = sendCommand("volume", mapOf("volume" to volume))

    /** Передать музыку с ПК на Телефон. */
    fun transferToPhone(player: PlayerConnection) {
        val state = _remoteState.value ?: return
        val rTrack = state.track ?: return

        val localTrack = Track(
            id = rTrack.id,
            title = rTrack.title,
            artists = rTrack.artists,
            album = rTrack.album,
            albumId = "",
            coverUri = rTrack.coverUri,
            durationMs = rTrack.durationMs,
            available = true,
        )
        val pos = interpolatedPositionMs()

        // 1. Ставим ПК на паузу
        sendPause()

        // 2. Отключаем удалённое устройство на телефоне
        disconnect()

        // 3. Запускаем воспроизведение локально на телефоне с той же секунды
        player.playLocal(listOf(localTrack), 0, PlayContext.Liked, positionMs = pos)
    }

    @Volatile
    private var lastStateUpdateTime: Long = System.currentTimeMillis()

    fun interpolatedPositionMs(): Long {
        val state = _remoteState.value ?: return 0L
        if (!state.isPlaying) return state.positionMs
        val elapsed = System.currentTimeMillis() - lastStateUpdateTime
        return (state.positionMs + elapsed).coerceAtMost(state.durationMs.coerceAtLeast(state.positionMs))
    }

    /** Передать конкретный трек на ПК (Spotify Connect mode). */
    fun transferTrackToDesktop(track: Track, positionMs: Long = 0L, isPlaying: Boolean = true) {
        _remoteState.value = ConnectRemoteState(
            track = ConnectRemoteTrack(
                id = track.id,
                title = track.title,
                artists = track.artists,
                album = track.album,
                coverUri = track.cover(400),
                durationMs = track.durationMs
            ),
            isPlaying = isPlaying,
            isBuffering = true,
            positionMs = positionMs,
            durationMs = track.durationMs,
            volume = _remoteState.value?.volume ?: 1.0,
            shuffle = _remoteState.value?.shuffle ?: false,
            repeat = _remoteState.value?.repeat ?: "off",
        )
        lastStateUpdateTime = System.currentTimeMillis()

        val jsonPayload = buildJsonObject {
            put("action", "transfer")
            put("positionMs", positionMs)
            put("isPlaying", isPlaying)
            putJsonObject("track") {
                put("id", track.id)
                put("title", track.title)
                put("artists", track.artists)
                put("album", track.album)
                put("coverUri", track.cover(400))
                put("durationMs", track.durationMs)
            }
        }
        sendCommandJson(jsonPayload)
    }

    /** Передать музыку с Телефона на ПК. */
    fun transferToDesktop(player: PlayerConnection) {
        val localTrack = player.state.value.track ?: return
        val pos = player.positionMs
        val isPlaying = player.state.value.playing
        player.pauseLocal()
        transferTrackToDesktop(localTrack, pos, isPlaying)
    }

    private fun sendCommand(action: String, extra: Map<String, Any> = emptyMap()) {
        val payload = buildJsonObject {
            put("action", action)
            for ((k, v) in extra) {
                when (v) {
                    is String -> put(k, v)
                    is Number -> put(k, v)
                    is Boolean -> put(k, v)
                }
            }
        }
        sendCommandJson(payload)
    }

    private fun sendCommandJson(payload: JsonObject) {
        val device = _activeDevice.value ?: return
        scope.launch(Dispatchers.IO) {
            try {
                val url = "http://${device.host}:${device.port}/api/connect/command"
                val body = payload.toString().toRequestBody("application/json".toMediaType())
                val req = Request.Builder().url(url).post(body).build()
                client.newCall(req).execute().use {
                    // После команды сразу обновляем состояние
                    fetchRemoteState(device)
                }
            } catch (e: Exception) {
                android.util.Log.d("YaMusicConnect", "sendCommandJson failed: ${e.message}")
            }
        }
    }
}
