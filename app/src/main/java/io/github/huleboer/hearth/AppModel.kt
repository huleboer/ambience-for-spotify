package io.github.huleboer.hearth

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Corner(val label: String) { BOTTOM_LEFT("Bottom left"), BOTTOM_RIGHT("Bottom right"), TOP_LEFT("Top left"), TOP_RIGHT("Top right") }
enum class LyricsPlace(val label: String) { TOP("Top"), MIDDLE("Middle"), BOTTOM("Bottom") }
enum class Look(val label: String, val alpha: Float) { NONE("None", 1f), SOME("Some", .65f), MORE("More", .35f) }
enum class CardSize(val label: String, val scale: Float) { SMALL("Small", .8f), MEDIUM("Medium", 1f), LARGE("Large", 1.35f) }

class AppModel(app: Application) : AndroidViewModel(app) {
    private val store = WithDefaults(
        PrefsKeyValue(app.getSharedPreferences("hearth", Context.MODE_PRIVATE)),
        mapOf(
            "spotify_client_id" to BuildConfig.SPOTIFY_CLIENT_ID, "spotify_redirect" to BuildConfig.SPOTIFY_REDIRECT,
            "google_client_id" to BuildConfig.GOOGLE_CLIENT_ID, "google_client_secret" to BuildConfig.GOOGLE_CLIENT_SECRET,
        ),
    )
    val spotify = Spotify(store)
    private val deviceMusic = DeviceMusic(app)
    private val speakers = Speakers()
    val youtube = YouTube(store)

    var video by mutableStateOf(Video.listFromJson(store.get("video")).firstOrNull() ?: PRESETS.first()); private set
    var recent by mutableStateOf(Video.listFromJson(store.get("recent"))); private set
    var nowPlaying by mutableStateOf<NowPlaying?>(null); private set
    var spotifyConnected by mutableStateOf(spotify.loggedIn); private set
    /** Whether the app may see what this TV is playing. */
    var musicAccess by mutableStateOf(true); private set
    var speakerNames by mutableStateOf<List<String>>(emptyList()); private set
    var spotifyProblem by mutableStateOf<String?>(null); private set
    var youtubeConnected by mutableStateOf(youtube.loggedIn); private set
    var deviceCode by mutableStateOf<DeviceCode?>(null); private set
    var pairUrl by mutableStateOf<String?>(null); private set
    var spotifyUrl by mutableStateOf<String?>(null); private set
    var youtubeUrl by mutableStateOf<String?>(null); private set
    var message by mutableStateOf<String?>(null)
    var menuOpen by mutableStateOf(false)
    var corner by mutableStateOf(enumOf(store.get("corner"), Corner.BOTTOM_LEFT)); private set
    var size by mutableStateOf(enumOf(store.get("size"), CardSize.MEDIUM)); private set

    var showLyrics by mutableStateOf(store.get("lyrics") == "on"); private set
    var lyricsPlace by mutableStateOf(enumOf(store.get("lyrics_place"), LyricsPlace.BOTTOM)); private set
    var lyricsLook by mutableStateOf(enumOf(store.get("lyrics_look"), Look.NONE)); private set
    var cardLook by mutableStateOf(enumOf(store.get("card_look"), Look.NONE)); private set
    /** Null while they are unknown, empty when there are none for this song. */
    var lyrics by mutableStateOf<List<LyricLine>?>(null); private set

    var results by mutableStateOf<List<Video>>(emptyList()); private set
    var resultsTitle by mutableStateOf(""); private set
    var playlists by mutableStateOf<List<Playlist>>(emptyList()); private set
    var busy by mutableStateOf(false); private set

    /** On a phone the app is used by touch, and the phone page is neither needed nor opened on a stranger's network. */
    var phone = false

    private var server: PairServer? = null
    private var poller: Job? = null
    private var loginJob: Job? = null
    private var demo = false

    init {
        viewModelScope.launch {
            // Only what identifies the song, so that this runs once per song and not at every poll.
            snapshotFlow { if (showLyrics) nowPlaying?.copy(artUrl = null, art = null, progressMs = 0, isPlaying = true, fetchedAt = 0) else null }
                .collectLatest { song -> lyrics = null; if (song != null) loadLyrics(song) }
        }
    }

