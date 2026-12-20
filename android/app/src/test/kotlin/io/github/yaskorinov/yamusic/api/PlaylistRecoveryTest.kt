package io.github.yaskorinov.yamusic.api

import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class PlaylistRecoveryTest {
    @Test fun preservesOrderAndIdsWhenPlaylistMetadataIsMissing() = runBlocking {
        val api = YandexApi(OkHttpClient.Builder().addInterceptor { chain ->
            val body = when (chain.request().url.encodedPath) {
                "/users/user/playlists/list" -> error("Unexpected playlist list request")
                "/users/user/playlists/1" -> """{"result":{"tracks":[
                    {"id":"10:20"}, {"id":11,"albumId":21}, {"id":null}, {},
                    {"track":{"id":12,"title":"Embedded"}}, {"id":"13:23"}
                ]}}"""
                "/tracks" -> {
                    val form = chain.request().body as FormBody
                    assertEquals("10:20,11:21,13:23", form.value(0))
                    """{"result":[{"id":10,"title":"Fetched"}]}"""
                }
                else -> error("Unexpected request: ${chain.request().url}")
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build())

        val tracks = api.playlistTracks("user", "1")
        assertEquals(listOf("10", "11", "12", "13"), tracks.map { it.id })
        assertEquals("Fetched", tracks[0].title)
        assertEquals("Embedded", tracks[2].title)
        assertFalse(tracks[1].available)
        assertEquals("11:21", tracks[1].fullId)
        assertFalse(tracks[3].available)
        assertEquals("13:23", tracks[3].fullId)
    }

    @Test fun preservesArtistTrackIdsOmittedFromMetadataResponse() = runBlocking {
        val api = YandexApi(OkHttpClient.Builder().addInterceptor { chain ->
            val body = when (chain.request().url.encodedPath) {
                "/artists/artist/track-ids" -> {
                    assertEquals("200", chain.request().url.queryParameter("page-size"))
                    """{"result":["10:20",11]}"""
                }
                "/tracks" -> """{"result":[{"id":10,"title":"Fetched"}]}"""
                else -> error("Unexpected request: ${chain.request().url}")
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build())

        val tracks = api.artistTracks("artist")
        assertEquals(listOf("10", "11"), tracks.map { it.id })
        assertEquals("Fetched", tracks[0].title)
        assertFalse(tracks[1].available)
    }
}
