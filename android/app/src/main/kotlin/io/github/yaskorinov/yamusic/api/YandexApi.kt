package io.github.yaskorinov.yamusic.api

import java.io.IOException
import java.security.SecureRandom
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** Ошибка API: [status] — код HTTP, [code] — имя ошибки из ответа ('authorization_pending', 'session-expired'…). */
class ApiException(val status: Int, val code: String, message: String) : IOException(message) {
    /** Плейлист изменили, пока мы держали его ревизию: 412, 409 или 400 wrong-revision. */
    val staleRevision: Boolean
        get() = status == 412 || status == 409 || (status == 400 && ("revision" in code || "revision" in message.orEmpty()))

    val unauthorized: Boolean get() = status == 401 || status == 403
}

/**
 * Клиент API Яндекс Музыки.
 *
 * Яндекс отвечает 429 «Concurrency limit exceeded», если с одним токеном одновременно идёт слишком
 * много запросов, поэтому разом уходит не больше [MAX_CONCURRENT], а 429 и 5xx повторяются
 * с нарастающей паузой.
 */
class YandexApi(private val http: OkHttpClient) {
    @Volatile
    var token: String? = null

    private val gate = Semaphore(MAX_CONCURRENT)
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    // --- вход: OAuth Device Flow (код на ya.ru/device) --------------------------

    suspend fun requestDeviceCode(deviceName: String): DeviceCode = oauth(
        "device/code",
        mapOf("client_id" to CLIENT_ID, "device_id" to randomId(), "device_name" to deviceName),
        DeviceCode.serializer(),
    )

    /** null — пользователь ещё не подтвердил вход. */
    suspend fun pollDeviceToken(deviceCode: String): String? = try {
        oauth(
            "token",
            mapOf(
                "grant_type" to "device_code",
                "code" to deviceCode,
                "client_id" to CLIENT_ID,
                "client_secret" to CLIENT_SECRET,
            ),
            OAuthToken.serializer(),
        ).accessToken
    } catch (e: ApiException) {
        if (e.code == "authorization_pending") null else throw e
    }

    // --- аккаунт и библиотека -----------------------------------------------------

    suspend fun accountStatus(): AccountStatusDto = call(AccountStatusDto.serializer(), request("/account/status"))

    /** Полные идентификаторы ('id:albumId') в порядке «новые сверху». */
    suspend fun likedTrackIds(uid: String): List<String> =
        call(LikesDto.serializer(), request("/users/$uid/likes/tracks")).library.tracks.map {
            if (it.albumId.isNullOrEmpty()) it.id else "${it.id}:${it.albumId}"
        }

    suspend fun tracks(ids: List<String>): List<Track> {
        if (ids.isEmpty()) return emptyList()
        val form = mapOf("track-ids" to ids.joinToString(","), "with-positions" to "True")
        return call(ListSerializer(TrackDto.serializer()), request("/tracks", form = form)).map { it.toTrack() }
    }

    suspend fun setLiked(uid: String, fullId: String, liked: Boolean) {
        val action = if (liked) "add-multiple" else "remove"
        call(JsonElement.serializer(), request("/users/$uid/likes/tracks/$action", form = mapOf("track-ids" to fullId)))
    }

    suspend fun setDisliked(uid: String, fullId: String) {
        call(JsonElement.serializer(), request("/users/$uid/dislikes/tracks/add-multiple", form = mapOf("track-ids" to fullId)))
    }

    suspend fun playlists(uid: String): List<Playlist> =
        call(ListSerializer(PlaylistDto.serializer()), request("/users/$uid/playlists/list")).map { it.toPlaylist() }

    suspend fun likedArtists(uid: String): List<Artist> {
        val items = call(ListSerializer(LikedArtistItemDto.serializer()), request("/users/$uid/likes/artists"))
        return items.mapNotNull { item ->
            val art = item.artist
            if (art != null && art.name.isNotEmpty()) {
                art.toArtist()
            } else if (item.id.isNotEmpty()) {
                Artist(id = item.id, name = "", coverUri = "")
            } else null
        }
    }

