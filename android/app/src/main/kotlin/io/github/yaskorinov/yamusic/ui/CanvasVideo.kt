package io.github.yaskorinov.yamusic.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.view.TextureView
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import io.github.yaskorinov.yamusic.App
import io.github.yaskorinov.yamusic.api.Track
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/** Хранит индивидуальный выбор пользователя по Canvas (видеошоту) для каждого трека. */
object CanvasPrefs {
    private const val PREFS = "canvas_prefs"

    fun isEnabled(context: Context, trackId: String): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(trackId, false)

    fun setEnabled(context: Context, trackId: String, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(trackId, enabled).apply()
    }
}

/**
 * Поиск Canvas-видео для трека.
 * Порядок источников:
 * 1) Яндекс Музыка (`track.backgroundVideoUri`)
 * 2) База Spotify Canvas (через `sp_dc` или публичный прокси)
 */
object CanvasResolver {
    private const val TAG = "CanvasResolver"
    private const val WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private val resolverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cache = ConcurrentHashMap<String, String>()
    private val inFlight = ConcurrentHashMap<String, Deferred<String>>()
    private val cachingUrls = ConcurrentHashMap.newKeySet<String>()
    private val tokenMutex = Mutex()
    @Volatile private var spotifyToken: String = ""
    @Volatile private var spotifyTokenExpires: Long = 0L

    fun clearCache() {
        cache.clear()
        inFlight.values.forEach { it.cancel() }
        inFlight.clear()
        spotifyToken = ""
        spotifyTokenExpires = 0L
    }

    suspend fun resolve(track: Track, app: App): String {
        cache[track.id]?.let { cached ->
            if (!cached.startsWith("file://") || File(Uri.parse(cached).path.orEmpty()).exists()) {
                return cached
            }
            cache.remove(track.id)
        }

        val deferred = inFlight.getOrPut(track.id) {
            resolverScope.async {
                try {
                    val remoteUrl = if (track.backgroundVideoUri.isNotEmpty()) {
                        track.backgroundVideoUri
                    } else {
                        fetchFromSpotify(track, app)
                    }
                    if (remoteUrl.isEmpty()) {
                        cache[track.id] = ""
                        return@async ""
                    }

                    // Если файл уже есть на диске — отдаём file:// мгновенно
                    val existing = cachedFileIfPresent(app, remoteUrl)
                    if (existing != null) {
                        cache[track.id] = existing
                        return@async existing
                    }

                    // Иначе сразу отдаём remoteUrl в плеер, а кэшируем в фоне
                    cache[track.id] = remoteUrl
                    if (cachingUrls.add(remoteUrl)) {
                        resolverScope.launch {
                            try {
                                val local = cacheVideoFile(app, remoteUrl)
                                if (local.startsWith("file://")) {
                                    cache[track.id] = local
                                }
                            } finally {
                                cachingUrls.remove(remoteUrl)
                            }
                        }
                    }
                    remoteUrl
                } finally {
                    inFlight.remove(track.id)
                }
            }
        }
        return deferred.await()
    }

    private fun cachedFileIfPresent(app: App, remoteUrl: String): String? {
        return runCatching {
            val dir = File(app.cacheDir, "canvas")
            val digest = MessageDigest.getInstance("SHA-256").digest(remoteUrl.toByteArray())
            val key = digest.joinToString("") { "%02x".format(it) }.take(24)
            val target = File(dir, "$key.mp4")
            if (target.exists() && target.length() > 1024L) {
                target.setLastModified(System.currentTimeMillis())
                Uri.fromFile(target).toString()
            } else {
                null
            }
        }.getOrNull()
    }

