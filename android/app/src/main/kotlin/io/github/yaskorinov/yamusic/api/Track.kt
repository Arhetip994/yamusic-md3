package io.github.yaskorinov.yamusic.api

import kotlinx.serialization.Serializable

@Serializable
data class ArtistRef(val id: String, val name: String)

/** Трек в том виде, в каком он нужен интерфейсу и плееру (и в каком хранится для офлайна). */
@Serializable
data class Track(
    val id: String,
    val albumId: String = "",
    val title: String = "",
    val version: String = "",
    val artists: String = "",
    val album: String = "",
    /** 'avatars.yandex.net/get-music-content/…/%%' — размер подставляет [cover]. */
    val coverUri: String = "",
    val durationMs: Long = 0,
    val explicit: Boolean = false,
    val available: Boolean = true,
    /** Исполнители по отдельности — для перехода на их страницы. */
    val artistRefs: List<ArtistRef> = emptyList(),
    /** Трек сгенерирован ИИ / нейросетью. */
    val isAi: Boolean = false,
    /** Видеошот (Canvas) от Яндекс Музыки. */
    val backgroundVideoUri: String = "",
) {
    /** 'id:albumId' — так API лайков и волны однозначно находит трек. */
    val fullId: String get() = if (albumId.isEmpty()) id else "$id:$albumId"

    /** Сторона — из набора Яндекса: 50, 100, 200, 300, 400, 600, 800, 1000. */
    fun cover(side: Int = 200): String {
        if (coverUri.isEmpty()) return ""
        val url = if (coverUri.startsWith("http://") || coverUri.startsWith("https://")) {
            coverUri
        } else {
            "https://$coverUri"
        }
        return url.replace("%%", "${side}x$side")
    }
}

private val AI_ARTIST_REGEX = Regex("""^(suno(\.ai)?|udio(\.ai)?|нейросеть|ии|ai\s*(artist|cover|music)?)$""", RegexOption.IGNORE_CASE)
private val AI_KEYWORD_REGEX = Regex("""\b(suno(\.ai)?|udio(\.ai)?|нейро(сеть|кавер)?|ai\s*(cover|generated|music|vocal|song|remix)?|ии\s*(кавер|музыка|трек)?)\b""", RegexOption.IGNORE_CASE)
private val AI_BRACKET_REGEX = Regex("""[(\[]\s*(ai|ии|suno|udio)\s*[)\]]""", RegexOption.IGNORE_CASE)

fun checkIsAi(
    title: String,
    version: String,
    artists: List<String>,
    disclaimers: List<String> = emptyList(),
    contentWarning: String = "",
): Boolean {
    // 1. Официальные метки/дисклеймеры сервиса
    if (disclaimers.any { d ->
        d.equals("ai", ignoreCase = true) ||
        d.contains("ai_generated", ignoreCase = true) ||
        d.contains("fully_ai", ignoreCase = true) ||
        d.contains("partly_ai", ignoreCase = true) ||
        d.contains("generated", ignoreCase = true) ||
        d.contains("neural", ignoreCase = true)
    }) return true

    if (contentWarning.contains("ai", ignoreCase = true)) return true

    // 2. Имена авторов/исполнителей
    if (artists.any { AI_ARTIST_REGEX.containsMatchIn(it.trim()) }) return true

    // 3. Название или версия (AI Cover, Suno, Нейросеть)
    if (version.isNotEmpty() && (AI_KEYWORD_REGEX.containsMatchIn(version) || AI_BRACKET_REGEX.containsMatchIn(version))) return true
    if (AI_KEYWORD_REGEX.containsMatchIn(title) || AI_BRACKET_REGEX.containsMatchIn(title)) return true

    return false
}

fun TrackDto.toTrack(): Track {
    val album = albums.firstOrNull()
    val artistNames = artists.map { it.name }.filter { it.isNotEmpty() }
    val isAi = checkIsAi(title, version, artistNames, disclaimers, contentWarning)
    return Track(
        id = id,
        albumId = album?.id.orEmpty(),
        title = title,
        version = version,
        artists = artistNames.joinToString(", "),
        album = album?.title.orEmpty(),
        coverUri = coverUri.ifEmpty { album?.coverUri.orEmpty() },
        durationMs = durationMs,
        explicit = contentWarning == "explicit",
        available = available,
        artistRefs = artists.filter { it.id.isNotEmpty() && it.name.isNotEmpty() }.map { ArtistRef(it.id, it.name) },
        isAi = isAi,
        backgroundVideoUri = backgroundVideoUri,
    )
}

internal fun Track.matchesReissue(other: Track): Boolean =
    other.available && other.id.isNotBlank() && id != other.id &&
        title.isNotBlank() && title == other.title && version == other.version &&
        durationMs > 0 && durationMs == other.durationMs && artistRefs.isNotEmpty() &&
        artistRefs.map { it.id } == other.artistRefs.map { it.id }

class StreamInfo(val url: String, val codec: String, val bitrate: Int)

@Serializable
data class Playlist(
    val uid: String,
    val kind: String,
    val title: String,
    val trackCount: Int,
    val revision: Int = 0,
    val coverUri: String,
    val owner: String,
) {
    /** 'uid:kind' — так плейлист называют учёт прослушиваний и ключи списков. */
    val id: String get() = "$uid:$kind"

    fun cover(side: Int = 200): String {
        if (coverUri.isEmpty()) return ""
        val url = if (coverUri.startsWith("http://") || coverUri.startsWith("https://")) {
            coverUri
        } else {
            "https://$coverUri"
        }
        return url.replace("%%", "${side}x$side")
    }
}

fun PlaylistDto.toPlaylist(): Playlist = Playlist(
    uid = uid.ifEmpty { owner.uid },
    kind = kind,
    title = title,
    trackCount = trackCount,
    revision = revision,
    coverUri = cover.uri.ifEmpty { cover.itemsUri.firstOrNull().orEmpty() }.ifEmpty { ogImage },
    owner = owner.name.ifEmpty { owner.login },
)

/** Партия треков волны. */
class RotorBatch(val sessionId: String, val batchId: String, val tracks: List<Track>, val unknownSession: Boolean)

fun RotorDto.toBatch(): RotorBatch =
    RotorBatch(radioSessionId, batchId, sequence.mapNotNull { it.track?.toTrack() }, unknownSession)