    suspend fun playlistTracks(uid: String, kind: String): List<Track> {
        val items = call(PlaylistDto.serializer(), request("/users/$uid/playlists/$kind")).tracks
        // Обычно треки приходят целиком; каких нет — дозапрашиваем порциями, сохраняя порядок
        val missing = items.filter { it.track == null }.map { it.fullId }.filter { it.isNotBlank() }.distinct()
        val fetched = missing.chunked(CHUNK).flatMap { tracks(it) }.associateBy { it.id }
        return items.mapNotNull { item ->
            // ID элемента бывает 'id:albumId', а /tracks возвращает трек с одним id
            val id = item.fullId
            item.track?.toTrack() ?: fetched[id] ?: fetched[id.substringBefore(':')] ?: unavailableTrack(id)
        }
    }

    /**
     * Яндекс иногда оставляет ID элемента плейлиста, но не отдаёт его описание из-за удаления
     * трека. Сохраняем такой ID: F_ckCensor сможет найти замену по точному ID перед запросом
     * обычного URL. Без этого mapNotNull незаметно выкидывал песню из плейлиста.
     */
    private fun unavailableTrack(rawId: String): Track? {
        val id = rawId.substringBefore(':').trim()
        if (id.isEmpty()) return null
        return Track(
            id = id,
            albumId = rawId.substringAfter(':', "").trim(),
            title = "Трек недоступен",
            artists = "Яндекс не показывает метаданные",
            available = false,
        )
    }

    /** Ревизия плейлиста: без неё его состав не изменить. */
    suspend fun playlistRevision(uid: String, kind: String): Int =
        call(PlaylistDto.serializer(), request("/users/$uid/playlists/$kind")).revision

    /**
     * Вставить трек в начало плейлиста. Устаревшая [revision] — [ApiException.staleRevision]:
     * плейлист успели изменить, ревизию нужно перечитать.
     */
    suspend fun playlistInsert(uid: String, kind: String, revision: Int, track: Track): PlaylistDto {
        val diff = buildJsonArray {
            add(buildJsonObject {
                put("op", "insert")
                put("at", 0)
                put("tracks", buildJsonArray {
                    add(buildJsonObject {
                        put("id", track.id)
                        put("albumId", track.albumId)
                    })
                })
            })
        }
        val form = mapOf("kind" to kind, "revision" to revision.toString(), "diff" to diff.toString())
        return call(PlaylistDto.serializer(), request("/users/$uid/playlists/$kind/change", form = form))
    }

    suspend fun playlistCreate(uid: String, title: String): PlaylistDto =
        call(PlaylistDto.serializer(), request("/users/$uid/playlists/create", form = mapOf("title" to title, "visibility" to "public")))

    /** Сиды закреплённых волн ('track:123', 'artist:45'). Формат ответа не документирован — читаем терпимо. */
    suspend fun wavePins(): Set<String> {
        val result = call(JsonElement.serializer(), request("/pins"))
        val pins = (result as? JsonArray) ?: ((result as? JsonObject)?.get("pins") as? JsonArray) ?: return emptySet()
        return pins.mapNotNullTo(HashSet()) { pin ->
            val data = (pin as? JsonObject)?.get("data") as? JsonObject ?: return@mapNotNullTo null
            val seeds = data["seeds"] ?: (data["wave"] as? JsonObject)?.get("seeds") ?: data["seed"]
            when (seeds) {
                is JsonPrimitive -> seeds.content
                is JsonArray -> seeds.mapNotNull { (it as? JsonPrimitive)?.content }.joinToString(",")
                else -> null
            }?.takeIf { it.isNotEmpty() }
        }
    }

    suspend fun setWavePinned(seed: String, pinned: Boolean) {
        val body = buildJsonObject { put("seeds", seed) }
        send(request("/pin/wave", body = body, method = if (pinned) "PUT" else "DELETE")) { }
    }

    // --- каталог и поиск -------------------------------------------------------------

