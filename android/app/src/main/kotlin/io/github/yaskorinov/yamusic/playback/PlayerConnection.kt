package io.github.yaskorinov.yamusic.playback

import android.content.ComponentName
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import io.github.yaskorinov.yamusic.api.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class PlayerState(
    val track: Track? = null,
    /** Показывать «паузу»: плеер играет или вот-вот заиграет (буферизация не мигает кнопкой). */
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val durationMs: Long = 0,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    /** Играет «Моя волна». */
    val wave: Boolean = false,
    /** Место текущего трека в очереди. */
    val index: Int = 0,
    /** Места следующего и предыдущего треков в очереди с учётом перемешивания и повтора; -1 — такого нет. */
    val nextIndex: Int = -1,
    val previousIndex: Int = -1,
    val error: String = "",
    val remoteDevice: String? = null,
)

internal enum class PlaybackSource(val short: String, val label: String) {
    YANDEX("Я", "Яндекс Музыка"),
    CENSOR("FC", "F_ckCensor"),
    REISSUE("Я+", "Яндекс · переиздание"),
    DOWNLOAD("↓", "Скачано"),
}

/** Связь интерфейса с плеером в [PlaybackService]: состояние — потоком, команды — методами. */
@OptIn(UnstableApi::class)
class PlayerConnection(private val context: Context, private val settings: io.github.yaskorinov.yamusic.data.Settings) {
    private val _state = MutableStateFlow(PlayerState())
    val state = _state.asStateFlow()

    // Плеер заранее открывает соседние треки. Храним источник по ID, чтобы они не меняли метку текущего.
    internal val sources = MutableStateFlow<Map<String, PlaybackSource>>(emptyMap())

    @Synchronized
    internal fun reportSource(id: String, source: PlaybackSource) {
        val known = sources.value
        if (known[id] == source) return
        val recent = if (known.size >= 32) known - known.keys.first() else known
        sources.value = recent + (id to source)
    }

    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var remoteClient: io.github.yaskorinov.yamusic.connect.ConnectClient? = null

    /** Очередь в порядке плейлиста (при перемешивании играет вразбивку, но список тот же). */
    private val _queue = MutableStateFlow<List<Track>>(emptyList())
    val queue = _queue.asStateFlow()

