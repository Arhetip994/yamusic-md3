package io.github.yaskorinov.yamusic.lyrics

import java.io.IOException
import java.security.MessageDigest
import java.text.Normalizer
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

// Источники синхронного текста — перенос lyrics_sources.py десктопного клиента (а тот — из плагина
// Word Lyrics того же автора). Цепочка: NetEase YRC (по словам) → Musixmatch richsync (по словам) →
// LRCLIB (по строкам) → Musixmatch subtitles → NetEase LRC → Яндекс LRC. У построчных текстов время
// слов интерполируется по длине. Всё синхронное — вызывается из фонового потока.

@Serializable
class LyricWord(val text: String, val start: Float, val end: Float)

/** Строка текста или пауза «• • •» ([gap]) между строками. Время — секунды от начала трека. */
@Serializable
class LyricLine(
    val start: Float,
    val end: Float,
    val words: List<LyricWord> = emptyList(),
    val gap: Boolean = false,
)

/** [kind]: word — известно время каждого слова, line — только строк (слова интерполированы). */
@Serializable
class Lyrics(val source: String = "", val kind: String = "", val lines: List<LyricLine> = emptyList())

internal fun lyricsPlusKind(lines: List<LyricLine>): String {
    val text = lines.filterNot { it.gap }
    if (text.isEmpty() || text.none { it.start != text.first().start }) return "plain"
    return if (text.any { it.words.size > 1 }) "word" else "line"
}

/** [details] — ошибки источников: с ними «не найдено» ненадёжно и в кэш не идёт. */
class LyricsResult(val lyrics: Lyrics?, val details: List<String>)