    suspend fun search(text: String): SearchResult {
        val query = mapOf("text" to text, "nocorrect" to "False", "type" to "all", "page" to "0", "playlist-in-best" to "True")
        val found = call(SearchDto.serializer(), request("/search", query))
        return SearchResult(
            tracks = found.tracks.results.map { it.toTrack() },
            albums = found.albums.results.map { it.toAlbum() },
            artists = found.artists.results.map { it.toArtist() },
            best = found.best?.let { best ->
                val item = best.result ?: return@let null
                runCatching {
                    when (best.type) {
                        "track" -> Best(track = json.decodeFromJsonElement(TrackDto.serializer(), item).toTrack())
                        "album" -> Best(album = json.decodeFromJsonElement(AlbumDto.serializer(), item).toAlbum())
                        "artist" -> Best(artist = json.decodeFromJsonElement(ArtistDto.serializer(), item).toArtist())
                        else -> null
                    }
                }.getOrNull()
            },
        )
    }

    suspend fun reissue(id: String): Track? {
        val original = tracks(listOf(id)).firstOrNull { it.id == id } ?: return null
        val artist = original.artistRefs.firstOrNull() ?: return null
        val query = mapOf("text" to "${artist.name} ${original.title}", "nocorrect" to "True",
            "type" to "track", "page" to "0", "playlist-in-best" to "True")
        val found = call(SearchDto.serializer(), request("/search", query))
        found.tracks.results.map { it.toTrack() }.firstOrNull { original.matchesReissue(it) }?.let { return it }
        if (original.albumId.isBlank()) return null
        val album = call(AlbumDto.serializer(), request("/albums/${original.albumId}/with-tracks"))
        for (edition in album.duplicates.take(3)) {
            if (edition.id.isBlank()) continue
            album(edition.id).tracks.firstOrNull { original.matchesReissue(it) }?.let { return it }
        }
        return null
    }

    suspend fun album(id: String): AlbumPage {
        val album = call(AlbumDto.serializer(), request("/albums/$id/with-tracks"))
        return AlbumPage(album.toAlbum(), album.volumes.flatten().map { it.toTrack() })
    }

    suspend fun artistCover(id: String): String =
        call(ArtistBriefDto.serializer(), request("/artists/$id/brief-info")).artist.toArtist().coverUri

    suspend fun artist(id: String): ArtistPage {
        val brief = call(ArtistBriefDto.serializer(), request("/artists/$id/brief-info"))
        // В краткой сводке альбомов немного — полный список отдельным запросом, а не вышло — хватит сводки
        val albums = try {
            val query = mapOf("sort-by" to "year", "page" to "0", "page-size" to "100")
            call(ArtistAlbumsDto.serializer(), request("/artists/$id/direct-albums", query)).albums
        } catch (e: ApiException) {
            brief.albums
        }
        return ArtistPage(
            artist = brief.artist.toArtist().copy(monthlyListeners = brief.stats?.lastMonthListeners),
            popular = brief.popularTracks.map { it.toTrack() },
            albums = albums.sortedWith(compareByDescending<AlbumDto> { it.year }.thenByDescending { it.releaseDate }).map { it.toAlbum() },
        )
    }

    /** Все треки исполнителя: сначала через /artists/{id}/track-ids + /tracks, резервно /artists/{id}/tracks. */
    suspend fun artistTracks(id: String): List<Track> {
        val ids = runCatching {
            callFlex(ListSerializer(IdSerializer), request("/artists/$id/track-ids", mapOf("page" to "0", "page-size" to "200")))
        }.getOrDefault(emptyList())
        if (ids.isNotEmpty()) {
            val selected = ids.filter { it.isNotBlank() }.take(200)
            val fetched = selected.chunked(100).flatMap { tracks(it) }.associateBy { it.id }
            return selected.mapNotNull { rawId ->
                fetched[rawId] ?: fetched[rawId.substringBefore(':')] ?: unavailableTrack(rawId)
            }.distinctBy { it.id }
        }
        return callFlex(
            ArtistTracksDto.serializer(),
            request("/artists/$id/tracks", mapOf("page" to "0", "page-size" to "100")),
        ).tracks.map { it.toTrack() }.distinctBy { it.id }
    }

    /** Серверный топ артистов за месяц (`personal/top/artists/month` из официального клиента). */
    suspend fun personalTopArtists(): List<ServerTopArtist> {
        val dto = callFlex(
            PersonalTopArtistsDto.serializer(),
            request("/personal/top/artists/month", client = SIGN_CLIENT),
        )
        return dto.artists.mapNotNull { item ->
            val a = item.artist
            if (a.name.isEmpty()) return@mapNotNull null
            ServerTopArtist(
                id = a.id,
                name = a.name,
                coverUri = a.cover.uri.ifEmpty { a.ogImage },
                listenTimeSeconds = item.listenTimeSeconds,
            )
        }
    }

