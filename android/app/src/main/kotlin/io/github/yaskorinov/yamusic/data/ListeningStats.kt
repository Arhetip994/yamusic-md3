package io.github.yaskorinov.yamusic.data

import android.util.Log
import androidx.media3.common.MediaItem
import io.github.yaskorinov.yamusic.api.Track
import io.github.yaskorinov.yamusic.playback.PlaybackEvents
import io.github.yaskorinov.yamusic.playback.toTrack
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class ArtistStat(
    val id: String,
    val name: String,
    val coverUri: String = "",
    val playedSeconds: Double = 0.0,
    val playCount: Int = 0,
)

@Serializable
private data class StatsSnapshot(
    val artists: Map<String, ArtistStat> = emptyMap(),
)

/**
 * Локальный учёт времени прослушивания артистов:
 * фиксирует каждую реально прослушанную секунду каждого исполнителя и сохраняет на диск.
 */
class ListeningStats(
    private val scope: CoroutineScope,
    private val dir: File,
) : PlaybackEvents {
    private val json = Json { ignoreUnknownKeys = true }
    private val file = File(dir, "listening_stats.json")
    private val disk = Dispatchers.IO.limitedParallelism(1)

    private val _stats = MutableStateFlow<Map<String, ArtistStat>>(emptyMap())
    val stats = _stats.asStateFlow()

    init {
        scope.launch(disk) {
            load()
        }
    }

    override fun trackStarted(item: MediaItem) {
        // Начало трека
    }

    override fun trackEnded(item: MediaItem, playedSeconds: Double, endSeconds: Double, natural: Boolean) {
        if (playedSeconds < 1.0) return
        val track = item.toTrack()
        record(track, playedSeconds)
    }

    fun record(track: Track, seconds: Double) {
        if (seconds <= 0) return
        scope.launch(disk) {
            val current = _stats.value.toMutableMap()
            if (track.artistRefs.isNotEmpty()) {
                for (ref in track.artistRefs) {
                    val prev = current[ref.id] ?: ArtistStat(
                        id = ref.id,
                        name = ref.name,
                        coverUri = track.coverUri,
                    )
                    current[ref.id] = prev.copy(
                        name = if (ref.name.isNotEmpty()) ref.name else prev.name,
                        coverUri = if (prev.coverUri.isEmpty()) track.coverUri else prev.coverUri,
                        playedSeconds = prev.playedSeconds + seconds,
                        playCount = prev.playCount + 1,
                    )
                }
            } else if (track.artists.isNotEmpty()) {
                val name = track.artists
                val prev = current[name] ?: ArtistStat(
                    id = name,
                    name = name,
                    coverUri = track.coverUri,
                )
                current[name] = prev.copy(
                    coverUri = if (prev.coverUri.isEmpty()) track.coverUri else prev.coverUri,
                    playedSeconds = prev.playedSeconds + seconds,
                    playCount = prev.playCount + 1,
                )
            }
            _stats.value = current
            save(current)
        }
    }

    private fun load() {
        if (!file.exists()) return
        try {
            val snapshot = json.decodeFromString<StatsSnapshot>(file.readText())
            _stats.value = snapshot.artists
        } catch (e: Exception) {
            Log.w(TAG, "ошибка загрузки listening_stats: ${e.message}")
        }
    }

    private fun save(data: Map<String, ArtistStat>) {
        try {
            val temp = File(dir, "listening_stats.json.tmp")
            temp.writeText(json.encodeToString(StatsSnapshot.serializer(), StatsSnapshot(data)))
            if (temp.renameTo(file) || (file.delete() && temp.renameTo(file))) {
                // Успешно сохранено
            }
        } catch (e: IOException) {
            Log.w(TAG, "ошибка сохранения listening_stats: ${e.message}")
        }
    }

    private companion object {
        const val TAG = "ListeningStats"
    }
}
