package io.github.huleboer.hearth

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class ClientsTest {
    private val server = MockWebServer()
    private val values = HashMap<String, String>()
    private val store = object : KeyValue {
        override fun get(key: String) = values[key]
        override fun put(key: String, value: String?) { if (value == null) values.remove(key) else values[key] = value }
    }
    private val base get() = server.url("/").toString().trimEnd('/')
    private val spotify by lazy { Spotify(store, OkHttpClient(), base, base) }
    private val youtube by lazy { YouTube(store, OkHttpClient(), base, base, base) }

    @Before fun start() = server.start()
    @After fun stop() = server.close()

    private fun answer(body: String, code: Int = 200) = server.enqueue(MockResponse(code = code, body = body))
    private fun sentForm() = "http://x/?${server.takeRequest().body!!.utf8()}".toHttpUrl()

    @Test fun pkceChallengeMatchesRfc7636() =
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", Spotify.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))

    @Test fun spotifyLoginThenSong() {
        spotify.clientId = "client"
        val login = spotify.beginLogin("192.168.1.5:8765").toHttpUrl()
        val state = login.queryParameter("state")!!
        assertEquals("192.168.1.5:8765", String(java.util.Base64.getUrlDecoder().decode(state.substringAfterLast('.'))))

        answer("""{"access_token":"A1","expires_in":3600,"refresh_token":"R1"}""")
        spotify.finishLogin("http://127.0.0.1:8765/callback?code=C&state=$state")
        val sent = sentForm()
        assertEquals("C", sent.queryParameter("code"))
        assertEquals(login.queryParameter("code_challenge"), Spotify.challenge(sent.queryParameter("code_verifier")!!))
        assertEquals("R1", values["spotify_refresh"])

        answer("""{"is_playing":true,"progress_ms":1000,"item":{"name":"Song","duration_ms":5000,
            "artists":[{"name":"A"},{"name":"B"}],"album":{"images":[{"url":"https://img"}]}}}""")
        val song = spotify.nowPlaying()!!
        assertEquals("Bearer A1", server.takeRequest().headers["Authorization"])
        assertEquals("A, B", song.artist)
        assertEquals("https://img", song.artUrl)
        assertEquals(3000, song.progressAt(song.fetchedAt + 2000))
        assertEquals(5000, song.progressAt(song.fetchedAt + 99_000))
    }

    @Test fun wrongStateIsRejectedAndKeepsTheLoginOpen() {
        val state = spotify.beginLogin("x").toHttpUrl().queryParameter("state")
        assertThrows(IllegalStateException::class.java) { spotify.finishLogin("C", "forged", null) }
        answer("""{"access_token":"A","refresh_token":"R"}""")
        spotify.finishLogin("C", state, null)
        assertTrue(spotify.loggedIn)
    }

    @Test fun nothingPlaying() {
        values["spotify_refresh"] = "R"
        answer("""{"access_token":"A"}""")
        server.enqueue(MockResponse(code = 204))
        assertNull(spotify.nowPlaying())
        assertEquals("R", values["spotify_refresh"])
    }

    @Test fun rejectedAccessTokenIsRefreshedOnce() {
        values["spotify_refresh"] = "R"
        answer("""{"access_token":"A1"}""")
        answer("""{"error":{"status":401,"message":"expired"}}""", 401)
        answer("""{"access_token":"A2","refresh_token":"R2"}""")
        server.enqueue(MockResponse(code = 204))
        assertNull(spotify.nowPlaying())
        assertEquals("R2", values["spotify_refresh"])
    }

    @Test fun onlyInvalidGrantLogsOut() {
        values["spotify_refresh"] = "R"
        answer("oops", 503)
        assertThrows(ApiException::class.java) { spotify.nowPlaying() }
        assertTrue(spotify.loggedIn)
        answer("""{"error":"invalid_grant"}""", 400)
        assertThrows(LoginExpired::class.java) { spotify.nowPlaying() }
        assertFalse(spotify.loggedIn)
    }

    @Test fun podcastEpisode() {
        val song = Spotify.parse(JSONObject("""{"is_playing":false,"item":{"name":"Ep","duration_ms":9,"images":[{"url":"u"}],"show":{"name":"Show"}}}"""))!!
        assertEquals("Show", song.artist)
        assertEquals("u", song.artUrl)
    }

    @Test fun youtubeDeviceLogin() {
        answer("""{"device_code":"D","user_code":"ABCD-EFGH","verification_url":"https://www.google.com/device","expires_in":1800,"interval":5}""")
        val code = youtube.beginLogin()
        assertEquals("ABCD-EFGH", code.userCode)
        answer("""{"error":"authorization_pending"}""", 428)
        assertEquals(YouTube.Poll.WAITING, youtube.pollLogin(code))
        answer("""{"error":"slow_down"}""", 403)
        assertEquals(YouTube.Poll.SLOWER, youtube.pollLogin(code))
        answer("""{"error":"access_denied"}""", 403)
        assertThrows(ApiException::class.java) { youtube.pollLogin(code) }
        answer("""{"access_token":"A","refresh_token":"R"}""")
        assertEquals(YouTube.Poll.DONE, youtube.pollLogin(code))
        assertTrue(youtube.loggedIn)
    }

    @Test fun searchAddsDurationsAndDropsMissingVideos() {
        values["google_refresh"] = "R"
        answer("""{"access_token":"A"}""")
        answer("""{"items":[{"id":{"videoId":"aaaaaaaaaaa"},"snippet":{"title":"Fire &amp; Ice","channelTitle":"C"}},
            {"id":{"videoId":"bbbbbbbbbbb"},"snippet":{"title":"Gone","channelTitle":"C"}}]}""")
        answer("""{"items":[{"id":"aaaaaaaaaaa","contentDetails":{"duration":"PT10H0M5S"}}]}""")
        assertEquals(listOf(Video("aaaaaaaaaaa", "Fire & Ice", "C", "10:00:05")), youtube.search("fire"))
    }

    @Test fun videoLinks() {
        val id = "cdKop6aixVE"
        listOf(id, "https://www.youtube.com/watch?v=$id&t=5", "https://youtu.be/$id?si=x", "youtube.com/shorts/$id",
            "https://m.youtube.com/live/$id", "Look at this https://youtu.be/$id").forEach { assertEquals(it, id, YouTube.videoId(it)) }
        listOf("", "hello", "https://example.com/watch?v=$id", "https://evilyoutube.com/watch?v=$id", "https://youtu.be/x');alert(1)")
            .forEach { assertNull(it, YouTube.videoId(it)) }
    }

    @Test fun durations() {
        assertEquals("10:00:05", YouTube.duration("PT10H0M5S"))
        assertEquals("24:00:00", YouTube.duration("P1D"))
        assertEquals("3:07", YouTube.duration("PT3M7S"))
        assertEquals("LIVE", YouTube.duration("P0D"))
    }

    @Test fun videosSurviveStorage() = assertEquals(PRESETS, Video.listFromJson(Video.listToJson(PRESETS)))
}