    fun attachConnectClient(connect: io.github.yaskorinov.yamusic.connect.ConnectClient, scope: CoroutineScope) {
        remoteClient = connect
        scope.launch {
            combine(connect.activeDevice, connect.remoteState) { dev, rState ->
                Pair(dev, rState)
            }.collect { (dev, rState) ->
                if (dev != null && rState != null) {
                    val rTrack = rState.track
                    val localTrack = rTrack?.let {
                        Track(
                            id = it.id,
                            title = it.title,
                            artists = it.artists,
                            album = it.album,
                            coverUri = it.coverUri,
                            durationMs = it.durationMs,
                            available = true,
                        )
                    }
                    _state.value = PlayerState(
                        track = localTrack,
                        playing = rState.isPlaying,
                        buffering = rState.isBuffering,
                        durationMs = rState.durationMs,
                        hasNext = true,
                        hasPrevious = true,
                        shuffle = rState.shuffle,
                        repeat = when (rState.repeat) {
                            "one" -> Player.REPEAT_MODE_ONE
                            "all" -> Player.REPEAT_MODE_ALL
                            else -> Player.REPEAT_MODE_OFF
                        },
                        remoteDevice = dev.name,
                    )
                } else if (dev == null && _state.value.remoteDevice != null) {
                    controller?.let { publish(it) }
                }
            }
        }
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (remoteClient?.isConnected != true) {
                publish(player)
            }
            if (events.contains(Player.EVENT_TIMELINE_CHANGED)) publishQueue(player)
        }
    }

    /** Позиция меняется непрерывно, поэтому её не публикуют, а спрашивают. */
    val positionMs: Long
        get() {
            val rClient = remoteClient
            if (rClient?.isConnected == true) {
                return rClient.interpolatedPositionMs()
            }
            return controller?.currentPosition ?: 0
        }

    fun connect() {
        if (future != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val pending = MediaController.Builder(context, token).buildAsync()
        future = pending
        pending.addListener({
            if (future !== pending) return@addListener
            runCatching { pending.get() }.onSuccess {
                controller = it
                it.addListener(listener)
                publish(it)
                publishQueue(it)
            }
        }, context.mainExecutor)
    }

    fun disconnect() {
        controller?.removeListener(listener)
        controller = null
        future?.let(MediaController::releaseFuture)
        future = null
    }

    fun pauseLocal() {
        controller?.pause()
    }

    fun playLocal(tracks: List<Track>, index: Int, context: PlayContext, shuffle: Boolean = false, positionMs: Long = 0L) {
        val player = controller ?: return
        val start = tracks.getOrNull(index)
        val playable = if (settings.censorEnabled.value) tracks else tracks.filter { it.available }
        if (playable.isEmpty()) return
        val from = playable.indexOf(start).coerceAtLeast(0)
        player.shuffleModeEnabled = shuffle
        player.setMediaItems(playable.map { it.toMediaItem(context) }, from, positionMs)
        player.prepare()
        player.play()
    }

    /** Играть список с трека [index]. */
    fun play(tracks: List<Track>, index: Int, context: PlayContext, shuffle: Boolean = false, positionMs: Long = 0L) {
        val rClient = remoteClient
        if (rClient?.isConnected == true) {
            pauseLocal()
            val start = tracks.getOrNull(index) ?: return
            _queue.value = tracks
            rClient.transferTrackToDesktop(start, positionMs, isPlaying = true)
            return
        }
        playLocal(tracks, index, context, shuffle, positionMs)
    }

    fun play() {
        val rClient = remoteClient
        if (rClient?.isConnected == true) {
            rClient.sendPlay()
            return
        }
        controller?.play()
    }

    fun pause() {
        val rClient = remoteClient
        if (rClient?.isConnected == true) {
            rClient.sendPause()
            return
        }
        controller?.pause()
    }

    /** Перейти к треку очереди под номером [index]. */
    fun playAt(index: Int) {
        val rClient = remoteClient
        if (rClient?.isConnected == true) {
            val track = queue.value.getOrNull(index) ?: return
            rClient.transferTrackToDesktop(track, 0L, isPlaying = true)
            return
        }
        val player = controller ?: return
        player.seekTo(index, 0L)
        player.play()
    }

    fun removeAt(index: Int) = controller?.removeMediaItem(index)

    fun togglePlay() {
        val rClient = remoteClient
        if (rClient?.isConnected == true) {
            rClient.sendToggle()
            return
        }
        val player = controller ?: return
        Util.handlePlayPauseButtonAction(player)
    }

    fun next() {
        val rClient = remoteClient
        if (rClient?.isConnected == true) {
            val currentIdx = queue.value.indexOfFirst { it.id == state.value.track?.id }
            if (currentIdx >= 0 && currentIdx + 1 < queue.value.size) {
                val nextTrack = queue.value[currentIdx + 1]
                rClient.transferTrackToDesktop(nextTrack, 0L, isPlaying = true)
            } else {
                rClient.sendNext()
            }
            return
        }
        controller?.seekToNextMediaItem()
    }

    /** В начале трека — к предыдущему, иначе — в начало текущего. */
    fun previous() {
        val rClient = remoteClient
        if (rClient?.isConnected == true) {
            val currentIdx = queue.value.indexOfFirst { it.id == state.value.track?.id }
            if (currentIdx > 0) {
                val prevTrack = queue.value[currentIdx - 1]
                rClient.transferTrackToDesktop(prevTrack, 0L, isPlaying = true)
            } else {
                rClient.sendPrevious()
            }
            return
        }
        controller?.seekToPrevious()
    }

    /** К предыдущему треку, где бы ни стояла позиция текущего. */
    fun previousItem() {
        val rClient = remoteClient
        if (rClient?.isConnected == true) {
            previous()
            return
        }
        controller?.seekToPreviousMediaItem()
    }

    /**
     * Сосед текущего трека по порядку воспроизведения — прямо из плеера. В [state] смена трека приходит
     * на кадр-другой позже, а плеер знает о ней сразу после [next] и [previousItem].
     */
    fun neighbour(forward: Boolean): Track? {
        val player = controller ?: return null
        return queue.value.getOrNull(if (forward) player.nextMediaItemIndex else player.previousMediaItemIndex)
    }

    fun seekTo(positionMs: Long) {
        val rClient = remoteClient
        if (rClient?.isConnected == true) {
            rClient.sendSeek(positionMs)
            return
        }
        controller?.seekTo(positionMs)
    }

    fun toggleShuffle() {
        val rClient = remoteClient
        if (rClient?.isConnected == true) {
            rClient.sendToggle()
            return
        }
        controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled }
    }

    /** Повтор по кругу: выключен → всё → один трек. */
    fun cycleRepeat() {
        val player = controller ?: return
        player.repeatMode = when (player.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    private fun publishQueue(player: Player) {
        _queue.value = List(player.mediaItemCount) { player.getMediaItemAt(it).toTrack() }
    }

    private fun publish(player: Player) {
        val item = player.currentMediaItem
        val track = item?.toTrack()
        _state.value = PlayerState(
            track = track,
            playing = !Util.shouldShowPlayButton(player),
            buffering = player.playbackState == Player.STATE_BUFFERING,
            durationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: track?.durationMs ?: 0,
            hasNext = player.hasNextMediaItem(),
            hasPrevious = player.hasPreviousMediaItem(),
            shuffle = player.shuffleModeEnabled,
            repeat = player.repeatMode,
            wave = item?.playContext()?.wave ?: false,
            index = player.currentMediaItemIndex,
            nextIndex = player.nextMediaItemIndex,
            previousIndex = player.previousMediaItemIndex,
            error = player.playerError?.let { it.cause?.message ?: it.message }.orEmpty(),
        )
    }
}
