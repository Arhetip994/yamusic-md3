package io.github.yaskorinov.yamusic.playback

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

/** ExoPlayer может открывать файл несколько раз, в том числе с ненулевой позиции. */
internal class ReplacementCache(http: OkHttpClient, private val dir: File) {
    private val client = http.newBuilder().callTimeout(15, TimeUnit.SECONDS).build()

    /** null — сервер подтвердил, что замена недоступна. При перебое остаётся прямая ссылка. */
    fun source(url: String): String? {
        val key = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
        val file = File(dir, "$key.audio")
        if (file.isFile) return file.toURI().toString()
        try {
            dir.mkdirs()
            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (response.code in listOf(403, 404, 410)) return null
                val expected = response.body.contentLength()
                if (response.code != 200 || expected > MAX_FILE) return url
                val temp = File.createTempFile("track", ".part", dir)
                try {
                    val input = response.body.byteStream()
                    temp.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        var size = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            size += n
                            if (size > MAX_FILE) return url
                            out.write(buffer, 0, n)
                        }
                        if (size == 0L || (expected >= 0 && size != expected)) return url
                    }
                    if (!temp.renameTo(file)) return url
                } finally {
                    temp.delete()
                }
            }
            var used = file.length()
            dir.listFiles().orEmpty().filter { it != file && it.extension == "audio" }
                .sortedByDescending { it.lastModified() }.forEach {
                    used += it.length()
                    if (used > 128 * 1024 * 1024) it.delete()
                }
            return file.toURI().toString()
        } catch (_: IOException) {
            return url
        }
    }

    private companion object {
        const val MAX_FILE = 64L * 1024 * 1024
    }
}
