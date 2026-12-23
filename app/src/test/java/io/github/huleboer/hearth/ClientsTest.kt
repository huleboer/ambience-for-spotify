package io.github.huleboer.hearth

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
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
        val pub = Pub(store, java.nio.file.Files.createTempDirectory("pub").toFile().also { it.deleteOnExit() })
        val photos = OwnPhotos(java.nio.file.Files.createTempDirectory("photos").toFile().also { it.deleteOnExit() })
        val page = PairServer(spotify, youtube, pub, Guests(store), photos, GooglePhotos(store), { code }, { null }, { code }, {}, {})
        page.start()
        try {
            val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3)
            fun picture(bytes: ByteArray) = OkHttpClient().newCall(okhttp3.Request.Builder().url("http://127.0.0.1:$PAIR_PORT/${page.key}/picture").post(bytes.toRequestBody()).build()).execute().use { it.code }
            assertEquals(200, picture(jpeg))
            assertArrayEquals(jpeg, pub.picture!!.readBytes())
            assertEquals("not a picture", 400, picture("<html>".toByteArray()))
            assertEquals("the old one is still there", BarSource.PICTURE, pub.source)

            // A guest can send photos, but see and change nothing.
            fun ask(path: String, bytes: ByteArray? = null) = OkHttpClient().newCall(okhttp3.Request.Builder().url("http://127.0.0.1:$PAIR_PORT/$path").apply { bytes?.let { post(it.toRequestBody()) } }.build()).execute()
            assertEquals(200, ask("${page.guestKey}/photo", jpeg).use { it.code })
            assertEquals(400, ask("${page.guestKey}/photo", "<html>".toByteArray()).use { it.code })
            val name = photos.all.single().id
            assertArrayEquals(jpeg, ask("${page.key}/$name").use { it.body.bytes() })
            assertFalse(ask("${page.guestKey}/$name").use { it.header("Content-Type")!! }.contains("image"))
            ask("${page.guestKey}/clear", ByteArray(0)).close()
            ask("${page.guestKey}/menu", "text=hacked".toByteArray()).close()
            assertEquals(1, photos.all.size)
            assertEquals("", pub.text)
            assertEquals(403, ask("wrong/photo", jpeg).use { it.code })
            ask("${page.key}/remove", "name=../$name".toByteArray()).close()
            assertEquals(1, photos.all.size)
            ask("${page.key}/remove", "name=$name".toByteArray()).close()
            assertEquals(0, photos.all.size)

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

            // The form's own fields, with everything a browser escapes.
            fun send(vararg fields: Pair<String, String>) = browser.newCall(okhttp3.Request.Builder().url("$home/spotify").post(form(*fields)).build()).execute()
            send("id" to "a1".repeat(16), "redirect" to "https://example.org/?a=1&b=æ ø").use { assertEquals(303, it.code) }
            assertEquals("https://example.org/?a=1&b=æ ø", spotify.redirectUri)
            send("id" to "<script>alert(1)</script>").use {
                assertTrue(it.header("Content-Security-Policy")!!.startsWith("default-src 'none'"))
                assertFalse(it.body.string().contains("<script>alert"))
            }
            spotify.redirectUri = Spotify.DEFAULT_REDIRECT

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

    @Test fun cardWithAndWithoutLogin() {
        fun song(title: String, playing: Boolean = true) = NowPlaying(title, "A", null, 9, 0, playing)
        val room = song("Room")
        val account = song("Account")
        assertNull(onCard(null, null))
        assertEquals("no login", room, onCard(room, null))
        assertEquals("the room goes first", room, onCard(room, account))
        assertEquals("nothing at home", account, onCard(null, account))
        assertEquals("paused at home", account, onCard(song("Room", false), account))
        assertTrue(song("Song - Remastered 2011").isSameSong(song("song")))
        assertFalse(room.isSameSong(account))
        assertFalse(room.isSameSong(null))
    }

    @Test fun autoQualityFitsTheDevice() {
        fun auto(mb: Long, screen: Int = 2160, low: Boolean = false, phone: Boolean = false, strain: Int = 0) = Device(mb, low, screen).quality(phone, strain)
        assertEquals("cheap stick", Quality.MEDIUM, auto(960))
        assertEquals("low-RAM Android", Quality.MEDIUM, auto(2_000, low = true))
        assertEquals("2 GB box", Quality.HD, auto(1_941))
        assertEquals("3 GB box", Quality.BEST, auto(2_900))
        assertEquals("3 GB box on an HD screen", Quality.HD, auto(2_900, screen = 1080))
        assertEquals("phone", Quality.HD, auto(8_000, phone = true))
        assertEquals("ran out of memory once", Quality.HD, auto(2_900, strain = 1))
        assertEquals("never below the lowest", Quality.LOW, auto(960, strain = 9))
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
        answer(soap("<CurrentVolume>31</CurrentVolume>"))
        assertEquals(31, speakers.volume(speaker))
        assertEquals("/wrong", server.takeRequest().url.encodedPath)
        answer(soap(""))
        assertTrue(speakers.setVolume(speaker, 130))
        server.takeRequest().let {
            assertEquals("\"urn:schemas-upnp-org:service:RenderingControl:1#SetVolume\"", it.headers["SOAPACTION"])
            assertTrue("<Channel>Master</Channel><DesiredVolume>100</DesiredVolume>" in it.body!!.utf8())
        }
        assertNull("no such service", speakers.volume(speaker.copy(volume = null)))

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
        assertTrue("${song.progressMs}", song.progressMs in 65_500..67_000)

        answer(soap("<CurrentTransportState>STOPPED</CurrentTransportState>"))
        assertNull(speakers.song(speaker))
        answer(soap("<CurrentTransportState>PLAYING</CurrentTransportState>"))
        answer(soap("<TrackMetaData></TrackMetaData>"))
        assertNull(speakers.song(speaker))
    }

    @Test fun countdownPausesTheSpeakerOrStopsIt() {
        val speakers = Speakers(OkHttpClient())
        val speaker = Speaker("Stereo", server.url("/d.xml"), server.url("/control"), "S")
        fun action() = server.takeRequest().headers["SOAPACTION"]
        answer(soap(""))
        assertTrue(speakers.pause(speaker))
        assertEquals("\"S#Pause\"", action())
        answer(soap("no"), 500)
        answer(soap(""))
        assertTrue(speakers.pause(speaker))
        assertEquals(listOf("\"S#Pause\"", "\"S#Stop\""), listOf(action(), action()))
        answer(soap("no"), 500)
        answer(soap("no"), 500)
        assertFalse(speakers.pause(speaker))
    }

    @Test fun countdownPausesSpotifyOnlyWhenItPlays() {
        values["spotify_refresh"] = "R"
        fun song(playing: Boolean) = """{"is_playing":$playing,"item":{"name":"S","duration_ms":9,"artists":[{"name":"A"}]}}"""
        answer("""{"access_token":"A"}""")
        answer(song(true))
        server.enqueue(MockResponse(code = 204))
        spotify.pause()
        server.takeRequest(); server.takeRequest()
        server.takeRequest().let { assertEquals("PUT /v1/me/player/pause", "${it.method} ${it.url.encodedPath}") }
        answer(song(false))
        spotify.pause()
        assertEquals(4, server.requestCount)
    }

    @Test fun `the remote changes the song`() {
        values["spotify_refresh"] = "R"
        answer("""{"access_token":"A"}""")
        server.enqueue(MockResponse(code = 204))
        spotify.skip(true)
        server.takeRequest()
        server.takeRequest().let { assertEquals("POST /v1/me/player/next", "${it.method} ${it.url.encodedPath}") }
        answer("""{"device":{"volume_percent":40,"supports_volume":true}}""")
        assertEquals(40, spotify.volume())
        answer("""{"device":{"volume_percent":null,"supports_volume":false}}""")
        assertNull(spotify.volume())
        repeat(2) { server.takeRequest() }
        answer("", 204)
        spotify.setVolume(43)
        server.takeRequest().let { assertEquals("PUT /v1/me/player/volume 43", "${it.method} ${it.url.encodedPath} ${it.url.queryParameter("volume_percent")}") }
        answer("""{"error":{"status":403,"message":"no"}}""", 403)
        assertThrows(ApiException::class.java) { spotify.skip(false) }
        assertEquals("/v1/me/player/previous", server.takeRequest().url.encodedPath)
        val speakers = Speakers(OkHttpClient())
        val speaker = Speaker("Stereo", server.url("/d.xml"), server.url("/control"), "S")
        answer(soap(""))
        assertTrue(speakers.skip(speaker, false))
        assertEquals("\"S#Previous\"", server.takeRequest().headers["SOAPACTION"])
        answer(soap("no"), 500)
        assertFalse(speakers.skip(speaker, true))
    }

    @Test fun countdownTimes() {
        assertEquals(listOf("30:00", "1:30:00", "0:01", "0:00"), listOf(1_800_000L, 5_400_000L, 1L, -5L).map(::timeLeft))
        fun at(time: String) = java.time.ZonedDateTime.parse("2026-01-01T$time+01:00")
        assertEquals(listOf("21:30", "22:00", "22:30").map { at("$it:00").toInstant().toEpochMilli() }, halfHours(at("21:29:59"), 3))
        assertEquals(at("22:00:00").toInstant().toEpochMilli(), halfHours(at("21:30:00"), 1).single())
    }

    @Test fun `guests get codes for the network and the Jam`() {
        assertEquals("WIFI:T:WPA;S:Home\\;1;P:a\\:b\\\\c\\\"d e;;", Guests.wifiCode("Home;1", "a:b\\c\"d e"))
        assertEquals("WIFI:T:nopass;S:Open;;", Guests.wifiCode("Open", ""))
        assertEquals("https://spotify.link/aB3", Guests.jamLink("Join my Jam! https://spotify.link/aB3 now"))
        assertNull(Guests.jamLink("https://open.spotify.com.evil.example/socialsession/x"))
        assertNull(Guests.jamLink("http://spotify.link/aB3"))
        val guests = Guests(store)
        assertThrows(IllegalStateException::class.java) { guests.writeWifi("Home", "short") }
        guests.writeWifi("Home", "long enough")
        guests.writeJam("https://open.spotify.com/socialsession/x?si=1")
        assertEquals("https://open.spotify.com/socialsession/x?si=1", guests.jam)
        store.put("guest_jam_at", "${System.currentTimeMillis() - 90_000_000}")
        assertNull("over by now", guests.jam)
        guests.writeWifi("", "")
        assertNull(guests.wifi)
    }

    @Test fun positionFromWholeSeconds() {
        val start = StartedAt()
        // Started at 10_000. Asked every 1070 ms, and the device only tells whole seconds.
        fun ask(at: Long, began: Long = 10_000) = start.narrow("song", (at - began) / 1000 * 1000, at - 10, at + 10)
        val found = (0..14).map { ask(20_000L + it * 1070) }
        assertTrue("$found", kotlin.math.abs(found.last() - 10_000) <= 50)
        assertTrue("after a jump", kotlin.math.abs(ask(40_000, began = -20_000) + 20_000) <= 510)
        assertTrue("another song", kotlin.math.abs(start.narrow("next", 0, 50_000, 50_020) - 49_510) <= 1)
    }

    @Test fun wordBeingSung() {
        val words = listOf("I", "remember", "you")
        assertEquals(listOf(0, 1, 1, 2, 2), listOf(0L, 500L, 1200L, 1500L, 9000L).map { wordAt(words, it, 2000) })
        assertEquals("a long gap is a pause", 2, wordAt(words, 2_300, 30_000))
        assertEquals(-1, wordAt(emptyList(), 0, 1000))
    }

    @Test fun searchWithoutLogin() {
        fun video(id: String, more: String) = """{"videoRenderer":{"videoId":"$id","title":{"runs":[{"text":"Rain "},{"text":"& Wind"}]},"ownerText":{"runs":[{"text":"C"}]}$more}}"""
        answer("""<html><script>var ytInitialData = {"a":[${video("aaaaaaaaaaa", ""","lengthText":{"simpleText":"8:00:00"}""")},{"adSlotRenderer":{}},${video("bbbbbbbbbbb", "")}]};</script></html>""")
        assertEquals(listOf(Video("aaaaaaaaaaa", "Rain & Wind", "C", "8:00:00"), Video("bbbbbbbbbbb", "Rain & Wind", "C", "LIVE")), youtube.search("rain & wind"))
        assertEquals("rain & wind", server.takeRequest().url.queryParameter("search_query"))
        answer("""<script>var ytInitialData = {"a":[${video("ccccccccccc", ""","ownerBadges":[{"metadataBadgeRenderer":{"style":"BADGE_STYLE_TYPE_VERIFIED_ARTIST"}}]""")}]};</script>""")
        assertTrue(youtube.search("rain").single().verified)
        answer("<html>something else</html>")
        assertThrows(java.io.IOException::class.java) { youtube.search("x") }
    }

    @Test fun nextSongsAndWhoAddedThem() {
        values["spotify_refresh"] = "R"
        fun song(n: Int) = """{"name":"S$n","uri":"spotify:track:$n","artists":[{"name":"A$n"}]}"""
        val queue = """{"queue":[${(1..5).joinToString(",") { song(it) }}]}"""
        answer("""{"access_token":"A"}""")
        answer(queue)
        answer("""{"id":"me"}""")
        answer("""{"next":"more","items":[{"added_by":{"id":"me"},"item":{"uri":"spotify:track:1"}},{"added_by":null,"item":null}]}""")
        answer("""{"next":null,"items":[{"added_by":{"id":"friend"},"item":{"uri":"spotify:track:2"}}]}""")
        assertEquals(listOf(NextSong("S1", "A1", "you"), NextSong("S2", "A2", "friend"), NextSong("S3", "A3", null)), spotify.next("P", 3))
        assertEquals(listOf("friend"), spotify.people)
        spotify.giveName("friend", "Kari")
        answer(queue) // the playlist itself is remembered
        assertEquals("Kari", spotify.next("P", 3)[1].addedBy)
        answer(queue)
        answer("""{"error":{"status":403,"message":"no"}}""", 403)
        assertNull("someone else's playlist", spotify.next("Q", 3)[0].addedBy)
    }

    @Test fun whichPlaylist() {
        fun from(uri: String?) = Spotify.parse(org.json.JSONObject("""{"item":{"name":"S"},"context":${uri?.let { """{"uri":"$it"}""" }}}"""))!!.playlist
        assertEquals("abc", from("spotify:playlist:abc"))
        assertEquals(Spotify.LIKED, from("spotify:user:me:collection"))
        assertNull("an album", from("spotify:album:abc"))
        assertNull(from(null))
        assertEquals("Liked Songs", spotify.playlistName(Spotify.LIKED))
        values["spotify_refresh"] = "R"
        answer("""{"access_token":"A"}""")
        answer("""{"name":" Winter evenings "}""")
        assertEquals("Winter evenings", spotify.playlistName("abc"))
        answer("""{"queue":[]}""")
        assertEquals("the DJ has no list to look in", emptyList<NextSong>(), spotify.next(Spotify.DJ, 3))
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
        assertEquals(GoogleLogin.Poll.WAITING, youtube.pollLogin(code))
        answer("""{"error":"slow_down"}""", 403)
        assertEquals(GoogleLogin.Poll.SLOWER, youtube.pollLogin(code))
        answer("""{"error":"access_denied"}""", 403)
        assertThrows(ApiException::class.java) { youtube.pollLogin(code) }
        answer("""{"access_token":"A","refresh_token":"R"}""")
        assertEquals(GoogleLogin.Poll.DONE, youtube.pollLogin(code))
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

    @Test fun `only the song's own official video is picked`() {
        val song = NowPlaying("The Pretender - Remastered", "Foo Fighters", null, 269_000, 0, true, album = "A")
        fun video(id: String, title: String, channel: String, length: String) = Video(id.padEnd(11, 'x'), title, channel, length)
        val found = listOf(
            video("lyric", "Foo Fighters - The Pretender (Lyric Video)", "Someone", "4:29"),
            video("live", "Foo Fighters - The Pretender (Live Video)", "Foo Fighters", "4:40"),
            video("other", "Foo Fighters - Everlong (Official HD Video)", "Foo Fighters", "4:51"),
            video("long", "Foo Fighters - The Pretender (Official Video) 1 hour", "Someone", "1:00:00"),
            video("tv", "Foo Fighters - The Pretender (Official Video)", "Someone", "LIVE"),
            video("plain", "The Pretender (Video)", "FooFightersVEVO", "4:30"),
            video("wrong", "The Pretender (Official Video)", "Jackson Browne", "4:30"),
            video("right", "Foo Fighters - The Pretender (Official HD Video)", "Foo Fighters", "4:31"),
            video("homemade", "\"The Pretender\" by Foo Fighters (Music Video)", "Someone's Music Videos", "4:29"),
            video("label", "Foo Fighters - The Pretender (Music Video)", "Some Records", "4:29").copy(verified = true),
            video("copy", "Foo Fighters - The Pretender (Official Video, 4K)", "Someone", "4:29"),
        )
        assertEquals(listOf("right", "plain", "label", "copy"), MusicVideos.pick(song, found).map { it.id.trimEnd('x') })
        assertEquals(emptyList<Video>(), MusicVideos.pick(song.copy(title = "???", leadArtist = "!"), found))
        // A word that is unwanted elsewhere may belong to the song itself.
        assertEquals(1, MusicVideos.pick(NowPlaying("Live Forever", "Oasis", null, 276_000, 0, true), listOf(video("a", "Oasis - Live Forever (Official Video)", "Oasis", "4:39"))).size)
    }

    @Test fun `a speaker can't crash the app with deeply nested XML`() {
        answer("<a>".repeat(50_000) + "</a>".repeat(50_000))
        assertThrows(java.io.IOException::class.java) { Speakers().describe(server.url("/d.xml")) }
    }

    @Test fun `parts of a music video without the song are skipped`() {
        val finder = MusicVideos(youtube, OkHttpClient(), server.url("/").toString().trimEnd('/'))
        fun part(from: Double, to: Double, votes: Int = 1) = """{"segment":[$from,$to],"votes":$votes}"""
        answer("""[{"videoID":"another","segments":[${part(1.0, 2.0)}]},
            {"videoID":"sOnqjkJTMaA","segments":[${part(480.0, 500.0)},${part(0.0, 200.0)},${part(190.0, 250.0)},${part(300.0, 310.0, -2)}]}]""")
        val skips = finder.skips("sOnqjkJTMaA")
        assertEquals(listOf(Part(0.0, 250.0), Part(480.0, 500.0)), skips)
        assertEquals("only the start of the fingerprint is sent", 4, server.takeRequest().url.pathSegments.last().length)
        answer("Not Found", 404)
        assertEquals(emptyList<Part>(), finder.skips("sOnqjkJTMaA"))

        val song = NowPlaying("S", "A", null, 300_000, 0, true)
        fun fit(length: String, vararg skips: Part) = MusicVideos.fitting(song, listOf(Clip(Video("x", "S", "", length), skips.toList()))).firstOrNull()?.skips
        assertEquals("fits without the intro", skips, fit("9:30", *skips.toTypedArray()))
        assertNull("far too long, and nobody knows why", fit("9:30"))
        fun lead(length: String, vararg skips: Part) = MusicVideos.fitting(song, listOf(Clip(Video("x", "S", "", length), skips.toList()))).single().lead
        assertEquals("ten seconds longer", 5.0, lead("5:10"), .01)
        assertEquals("ten seconds shorter", -5.0, lead("4:50"), .01)
        assertEquals("a little silence", 0.0, lead("5:02"), .01)
        assertEquals("the intro is known", 0.0, lead("5:40", Part(0.0, 30.0)), .01)
        assertEquals("only a break is known", 5.0, lead("5:40", Part(100.0, 130.0)), .01)
        assertEquals("as long as the song already", emptyList<Part>(), fit("5:00", Part(0.0, 60.0)))
    }

    @Test fun `a written bar menu becomes sections with prices`() {
        val menu = Pub.parse("Water\n# On tap\nPale Ale - 4.7%, citrus 89\nStout ..... kr 95\nLager 7.50 €\nRoute 66 - Porter\nSnacks:\nNuts 35,-\n# Empty")
        assertEquals(listOf("", "On tap", "Snacks"), menu.map { it.title })
        assertEquals(listOf(BarItem("Pale Ale", "4.7%, citrus", "89"), BarItem("Stout", "", "kr 95"), BarItem("Lager", "", "7.50 €"), BarItem("Route 66", "Porter")), menu[1].items)
        assertEquals("35,-", menu[2].items.single().price)
        val pages = Pub.pages(listOf(BarSection("Beer", List(9) { BarItem("$it") })), Pub.TITLE + 4 * 25)
        assertEquals(listOf(4, 4, 1), pages.map { it.single().items.size })
        assertTrue(pages.all { it.single().title == "Beer" })
        assertEquals(emptyList<Any>(), Pub.pages(emptyList(), 100))
    }

    @Test fun `Untappd gives the menu and who checked in`() {
        val untappd = Untappd(store, OkHttpClient(), server.url("/").toString().trimEnd('/'))
        answer("""{"error":"no"}""", 401)
        assertThrows(ApiException::class.java) { untappd.login("a@b.c", "wrong") }
        assertFalse(untappd.connected)
        answer("""{"locations":[{"id":3,"name":"Pied Piper"}]}""")
        assertEquals(listOf(BarPlaceOnUntappd(3, "Pied Piper")), untappd.login("a@b.c", "key"))
        server.takeRequest()
        assertEquals("Basic YUBiLmM6a2V5", server.takeRequest().headers["Authorization"])
        untappd.place = 3
        answer("""{"menus":[{"id":5,"unpublished":false,"position":0},{"id":6,"unpublished":true}]}""")
        answer("""{"menu":{"sections":[{"name":"Hidden","public":false,"items":[{"name":"x"}]},{"name":"Tap","public":true,"items":[
            {"name":"Guinness Draught","style":"Stout - Irish Dry","brewery":"Guinness","abv":"4.2","containers":[{"price":"7.00","position":0}]},
            {"name":"Wine","style":null,"brewery":null,"abv":null,"containers":[]}]}]}}""")
        assertEquals(listOf(BarSection("Tap", listOf(BarItem("Guinness Draught", "Guinness · Stout - Irish Dry · 4.2%", "7"), BarItem("Wine")))), untappd.menu())
        answer("""{"checkins":[{"id":1,"beer":{"name":"Old","brewery":"B"},"user":{"first_name":"Jane","last_name":null}},
            {"id":2,"comment":"secret","beer":{"name":"Pliny","brewery":"RR"},"user":{"first_name":"John","last_name":"Doe"}}]}""")
        assertEquals(listOf(Checkin(2, "John D.", "Pliny", "RR"), Checkin(1, "Jane", "Old", "B")), untappd.checkins())
    }

    @Test fun `Google Photos lists this TV once and then gives the photos of its albums`() {
        val google = GooglePhotos(store, OkHttpClient(), base, base)
        google.clientId = "id"
        google.clientSecret = "secret"
        answer("""{"device_code":"D","user_code":"U","verification_url":"https://www.google.com/device"}""")
        val code = google.beginLogin()
        val state = JSONObject(sentForm().queryParameter("state")!!)
        answer("""{"access_token":"T","refresh_token":"R","expires_in":3600}""")
        assertEquals(GoogleLogin.Poll.DONE, google.pollLogin(code))
        assertFalse("a login of its own", youtube.loggedIn)
        server.takeRequest()

        answer("""{"id":"tv1","settingsUri":"https://photos.google.com/x","pollingConfig":{"pollInterval":"4.5s"}}""")
        assertEquals(GooglePhotos.Screen("https://photos.google.com/x", false, 4, emptyList()), google.screen())
        val made = server.takeRequest()
        assertEquals("POST", made.method)
        assertEquals("Google continues to the albums only with the same ID", state.getString("requestId"), made.url.queryParameter("requestId"))

        answer("""{"id":"tv1","settingsUri":"https://evil.example/x","mediaSourcesSet":true,"mediaSources":[{"id":"a","displayName":"Party"},{"id":"highlights"}]}""")
        val screen = google.screen()
        assertEquals("/devices/tv1", server.takeRequest().url.encodedPath)
        assertNull(screen.settings)
        fun item(id: String, host: String = "lh3.googleusercontent.com") = """{"id":"$id","mediaFile":{"baseUrl":"https://$host/$id"}}"""
        answer("""{"mediaItems":[${item("h")}],"nextPageToken":"more"}""")
        answer("""{"mediaItems":[${item("p1")},${item("p2", "evil.example")}],"nextPageToken":"2"}""")
        answer("""{"mediaItems":[${item("p3")},${item("p1")}]}""")
        val photos = google.photos(screen)
        assertEquals(listOf("h", "p1", "p3"), photos.map { it.id })
        assertEquals("https://lh3.googleusercontent.com/h=w1920-h1080", photos[0].url)
        assertNull(server.takeRequest().url.queryParameter("mediaSourceId"))
        assertEquals("a", server.takeRequest().url.queryParameter("mediaSourceId"))
        assertEquals("2", server.takeRequest().url.queryParameter("pageToken"))

        answer("{}"); answer("{}")
        google.logout()
        assertEquals("DELETE", server.takeRequest().method)
        assertEquals("R", sentForm().queryParameter("token"))
        assertFalse(google.loggedIn)
    }

    @Test fun `photos take turns, and a new one is next`() {
        val (a, b, c) = listOf("a", "b", "c").map { Photo(it) }
        val deck = Deck(listOf(a, b, c))
        assertEquals(c, deck.turn(-1).now)
        assertEquals(a, deck.turn(3).now)
        val new = Photo("new")
        assertEquals(new, deck.soon(new).next)
        assertEquals(new, Deck().soon(new).now)
        assertEquals("the broken one makes way", b, deck.without(a).now)
        assertEquals(b, deck.turn(1).without(a).now)
        assertEquals(a, deck.turn(2).without(c).now)
        assertNull(Deck(listOf(a)).without(a).now)
        assertEquals("the one on screen stays", b, deck.turn(1).with(listOf(c, b, new)).now)
        assertNull(Deck().turn(1).now)
    }

    @Test fun `YouTube tells when a video's links come up`() {
        fun page(more: String) = """..."playabilityStatus":{"status":"OK","x":1}$more..."""
        fun link(ms: Int) = ""","endscreenElementRenderer":{"style":"VIDEO","image":{"a":1},"startMs":"$ms","endMs":"261000"}"""
        assertEquals(252.769, YouTube.parseLinks(page(link(254000) + link(252769)))!!, .001)
        assertNull(YouTube.parseLinks(page("")))
        assertThrows(java.io.IOException::class.java) { YouTube.parseLinks("""{"playabilityStatus":{"status":"LOGIN_REQUIRED"}}""") }
    }
}
