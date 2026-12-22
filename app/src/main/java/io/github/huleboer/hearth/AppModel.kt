package io.github.huleboer.hearth

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Corner(val label: String) { BOTTOM_LEFT("Bottom left"), BOTTOM_RIGHT("Bottom right"), TOP_LEFT("Top left"), TOP_RIGHT("Top right") }
enum class CardSize(val label: String, val scale: Float) { SMALL("Small", .8f), MEDIUM("Medium", 1f), LARGE("Large", 1.35f) }

class AppModel(app: Application) : AndroidViewModel(app) {
    private val store = PrefsKeyValue(app.getSharedPreferences("hearth", Context.MODE_PRIVATE))
    val spotify = Spotify(store)
    val youtube = YouTube(store)

    var video by mutableStateOf(Video.listFromJson(store.get("video")).firstOrNull() ?: PRESETS.first()); private set
    var recent by mutableStateOf(Video.listFromJson(store.get("recent"))); private set
    var nowPlaying by mutableStateOf<NowPlaying?>(null); private set
    var spotifyConnected by mutableStateOf(spotify.loggedIn); private set
    var spotifyProblem by mutableStateOf<String?>(null); private set
    var youtubeConnected by mutableStateOf(youtube.loggedIn); private set
    var deviceCode by mutableStateOf<DeviceCode?>(null); private set
    var pairUrl by mutableStateOf<String?>(null); private set
    var message by mutableStateOf<String?>(null)
    var menuOpen by mutableStateOf(false)
    var corner by mutableStateOf(enumOf(store.get("corner"), Corner.BOTTOM_LEFT)); private set
    var size by mutableStateOf(enumOf(store.get("size"), CardSize.MEDIUM)); private set

    var results by mutableStateOf<List<Video>>(emptyList()); private set
    var resultsTitle by mutableStateOf(""); private set
    var playlists by mutableStateOf<List<Playlist>>(emptyList()); private set
    var busy by mutableStateOf(false); private set

    private var server: PairServer? = null
    private var poller: Job? = null
    private var loginJob: Job? = null
    private var demo = false

    /** The pairing page and the Spotify polling only run while the app is on screen. */
    fun start() {
        server = PairServer(spotify, youtube, ::startYouTubeLogin, { deviceCode }, ::onSpotifyLogin) {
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

    fun refreshPairUrl() { pairUrl = server?.url() }

    fun play(next: Video) {
        video = next
        recent = (listOf(next) + recent.filter { it.id != next.id }).take(12)
        store.put("video", Video.listToJson(listOf(next)))
        store.put("recent", Video.listToJson(recent))
        menuOpen = false
    }

    fun choose(value: Corner) { corner = value; store.put("corner", value.name) }
    fun choose(value: CardSize) { size = value; store.put("size", value.name) }

    // --- Spotify

    private fun onSpotifyLogin() {
        viewModelScope.launch {
            spotifyConnected = true
            message = "Spotify is connected"
            startPolling()
        }
    }

    fun logoutSpotify() {
        poller?.cancel()
        spotify.logout()
        spotifyConnected = false
        nowPlaying = null
    }

    private fun startPolling() {
        poller?.cancel()
        spotifyProblem = null
        if (demo || !spotifyConnected) return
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

    // --- YouTube

    /** Called from the pairing page's thread or from [loginYouTube]. */
    private fun startYouTubeLogin(): DeviceCode {
        val code = youtube.beginLogin()
        viewModelScope.launch {
            deviceCode = code
            loginJob?.cancel()
            loginJob = launch { awaitYouTubeLogin(code) }
        }
        return code
    }

    fun loginYouTube() = background { startYouTubeLogin() }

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
    fun showDemoSong() {
        demo = true
        poller?.cancel()
        nowPlaying = NowPlaying("Embers in the Snow", "The Example Band", null, 214_000, 83_000, true)
    }

    override fun onCleared() = stop()
}

private inline fun <reified T : Enum<T>> enumOf(name: String?, default: T) = enumValues<T>().firstOrNull { it.name == name } ?: default