    private fun cacheVideoFile(app: App, remoteUrl: String): String {
        return runCatching {
            val dir = File(app.cacheDir, "canvas").apply { mkdirs() }
            val digest = MessageDigest.getInstance("SHA-256").digest(remoteUrl.toByteArray())
            val key = digest.joinToString("") { "%02x".format(it) }.take(24)
            val target = File(dir, "$key.mp4")
            if (target.exists() && target.length() > 1024L) {
                target.setLastModified(System.currentTimeMillis())
                return@runCatching Uri.fromFile(target).toString()
            }
            val tmp = File(dir, "$key.tmp")
            val req = Request.Builder().url(remoteUrl).build()
            app.http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching remoteUrl
                resp.body.byteStream().use { input ->
                    tmp.outputStream().use { out -> input.copyTo(out) }
                }
            }
            if (tmp.length() > 1024L && tmp.renameTo(target)) {
                // Ограничиваем кэш 25 файлами, удаляя самые старые
                val files = dir.listFiles()?.filter { it.name.endsWith(".mp4") }?.sortedByDescending { it.lastModified() }.orEmpty()
                files.drop(25).forEach { it.delete() }
                Uri.fromFile(target).toString()
            } else {
                tmp.delete()
                remoteUrl
            }
        }.getOrDefault(remoteUrl)
    }

    private suspend fun fetchFromSpotify(track: Track, app: App): String {
        val spDc = app.settings.spotifySpDc.value.trim()
        val firstArtist = track.artistRefs.firstOrNull()?.name ?: track.artists.substringBefore(",").trim()
        val query = "${track.title} $firstArtist".trim()
        if (query.isEmpty()) return ""

        if (spDc.isNotEmpty()) {
            val token = ensureSpotifyToken(app, spDc)
            if (token.isNotEmpty()) {
                val trackId = withContext(Dispatchers.IO) { searchSpotifyTrackId(app, token, query) }
                if (trackId.isNotEmpty()) {
                    val url = withContext(Dispatchers.IO) { fetchSpotifyCanvazProtobuf(app, token, "spotify:track:$trackId") }
                    if (url.isNotEmpty()) return url
                }
            }
        }

        // Резервный публичный эндпоинт для Spotify Canvas (без авторизации)
        return withContext(Dispatchers.IO) { fetchFromPublicProxy(app, query) }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun ensureSpotifyToken(app: App, spDc: String): String = tokenMutex.withLock {
        val now = System.currentTimeMillis()
        if (spotifyToken.isNotEmpty() && now < spotifyTokenExpires - 30_000) return spotifyToken

        val deferred = CompletableDeferred<String>()
        var webView: WebView? = null
        try {
            val result = withTimeoutOrNull(15_000L) {
                withContext(Dispatchers.Main) {
                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    cm.setCookie("https://open.spotify.com", "sp_dc=$spDc; Domain=.spotify.com; Path=/; Secure; HttpOnly")
                    cm.flush()

                    val hookJs = """
                        (function() {
                            if (window.__ymFetchHooked) return;
                            window.__ymFetchHooked = true;
                            const origFetch = window.fetch;
                            window.fetch = function() {
                                return origFetch.apply(this, arguments).then(function(res) {
                                    try {
                                        const u = res && res.url ? res.url : '';
                                        if (u.indexOf('/api/token') !== -1 || u.indexOf('get_access_token') !== -1) {
                                            res.clone().text().then(function(txt) {
                                                if (window.AndroidCanvasBridge) {
                                                    window.AndroidCanvasBridge.onTokenJson(txt);
                                                }
                                            });
                                        }
                                    } catch (e) {}
                                    return res;
                                });
                            };
                        })();
                    """.trimIndent()

                    val wv = WebView(app).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.userAgentString = WEB_UA
                        addJavascriptInterface(
                            object {
                                @JavascriptInterface
                                fun onTokenJson(jsonText: String) {
                                    runCatching {
                                        val json = JSONObject(jsonText)
                                        val tok = json.optString("accessToken", "")
                                        val exp = json.optLong("accessTokenExpirationTimestampMs", System.currentTimeMillis() + 300_000)
                                        val anon = json.optBoolean("isAnonymous", false)
                                        Log.d(TAG, "onTokenJson len=${tok.length} anon=$anon")
                                        if (tok.isNotEmpty()) {
                                            spotifyToken = tok
                                            spotifyTokenExpires = exp
                                            deferred.complete(tok)
                                        }
                                    }
                                }
                            },
                            "AndroidCanvasBridge",
                        )
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                super.onPageStarted(view, url, favicon)
                                if (url?.contains("_authfailed") == true) {
                                    Log.w(TAG, "Spotify rejected sp_dc (_authfailed)")
                                }
                                view?.evaluateJavascript(hookJs, null)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                view?.evaluateJavascript(hookJs, null)
                            }
                        }
                        loadUrl("https://open.spotify.com/")
                    }
                    webView = wv
                }
                deferred.await()
            }
            result.orEmpty()
        } catch (e: Throwable) {
            Log.e(TAG, "ensureSpotifyToken failed", e)
            ""
        } finally {
            withContext(Dispatchers.Main) {
                webView?.stopLoading()
                webView?.destroy()
            }
        }
    }

    private fun searchSpotifyTrackId(app: App, token: String, query: String): String {
        val pathfinderId = runCatching {
            val body = JSONObject().apply {
                put(
                    "variables",
                    JSONObject().apply {
                        put("searchTerm", query)
                        put("offset", 0)
                        put("limit", 1)
                        put("numberOfTopResults", 1)
                        put("includeAudiobooks", false)
                        put("includeArtistHasConcertsField", false)
                        put("includePreReleases", false)
                        put("includeLocalConcertsField", false)
                        put("includeAuthors", false)
                    },
                )
                put("operationName", "searchTracks")
                put(
                    "extensions",
                    JSONObject().apply {
                        put(
                            "persistedQuery",
                            JSONObject().apply {
                                put("version", 1)
                                put("sha256Hash", "b02683192a98dde7966b5e6655a79eeb62713eab703eda9902c932818dd52751")
                            },
                        )
                    },
                )
            }.toString()
            val req = Request.Builder()
                .url("https://api-partner.spotify.com/pathfinder/v2/query")
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .header("app-platform", "WebPlayer")
                .header("User-Agent", WEB_UA)
                .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            app.http.newCall(req).execute().use { resp ->
                val respText = resp.body.string()
                if (!resp.isSuccessful) {
                    Log.w(TAG, "pathfinder searchTracks HTTP ${resp.code}: ${respText.take(200)}")
                    return@runCatching ""
                }
                Regex("""spotify:track:([A-Za-z0-9]{22})""").find(respText)?.groupValues?.getOrNull(1).orEmpty()
            }
        }.getOrDefault("")
        if (pathfinderId.isNotEmpty()) return pathfinderId

        return runCatching {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val req = Request.Builder()
                .url("https://api.spotify.com/v1/search?q=$encoded&type=track&limit=1")
                .header("Authorization", "Bearer $token")
                .header("User-Agent", WEB_UA)
                .build()
            app.http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "searchSpotifyTrackId HTTP ${resp.code}")
                    return@runCatching ""
                }
                val items = JSONObject(resp.body.string())
                    .optJSONObject("tracks")
                    ?.optJSONArray("items") ?: return@runCatching ""
                if (items.length() == 0) return@runCatching ""
                items.getJSONObject(0).optString("id", "")
            }
        }.getOrDefault("")
    }

    private fun fetchSpotifyCanvazProtobuf(app: App, token: String, trackUri: String): String = runCatching {
        // Минимальный EntityCanvazRequest: field 1 (Entity) { field 1 (entity_uri string) }
        val uriBytes = trackUri.toByteArray(Charsets.UTF_8)
        val inner = ByteArrayOutputStream().apply {
            write(0x0A) // field 1, wire type 2 (length-delimited)
            write(uriBytes.size)
            write(uriBytes)
        }.toByteArray()
        val payload = ByteArrayOutputStream().apply {
            write(0x0A) // field 1, wire type 2
            write(inner.size)
            write(inner)
        }.toByteArray()

        val req = Request.Builder()
            .url("https://spclient.wg.spotify.com/canvaz-cache/v0/canvases")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/x-protobuf")
            .header("User-Agent", WEB_UA)
            .post(payload.toRequestBody("application/x-protobuf".toMediaType()))
            .build()
        app.http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                Log.w(TAG, "canvaz HTTP ${resp.code}")
                return@runCatching ""
            }
            val text = resp.body.bytes().toString(Charsets.ISO_8859_1)
            val match = Regex("""https://[^\s"'\x00-\x1F]+\.mp4""").find(text)
            match?.value.orEmpty()
        }
    }.getOrDefault("")

    private fun fetchFromPublicProxy(app: App, query: String): String = runCatching {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val req = Request.Builder()
            .url("https://api.paxsenix.biz.id/spotify/canvas?q=$encoded")
            .build()
        app.http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching ""
            val body = resp.body.string()
            val match = Regex("""https://canvaz\.scdn\.co/[^"'\s]+\.mp4""").find(body)
            match?.value.orEmpty()
        }
    }.getOrDefault("")
}