    /** Серверная история прослушиваний (`GET /music-history`). */
    suspend fun recentHistoryTracks(limit: Int = 50): List<Track> {
        val root = sendOptional(
            request("/music-history", mapOf("fullModelsCount" to limit.toString()), client = SIGN_CLIENT),
        ) ?: return emptyList()
        val body = ((root as? JsonObject)?.get("result") as? JsonObject) ?: (root as? JsonObject) ?: return emptyList()
        val tabs = body["historyTabs"] as? JsonArray ?: return emptyList()

        val found = ArrayList<Track>()
        val missingIds = LinkedHashSet<String>()

        fun extractTracks(node: JsonElement) {
            when (node) {
                is JsonArray -> node.forEach(::extractTracks)
                is JsonObject -> {
                    val items = node["items"] as? JsonArray
                    val tracksArr = node["tracks"] as? JsonArray
                    if (items != null) {
                        items.forEach(::extractTracks)
                        return
                    }
                    if (tracksArr != null) {
                        tracksArr.forEach(::extractTracks)
                        return
                    }
                    val fullObj = ((node["data"] as? JsonObject)?.get("fullModel") as? JsonObject)
                        ?: (node["fullModel"] as? JsonObject)
                        ?: (node["track"] as? JsonObject)
                        ?: node.takeIf { "title" in it && "id" in it }
                    if (fullObj != null) {
                        runCatching { json.decodeFromJsonElement(TrackDto.serializer(), fullObj).toTrack() }
                            .getOrNull()
                            ?.takeIf { it.id.isNotEmpty() && it.title.isNotEmpty() }
                            ?.let {
                                found += it
                                return
                            }
                    }
                    val tidObj = (node["data"] as? JsonObject)?.get("trackId") as? JsonObject
                        ?: node["trackId"] as? JsonObject
                    val rawId = (tidObj?.get("id") as? JsonPrimitive)?.content
                        ?: (node["trackId"] as? JsonPrimitive)?.content
                        ?: (node["id"] as? JsonPrimitive)?.content
                    val albumId = (tidObj?.get("albumId") as? JsonPrimitive)?.content.orEmpty()
                    if (!rawId.isNullOrBlank() && rawId.all { it.isDigit() }) {
                        missingIds += if (albumId.isNotEmpty()) "$rawId:$albumId" else rawId
                    }
                }
                else -> {}
            }
        }

        extractTracks(tabs)
        val fetchedMap = if (missingIds.isNotEmpty() && found.size < limit) {
            missingIds.take(limit).chunked(100).flatMap { tracks(it) }.associateBy { it.id }
        } else emptyMap()

        val combined = if (found.isNotEmpty()) found + fetchedMap.values else fetchedMap.values.toList()
        return combined.distinctBy { it.id }.take(limit)
    }

    /** Баннер «Итогов года» (`landing/special-header` или `dynamic-pages/main-page-communication`), если активен на сервере. */
    suspend fun yearResultsBanner(): YearResultsBanner? {
        val special = sendOptional(request("/landing/special-header", client = SIGN_CLIENT))
        if (special != null) {
            parseSpecialHeader(special)?.let { return it }
        }
        val comm = sendOptional(request("/dynamic-pages/main-page-communication", client = SIGN_CLIENT))
        if (comm != null) {
            findYearResultsInJson(comm)?.let { return it }
        }
        return null
    }

    private fun parseSpecialHeader(root: JsonElement): YearResultsBanner? {
        val obj = ((root as? JsonObject)?.get("result") as? JsonObject) ?: (root as? JsonObject) ?: return null
        val button = obj["button"] as? JsonObject
        val title = (button?.get("title") as? JsonPrimitive)?.content
            ?: (obj["title"] as? JsonPrimitive)?.content.orEmpty()
        val action = button?.get("action") as? JsonObject
        val rawUrl = (action?.get("weblink") as? JsonPrimitive)?.content
            ?: (action?.get("deeplink") as? JsonPrimitive)?.content
            ?: (obj["url"] as? JsonPrimitive)?.content.orEmpty()
        if (title.isBlank() || rawUrl.isBlank()) return null
        val color = ((obj["darkTheme"] as? JsonObject)?.get("buttonColor") as? JsonPrimitive)?.content.orEmpty()
        return YearResultsBanner(title = title, url = normalizeWebUrl(rawUrl), buttonColor = color)
    }

