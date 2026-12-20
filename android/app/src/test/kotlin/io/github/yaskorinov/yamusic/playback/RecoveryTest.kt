package io.github.yaskorinov.yamusic.playback

import io.github.yaskorinov.yamusic.api.ArtistRef
import io.github.yaskorinov.yamusic.api.Track
import io.github.yaskorinov.yamusic.api.matchesReissue
import org.junit.Assert.*
import org.junit.Test
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.File
import java.net.URI
import java.nio.file.Files

class RecoveryTest {
    @Test fun seeksAndReturnsUseSameFileUntilVersionChanges() {
        var requests = 0
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            requests++
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("OK").body("recording-$requests".toResponseBody()).build()
        }.build()
        val dir = Files.createTempDirectory("replacements").toFile()
        try {
            val cache = ReplacementCache(http, dir)
            fun read(version: Int) = File(URI(cache.source("https://example.org/song?v=$version")!!)).readText()
            assertEquals("recording-1", read(1))
            assertEquals("recording-2", read(2))
            assertEquals("recording-1", read(1))
            assertEquals(2, requests)
        } finally {
            dir.deleteRecursively()
        }
    }
    @Test fun parsesStorageAndPrioritizesExplicitLinks() {
        val links = parseReplacements("""{"sources":[{"tracksStorages":[{
            "urlTemplate":"cdn.example/%%", "trackIds":[1, {"id":2,"v":7},3],
            "tracks":{"1":"https://example.org/original","4":"file:///bad"}
        }]}]}""")
        assertEquals(mapOf("1" to "https://example.org/original", "2" to "https://cdn.example/2?v=7",
            "3" to "https://cdn.example/3"), links)
    }

    @Test fun exactReissueOnly() {
        val original = Track("126519785", title = "СМИ", available = false, durationMs = 132670,
            artistRefs = listOf(ArtistRef("17528482", "Baby Melo")))
        val other = original.copy(id = "132599812", available = true)
        assertTrue(original.matchesReissue(other))
        assertFalse(original.matchesReissue(other.copy(version = "Live")))
        assertFalse(original.matchesReissue(other.copy(artistRefs = emptyList())))
        assertFalse(original.matchesReissue(other.copy(durationMs = 123456)))
    }

    @Test fun supportsMixedIdsFromPublicStorage() {
        val links = parseReplacements("""{"sources":[{"tracksStorages":[{
            "urlTemplate":"raw.githubusercontent.com/fcensor-data/FkCensorData_01/refs/heads/main/tracks/%%",
            "trackIds":[{"durationMs":225492,"id":25168291},25319594]
        }]}]}""")
        assertEquals(setOf("25168291", "25319594"), links.keys)
        assertTrue(links.getValue("25168291").endsWith("/tracks/25168291"))
    }
}