    /** The pairing page and the Spotify polling only run while the app is on screen. */
    fun start() {
        if (!phone) server = PairServer(spotify, youtube, ::startYouTubeLogin, { deviceCode }, ::onSpotifyLogin) {
            viewModelScope.launch { play(it) }
        }.also { runCatching { it.start() }.onFailure { message = "The phone page could not start" } }
        startPolling()
        if (youtubeConnected && playlists.isEmpty()) loadPlaylists()
    }

    fun stop() {
        poller?.cancel()
        server?.stop()
        server = null
    }

    fun refreshPairUrl() {
        pairUrl = server?.url()
        spotifyUrl = server?.spotifyUrl()
        youtubeUrl = server?.youtubeUrl()
    }

    fun play(next: Video) {
        video = next
        recent = (listOf(next) + recent.filter { it.id != next.id }).take(12)
        store.put("video", Video.listToJson(listOf(next)))
        store.put("recent", Video.listToJson(recent))
        menuOpen = false
    }

    /** A link from "Share" in the YouTube app. */
    fun playShared(text: String) {
        val id = YouTube.videoId(text)
        if (id == null) message = "I can't find a YouTube video in that"
        else background {
            val found = youtube.lookUp(id)
            withContext(Dispatchers.Main) { play(found) }
        }
    }

    fun choose(value: Corner) { corner = value; store.put("corner", value.name) }
    fun chooseLyricsLook(value: Look) { lyricsLook = value; store.put("lyrics_look", value.name) }
    fun chooseCardLook(value: Look) { cardLook = value; store.put("card_look", value.name) }
    fun choose(value: CardSize) { size = value; store.put("size", value.name) }

    /** Null turns the lyrics off. */
    fun chooseLyrics(place: LyricsPlace?) {
        showLyrics = place != null
        store.put("lyrics", if (place != null) "on" else "off")
        if (place != null) { lyricsPlace = place; store.put("lyrics_place", place.name) }
    }

    /** Logging in is only possible with your own app IDs, so without them there is nothing to show. */
    val canLogIn get() = !phone && (spotifyConnected || youtubeConnected || youtube.configured || spotify.clientId.isNotEmpty())

    private suspend fun loadLyrics(song: NowPlaying) {
        if (demo) { lyrics = DEMO_LYRICS; return }
        if (song.album == null) { lyrics = emptyList(); return }
        repeat(3) {
            try {
                lyrics = withContext(Dispatchers.IO) { Lyrics().find(song) }
                return
            } catch (_: java.io.IOException) {
                delay(10_000)
            } catch (_: org.json.JSONException) {
                delay(10_000)
            }
        }
        lyrics = emptyList()
    }

    // --- Spotify

    private fun onSpotifyLogin() {
        viewModelScope.launch {
            spotifyConnected = true
            message = "Spotify is connected"
            startPolling()
        }
    }

    fun logoutSpotify() {
        spotify.logout()
        spotifyConnected = false
        nowPlaying = null
        startPolling()
    }

    private fun startPolling() {
        poller?.cancel()
        spotifyProblem = null
        if (demo) return
        if (!spotifyConnected) {
            poller = viewModelScope.launch { followTheHome() }
            return
        }
        poller = viewModelScope.launch {
            while (true) {
                var wait = 5_000L
                try {
                    val playing = withContext(Dispatchers.IO) { spotify.nowPlaying() }
                    nowPlaying = playing
                    spotifyProblem = null
                    if (playing == null) wait = 10_000
                    else if (playing.isPlaying) {
                        // Look again just after the song ends, so that the next one shows at once.
                        wait = (playing.durationMs - playing.progressMs + 700).coerceIn(1_000, 5_000)
                    }
                } catch (e: LoginExpired) {
                    spotifyConnected = false
                    nowPlaying = null
                    message = e.message
                    startPolling()
                    return@launch
                } catch (e: ApiException) {
                    spotifyProblem = "Spotify: ${e.message}"
                    wait = if (e.code == 429) e.retryAfter.coerceAtLeast(10) * 1000L else 15_000
                } catch (e: java.io.IOException) {
                    spotifyProblem = "Can't reach Spotify"
                    wait = 15_000
                }
                // Don't keep showing an old song when Spotify can't be reached.
                nowPlaying?.let { if (System.currentTimeMillis() - it.fetchedAt > it.durationMs + 60_000) nowPlaying = null }
                delay(wait)
            }
        }
    }

