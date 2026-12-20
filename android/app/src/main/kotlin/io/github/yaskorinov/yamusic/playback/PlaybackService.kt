package io.github.yaskorinov.yamusic.playback

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.yaskorinov.yamusic.App
import io.github.yaskorinov.yamusic.MainActivity
import io.github.yaskorinov.yamusic.widget.YaMusicWidget
import java.nio.ByteBuffer

/**
 * Воспроизведение живёт в сервисе: музыка играет при погашенном экране и закрытом окне, а система
 * получает уведомление с кнопками, обложку на экране блокировки и управление с гарнитуры.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private lateinit var resolver: TrackUrlResolver
    private var crossfader: Crossfader? = null
    private var widgetPlayer: Player? = null
    private val widgetHandler = Handler(Looper.getMainLooper())
    private val widgetTicker = object : Runnable {
        override fun run() {
            val player = widgetPlayer ?: return
            updateWidget(player)
            if (player.isPlaying) widgetHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val app = application as App
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val censor = app.censorDatabase
        if (app.settings.censorEnabled.value) censor.refresh()
        val replacements = ReplacementCache(app.http, cacheDir.resolve("replacements"))
        resolver = TrackUrlResolver(app.api, connectivity, app.settings, app.downloads, censor, replacements, app.player::reportSource)
        // DefaultDataSource поверх OkHttp: сеть — через общий клиент, скачанные треки — как файлы
        val dataSource = ResolvingDataSource.Factory(DefaultDataSource.Factory(this, OkHttpDataSource.Factory(app.http)), resolver)
        val mediaSources = DefaultMediaSourceFactory(dataSource)
        val audio = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build()
        val player = ExoPlayer.Builder(this, MeteredRenderers(this, app.levels))
            .setMediaSourceFactory(mediaSources)
            .setAudioAttributes(audio, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true) // выдернули наушники — пауза
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        widgetPlayer = player
        player.addListener(Recovery(player))
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                updateWidget(player)
                scheduleWidgetUpdates()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updateWidget(player)
                scheduleWidgetUpdates()
            }

            override fun onEvents(player: Player, events: Player.Events) {
                if (events.contains(Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED) || events.contains(Player.EVENT_REPEAT_MODE_CHANGED)) {
                    updateWidget(player)
                }
            }
        })
        app.tracker = PlaybackTracker(player, listOf(app.reporter, app.wave, app.stats))
        crossfader = Crossfader(this, player, mediaSources, audio, app.settings) { app.tracker }

        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player).setCallback(Callback()).setSessionActivity(open).build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val player = session?.player
        when (intent?.action) {
            YaMusicWidget.ACTION_PLAY_PAUSE -> if (player != null) {
                if (player.isPlaying) {
                    player.pause()
                } else if (player.mediaItemCount > 0) {
                    player.play()
                } else {
                    startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            YaMusicWidget.ACTION_NEXT -> player?.let { if (it.hasNextMediaItem()) it.seekToNextMediaItem() }
            YaMusicWidget.ACTION_PREV -> player?.let { if (it.hasPreviousMediaItem()) it.seekToPreviousMediaItem() }
            YaMusicWidget.ACTION_SHUFFLE -> player?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled }
            YaMusicWidget.ACTION_REPEAT -> player?.let {
                it.repeatMode = when (it.repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
            }
        }
        player?.let { updateWidget(it) }
        return super.onStartCommand(intent, flags, startId)
    }

    private fun updateWidget(player: Player) {
        YaMusicWidget.update(
            this,
            player.currentMediaItem?.toTrack(),
            player.isPlaying,
            player.currentPosition,
            player.duration,
            player.shuffleModeEnabled,
            player.repeatMode,
        )
    }

    private fun scheduleWidgetUpdates() {
        widgetHandler.removeCallbacks(widgetTicker)
        if (widgetPlayer?.isPlaying == true) widgetHandler.post(widgetTicker)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** Приложение смахнули из недавних: играющая музыка продолжается, иначе сервис не нужен. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        val app = application as App
        widgetHandler.removeCallbacks(widgetTicker)
        widgetPlayer = null
        crossfader?.release()
        crossfader = null
        app.tracker?.release()
        app.tracker = null
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    private inner class Callback : MediaSession.Callback {
        /** Адрес источника по пути от интерфейса к сервису теряется — восстанавливаем по идентификатору. */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> =
            Futures.immediateFuture(mediaItems.mapTo(ArrayList()) { it.buildUpon().setUri(trackUri(it.mediaId)).build() })
    }

    /** Трек не открылся: сначала ещё раз с новой ссылкой, затем — следующий (но не бесконечно). */
    private inner class Recovery(private val player: ExoPlayer) : Player.Listener {
        private var retried: String? = null
        private var failures = 0

        override fun onPlayerError(error: PlaybackException) {
            val id = player.currentMediaItem?.mediaId ?: return
            resolver.forget(id)
            if (retried != id) {
                retried = id
                player.prepare()
            } else if (player.hasNextMediaItem() && ++failures <= MAX_SKIPS) {
                player.seekToNextMediaItem()
                player.prepare()
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                failures = 0
                retried = null
            }
        }
    }

    private companion object {
        const val MAX_SKIPS = 3
    }
}

/** Обычный набор декодеров, но звук по пути к динамику ещё и измеряется — см. [LevelMeter]. */
@OptIn(UnstableApi::class)
private class MeteredRenderers(context: Context, private val meter: LevelMeter) : DefaultRenderersFactory(context) {
    override fun buildAudioRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        audioSink: AudioSink,
        eventHandler: Handler,
        eventListener: AudioRendererEventListener,
        out: ArrayList<Renderer>,
    ) {
        out.add(
            object : MediaCodecAudioRenderer(context, codecAdapterFactory, mediaCodecSelector, enableDecoderFallback, eventHandler, eventListener, audioSink) {
                private var seenUs = Long.MIN_VALUE

                override fun processOutputBuffer(
                    positionUs: Long,
                    elapsedRealtimeUs: Long,
                    codec: MediaCodecAdapter?,
                    buffer: ByteBuffer?,
                    bufferIndex: Int,
                    bufferFlags: Int,
                    sampleCount: Int,
                    bufferPresentationTimeUs: Long,
                    isDecodeOnlyBuffer: Boolean,
                    isLastBuffer: Boolean,
                    format: Format,
                ): Boolean {
                    // один и тот же буфер приходит повторно, пока его не примет звуковой выход
                    if (buffer != null && !isDecodeOnlyBuffer && bufferPresentationTimeUs != seenUs) {
                        seenUs = bufferPresentationTimeUs
                        meter.push(buffer, format.sampleRate, format.channelCount, (bufferPresentationTimeUs - positionUs) / 1000)
                    }
                    return super.processOutputBuffer(
                        positionUs, elapsedRealtimeUs, codec, buffer, bufferIndex, bufferFlags, sampleCount,
                        bufferPresentationTimeUs, isDecodeOnlyBuffer, isLastBuffer, format,
                    )
                }
            },
        )
    }
}