class LyricsSources(
    private val http: OkHttpClient,
    /** Токен Musixmatch живёт несколько часов — хранит его вызывающий. */
    private val loadMxmToken: () -> Pair<String?, Long>?,
    private val saveMxmToken: (String?, Long) -> Unit,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun fetch(
        title: String,
        artist: String,
        album: String,
        duration: Float,
        order: List<String> = emptyList(),
        enabled: Set<String> = emptySet(),
        yandexLrc: () -> String?,
    ): LyricsResult {
        val errors = ArrayList<String>()
        fun <T> attempt(name: String, block: () -> T?): T? = try {
            block()
        } catch (e: Exception) {
            errors += "$name: ${e.message}"
            null
        }

        val effectiveOrder = if (order.isNotEmpty()) order else listOf(
            "BetterLyrics", "lrc.red", "BiniLyrics", "LyricsPlus", "BetterLyrics Portato",
            "Unison", "LRCLIB", "Musixmatch", "KuGou", "NetEase", "QQ Music", "Deezer", "Яндекс"
        )
        val effectiveEnabled = if (enabled.isNotEmpty()) enabled.map { it.lowercase() }.toSet() else effectiveOrder.map { it.lowercase() }.toSet()

        var neData: JsonObject? = null
        var mxmToken: String? = null
        var plain: Lyrics? = null

        for (provider in effectiveOrder) {
            if (!effectiveEnabled.contains(provider.lowercase())) continue

            when (provider.lowercase()) {
                "betterlyrics" -> {
                    val bl = attempt("betterlyrics") { betterlyricsFetch(title, artist, duration) }
                    if (!bl.isNullOrEmpty()) return LyricsResult(Lyrics("BetterLyrics", "word", bl), errors)
                }
                "lrc.red" -> {
                    val lrcred = attempt("lrc.red") { lrcredFetch(title, artist, duration) }
                    if (lrcred != null && lrcred.second.isNotEmpty()) return LyricsResult(Lyrics("lrc.red", lrcred.first, lrcred.second), errors)
                }
                "binilyrics" -> {
                    val bini = attempt("binilyrics") { binilyricsFetch(title, artist, duration) }
                    if (bini != null && bini.second.isNotEmpty()) return LyricsResult(Lyrics("BiniLyrics", bini.first, bini.second), errors)
                }
                "lyricsplus" -> {
                    val lp = attempt("lyricsplus") { lyricsplusFetch(title, artist, duration) }
                    if (!lp.isNullOrEmpty()) {
                        val lyrics = Lyrics("LyricsPlus", lyricsPlusKind(lp), lp)
                        if (lyrics.kind != "plain") return LyricsResult(lyrics, errors)
                        plain = lyrics
                    }
                }
                "betterlyrics portato" -> {
                    val portato = attempt("portato") { portatoFetch(title, artist, duration) }
                    if (!portato.isNullOrEmpty()) return LyricsResult(Lyrics("BetterLyrics Portato", "word", portato), errors)
                }
                "unison" -> {
                    val uni = attempt("unison") { unisonFetch(title, artist, duration) }
                    if (uni != null && uni.second.isNotEmpty()) return LyricsResult(Lyrics("Unison", uni.first, uni.second), errors)
                }
                "lrclib" -> {
                    val lrc = attempt("lrclib") { lrclibFetch(title, artist, album, duration) }
                    if (lrc != null) {
                        val lines = buildFromTimedLines(linesFromLrc(lrc), duration)
                        if (lines.isNotEmpty()) return LyricsResult(Lyrics("LRCLIB", "line", lines), errors)
                    }
                }
                "musixmatch" -> {
                    if (mxmToken == null) {
                        mxmToken = attempt("musixmatch-token") { mxmToken() }
                    }
                    if (mxmToken != null) {
                        val found = attempt("musixmatch") { mxmFetch(title, artist, duration, mxmToken!!) }
                        if (found != null && found.second.isNotEmpty()) {
                            return LyricsResult(Lyrics("Musixmatch", found.first, found.second), errors)
                        }
                    }
                }
                "kugou" -> {
                    val kg = attempt("kugou") { kugouFetch(title, artist, duration) }
                    if (!kg.isNullOrEmpty()) return LyricsResult(Lyrics("KuGou", "line", kg), errors)
                }
                "netease" -> {
                    if (neData == null) {
                        val neSong = attempt("netease-search") { neSearch(title, artist, duration) }
                        if (neSong != null) {
                            neData = attempt("netease-lyric") { neLyric(neSong) }
                        }
                    }
                    if (neData != null) {
                        val yrc = neData.obj("yrc").text("lyric")
                        if (yrc.isNotEmpty()) {
                            val lines = parseYrc(yrc)
                            if (lines.isNotEmpty() && !isPlaceholder(lines.map { line -> line.words.joinToString("") { it.text } })) {
                                return LyricsResult(Lyrics("NetEase", "word", lines), errors)
                            }
                        }
                        val neLrc = neData.obj("lrc").text("lyric")
                        if (neLrc.isNotEmpty()) {
                            val pairs = linesFromLrc(neLrc)
                            val lines = if (isPlaceholder(pairs.map { it.second })) emptyList() else buildFromTimedLines(pairs, duration)
                            if (lines.isNotEmpty()) return LyricsResult(Lyrics("NetEase", "line", lines), errors)
                        }
                    }
                }
                "qq music" -> {
                    val qq = attempt("qqmusic") { qqmusicFetch(title, artist, duration) }
                    if (!qq.isNullOrEmpty()) return LyricsResult(Lyrics("QQ Music", "line", qq), errors)
                }
                "deezer" -> {
                    val dz = attempt("deezer") { deezerFetch(title, artist, duration) }
                    if (!dz.isNullOrEmpty()) return LyricsResult(Lyrics("Deezer", "line", dz), errors)
                }
                "яндекс" -> {
                    val yandex = attempt("yandex", yandexLrc)
                    if (yandex != null) {
                        val lines = buildFromTimedLines(linesFromLrc(yandex), duration)
                        if (lines.isNotEmpty()) return LyricsResult(Lyrics("Яндекс", "line", lines), errors)
                    }
                }
            }
        }
        return LyricsResult(plain, errors)
    }

    // ── HTTP ─────────────────────────────────────────────────────────────────

    private class HttpStatus(val code: Int) : IOException("HTTP $code")

    private fun get(url: String, headers: Map<String, String> = emptyMap(), form: Map<String, String>? = null): String {
        var last: IOException? = null
        repeat(RETRIES + 1) { attempt ->
            val request = Request.Builder().url(url).header("User-Agent", UA)
            headers.forEach { (key, value) -> request.header(key, value) }
            form?.let { fields -> request.post(FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()) }
            try {
                http.newCall(request.build()).execute().use { response ->
                    if (response.isSuccessful) return response.body.string()
                    if (response.code < 500) throw HttpStatus(response.code)
                    last = HttpStatus(response.code)
                }
            } catch (e: HttpStatus) {
                throw e
            } catch (e: IOException) {
                last = e
            }
            if (attempt < RETRIES) Thread.sleep(700L * (attempt + 1))
        }
        throw last ?: IOException("нет ответа")
    }

    private fun getJson(url: String, headers: Map<String, String> = emptyMap(), form: Map<String, String>? = null): JsonElement =
        json.parseToJsonElement(get(url, headers, form))

    private fun url(base: String, params: Map<String, String>): String =
        base.toHttpUrl().newBuilder().apply { params.forEach { (key, value) -> addQueryParameter(key, value) } }.build().toString()

    // ── NetEase ──────────────────────────────────────────────────────────────

    /** Идентификатор песни на NetEase или null. */
    private fun neSearch(title: String, artist: String, duration: Float): String? {
        val query = "${cleanTitle(title)} ${primaryArtist(artist)}"
        val found = getJson(
            url("https://music.163.com/api/cloudsearch/pc", mapOf("s" to query, "type" to "1", "limit" to "15", "offset" to "0")),
            mapOf("Referer" to "https://music.163.com"),
        )
        var best: String? = null
        var bestScore = -1f
        for (song in found.obj("result").list("songs")) {
            val name = song.text("name")
            val artists = song.list("ar").map { it.text("name") }
            val length = song.number("dt") / 1000f
            if (!similar(cleanTitle(name), cleanTitle(title))) continue
            val artistOk = artists.any { similar(it, primaryArtist(artist)) } || similar(artists.joinToString(" "), artist)
            val diff = if (duration > 0) abs(length - duration) else 0f
            if (duration > 0 && diff > 6) continue
            // «Song (Remix)», когда играет «Song»: другой тайминг
            if ((versionTags(name) - versionTags(title)).isNotEmpty()) continue
            if (!artistOk && duration <= 0) continue
            val score = (if (artistOk) 10 else 0) + (if (norm(name) == norm(title)) 5 else 0) + max(0f, 5 - diff)
            if (score > bestScore) {
                best = song.text("id")
                bestScore = score
            }
        }
        return best
    }

    private fun neLyric(songId: String): JsonObject {
        val path = "/api/song/lyric/v1"
        val params = buildJsonObject {
            put("id", songId)
            put("cp", "false")
            for (key in listOf("lv", "kv", "tv", "rv", "yv", "ytv", "yrv")) put(key, "0")
            put("csrf_token", "")
        }.toString()
        val digest = md5("nobody${path}use${params}md5forencrypt")
        val data = "$path-36cd479b6b5-$params-36cd479b6b5-$digest".toByteArray()
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(NE_KEY.toByteArray(), "AES"))
        val encrypted = cipher.doFinal(data).joinToString("") { "%02X".format(it) }
        return getJson(
            "https://interface3.music.163.com/eapi/song/lyric/v1",
            mapOf("Referer" to "https://music.163.com", "Cookie" to "os=pc; appver=2.10.13"),
            form = mapOf("params" to encrypted),
        ) as? JsonObject ?: JsonObject(emptyMap())
    }

    private fun parseYrc(yrc: String): List<LyricLine> {
        val lines = ArrayList<LyricLine>()
        for (raw in yrc.lines()) {
            val match = YRC_LINE.matchEntire(raw.trim()) ?: continue // строки-титры в JSON
            val start = match.groupValues[1].toLong() / 1000f
            val length = match.groupValues[2].toLong() / 1000f
            val syllables = YRC_WORD.findAll(match.groupValues[3]).map {
                val from = it.groupValues[1].toLong()
                Syllable(it.groupValues[3], from / 1000f, (from + it.groupValues[2].toLong()) / 1000f)
            }.toList()
            val text = syllables.joinToString("") { it.text }.trim()
            if (text.isEmpty() || META_LINE.containsMatchIn(text)) continue
            val words = groupSyllables(syllables)
            if (words.isEmpty()) continue
            lines += LyricLine(start, max(start + length, words.last().end), words)
        }
        return lines
    }

    // ── Musixmatch ───────────────────────────────────────────────────────────

    private fun mxmToken(): String? {
        val now = System.currentTimeMillis()
        loadMxmToken()?.let { (token, expires) -> if (expires > now) return token } // null — заблокированы, повтор позже
        val token = try {
            getJson("${MXM_BASE}token.get?app_id=web-desktop-app-v1.0&format=json", MXM_HEADERS)
                .obj("message").obj("body").text("user_token").takeIf { it.isNotEmpty() && it.any { c -> c != '0' } }
        } catch (e: IOException) {
            null
        }
        saveMxmToken(token, now + if (token != null) 6 * 3600_000L else 3600_000L)
        return token
    }

    private fun mxmCall(method: String, token: String, params: Map<String, String>): JsonObject? {
        val all = params + mapOf("app_id" to "web-desktop-app-v1.0", "format" to "json", "usertoken" to token)
        return getJson(url(MXM_BASE + method, all), MXM_HEADERS).obj("message")
    }

    /** ("word" | "line", строки) или null. */
    private fun mxmFetch(title: String, artist: String, duration: Float, token: String): Pair<String, List<LyricLine>>? {
        val message = mxmCall(
            "macro.subtitles.get", token,
            mapOf(
                "q_track" to cleanTitle(title),
                "q_artist" to artist,
                "q_duration" to if (duration > 0) duration.toInt().toString() else "",
                "namespace" to "lyrics_richsynched",
                "subtitle_format" to "mxm",
                "optional_calls" to "track.richsync",
            ),
        )
        val calls = message.obj("body").obj("macro_calls")
        val track = calls.obj("matcher.track.get").obj("message").obj("body").obj("track") ?: return null
        if (track.flag("has_richsync")) {
            val rich = mxmCall(
                "track.richsync.get", token,
                mapOf("commontrack_id" to track.text("commontrack_id"), "f_richsync_length" to track.text("track_length")),
            )
            val body = rich.obj("body").obj("richsync").text("richsync_body")
            if (body.isNotEmpty()) {
                val lines = ArrayList<LyricLine>()
                for (line in json.parseToJsonElement(body) as? JsonArray ?: JsonArray(emptyList())) {
                    val start = line.number("ts")
                    val end = line.number("te")
                    val chunks = line.list("l")
                    val syllables = ArrayList<Syllable>()
                    chunks.forEachIndexed { index, chunk ->
                        val text = chunk.text("c")
                        val from = start + chunk.number("o")
                        val to = if (index + 1 < chunks.size) start + chunks[index + 1].number("o") else end
                        if (text.isBlank() && syllables.isNotEmpty()) {
                            val last = syllables.removeAt(syllables.lastIndex)
                            syllables += Syllable(last.text + text, last.start, last.end)
                        } else if (text.isNotEmpty()) {
                            syllables += Syllable(text, from, to)
                        }
                    }
                    val words = groupSyllables(syllables)
                    if (words.isNotEmpty()) lines += LyricLine(start, end, words)
                }
                if (lines.isNotEmpty()) return "word" to lines
            }
        }
        val subtitles = calls.obj("track.subtitles.get").obj("message").obj("body").list("subtitle_list")
        val body = subtitles.firstOrNull().obj("subtitle").text("subtitle_body")
        if (body.isNotEmpty()) {
            val pairs = (json.parseToJsonElement(body) as? JsonArray).orEmpty().map { it.obj("time").number("total") to it.text("text") }
            return "line" to buildFromTimedLines(pairs, duration)
        }
        return null
    }

    // ── LRCLIB ───────────────────────────────────────────────────────────────

    private fun lrclibFetch(title: String, artist: String, album: String, duration: Float): String? {
        val headers = mapOf("Lrclib-Client" to "yamusic")
        val found = mutableListOf<JsonElement>()
        val params = buildMap {
            put("track_name", title)
            put("artist_name", artist)
            if (album.isNotEmpty()) put("album_name", album)
            if (duration > 0f) put("duration", duration.roundToInt().toString())
        }
        try {
            found.add(getJson(url("https://lrclib.net/api/get", params), headers))
        } catch (e: HttpStatus) {
            if (e.code != 404) throw e
        }
        if (found.isEmpty() && album.isNotEmpty()) {
            try {
                found.add(getJson(url("https://lrclib.net/api/get", mapOf("track_name" to title, "artist_name" to artist)), headers))
            } catch (_: Exception) {}
        }
        val art = primaryArtist(artist)
        val clean = cleanTitle(title)
        fun extendSearch(q: Map<String, String>) {
            try {
                val arr = getJson(url("https://lrclib.net/api/search", q), headers) as? JsonArray ?: return
                found.addAll(arr)
            } catch (e: Exception) {
                if (found.isEmpty()) throw e
            }
        }
        extendSearch(mapOf("track_name" to clean, "artist_name" to art))
        pickLrclib(found, clean, art, duration)?.let { return it }
        extendSearch(mapOf("q" to "$art $clean"))
        pickLrclib(found, clean, art, duration)?.let { return it }
        extendSearch(mapOf("q" to art))
        return pickLrclib(found, clean, art, duration)
    }

    private fun pickLrclib(found: List<JsonElement>, cleanQueryTitle: String, primaryQueryArtist: String, duration: Float): String? {
        data class LrcCand(val lrc: String, val duration: Float, val stamps: List<Float>) {
            fun sameSync(other: LrcCand): Boolean {
                val n = minOf(stamps.size, other.stamps.size)
                return n > 0 && (0 until n).all { abs(stamps[it] - other.stamps[it]) <= 0.6f }
            }
        }
        val ids = HashSet<Long>()
        val all = mutableListOf<LrcCand>()
        for (el in found) {
            val lrc = el.text("syncedLyrics")
            if (lrc.isEmpty()) continue
            val id = ((el as? JsonObject)?.get("id") as? JsonPrimitive)?.content?.toLongOrNull()
            if (id != null && !ids.add(id)) continue
            if (!titleLike(cleanTitle(el.text("trackName")), cleanQueryTitle) ||
                !similar(el.text("artistName"), primaryQueryArtist)
            ) continue
            val stamps = linesFromLrc(lrc).filter { it.second.isNotEmpty() }.take(3).map { it.first }
            val candDur = el.number("duration").toFloat()
            all.add(LrcCand(lrc, candDur, stamps))
        }
        if (all.isEmpty()) return null
        if (duration <= 0f) return all.first().lrc
        fun off(c: LrcCand) = abs(c.duration - duration)
        val pool = all.filter { off(it) <= 3f }
            .ifEmpty { all.filter { off(it) <= 6f } }
            .ifEmpty { all.filter { off(it) <= 9f } }
        if (pool.isEmpty()) return null
        return pool.maxWithOrNull { a, b ->
            fun score(c: LrcCand): Int {
                val support = pool.count { it.sameSync(c) }
                val copies = all.count { off(it) > 10f && it.sameSync(c) }
                return 2 * support - copies
            }
            val cmp = score(a).compareTo(score(b))
            if (cmp != 0) cmp else off(b).compareTo(off(a))
        }?.lrc
    }

    private fun betterlyricsFetch(title: String, artist: String, duration: Float): List<LyricLine>? {
        val q = cleanTitle(title)
        val a = primaryArtist(artist)
        val url = "https://lyrics.boidu.dev/get?title=${encodeUrl(q)}&artist=${encodeUrl(a)}&duration=${duration.roundToInt()}"
        val resp = get(url)
        if (resp.contains("<tt") || resp.contains("<p")) {
            val lines = parseTtml(resp)
            if (lines.isNotEmpty()) return lines
        }
        return null
    }

    private fun lrcredFetch(title: String, artist: String, duration: Float): Pair<String, List<LyricLine>>? {
        val q = cleanTitle(title)
        val a = primaryArtist(artist)
        val url = "https://api.lrc.red/lyrics?title=${encodeUrl(q)}&artist=${encodeUrl(a)}"
        val resp = get(url)
        val root = try { json.parseToJsonElement(resp) as? JsonObject } catch (_: Exception) { null } ?: return null
        val ttml = root.text("ttml")
        if (ttml.isNotEmpty()) {
            val lines = parseTtml(ttml)
            if (lines.isNotEmpty()) return "word" to lines
        }
        val lrc = root.text("syncedLyrics")
        if (lrc.isNotEmpty()) {
            val lines = buildFromTimedLines(linesFromLrc(lrc), duration)
            if (lines.isNotEmpty()) return "line" to lines
        }
        return null
    }

    private fun binilyricsFetch(title: String, artist: String, duration: Float): Pair<String, List<LyricLine>>? {
        val q = cleanTitle(title)
        val a = primaryArtist(artist)
        val url = "https://binimum.org/lyrics/search?title=${encodeUrl(q)}&artist=${encodeUrl(a)}"
        val resp = get(url)
        if (resp.contains("<tt") || resp.contains("<p")) {
            val lines = parseTtml(resp)
            if (lines.isNotEmpty()) return "word" to lines
        }
        val root = try { json.parseToJsonElement(resp) as? JsonObject } catch (_: Exception) { null }
        val lrc = root?.text("syncedLyrics") ?: ""
        if (lrc.isNotEmpty()) {
            val lines = buildFromTimedLines(linesFromLrc(lrc), duration)
            if (lines.isNotEmpty()) return "line" to lines
        }
        return null
    }

    private fun kugouFetch(title: String, artist: String, duration: Float): List<LyricLine>? {
        val q = cleanTitle(title)
        val a = primaryArtist(artist)
        val durMs = (duration * 1000).roundToInt()
        val searchUrl = "http://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword=${encodeUrl("$q $a")}&duration=$durMs&hash="
        val searchResp = get(searchUrl)
        val searchObj = try { json.parseToJsonElement(searchResp) as? JsonObject } catch (_: Exception) { null } ?: return null
        val candidates = searchObj.list("candidates")
        if (candidates.isEmpty()) return null
        val first = candidates[0] as? JsonObject ?: return null
        val id = first.text("id")
        val accesskey = first.text("accesskey")
        if (id.isEmpty() || accesskey.isEmpty()) return null
        val downloadUrl = "http://lyrics.kugou.com/download?ver=1&client=pc&id=$id&accesskey=$accesskey&fmt=lrc&charset=utf8"
        val dlResp = get(downloadUrl)
        val dlObj = try { json.parseToJsonElement(dlResp) as? JsonObject } catch (_: Exception) { null } ?: return null
        val contentBase64 = dlObj.text("content")
        if (contentBase64.isEmpty()) return null
        val lrcText = String(android.util.Base64.decode(contentBase64, android.util.Base64.DEFAULT), Charsets.UTF_8)
        val lines = buildFromTimedLines(linesFromLrc(lrcText), duration)
        return lines.ifEmpty { null }
    }

    private fun qqmusicFetch(title: String, artist: String, duration: Float): List<LyricLine>? {
        val q = cleanTitle(title)
        val a = primaryArtist(artist)
        val searchUrl = "https://c.y.qq.com/splcloud/fcgi-bin/smartbox_new.fcg?key=${encodeUrl("$q $a")}"
        val searchResp = get(searchUrl, mapOf("Referer" to "https://y.qq.com"))
        val root = try { json.parseToJsonElement(searchResp) as? JsonObject } catch (_: Exception) { null } ?: return null
        val songList = root.obj("data").obj("song").list("itemlist")
        if (songList.isEmpty()) return null
        val mid = songList[0].text("mid")
        if (mid.isEmpty()) return null
        val lyricUrl = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=$mid&format=json&nobase64=1"
        val lyricResp = get(lyricUrl, mapOf("Referer" to "https://y.qq.com"))
        val lrcObj = try { json.parseToJsonElement(lyricResp) as? JsonObject } catch (_: Exception) { null } ?: return null
        val lrc = lrcObj.text("lyric")
        if (lrc.isEmpty()) return null
        val lines = buildFromTimedLines(linesFromLrc(lrc), duration)
        return lines.ifEmpty { null }
    }

    private fun lyricsplusFetch(title: String, artist: String, duration: Float): List<LyricLine>? {
        val clean = cleanTitle(title)
        val art = primaryArtist(artist)
        val d = duration.roundToInt().toString()
        val mirrors = listOf("https://lyricsplus.prjktla.my.id", "https://lyricsplus.binimum.org")
        var plain: List<LyricLine>? = null
        for (base in mirrors) {
            try {
                val jsonEl = getJson(
                    url("$base/v2/lyrics/get", mapOf("title" to clean, "artist" to art, "duration" to d)),
                    mapOf("User-Agent" to "PlasmusicLyrics/1.0"),
                )
                val arr = (jsonEl as? JsonObject)?.get("lyrics") as? JsonArray ?: continue
                val lines = parseLyricsplus(arr)
                if (lines.isNotEmpty()) {
                    if (lyricsPlusKind(lines) != "plain") return lines
                    if (plain == null) plain = lines
                }
            } catch (_: Exception) {}
        }
        return plain
    }

    private fun round3(v: Float): Float = (v * 1000f).roundToInt() / 1000f

    private fun parseLyricsplus(arr: JsonArray): List<LyricLine> {
        val lines = ArrayList<LyricLine>()
        for (elem in arr) {
            val obj = elem as? JsonObject ?: continue
            val lineTimeMs = obj.number("time")
            val lineStart = lineTimeMs / 1000f
            val syllables = ArrayList<Syllable>()
            for (s in obj.list("syllabus")) {
                val text = s.text("text")
                val tMs = s.number("time")
                val durMs = s.number("duration")
                if (text.isNotEmpty()) {
                    val st = tMs / 1000f
                    val et = st + max(0.12f, durMs / 1000f)
                    syllables.add(Syllable(text, round3(st), round3(et)))
                }
            }
            if (syllables.isNotEmpty()) {
                val words = groupSyllables(syllables)
                if (words.isNotEmpty()) {
                    val fullText = words.joinToString("") { it.text }
                    if (!isPlaceholder(listOf(fullText))) {
                        val end = words.lastOrNull()?.end ?: (lineStart + 3f)
                        val start = if (lineStart <= 0f) words.first().start else lineStart
                        lines.add(LyricLine(round3(start), round3(end), words))
                    }
                }
            } else {
                val text = obj.text("text").trim()
                if (text.isNotEmpty() && !isPlaceholder(listOf(text))) {
                    lines.add(LyricLine(round3(lineStart), round3(lineStart + 3f), listOf(LyricWord(text, round3(lineStart), round3(lineStart + 3f)))))
                }
            }
        }
        return lines.sortedBy { it.start }
    }

    private fun portatoFetch(title: String, artist: String, duration: Float): List<LyricLine>? {
        val clean = cleanTitle(title)
        val art = primaryArtist(artist)
        val d = duration.roundToInt().toString()
        try {
            val jsonEl = getJson(
                url("https://lyrics-api.boidu.dev/qq/getLyrics", mapOf("s" to clean, "a" to art, "d" to d)),
                mapOf("User-Agent" to "PlasmusicLyrics/1.0"),
            )
            val qrc = (jsonEl as? JsonObject)?.text("lyrics").orEmpty()
            if (qrc.isNotEmpty()) {
                val lines = parseQrc(qrc)
                if (lines.isNotEmpty()) return lines
            }
        } catch (_: Exception) {}
        return null
    }

    private val QRC_CONTENT_RE = Regex("""<Lyric_1\s+LyricType="1"\s+LyricContent="([^"]+)"\s*/>""")
    private val QRC_LINE_RE = Regex("""\[(\d+),(\d+)\](.*)""")
    private val QRC_WORD_RE = Regex("""([^(]+)\((\d+),(\d+)\)""")

    private fun parseQrc(qrc: String): List<LyricLine> {
        val match = QRC_CONTENT_RE.find(qrc)
        val raw = decodeXmlEntities(match?.groupValues?.get(1) ?: qrc)
        val lines = ArrayList<LyricLine>()
        for (lineMatch in QRC_LINE_RE.findAll(raw)) {
            val lineStartMs = lineMatch.groupValues[1].toLongOrNull() ?: continue
            val lineDurMs = lineMatch.groupValues[2].toLongOrNull() ?: continue
            val body = lineMatch.groupValues[3]
            val words = ArrayList<LyricWord>()
            for (wMatch in QRC_WORD_RE.findAll(body)) {
                val text = wMatch.groupValues[1].trim()
                val wStartMs = wMatch.groupValues[2].toLongOrNull() ?: continue
                val wDurMs = wMatch.groupValues[3].toLongOrNull() ?: continue
                if (text.isNotEmpty()) {
                    val ws = wStartMs / 1000f
                    val we = ws + max(0.12f, wDurMs / 1000f)
                    words.add(LyricWord("$text ", round3(ws), round3(we)))
                }
            }
            if (words.isNotEmpty()) {
                val last = words.last()
                words[words.lastIndex] = LyricWord(last.text.trimEnd(), last.start, last.end)
                val fullText = words.joinToString("") { it.text }
                if (!isPlaceholder(listOf(fullText))) {
                    val lineStart = round3(lineStartMs / 1000f)
                    val lineEnd = round3((lineStartMs + lineDurMs) / 1000f)
                    lines.add(LyricLine(lineStart, lineEnd, words))
                }
            }
        }
        return lines
    }

    private fun unisonFetch(title: String, artist: String, duration: Float): Pair<String, List<LyricLine>>? {
        val clean = cleanTitle(title)
        val art = primaryArtist(artist)
        val d = duration.roundToInt().toString()
        try {
            val jsonEl = getJson(
                url("https://unison.boidu.dev/lyrics", mapOf("song" to clean, "artist" to art, "duration" to d)),
                mapOf("User-Agent" to "PlasmusicLyrics/1.0"),
            )
            val data = (jsonEl as? JsonObject)?.obj("data") ?: return null
            val raw = data.text("lyrics")
            if (raw.isNotEmpty()) {
                val fmt = data.text("format")
                if (fmt.equals("ttml", ignoreCase = true) || raw.contains("<p")) {
                    val lines = parseTtml(raw)
                    if (lines.isNotEmpty()) return "word" to lines
                }
                val pairs = linesFromLrc(raw)
                if (pairs.isNotEmpty()) {
                    val lines = buildFromTimedLines(pairs, duration)
                    if (lines.isNotEmpty()) return "line" to lines
                }
            }
        } catch (_: Exception) {}
        return null
    }

    private fun deezerFetch(title: String, artist: String, duration: Float): List<LyricLine>? {
        val clean = cleanTitle(title)
        val art = primaryArtist(artist)
        val q = "$art $clean"
        try {
            val auth = getJson(
                "https://auth.deezer.com/login/anonymous?jo=p&rto=c&i=c",
                mapOf("Referer" to "https://www.deezer.com/", "User-Agent" to "Mozilla/5.0"),
            )
            val jwt = (auth as? JsonObject)?.text("jwt").orEmpty()
            if (jwt.isEmpty()) return null

            val search = getJson(
                url("https://api.deezer.com/search", mapOf("limit" to "8", "q" to q)),
                mapOf("User-Agent" to "Mozilla/5.0"),
            )
            val tracks = (search as? JsonObject)?.list("data").orEmpty()
            for (t in tracks) {
                val tTitle = t.text("title")
                val tArtist = t.obj("artist").text("name")
                val tDur = t.number("duration")
                val trackId = t.text("id").ifEmpty {
                    val num = t.number("id")
                    if (num > 0) num.toLong().toString() else ""
                }
                if (trackId.isEmpty()) continue

                if (fitsCandidate(tTitle, listOf(tArtist), tDur, title, artist, duration)) {
                    val body = buildJsonObject {
                        put("operationName", "TrackLyrics")
                        put("variables", buildJsonObject { put("trackId", trackId) })
                        put("query", "query TrackLyrics(\$trackId: String!) { track(trackId: \$trackId) { lyrics { synchronizedLines { lrcTimestamp line } } } }")
                    }.toString()

                    val req = Request.Builder()
                        .url("https://pipe.deezer.com/api")
                        .header("Authorization", "Bearer $jwt")
                        .header("Referer", "https://www.deezer.com/")
                        .header("User-Agent", "Mozilla/5.0")
                        .header("Content-Type", "application/json")
                        .post(body.toRequestBody("application/json".toMediaType()))
                        .build()
                    val respStr = http.newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null } ?: continue
                    val respJson = json.parseToJsonElement(respStr) as? JsonObject ?: continue
                    val linesArr = respJson.obj("data").obj("track").obj("lyrics").list("synchronizedLines")
                    if (linesArr.isNotEmpty()) {
                        val lrcSb = StringBuilder()
                        for (item in linesArr) {
                            lrcSb.append(item.text("lrcTimestamp")).append(item.text("line")).append("\n")
                        }
                        val pairs = linesFromLrc(lrcSb.toString())
                        if (pairs.isNotEmpty()) {
                            val lines = buildFromTimedLines(pairs, duration)
                            if (lines.isNotEmpty()) return lines
                        }
                    }
                    break
                }
            }
        } catch (_: Exception) {}
        return null
    }

    private fun parseTtml(xml: String): List<LyricLine> {
        val lines = ArrayList<LyricLine>()
        val pBlock = Regex("""<p\b([^>]*)>(.*?)</p>""", RegexOption.DOT_MATCHES_ALL)
        val beginRegex = Regex("""begin="([^"]+)"""")
        val endRegex = Regex("""end="([^"]+)"""")
        val spanRegex = Regex("""<span\b([^>]*)>(.*?)</span>""", RegexOption.DOT_MATCHES_ALL)

        for (pMatch in pBlock.findAll(xml)) {
            val pAttrs = pMatch.groupValues[1]
            val inner = pMatch.groupValues[2]
            val pStart = beginRegex.find(pAttrs)?.groupValues?.get(1)?.let(::parseTtmlTime) ?: continue
            val pEnd = endRegex.find(pAttrs)?.groupValues?.get(1)?.let(::parseTtmlTime) ?: continue

            val words = ArrayList<LyricWord>()
            for (sMatch in spanRegex.findAll(inner)) {
                val sAttrs = sMatch.groupValues[1]
                val sText = decodeXmlEntities(sMatch.groupValues[2].replace(Regex("<[^>]+>"), "")).trim()
                val wStart = beginRegex.find(sAttrs)?.groupValues?.get(1)?.let(::parseTtmlTime) ?: continue
                val wEnd = endRegex.find(sAttrs)?.groupValues?.get(1)?.let(::parseTtmlTime) ?: continue
                if (sText.isNotEmpty()) {
                    words += LyricWord(sText, wStart, wEnd)
                }
            }
            if (words.isNotEmpty()) {
                lines += LyricLine(pStart, pEnd, words)
            } else {
                val clean = decodeXmlEntities(inner.replace(Regex("<[^>]+>"), "")).trim()
                if (clean.isNotEmpty()) {
                    lines += LyricLine(pStart, pEnd, listOf(LyricWord(clean, pStart, pEnd)))
                }
            }
        }
        return lines
    }

    private fun parseTtmlTime(timeStr: String): Float? {
        val s = timeStr.trim().removeSuffix("s")
        val parts = s.split(":")
        return when (parts.size) {
            3 -> parts[0].toFloatOrNull()?.let { h -> parts[1].toFloatOrNull()?.let { m -> parts[2].toFloatOrNull()?.let { sec -> h * 3600f + m * 60f + sec } } }
            2 -> parts[0].toFloatOrNull()?.let { m -> parts[1].toFloatOrNull()?.let { sec -> m * 60f + sec } }
            1 -> parts[0].toFloatOrNull()
            else -> null
        }
    }

    private fun decodeXmlEntities(text: String): String = text
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&#39;", "'")

    private fun encodeUrl(s: String): String = try {
        java.net.URLEncoder.encode(s, "UTF-8")
    } catch (_: Exception) {
        s
    }

    private companion object {
        const val UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36"
        const val RETRIES = 0
        const val NE_KEY = "e82ckenh8dichen8"
        const val MXM_BASE = "https://apic-desktop.musixmatch.com/ws/1.1/"
        val MXM_HEADERS = mapOf("authority" to "apic-desktop.musixmatch.com", "cookie" to "x-mxm-token-guid=")
        val YRC_LINE = Regex("""^\[(\d+),(\d+)\](.*)$""")
        val YRC_WORD = Regex("""\((\d+),(\d+),\d+\)([^(]*)""")
    }
}

// ── разбор и сопоставление ─────────────────────────────────────────────────────

internal class Syllable(val text: String, val start: Float, val end: Float)

private const val GAP_MIN = 4.5f // секунд тишины, после которых показывается пауза «• • •»

private val PAREN = Regex("""\s*[(\[{（【].*?[)\]}）】]""")
private val FEAT = Regex("""\s+(feat\.?|ft\.?|featuring|при уч\.?)\s+.*$""", RegexOption.IGNORE_CASE)
private val DASH_SUFFIX =
    Regex("""\s+[-–—]\s+(.*(remaster|version|edit|live|mix|mono|stereo|ремастер|версия).*)$""", RegexOption.IGNORE_CASE)
private val ARTIST_SPLIT = Regex("""\s*(?:,|&|/|;| feat\.? | ft\.? | x | и )\s*""", RegexOption.IGNORE_CASE)
private val NON_WORD = Regex("""[^\p{L}\p{N}]+""") // явный класс: \W вне Android не знает кириллицу
private val COMBINING = Regex("""\p{M}+""")

private val META_LINE = Regex(
    """^\s*(作词|作曲|编曲|制作人|制作|混音|母带|和声|吉他|贝斯|鼓|录音|监制|出品|发行|词|曲|""" +
        """lyrics|lyricist|composer|composed|producer|produced|arranger|written|mixed|mastered|vocals?)\s*[:：]""",
    RegexOption.IGNORE_CASE,
)

// NetEase вместо «текста нет» отдаёт заглушку-строку: «纯音乐，请欣赏» (инструментал, приятного
// прослушивания), «暂无歌词» (текста пока нет), «此歌曲为没有填词的纯音乐» и т. п.
private val PLACEHOLDER = Regex(
    "纯音乐|純音樂|暂无歌词|暫無歌詞|没有填词|沒有填詞|无歌词|無歌詞|请欣赏|請欣賞|歌词贡献者|翻译贡献者|暂时没有歌词|此歌曲为",
)
private val CJK_END = Regex("""[぀-ヿ㐀-鿿가-힯]$""")
private val LRC_TAG = Regex("""\[(\d+):(\d+(?:[.:]\d+)?)\]""")
private val LRC_WORD_TAG = Regex("""<\d+:\d+(?:[.:]\d+)?>""")
private val TOKEN = Regex("""\S+\s*""")

private val VERSION_WORDS = listOf(
    "remix", "live", "acoustic", "instrumental", "karaoke", "cover", "sped up", "slowed", "nightcore", "demo",
    "edit", "version", "mix", "ремикс", "лайв", "акустика", "минус", "伴奏",
)

private fun cleanTitle(title: String): String =
    title.replace(DASH_SUFFIX, "").replace(PAREN, "").replace(FEAT, "").trim().ifEmpty { title }

private fun primaryArtist(artist: String): String = artist.split(ARTIST_SPLIT).first().trim().ifEmpty { artist }

private fun norm(text: String): String =
    Normalizer.normalize(text.lowercase(), Normalizer.Form.NFKD).replace(COMBINING, "").replace('ё', 'е').replace(NON_WORD, "")

private fun similar(a: String, b: String): Boolean {
    val x = norm(a)
    val y = norm(b)
    return x.isNotEmpty() && y.isNotEmpty() && (x == y || x in y || y in x)
}

private fun titleLike(a: String, b: String): Boolean {
    if (similar(a, b)) return true
    val sa = norm(a)
    val sb = norm(b)
    val longest = maxOf(sa.length, sb.length)
    return longest >= 4 && levenshtein(sa, sb) <= longest * 0.2
}

private fun levenshtein(a: String, b: String): Int {
    var prev = IntArray(b.length + 1) { it }
    for (i in a.indices) {
        val cur = IntArray(b.length + 1)
        cur[0] = i + 1
        for (j in b.indices) {
            cur[j + 1] = minOf(
                prev[j] + if (a[i] != b[j]) 1 else 0,
                prev[j + 1] + 1,
                cur[j] + 1,
            )
        }
        prev = cur
    }
    return prev[b.length]
}

private fun fitsCandidate(
    candTitle: String,
    candArtists: List<String>,
    candDuration: Float,
    queryTitle: String,
    queryArtist: String,
    actualDuration: Float,
): Boolean {
    val pGuessSong = norm(cleanTitle(queryTitle))
    val pCandSong = norm(cleanTitle(candTitle))
    if (pGuessSong.isEmpty() || pCandSong.isEmpty()) return false
    if (pGuessSong != pCandSong && !pCandSong.startsWith(pGuessSong) && !pGuessSong.startsWith(pCandSong)) {
        if (!similar(cleanTitle(queryTitle), cleanTitle(candTitle))) return false
    }
    val pGuessBy = norm(queryArtist)
    if (pGuessBy.isNotEmpty() && candArtists.isNotEmpty()) {
        val candCombined = candArtists.joinToString("") { norm(it) }
        val matched = candArtists.any {
            val pa = norm(it)
            pa.isNotEmpty() && (pGuessBy.contains(pa) || pa.contains(pGuessBy))
        } || pGuessBy.contains(candCombined) || candCombined.contains(pGuessBy) ||
            candArtists.any { similar(it, primaryArtist(queryArtist)) }
        if (!matched) return false
    }
    if (actualDuration > 0f && candDuration > 0f) {
        if (abs(candDuration - actualDuration) > 6.0f) return false
    }
    return true
}

private fun versionTags(text: String): Set<String> = text.lowercase().let { lower -> VERSION_WORDS.filterTo(HashSet()) { it in lower } }

/** Строки — не текст песни, а заглушка «текста нет»: тогда источник пропускается. */
internal fun isPlaceholder(texts: List<String>): Boolean {
    val lines = texts.map { it.trim() }.filter { it.isNotEmpty() }
    if (lines.isEmpty()) return true
    val marked = lines.count { PLACEHOLDER.containsMatchIn(it) }
    // заглушка обычно одна-две строки; в настоящем китайском тексте такие слова — редкость
    if (marked > 0) return lines.size <= 4 || marked * 2 >= lines.size
    // одна-две строки целиком из иероглифов — тоже заглушка, а не песня
    return lines.size <= 2 && lines.all { line -> line.all { !it.isLetter() || it in '\u4e00'..'\u9fff' || it in '\u3400'..'\u4dbf' } }
}

/**
 * Слоги → слова: слово кончается там, где слог кончается пробелом или дефисом, и на каждом иероглифе.
 * По дефису — чтобы у «белым-белым-белым» каждая часть заливалась в своё время, а не всё слово равномерно.
 */
internal fun groupSyllables(syllables: List<Syllable>): List<LyricWord> {
    val words = ArrayList<LyricWord>()
    val current = ArrayList<Syllable>()
    fun flush() {
        if (current.isEmpty()) return
        words += LyricWord(current.joinToString("") { it.text }, current.first().start, current.last().end)
        current.clear()
    }
    for (syllable in syllables) {
        if (syllable.text.isEmpty()) continue
        current += syllable
        val last = syllable.text.last()
        if (last.isWhitespace() || last == '-' || last == '‐' || last == '–' || last == '—' || CJK_END.containsMatchIn(syllable.text)) flush()
    }
    flush()
    return words
}

private fun interpolateWords(text: String, start: Float, end: Float): List<LyricWord> {
    val tokens = TOKEN.findAll(text).map { it.value }.toList()
    if (tokens.isEmpty()) return emptyList()
    val weights = tokens.map { it.trim().length + 1.5f }
    val total = weights.sum()
    var at = start
    return tokens.mapIndexed { index, token ->
        val length = (end - start) * weights[index] / total
        LyricWord(token, at, at + length).also { at += length }
    }
}

/** [mm:ss.xx] LRC → пары (время, текст) по возрастанию времени. */
internal fun linesFromLrc(lrc: String): List<Pair<Float, String>> {
    val out = ArrayList<Pair<Float, String>>()
    for (raw in lrc.lines()) {
        val stamps = LRC_TAG.findAll(raw).toList()
        if (stamps.isEmpty()) continue
        val text = raw.replace(LRC_TAG, "").replace(LRC_WORD_TAG, "").trim()
        for (stamp in stamps) {
            val seconds = stamp.groupValues[2].replace(':', '.').toFloatOrNull() ?: continue
            out += (stamp.groupValues[1].toInt() * 60 + seconds) to text
        }
    }
    return out.sortedBy { it.first }
}

/** Построчный текст → строки с интерполированным временем слов. */
internal fun buildFromTimedLines(pairs: List<Pair<Float, String>>, duration: Float): List<LyricLine> {
    val kept = pairs.filterNot { META_LINE.containsMatchIn(it.second) }
    val lines = ArrayList<LyricLine>()
    kept.forEachIndexed { index, (start, text) ->
        if (text.isEmpty()) return@forEachIndexed
        val next = kept.getOrNull(index + 1)?.first ?: if (duration > start) duration else start + 6
        val sung = (text.length * 0.085f + 0.4f).coerceIn(1.2f, 9f)
        var end = min(next - 0.05f, start + sung)
        if (end <= start) end = start + 0.5f
        lines += LyricLine(start, end, interpolateWords(text, start, end))
    }
    return lines
}

/** Вставить паузы «• • •» там, где долго не поют. */
fun addGaps(lines: List<LyricLine>): List<LyricLine> {
    val out = ArrayList<LyricLine>()
    var previousEnd = 0f
    for (line in lines) {
        if (line.start - previousEnd >= GAP_MIN) {
            out += LyricLine(previousEnd + if (previousEnd > 0) 0.3f else 0f, line.start - 0.15f, gap = true)
        }
        out += line
        previousEnd = max(previousEnd, line.end)
    }
    return out
}

private fun md5(text: String): String =
    MessageDigest.getInstance("MD5").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

// ── JSON без схемы: чужие API меняются, читаем терпимо ─────────────────────────

private fun JsonElement?.obj(key: String): JsonObject? = (this as? JsonObject)?.get(key) as? JsonObject
private fun JsonElement?.list(key: String): List<JsonElement> = ((this as? JsonObject)?.get(key) as? JsonArray).orEmpty()
private fun JsonElement?.text(key: String): String = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.content.orEmpty()
    .let { if (it == "null") "" else it }
private fun JsonElement?.number(key: String): Float = text(key).toFloatOrNull() ?: 0f
private fun JsonElement?.flag(key: String): Boolean = text(key).let { it == "true" || it == "1" }