    /** Without a login: the Spotify app on this TV, or else a speaker in the home network. */
    private suspend fun followTheHome() = coroutineScope {
        launch {
            while (true) {
                try {
                    withContext(Dispatchers.IO) { speakers.discover() }
                } catch (_: java.io.IOException) {
                    // no network right now
                }
                speakerNames = speakers.found.map { it.name }.distinct()
                delay(if (speakerNames.isEmpty()) 10_000 else 60_000)
            }
        }
        while (true) {
            val here = try {
                withContext(Dispatchers.IO) { deviceMusic.nowPlaying() }.also { musicAccess = true }
            } catch (_: SecurityException) {
                musicAccess = false
                null
            }
            val next = if (here?.isPlaying == true) here else withContext(Dispatchers.IO) { speakers.nowPlaying() } ?: here
            val shown = nowPlaying
            if (next == null || shown == null || !shown.stillShows(next)) nowPlaying = next
            delay(1_000)
        }
    }

    // --- YouTube

    /** Called from the pairing page's thread. */
    private fun startYouTubeLogin(): DeviceCode {
        val code = youtube.beginLogin()
        viewModelScope.launch {
            deviceCode = code
            loginJob?.cancel()
            loginJob = launch { awaitYouTubeLogin(code) }
        }
        return code
    }

    private suspend fun awaitYouTubeLogin(code: DeviceCode) {
        var interval = code.intervalSec
        try {
            while (System.currentTimeMillis() < code.expiresAt) {
                delay(interval * 1000)
                val poll = try {
                    withContext(Dispatchers.IO) { youtube.pollLogin(code) }
                } catch (e: ApiException) {
                    throw e
                } catch (_: java.io.IOException) {
                    YouTube.Poll.WAITING // a network hiccup; the code is still valid
                }
                when (poll) {
                    YouTube.Poll.DONE -> {
                        youtubeConnected = true
                        message = "YouTube is connected"
                        loadPlaylists()
                        return
                    }
                    YouTube.Poll.SLOWER -> interval += 5
                    YouTube.Poll.WAITING -> Unit
                }
            }
            message = "The YouTube code expired. Please try again"
        } catch (e: ApiException) {
            message = "YouTube login failed: ${e.message}"
        } finally {
            if (deviceCode === code) deviceCode = null
        }
    }

    fun logoutYouTube() {
        youtube.logout()
        youtubeConnected = false
        playlists = emptyList()
        results = emptyList()
    }

    fun search(query: String) {
        if (query.isBlank()) return
        if (!youtubeConnected) return askForYouTube()
        show("Results for “${query.trim()}”") { youtube.search(query.trim()) }
    }

    fun askForYouTube() { message = "Connect YouTube under Accounts to search" }

    fun open(playlist: Playlist) = show(playlist.title) { youtube.playlist(playlist.id) }

    private fun show(title: String, load: () -> List<Video>) = background {
        val found = load()
        withContext(Dispatchers.Main) {
            resultsTitle = if (found.isEmpty()) "$title: nothing found" else title
            results = found
        }
    }

    private fun loadPlaylists() = background {
        val found = youtube.playlists()
        withContext(Dispatchers.Main) { playlists = found }
    }

    private fun background(work: suspend () -> Unit) {
        viewModelScope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) { work() }
            } catch (e: LoginExpired) {
                youtubeConnected = false
                message = e.message
            } catch (e: ApiException) {
                message = "YouTube: ${e.message}"
            } catch (_: java.io.IOException) {
                message = "Can't reach YouTube"
            } finally {
                busy = false
            }
        }
    }

    /** Debug builds only: a made-up song, to see the card without a Spotify login. */
    fun showDemoSong(title: String? = null) {
        demo = true
        poller?.cancel()
        nowPlaying = NowPlaying(title ?: "Embers in the Snow", "The Example Band", null, 214_000, 83_000, true)
    }

    override fun onCleared() = stop()
}

private val DEMO_LYRICS = listOf(
    "Snow on the window, a light in the hall", "Embers are drawing their gold on the wall", "",
    "Stay for a while, let the evening be slow", "We'll be the last ones, embers in the snow",
).let { lines -> List(50) { LyricLine(it * 4_000L, lines[it % lines.size]) } }

private inline fun <reified T : Enum<T>> enumOf(name: String?, default: T) = enumValues<T>().firstOrNull { it.name == name } ?: default