    private fun findYearResultsInJson(el: JsonElement, fallbackTitle: String = ""): YearResultsBanner? = when (el) {
        is JsonObject -> {
            val title = (el["title"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: fallbackTitle
            val link = ((el["action"] as? JsonObject)?.get("weblink") as? JsonPrimitive)?.content
                ?: (el["weblink"] as? JsonPrimitive)?.content
                ?: (el["url"] as? JsonPrimitive)?.content
            if (!link.isNullOrBlank() && isYearResultsLink(link, title)) {
                YearResultsBanner(title = title.ifBlank { "Итоги года" }, url = normalizeWebUrl(link))
            } else {
                el.values.firstNotNullOfOrNull { findYearResultsInJson(it, title) }
            }
        }
        is JsonArray -> el.firstNotNullOfOrNull { findYearResultsInJson(it, fallbackTitle) }
        else -> null
    }

    private fun isYearResultsLink(url: String, title: String): Boolean {
        val u = url.lowercase()
        val t = title.lowercase()
        return ("year" in u || "itogi" in u || "rewind" in u || "202" in u || "year-results" in u) ||
            ("итог" in t || "мой 202" in t || "за год" in t)
    }

    private fun normalizeWebUrl(raw: String): String = when {
        raw.startsWith("http://") || raw.startsWith("https://") -> raw
        raw.startsWith("/") -> "https://music.yandex.ru$raw"
        else -> raw
    }

    // --- «Моя волна» (rotor) --------------------------------------------------------

    /** Группы настроек волны; чего API не прислал, остаётся из запасного списка. */
    suspend fun waveSettings(): List<WaveGroup> =
        waveGroups(call(JsonObject.serializer(), request("/rotor/wave/settings", mapOf("seeds" to WAVE_SEED))))

    /** Новая сессия по сидам. [queue] — недавние треки ('id:albumId'), чтобы волна их не повторяла. */
    suspend fun rotorSessionNew(seeds: List<String>, queue: List<String>): RotorBatch {
        val body = buildJsonObject {
            put("seeds", JsonArray(seeds.map { JsonPrimitive(it) }))
            if (queue.isNotEmpty()) put("queue", JsonArray(queue.map { JsonPrimitive(it) }))
            put("includeTracksInResponse", true)
        }
        return call(RotorDto.serializer(), request("/rotor/session/new", body = body)).toBatch()
    }

    /** Следующая партия; [RotorBatch.unknownSession] — сессия протухла, нужна новая. */
    suspend fun rotorSessionTracks(sessionId: String, queue: List<String>): RotorBatch {
        val body = buildJsonObject { put("queue", JsonArray(queue.map { JsonPrimitive(it) })) }
        return call(RotorDto.serializer(), request("/rotor/session/$sessionId/tracks", body = body)).toBatch()
    }

    /** Обратная связь волне: radioStarted, trackStarted, trackFinished, skip, like, unlike, dislike. */
    suspend fun rotorFeedback(
        sessionId: String,
        type: String,
        batchId: String,
        trackId: String? = null,
        playedSeconds: Double? = null,
        from: String? = null,
    ) {
        val body = buildJsonObject {
            put("event", buildJsonObject {
                put("type", type)
                put("timestamp", Instant.now().truncatedTo(ChronoUnit.MILLIS).toString())
                trackId?.let { put("trackId", it) }
                playedSeconds?.let { put("totalPlayedSeconds", it) }
            })
            put("batchId", batchId)
            from?.let { put("from", it) }
        }
        call(JsonElement.serializer(), request("/rotor/session/$sessionId/feedback", body = body))
    }

    /** Синхронный текст трека в формате LRC или null, если у Яндекса его нет. */
    suspend fun lyricsLrc(trackId: String): String? {
        val ts = (System.currentTimeMillis() / 1000).toString()
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(LYRICS_SIGN_KEY.toByteArray(), "HmacSHA256")) }
        val sign = Base64.getEncoder().encodeToString(mac.doFinal((trackId + ts).toByteArray()))
        val query = mapOf("format" to "LRC", "timeStamp" to ts, "sign" to sign)
        val info = try {
            call(JsonObject.serializer(), request("/tracks/$trackId/lyrics", query))
        } catch (e: ApiException) {
            if (e.status == 404) return null else throw e
        }
        val url = (info["downloadUrl"] as? JsonPrimitive)?.content ?: return null
        return send(Request.Builder().url(url).build()) { it }
    }

