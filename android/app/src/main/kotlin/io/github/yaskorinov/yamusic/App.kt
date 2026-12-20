package io.github.yaskorinov.yamusic

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.crossfade
import io.github.yaskorinov.yamusic.api.YandexApi
import io.github.yaskorinov.yamusic.data.Catalog
import io.github.yaskorinov.yamusic.data.Downloads
import io.github.yaskorinov.yamusic.data.Library
import io.github.yaskorinov.yamusic.data.PlayReporter
import io.github.yaskorinov.yamusic.data.Session
import io.github.yaskorinov.yamusic.data.Settings
import io.github.yaskorinov.yamusic.data.TokenStore
import io.github.yaskorinov.yamusic.data.Wave
import io.github.yaskorinov.yamusic.lyrics.LyricsStore
import io.github.yaskorinov.yamusic.playback.CensorDatabase
import io.github.yaskorinov.yamusic.playback.LevelMeter
import io.github.yaskorinov.yamusic.playback.PlaybackTracker
import io.github.yaskorinov.yamusic.playback.PlayerConnection
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** Общие для интерфейса и сервиса воспроизведения объекты — в одном экземпляре на процесс. */
class App : Application(), SingletonImageLoader.Factory {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    }
    val api by lazy { YandexApi(http) }
    val session by lazy { Session(scope, api, TokenStore(this)) }
    val settings by lazy { Settings(this) }
    val library by lazy { Library(scope, api, session, filesDir) }
    internal val censorDatabase by lazy { CensorDatabase(http, scope) }
    val downloads by lazy {
        Downloads(scope, api, http, settings, this) { id ->
            if (settings.censorEnabled.value) censorDatabase.lookup(id) else null
        }
    }
    val player by lazy { PlayerConnection(this, settings) }
    val stats by lazy { io.github.yaskorinov.yamusic.data.ListeningStats(scope, filesDir) }
    val reporter by lazy { PlayReporter(scope, api, session, settings) }
    val wave by lazy { Wave(scope, api, session, settings, player) { tracker } }
    val catalog by lazy { Catalog(scope, api) }
    val lyrics by lazy { LyricsStore(scope, api, http, settings, this) }
    val connect by lazy { io.github.yaskorinov.yamusic.connect.ConnectClient(scope, http, this) }
    val levels = LevelMeter()

    /** Плеер в сервисе воспроизведения; null, пока сервис не запущен. */
    var tracker: PlaybackTracker? = null

    override fun onCreate() {
        super.onCreate()
        player.attachConnectClient(connect, scope)
        scope.launch {
            settings.censorEnabled.flow.collect { enabled ->
                if (enabled) {
                    censorDatabase.refresh()
                    downloads.kick()
                }
            }
        }
        library.onFeedback = wave::liked // оба подписываются на вход
        library.onLiked = { track ->
            if (settings.autoDownloadOnLike.value) {
                downloads.enqueue(listOf(track))
            }
        }
        // Автоскачивание играющего трека, если он уже в избранном («Мне нравится»)
        scope.launch {
            player.state.collect { st ->
                val tr = st.track
                if (tr != null) {
                    if (settings.excludeAiTracks.value && tr.isAi && st.wave) {
                        player.next()
                    } else if (settings.autoDownloadLikedOnPlay.value && tr.id in library.likedIds.value && downloads.fileOf(tr.id) == null) {
                        downloads.enqueue(listOf(tr))
                    }
                }
            }
        }
        session.start()
        // Сеть появилась или сменилась (Wi-Fi вместо мобильной): продолжить скачивание, обновить библиотеку
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = onNetwork()

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = onNetwork()
        })
    }

    private fun onNetwork() {
        scope.launch {
            downloads.kick()
            library.retryIfFailed()
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context).crossfade(true).build()
}
