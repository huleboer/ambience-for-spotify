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

    @Test fun builtInIdsUntilYouSaveYourOwn() {
        val ids = WithDefaults(store, mapOf("spotify_client_id" to "built-in", "spotify_redirect" to ""))
        val spotify = Spotify(ids)
        assertEquals("built-in", spotify.clientId)
        assertEquals(Spotify.DEFAULT_REDIRECT, spotify.redirectUri)
        spotify.clientId = "mine"
        assertEquals("mine", spotify.clientId)
        assertFalse(spotify.loggedIn)
    }

    @Test fun phonePageLogsInWithOneTapOnceTheIdsAreKnown() {
        val code = DeviceCode("device", "ABCD-EFGH", "https://www.google.com/device", 5, Long.MAX_VALUE)
        val page = PairServer(spotify, youtube, { code }, { null }, {}, {})
        page.start()
        try {
            val browser = OkHttpClient.Builder().followRedirects(false).build()
            val home = "http://127.0.0.1:$PAIR_PORT/${page.key}"
            fun get() = browser.newCall(okhttp3.Request.Builder().url(home).build()).execute().use { it.body.string() }
            fun tap(path: String) = browser.newCall(okhttp3.Request.Builder().url("$home/$path").post(form()).build()).execute()

            assertFalse(get().contains("Log in with"))
            tap("spotify").use { assertTrue(it.body.string().contains("one-time setup first")) }

            spotify.clientId = "client"
            youtube.clientId = "google"
            youtube.clientSecret = "secret"
            assertTrue(get().contains("Log in with Spotify"))
            assertTrue(get().contains("Log in with YouTube"))
            tap("spotify").use {
                assertEquals(303, it.code)
                assertEquals("client", it.header("Location")!!.toHttpUrl().queryParameter("client_id"))
            }
            tap("google").use { assertTrue(it.body.string().contains("ABCD-EFGH")) }

            // What the two QR codes on the TV open.
            fun scan(path: String) = browser.newCall(okhttp3.Request.Builder().url("$home/$path").build()).execute()
            scan("spotify").use { assertEquals("needs a relay page", 200, it.code) }
            spotify.redirectUri = "https://example.org/callback.html"
            if (page.url() != null) scan("spotify").use {
                assertEquals("https://example.org/callback.html", it.header("Location")!!.toHttpUrl().queryParameter("redirect_uri"))
            }
            scan("youtube").use { assertTrue(it.body.string().contains("ABCD-EFGH")) }
        } finally {
            page.stop()
        }
    }

    @Test fun cardIsOnlyRedrawnWhenSomethingChanged() {
        val shown = NowPlaying("Song", "A", null, 200_000, 10_000, true, fetchedAt = 1_000)
        assertTrue(shown.stillShows(shown.copy(progressMs = 15_200, fetchedAt = 6_000)))
        assertFalse("skipped ahead", shown.stillShows(shown.copy(progressMs = 60_000, fetchedAt = 6_000)))
        assertFalse("paused", shown.stillShows(shown.copy(progressMs = 15_000, isPlaying = false, fetchedAt = 6_000)))
        assertFalse("the cover arrived", shown.stillShows(shown.copy(progressMs = 15_000, art = "cover", fetchedAt = 6_000)))
        assertFalse("next song", shown.stillShows(shown.copy(title = "Other")))
    }

    private fun soap(body: String) = """<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><u:R xmlns:u="x">$body</u:R></s:Body></s:Envelope>"""

    @Test fun speakerTellsItsSong() {
        val speakers = Speakers(OkHttpClient())
        answer("""<?xml version="1.0"?><root xmlns="urn:schemas-upnp-org:device-1-0"><device><friendlyName>Stereo</friendlyName><serviceList>
            <service><serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType><controlURL>/wrong</controlURL></service>
            <service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType><controlURL>/control</controlURL></service></serviceList></device></root>""")
        val speaker = speakers.describe(server.url("/description.xml"))!!
        assertEquals("Stereo", speaker.name)
        server.takeRequest()

        val track = """<DIDL-Lite xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/" xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/"><item id="0">
            <dc:title>Salt &amp;amp; Snow</dc:title><upnp:artist>A, B</upnp:artist><upnp:album>Album</upnp:album><upnp:albumArtURI>https://img/1</upnp:albumArtURI></item></DIDL-Lite>"""
        answer(soap("<CurrentTransportState>PLAYING</CurrentTransportState>"))
        answer(soap("<TrackDuration>00:04:50</TrackDuration><TrackMetaData>${PairServer.esc(track)}</TrackMetaData><RelTime>0:01:05</RelTime>"))
        val song = speakers.song(speaker)!!
        val sent = server.takeRequest()
        assertEquals("/control", sent.url.encodedPath)
        assertEquals("\"urn:schemas-upnp-org:service:AVTransport:1#GetTransportInfo\"", sent.headers["SOAPACTION"])
        assertEquals("Salt & Snow", song.title)
        assertEquals("A, B", song.artist)
        assertEquals("A", song.leadArtist)
        assertEquals("Album", song.album)
        assertEquals("https://img/1", song.artUrl)
        assertEquals("Stereo", song.source)
        assertEquals(290_000, song.durationMs)
        assertEquals(65_500, song.progressMs)

        answer(soap("<CurrentTransportState>STOPPED</CurrentTransportState>"))
        assertNull(speakers.song(speaker))
        answer(soap("<CurrentTransportState>PLAYING</CurrentTransportState>"))
        answer(soap("<TrackMetaData></TrackMetaData>"))
        assertNull(speakers.song(speaker))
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

    private val song = NowPlaying("Song - Remastered 2011", "A, B", null, 200_000, 0, true, album = "Album", leadArtist = "A")
    private val lyrics by lazy { Lyrics(OkHttpClient(), base) }

    @Test fun lyricsForTheExactSong() {
        answer("""{"syncedLyrics":"[00:01.50] One\n[00:03.00] Two"}""")
        assertEquals(listOf(LyricLine(1500, "One"), LyricLine(3000, "Two")), lyrics.find(song))
        val url = server.takeRequest().url
        assertEquals("/api/get", url.encodedPath)
        assertEquals("A", url.queryParameter("artist_name"))
        assertEquals("200", url.queryParameter("duration"))
    }

    @Test fun lyricsFromAnotherReleaseMustBeAsLong() {
        answer("""{"syncedLyrics":null,"plainLyrics":"One"}""")
        answer("""[{"duration":240,"syncedLyrics":"[00:01.00] Long"},{"duration":201,"syncedLyrics":null},{"duration":202,"syncedLyrics":"[00:01.00] Right"}]""")
        assertEquals(listOf(LyricLine(1000, "Right")), lyrics.find(song))
        server.takeRequest()
        assertEquals("Song", server.takeRequest().url.queryParameter("track_name"))
    }

    @Test fun noLyrics() {
        answer("""{"statusCode":404}""", 404)
        answer("[]")
        assertEquals(emptyList<LyricLine>(), lyrics.find(song))
        answer("oops", 503)
        assertThrows(java.io.IOException::class.java) { lyrics.find(song) }
    }

    @Test fun lrcFormat() {
        assertEquals(
            listOf(LyricLine(5000, "Again"), LyricLine(62_030, ""), LyricLine(65_000, "Again")),
            Lyrics.parse("[ar:Someone]\r\n[00:05][01:05.000]Again\r\n[01:02.03]\r\nno stamp"),
        )
        assertEquals("Song", Lyrics.plainTitle("Song (feat. X) - Live"))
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

    @Test fun readyMadeVideosAreUniqueAndValid() {
        assertEquals(PRESETS.size, PRESETS.map { it.id }.toSet().size)
        PRESETS.forEach { assertEquals(it.id, YouTube.videoId("https://youtu.be/${it.id}")) }
    }

    @Test fun videosSurviveStorage() = assertEquals(PRESETS, Video.listFromJson(Video.listToJson(PRESETS)))
}