@OptIn(UnstableApi::class)
@Composable
fun CanvasVideoLayer(
    videoUri: String,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var ready by remember(videoUri) { mutableStateOf(false) }
    var aspect by remember(videoUri) { mutableFloatStateOf(9f / 16f) }

    val exoPlayer = remember(videoUri) {
        ExoPlayer.Builder(context).build().apply {
            volume = 0f
            repeatMode = Player.REPEAT_MODE_ONE
            videoScalingMode = C.VIDEO_SCALING_MODE_SCALE_TO_FIT
            setMediaItem(MediaItem.fromUri(videoUri))
            prepare()
            playWhenReady = true
        }
    }

    LaunchedEffect(active, exoPlayer) {
        exoPlayer.playWhenReady = active
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                ready = true
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    aspect = videoSize.width.toFloat() / videoSize.height.toFloat()
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    Box(modifier, contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspect)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(
                        Brush.verticalGradient(
                            0.00f to Color.Transparent,
                            0.07f to Color.Black.copy(alpha = 0.16f),
                            0.16f to Color.Black.copy(alpha = 0.58f),
                            0.26f to Color.Black,
                            0.68f to Color.Black,
                            0.80f to Color.Black.copy(alpha = 0.58f),
                            0.91f to Color.Black.copy(alpha = 0.16f),
                            1.00f to Color.Transparent,
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                },
        ) {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        exoPlayer.setVideoTextureView(this)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        AnimatedVisibility(
            visible = !ready,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Box(Modifier.fillMaxSize())
        }
    }
}
