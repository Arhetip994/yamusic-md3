package io.github.yaskorinov.yamusic.playback

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

private const val LIST = "https://raw.githubusercontent.com/fcensor-data/FkCensorData/main/list_v2.json"

internal class CensorDatabase(http: OkHttpClient, private val scope: CoroutineScope) {
    private val client = http.newBuilder().callTimeout(15, TimeUnit.SECONDS).build()
    @Volatile private var links = emptyMap<String, String>()
    @Volatile private var refreshAt = 0L
    private var pending: Deferred<Unit>? = null

    @Synchronized
    fun refresh(): Deferred<Unit>? {
        pending?.takeIf { it.isActive }?.let { return it }
        if (System.currentTimeMillis() < refreshAt) return null
        return scope.async(Dispatchers.IO) {
            val updated = try {
                client.newCall(Request.Builder().url(LIST).build()).execute().use { response ->
                    if (response.isSuccessful) parseReplacements(response.body.string()) else emptyMap()
                }
            } catch (_: IOException) {
                emptyMap()
            } catch (_: SerializationException) {
                emptyMap()
            }
            if (updated.isNotEmpty()) links = updated
            refreshAt = System.currentTimeMillis() + if (updated.isEmpty()) 30_000L else 600_000L
        }.also { pending = it }
    }

    suspend fun lookup(id: String): String? {
        val task = refresh()
        if (links.isEmpty()) withTimeoutOrNull(3000) { task?.await() }
        return lookupLoaded(id)
    }

    /** Быстрый поиск без ожидания обновления. Нужен, чтобы заменить временный кэш Яндекса. */
    fun lookupLoaded(id: String): String? {
        return links[id] ?: links[id.substringBefore(':')]
    }
}

private fun JsonElement?.text() = (this as? JsonPrimitive)?.contentOrNull

internal fun parseReplacements(raw: String): Map<String, String> {
    val root = Json.parseToJsonElement(raw) as? JsonObject
    val sources = root?.get("sources") as? JsonArray ?: return emptyMap()
    val links = mutableMapOf<String, String>()
    for (source in sources.asReversed()) {
        val stores = (source as? JsonObject)?.get("tracksStorages") as? JsonArray ?: continue
        for (storage in stores.filterIsInstance<JsonObject>()) {
            val template = storage["urlTemplate"].text()
            fun add(id: String, path: String, version: String?) {
                if (id.isBlank() || id in links) return
                val url = if ("://" in path) path else template?.replaceFirst("%%", path) ?: return
                val parsed = (if ("://" in url) url else "https://$url").toHttpUrlOrNull() ?: return
                if (!parsed.isHttps) return
                links[id] = if (version.isNullOrEmpty()) parsed.toString()
                    else parsed.newBuilder().addQueryParameter("v", version).build().toString()
            }
            for ((id, item) in (storage["tracks"] as? JsonObject).orEmpty()) {
                val entry = item as? JsonObject
                add(id, entry?.get("url").text() ?: item.text() ?: continue, entry?.get("v").text())
            }
            for (item in (storage["trackIds"] as? JsonArray).orEmpty()) {
                val entry = item as? JsonObject
                val id = entry?.get("id").text() ?: item.text() ?: continue
                add(id, id, entry?.get("v").text())
            }
        }
    }
    return links
}
