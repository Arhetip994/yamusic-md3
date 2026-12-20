package io.github.yaskorinov.yamusic.playback

import android.net.ConnectivityManager
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import io.github.yaskorinov.yamusic.api.ApiException
import io.github.yaskorinov.yamusic.api.StreamInfo
import io.github.yaskorinov.yamusic.api.YandexApi
import io.github.yaskorinov.yamusic.data.Downloads
import io.github.yaskorinov.yamusic.data.Settings
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.runBlocking

/**
 * Превращает «yamusic://track/<id>» в настоящую ссылку на файл (или в скачанный файл, если он есть). Вызывается в потоке загрузки плеера
 * при каждом открытии источника (в том числе при перемотке), поэтому ссылка недолго кэшируется.
 */
@OptIn(UnstableApi::class)
internal class TrackUrlResolver(
    private val api: YandexApi,
    private val connectivity: ConnectivityManager,
    private val settings: Settings,
    private val downloads: Downloads,
    private val censor: CensorDatabase,
    private val replacements: ReplacementCache,
    private val reportSource: (String, PlaybackSource) -> Unit,
) : ResolvingDataSource.Resolver {
    private class Entry(val info: StreamInfo, val source: PlaybackSource, val enabled: Boolean) {
        val at = System.currentTimeMillis()
    }

    private val cache = ConcurrentHashMap<String, Entry>()

    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        val id = trackIdOf(dataSpec.uri) ?: return dataSpec
        downloads.fileOf(id)?.let {
            reportSource(id, PlaybackSource.DOWNLOAD)
            return dataSpec.withUri(Uri.fromFile(it))
        }
        val enabled = settings.censorEnabled.value
        val cached = cache[id]?.takeIf {
            it.enabled == enabled && System.currentTimeMillis() - it.at < TTL_MS &&
                (!it.info.url.startsWith("file:") || java.io.File(java.net.URI(it.info.url)).isFile)
        }
        // Если раньше база ещё не успела загрузиться, здесь мог оказаться Яндекс.
        // После загрузки базы повторно поднимаем F_ckCensor даже в пределах TTL.
        val censorEntry = if (enabled && cached != null && cached.source != PlaybackSource.CENSOR) {
            runBlocking {
                censor.lookupLoaded(id)?.let { replacements.source(it) }
                    ?.let { Entry(StreamInfo(it, "mp3", 0), PlaybackSource.CENSOR, enabled) }
            }
        } else null
        val entry = censorEntry ?: cached ?: runBlocking {
            val link = if (enabled) censor.lookup(id)?.let(replacements::source) else null
            if (link != null) Entry(StreamInfo(link, "mp3", 0), PlaybackSource.CENSOR, enabled) else fetch(id, enabled)
        }.also { cache[id] = it }
        if (censorEntry != null) cache[id] = censorEntry
        reportSource(id, entry.source)
        return dataSpec.withUri(Uri.parse(entry.info.url))
    }

    /** Ссылка не сработала (протухла) — в следующий раз запросить заново. */
    fun forget(id: String) {
        cache.remove(id)
    }

    private suspend fun fetch(id: String, enabled: Boolean): Entry {
        val quality = when (val chosen = settings.quality.value) {
            // По лимитному соединению (мобильный интернет) — AAC, иначе без потерь
            "auto" -> if (connectivity.isActiveNetworkMetered) "hq" else "lossless"
            else -> chosen
        }
        return try {
            Entry(stream(id, quality), PlaybackSource.YANDEX, enabled)
        } catch (e: ApiException) {
            if (!enabled || (e.status != 403 && e.status != 404 && e.code != "no-url")) throw e
            val alternate = api.reissue(id.substringBefore(':')) ?: throw e
            val alternateStream = stream(alternate.id, quality)
            val info = StreamInfo(replacements.source(alternateStream.url) ?: throw e, alternateStream.codec, alternateStream.bitrate)
            Entry(info, PlaybackSource.REISSUE, enabled)
        }
    }

    private suspend fun stream(id: String, quality: String): StreamInfo {
        return try {
            api.streamInfo(id, quality)
        } catch (e: ApiException) {
            if (quality == "hq" || e.unauthorized) throw e
            api.streamInfo(id, "hq") // такого качества нет или API изменился — откат на AAC/MP3
        }
    }

    private companion object {
        const val TTL_MS = 10 * 60 * 1000L
    }
}
