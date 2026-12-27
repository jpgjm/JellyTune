package com.example.jellytune.api

import com.example.jellytune.data.ItemMapper
import com.example.jellytune.json
import com.example.jellytune.mockApi
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JellyfinApiTest {
    @Test
    fun authorizationHeaderCarriesClientDeviceAndToken() = runTest {
        val (api, requests) = mockApi { json("""{"Items":[],"TotalRecordCount":0}""") }
        api.items("http://s", "tok", mapOf("includeItemTypes" to "Audio"))
        val h = requests.single().headers["Authorization"]!!
        assertEquals("""MediaBrowser Client="JellyTune", Device="Test device", DeviceId="dev1", Version="1.0.0", Token="tok"""", h)
        assertEquals("Audio", requests.single().url.parameters["includeItemTypes"])
    }

    @Test
    fun lyrics404IsNoLyricsButOtherErrorsThrow() = runTest {
        val (api, _) = mockApi { respond("", HttpStatusCode.NotFound) }
        assertNull(api.lyrics("http://s", "tok", "id"))
        val (api500, _) = mockApi { respond("boom", HttpStatusCode.InternalServerError) }
        val e = assertFailsWith<ApiException> { api500.lyrics("http://s", "tok", "id") }
        assertEquals(500, e.status)
    }

    @Test
    fun unknownFieldsAreIgnoredAndTicksBecomeMilliseconds() = runTest {
        val (api, _) = mockApi {
            json("""{"Items":[{"Id":"1","Name":"Canción","Type":"Audio","RunTimeTicks":1234560000,"Path":"/m/a/01 x.FLAC","Container":"flac","AlbumId":"al","AlbumPrimaryImageTag":"t","ArtistItems":[{"Name":"Röbin","Id":"ar"}],"Unknown":{"x":1}}],"TotalRecordCount":1}""")
        }
        val t = ItemMapper.track(api.items("http://s", "tok", emptyMap()).items.single())
        assertEquals(123456L, t.durationMs)
        assertEquals("flac", t.fileExtension)
        assertEquals(listOf("Röbin"), t.artists)
        assertEquals(listOf("ar"), t.artistIds)
        assertEquals("al", t.imageItemId)
    }

    @Test
    fun urls() {
        assertEquals("http://192.168.1.10:8096", JellyfinApi.normalizeServerUrl(" 192.168.1.10:8096/ "))
        assertEquals("https://x.example", JellyfinApi.normalizeServerUrl("https://x.example"))
        val u = JellyfinApi.universalAudioUrl("http://s", "tok", "u", "d", "id 1", "flac,mp3", 0)
        assertTrue(u.startsWith("http://s/Audio/id%201/universal?"), u)
        assertTrue("maxStreamingBitrate=140000000" in u && "ApiKey=tok" in u && "container=flac%2Cmp3" in u, u)
        assertTrue("maxStreamingBitrate=128000" in JellyfinApi.universalAudioUrl("http://s", "t", "u", "d", "i", "mp3", 128_000))
        assertEquals("http://s/Items/i/Download?ApiKey=tok", JellyfinApi.downloadUrl("http://s", "tok", "i"))
    }

    @Test
    fun extensionFallsBackToTheContainer() {
        assertEquals("m4a", ItemMapper.extensionOf(null, "m4a,mp4"))
        assertEquals("mp3", ItemMapper.extensionOf("C:\\Music\\a.mp3", "mp3"))
        assertEquals("", ItemMapper.extensionOf("/no_ext", null))
    }

    /** No size or quality: Jellyfin sends the original file (a size made Now Playing blurry). */
    @Test
    fun artworkUrlAsksForTheOriginalImage() {
        assertEquals("http://s/Items/abc/Images/Primary?tag=t1", JellyfinApi.primaryImageUrl("http://s", "abc", "t1"))
        assertEquals("http://s/Items/abc/Images/Primary", JellyfinApi.primaryImageUrl("http://s", "abc", null))
    }
}