    // --- воспроизведение ----------------------------------------------------------

    /** Учёт прослушивания: по нему Яндекс строит историю, рекомендации и «Мою волну». */
    suspend fun playAudio(
        uid: String,
        track: Track,
        from: String,
        playlistId: String,
        playId: String,
        playedSeconds: Double,
        endSeconds: Double,
    ) {
        val now = Instant.now().truncatedTo(ChronoUnit.MILLIS).toString()
        val form = buildMap {
            put("track-id", track.id)
            put("from-cache", "False")
            put("from", from)
            put("play-id", playId)
            put("uid", uid)
            put("timestamp", now)
            put("track-length-seconds", (track.durationMs / 1000).toString())
            put("total-played-seconds", playedSeconds.toString())
            put("end-position-seconds", endSeconds.toString())
            if (track.albumId.isNotEmpty()) put("album-id", track.albumId)
            if (playlistId.isNotEmpty()) put("playlist-id", playlistId)
            put("client-now", now)
        }
        call(JsonElement.serializer(), request("/play-audio", form = form))
    }

    /**
     * Прямая ссылка на файл трека. С transport=raw FLAC приходит незашифрованным.
     * Подпись проверяется вместе с заголовком клиента, к которому привязан ключ.
     */
    suspend fun streamInfo(trackId: String, quality: String): StreamInfo {
        val ts = (System.currentTimeMillis() / 1000).toString()
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(SIGN_KEY.toByteArray(), "HmacSHA256")) }
        val message = ts + trackId + quality + CODECS.joinToString("") + TRANSPORT
        val sign = Base64.getEncoder().encodeToString(mac.doFinal(message.toByteArray())).dropLast(1)
        val query = mapOf(
            "ts" to ts,
            "trackId" to trackId,
            "quality" to quality,
            "codecs" to CODECS.joinToString(","),
            "transports" to TRANSPORT,
            "sign" to sign,
        )
        val info = call(FileInfoDto.serializer(), request("/get-file-info", query, client = SIGN_CLIENT)).downloadInfo
        val url = info.urls.firstOrNull() ?: info.url
        if (url.isEmpty()) throw ApiException(200, "no-url", "Яндекс не дал ссылку на трек")
        return StreamInfo(url, info.codec, info.bitrate)
    }

    // --- внутреннее -----------------------------------------------------------------

    private fun request(
        path: String,
        query: Map<String, String> = emptyMap(),
        form: Map<String, String>? = null,
        body: JsonObject? = null,
        client: String = CLIENT,
        /** Для запросов с телом не методом POST (PUT, DELETE). */
        method: String? = null,
    ): Request {
        val url = (BASE_URL + path).toHttpUrl().newBuilder()
        query.forEach { (key, value) -> url.addQueryParameter(key, value) }
        val request = Request.Builder().url(url.build())
            .header("User-Agent", USER_AGENT)
            .header("X-Yandex-Music-Client", client)
            .header("Accept-Language", "ru")
        token?.let { request.header("Authorization", "OAuth $it") }
        form?.let { request.post(formBody(it)) }
        body?.let { request.method(method ?: "POST", it.toString().toRequestBody(JSON)) }
        return request.build()
    }

    private suspend fun <T> call(serializer: KSerializer<T>, request: Request): T = send(request) { body ->
        json.decodeFromString(Envelope.serializer(serializer), body).result
            ?: throw ApiException(200, "empty", "Пустой ответ Яндекс Музыки")
    }

    /** Некоторые новые эндпоинты Яндекса отдают JSON напрямую без обёртки { "result": ... }. */
    private suspend fun <T> callFlex(serializer: KSerializer<T>, request: Request): T = send(request) { body ->
        val root = json.parseToJsonElement(body)
        val inner = (root as? JsonObject)?.get("result") ?: root
        json.decodeFromJsonElement(serializer, inner)
    }

    private suspend fun sendOptional(request: Request): JsonElement? = try {
        val (status, body) = gate.withPermit { execute(request) }
        if (status == 204 || status == 404 || status !in 200..299 || body.isBlank()) null
        else runCatching { json.parseToJsonElement(body) }.getOrNull()
    } catch (_: IOException) {
        null
    }

    private suspend fun <T> oauth(path: String, form: Map<String, String>, serializer: KSerializer<T>): T {
        val request = Request.Builder().url("$OAUTH_URL/$path").header("User-Agent", USER_AGENT).post(formBody(form))
        return send(request.build()) { json.decodeFromString(serializer, it) }
    }

    private suspend fun <T> send(request: Request, parse: (String) -> T): T {
        var pause = 800L
        repeat(RETRIES + 1) { attempt ->
            val (status, body) = gate.withPermit { execute(request) }
            if (status in 200..299) return parse(body)
            val retryable = status == 429 || status in 500..504
            if (!retryable || attempt == RETRIES) throw failure(status, body)
            delay((pause * (1 + 0.25 * Random.nextDouble())).toLong())
            pause *= 2
        }
        error("unreachable")
    }

    private suspend fun execute(request: Request): Pair<Int, String> = suspendCancellableCoroutine { cont ->
        val call = http.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) {
                try {
                    cont.resume(response.use { it.code to it.body.string() })
                } catch (e: IOException) {
                    cont.resumeWithException(e)
                }
            }
        })
    }

    /** Имя и текст ошибки: у OAuth — строка в error, у API музыки — объект { name, message }. */
    private fun failure(status: Int, body: String): ApiException {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
        val error = root?.get("error")
        val (code, text) = when (error) {
            is JsonPrimitive -> error.content to (root["error_description"] as? JsonPrimitive)?.content.orEmpty()
            is JsonObject -> (error["name"] as? JsonPrimitive)?.content.orEmpty() to
                (error["message"] as? JsonPrimitive)?.content.orEmpty()
            else -> "" to ""
        }
        return ApiException(status, code, text.ifEmpty { code }.ifEmpty { "HTTP $status" })
    }

    private fun formBody(fields: Map<String, String>): FormBody =
        FormBody.Builder().apply { fields.forEach { (key, value) -> add(key, value) } }.build()

    private fun randomId(): String {
        val alphabet = ('a'..'z') + ('A'..'Z') + ('0'..'9')
        val random = SecureRandom()
        return (1..10).map { alphabet[random.nextInt(alphabet.size)] }.joinToString("")
    }

    private companion object {
        const val BASE_URL = "https://api.music.yandex.net"
        const val OAUTH_URL = "https://oauth.yandex.ru"
        const val USER_AGENT = "Yandex-Music-API"
        const val CLIENT = "YandexMusicAndroid/24023621"

        // client_id и секрет Android-приложения Яндекс Музыки — те же, что у библиотеки yandex-music
        const val CLIENT_ID = "23cabbbdc6cd418abb4b39c32c41195d"
        const val CLIENT_SECRET = "53bc75238f0c4d08a118e51fe9203300"

        // Ключ подписи get-file-info привязан к заголовку десктопного клиента
        const val SIGN_KEY = "kzqU4XhfCaY6B6JTHODeq5"
        const val SIGN_CLIENT = "YandexMusicDesktopAppWindows/5.95.0"
        const val LYRICS_SIGN_KEY = "p93jhgh689SBReK6ghtw62" // ключ Android-клиента: подпись запроса текста
        const val TRANSPORT = "raw"
        val CODECS = listOf("flac", "flac-mp4", "aac-mp4", "he-aac-mp4", "aac", "he-aac", "mp3")

        const val CHUNK = 200
        val JSON = "application/json".toMediaType()

        const val MAX_CONCURRENT = 4
        const val RETRIES = 5 // паузы 0,8 → 12,8 с: всего до ~25 с
    }
}
