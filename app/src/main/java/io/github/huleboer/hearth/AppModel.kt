package io.github.huleboer.hearth

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class Corner(val label: String) { BOTTOM_LEFT("Bottom left"), BOTTOM_RIGHT("Bottom right"), TOP_LEFT("Top left"), TOP_RIGHT("Top right") }
enum class LyricsPlace(val label: String) { TOP("Top"), MIDDLE("Middle"), BOTTOM("Bottom") }
enum class LyricsColor(val label: String) { WHITE("White"), BLACK("Black") }
enum class LyricsMotion(val label: String) { FADE("Fade"), UP("Roll up"), SIDEWAYS("Roll sideways"), NONE("None") }
enum class WordMark(val label: String) { BOLD("Bold"), COLOR("Colour"), SUNG("As sung") }
enum class Sound(val label: String, val volume: Int) { OFF("Off", 0), LOW("Low", 15), MEDIUM("Medium", 45), FULL("Full", 100) }
enum class Quality(val label: String, val lines: Int) { AUTO("Auto", 0), BEST("Best", 2160), HD("1080p", 1080), MEDIUM("720p", 720), LOW("480p", 360) }
enum class Look(val label: String, val alpha: Float) { NONE("0%", 1f), SOME("35%", .65f), MORE("65%", .35f) }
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
    private val finder = MusicVideos(youtube)
    private val guests = Guests(store) { viewModelScope.launch { readGuests() } }
    var wifiCode by mutableStateOf(guests.wifi); private set
    var jamLink by mutableStateOf(guests.jam); private set
    var showCodes by mutableStateOf(store.get("codes") == "on"); private set
    private fun readGuests() { if (!demo) { wifiCode = guests.wifi; jamLink = guests.jam } }
    fun chooseCodes(on: Boolean) { showCodes = on; store.put("codes", if (on) "on" else "off") }
    fun removeWifi() = guests.writeWifi("", "")
    fun removeJam() = guests.writeJam("")

    private val pub = Pub(store, app.filesDir) { viewModelScope.launch { readPub(); followUntappd() } }

    /** Pub mode: the bar's menu beside the video or between the songs, and who checked in a beer. */
    var barPlace by mutableStateOf(enumOf(store.get("bar_place"), BarPlace.OFF)); private set
    var barSource by mutableStateOf(BarSource.TEXT); private set
    var barSources by mutableStateOf<List<BarSource>>(emptyList()); private set
    var barPicture by mutableStateOf<java.io.File?>(null); private set
    private var written by mutableStateOf<List<BarSection>>(emptyList())
    private var tapped by mutableStateOf<List<BarSection>>(emptyList())
    val barMenu: List<BarSection> get() = when (barSource) { BarSource.TEXT -> written; BarSource.UNTAPPD -> tapped; BarSource.PICTURE -> emptyList() }
    val hasBarMenu get() = barMenu.isNotEmpty() || barSource == BarSource.PICTURE && barPicture != null
    var showCheckins by mutableStateOf(store.get("checkins") == "on"); private set
    var checkins by mutableStateOf<List<Checkin>>(emptyList()); private set
    var untappdProblem by mutableStateOf<String?>(null); private set
    val untappdReady get() = BarSource.UNTAPPD in barSources
    private var pubJob: Job? = null

    /** Photos over the video: always, when a song has no music video, or for a moment at each new song. */
    var photoShow by mutableStateOf(enumOf(store.get("photo_show"), PhotoShow.OFF)); private set
    var photoSeconds by mutableIntStateOf(store.get("photo_seconds")?.toIntOrNull() ?: 15); private set
    var deck by mutableStateOf(Deck()); private set
    var ownCount by mutableIntStateOf(0); private set
    var googleCount by mutableIntStateOf(0); private set
    var photosProblem by mutableStateOf<String?>(null); private set
    val google = GooglePhotos(store)
    var googleConnected by mutableStateOf(google.loggedIn); private set
    var googleReady by mutableStateOf(false); private set
    /** Where you pick the albums, in Google Photos itself. */
    var googleAlbums by mutableStateOf<String?>(null); private set
    var googleUrl by mutableStateOf<String?>(null); private set
    /** Lets a guest send photos, and nothing else. */
    var guestUrl by mutableStateOf<String?>(null); private set
    private val own = OwnPhotos(java.io.File(app.filesDir, "photos")) { new -> viewModelScope.launch { readPhotos(new) } }
    private var fromGoogle = emptyList<Photo>()
    private var photosJob: Job? = null
    private var photosLogin: Job? = null
    private var photosCode: DeviceCode? = null
    /** Whether photos cover the video now, apart from those between the songs. */
    val photosFill get() = deck.now != null && (photoShow == PhotoShow.ALWAYS || photoShow == PhotoShow.NO_VIDEO && clip == null)
    /** Nobody sees or hears the video then, so it can rest. */
    val videoRests get() = photosFill && volume == 0
    private val wantsClips get() = musicVideos && !(photoShow == PhotoShow.ALWAYS && deck.now != null)

    var video by mutableStateOf(Video.listFromJson(store.get("video")).firstOrNull() ?: PRESETS.first()); private set
    /** Whether a song's own music video takes the place of the background while it plays. */
    var musicVideos by mutableStateOf(!BuildConfig.STORE && store.get("music_videos") == "on"); private set
    private var clips by mutableStateOf<List<Clip>>(emptyList())
    private var clipSong by mutableStateOf<NowPlaying?>(null)
    /** The music video on screen, or null for the background, as when the song has none or is paused. */
    val clip: Clip? get() = if (wantsClips && nowPlaying?.isPlaying == true) clips.firstOrNull() else null
    /** When the music video's song began, as heard in the room. Null while the next song's video is being looked for. */
    val clipStart: Long? get() = nowPlaying?.takeIf { it.isSameSong(clipSong) }?.let { it.fetchedAt - it.progressMs + lyricsDelay - clipAhead - ((clip?.lead ?: 0.0) * 1000).toLong() }
    /** How far the music video on screen has been moved by hand, in ms. Remembered for each video. */
    private var clipAhead by mutableStateOf(0L)
    var recent by mutableStateOf(Video.listFromJson(store.get("recent"))); private set
    /** What the music in this home tells by itself, and what Spotify tells about your account if you are logged in. */
    private var home by mutableStateOf<NowPlaying?>(null)
    private var mine by mutableStateOf<NowPlaying?>(null)
    val nowPlaying get() = onCard(home, mine)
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

    var showLyrics by mutableStateOf(!BuildConfig.STORE && store.get("lyrics") == "on"); private set
    var lyricsPlace by mutableStateOf(enumOf(store.get("lyrics_place"), LyricsPlace.BOTTOM)); private set
    var lyricsLook by mutableStateOf(enumOf(store.get("lyrics_look"), Look.MORE)); private set
    var lyricsColor by mutableStateOf(enumOf(store.get("lyrics_color"), LyricsColor.WHITE)); private set
    var lyricsMotion by mutableStateOf(enumOf(store.get("lyrics_motion"), LyricsMotion.FADE)); private set
    var wordMark by mutableStateOf(enumOf(store.get("word_mark"), WordMark.BOLD)); private set
    private var delays by mutableStateOf(mapOf<String, Long>())
    /** How much later than the music's own clock the lyrics come, in ms. Kept for each speaker, since each has its own delay. */
    val lyricsDelay: Long get() = nowPlaying?.source?.let { delays[it] ?: store.get("lyrics_delay_$it")?.toLongOrNull() } ?: 0
    var sound by mutableStateOf(enumOf(store.get("sound"), Sound.OFF)); private set
    /** Spotify on this device goes first: Android would pause it as soon as the video makes a sound. */
    private var spotifySoundsHere by mutableStateOf(true)
    /** After the countdown the video is silent too, until the app is opened again or the sound is chosen. */
    private var hushed by mutableStateOf(false)
    val volume get() = if (hushed || spotifySoundsHere || clip != null) 0 else sound.volume
    val soundWaits get() = sound != Sound.OFF && spotifySoundsHere
    var quality by mutableStateOf(enumOf(store.get("quality"), Quality.AUTO)); private set
    private val device = Device.of(app)
    /** Goes down by one each time Android had to stop the video to get memory back. */
    private var strain by mutableIntStateOf(0)
    val lines get() = if (quality == Quality.AUTO) device.quality(phone, strain).lines else quality.lines
    val weak get() = device.weak
    var songBox by mutableStateOf(store.get("song_box") != "off"); private set
    var lyricsBox by mutableStateOf(store.get("lyrics_box") != "off"); private set
    var showClock by mutableStateOf(store.get("clock") != "off"); private set
    var night by mutableStateOf(store.get("night") == "on"); private set
    /** The background of the store edition. */
    var scene by mutableStateOf(enumOf(store.get("scene"), Scene.FIRE)); private set
    fun choose(value: Scene) { scene = value; store.put("scene", value.name) }
    fun turnScene(by: Int) = choose(Scene.entries[(scene.ordinal + by).mod(Scene.entries.size)])

    /** The playlist that the song on the card comes from. */
    val playlistName: String? get() = mine?.playlist?.takeIf { nowPlaying?.isSameSong(mine) == true }?.let { playlistNames[it] }?.ifEmpty { null }
    private var playlistNames by mutableStateOf(mapOf<String, String>())
    /** What the card says in place of the next songs, when Spotify doesn't tell them. */
    val nextUnknown: String? get() = when {
        !showNext || queueFor == null || queue.isNotEmpty() || queueProblem != null || nowPlaying?.isSameSong(queueFor) != true -> null
        queueFor?.playlist == Spotify.DJ -> "The DJ picks the songs as it goes"
        else -> "Spotify doesn't tell for this music"
    }
    /** The song that the queue was asked for at. */
    private var queueFor by mutableStateOf<NowPlaying?>(null)
    /** What comes next. Only known with a Spotify login. */
    val nextSongs: List<NextSong> get() = if (nowPlaying?.isSameSong(mine) == true) queue else emptyList()
    /** Why there are no next songs, or null when there are, or when they are not wanted. */
    val whyNoNext: String? get() {
        val account = mine
        return when {
            !spotifyConnected || !showNext || nextSongs.isNotEmpty() || nowPlaying == null -> null
            spotifyProblem != null -> spotifyProblem
            account == null -> "No next songs: your Spotify account isn't playing anything right now."
            nowPlaying?.isSameSong(account) != true -> "No next songs: your account is on “${account.title}”, not on the song in the room."
            queueProblem != null -> "No next songs: $queueProblem"
            account.playlist == Spotify.DJ -> "No next songs: Spotify's DJ picks them as it goes."
            else -> "Spotify doesn't share the next songs for this music. That can happen with playlists made by Spotify."
        }
    }
    private var queueProblem by mutableStateOf<String?>(null)
    private var queue by mutableStateOf<List<NextSong>>(emptyList())
    /** How many of the next songs to show. */
    var nextCount by mutableIntStateOf(store.get("next").let { if (it == "off") 0 else it?.toIntOrNull() ?: 3 }); private set
    val showNext get() = nextCount > 0
    /** Whether left and right on the remote change the song instead of winding the video. */
    var arrowsSkip by mutableStateOf(store.get("arrows") == "song"); private set
    private var skips by mutableIntStateOf(0)
    var cardLook by mutableStateOf(enumOf(store.get("card_look"), Look.MORE)); private set
    /** Null while they are unknown, empty when there are none for this song. */
    var lyrics by mutableStateOf<List<LyricLine>?>(null); private set

    var results by mutableStateOf<List<Video>>(emptyList()); private set
    var resultsTitle by mutableStateOf(""); private set
    var playlists by mutableStateOf<List<Playlist>>(emptyList()); private set
    var busy by mutableStateOf(false); private set

    /** Whether this is the see-through screen on top of the YouTube app. */
    var over = false
    var running by mutableStateOf(false); private set
    /** Goes up each time this screen is opened again. By then something else may be on in the YouTube app. */
    var opened by mutableIntStateOf(0)
    val youtubeApp = YouTubeApp(app)
    /** While the YouTube app shows links to other videos. They are covered until the next video is on. */
    var linksUp by mutableStateOf(false)
    fun choose(value: Player) = store.put("player", value.name)

    /** On a phone the app is used by touch, and the phone page is neither needed nor opened on a stranger's network. */
    var phone = false

    private var server: PairServer? = null
    private var poller: Job? = null
    private var listener: Job? = null
    private var loginJob: Job? = null
    private var demo = false
    private var demoPub = false

    /** When the countdown ends and the music stops, or null without a countdown. */
    var stopAt by mutableStateOf<Long?>(null); private set
    /** For a minute after the countdown has ended. */
    var timeUp by mutableStateOf(false); private set
    private var countdown: Job? = null

    init {
        readPub()
        viewModelScope.launch { readPhotos() }
        viewModelScope.launch {
            snapshotFlow { if (wantsClips) nowPlaying?.copy(artUrl = null, art = null, progressMs = 0, isPlaying = true, fetchedAt = 0) else null }
                .collectLatest { findClips(it) }
        }
        store.get("stop_at")?.toLongOrNull()?.let { if (it > System.currentTimeMillis()) stopMusicAt(it) else store.put("stop_at", null) }
        viewModelScope.launch {
            // Only what identifies the song, so that this runs once per song and not at every poll.
            snapshotFlow { if (showLyrics) nowPlaying?.copy(artUrl = null, art = null, progressMs = 0, isPlaying = true, fetchedAt = 0) else null }
                .collectLatest { song -> lyrics = null; if (song != null) loadLyrics(song) }
        }
    }

    /** The pairing page and the Spotify polling only run while the app is on screen. */
    fun start() {
        if (!phone) server = PairServer(spotify, youtube, pub, guests, own, google, ::startYouTubeLogin, { deviceCode }, ::startPhotosLogin, ::onSpotifyLogin) {
            viewModelScope.launch { play(it) }
        }.also { runCatching { it.start() }.onFailure { message = "The phone page could not start" } }
        hushed = false
        listener = viewModelScope.launch {
            while (true) {
                if (sound != Sound.OFF) spotifySoundsHere = withContext(Dispatchers.IO) { deviceMusic.soundsHere() }
                delay(1_000)
            }
        }
        startPolling()
        followUntappd()
        followGooglePhotos()
        running = true
        if (youtubeConnected && playlists.isEmpty()) loadPlaylists()
    }

    fun stop() {
        running = false
        youtubeApp.mute(false)
        photosJob?.cancel()
        poller?.cancel()
        listener?.cancel()
        pubJob?.cancel()
        server?.stop()
        server = null
    }

    fun refreshPairUrl() {
        pairUrl = server?.url()
        readGuests()
        spotifyUrl = server?.spotifyUrl()
        youtubeUrl = server?.youtubeUrl()
        guestUrl = server?.guestUrl()
        googleUrl = server?.googlePhotosUrl()
    }

    /** The last video stays on for a moment, so that the background doesn't flash by between two music videos. */
    private suspend fun findClips(song: NowPlaying?) {
        // The same song, only told by another speaker or by the account.
        if (song != null && clips.isNotEmpty() && song.isSameSong(clipSong)) clipSong = song else findNewClips(song)
    }

    private suspend fun findNewClips(song: NowPlaying?) = coroutineScope {
        val tooLong = launch { delay(4_000); clips = emptyList() }
        val found = if (song == null || song.album == null || demo) emptyList() else try {
            withContext(Dispatchers.IO) { finder.find(song) }
        } catch (_: java.io.IOException) {
            emptyList()
        } catch (_: org.json.JSONException) {
            emptyList()
        }
        tooLong.cancel()
        clipSong = song
        show(found)
    }

    private fun show(found: List<Clip>) {
        clipAhead = found.firstOrNull()?.let { store.get("ahead_${it.video.id}")?.toLongOrNull() } ?: 0
        clips = found
    }

    /** When the video still isn't in step with the song. */
    fun moveClip(by: Long) {
        val id = clip?.video?.id ?: return
        clipAhead = (clipAhead + by).coerceIn(-120_000, 120_000)
        store.put("ahead_$id", if (clipAhead == 0L) null else "$clipAhead")
        message = "Music video moved %+.2f s".format(java.util.Locale.ROOT, clipAhead / 1000.0)
    }

    /** Many owners don't allow their video in other apps. Then the next guess, or else the background. */
    fun clipFailed() = show(clips.drop(1))
    /** Its last picture stays on for a moment, since the next song mostly has a video too. */
    fun clipEnded() {
        val ended = clips.firstOrNull()
        viewModelScope.launch { delay(5_000); if (clips.firstOrNull() == ended) clips = emptyList() }
    }
    fun chooseMusicVideos(on: Boolean) { musicVideos = on; store.put("music_videos", if (on) "on" else "off") }

    fun play(next: Video) {
        clips = emptyList() // until the next song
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

    /** Null cancels the countdown. It also runs while another app is on screen, as long as Android lets this one live. */
    fun stopMusicAt(end: Long?) {
        countdown?.cancel()
        timeUp = false
        hushed = false
        stopAt = end
        store.put("stop_at", end?.toString())
        if (end != null) countdown = viewModelScope.launch {
            // In short steps, since delay stands still while the device sleeps.
            while (true) {
                val left = end - System.currentTimeMillis()
                if (left <= 0) break
                delay(left.coerceAtMost(5_000))
            }
            stopAt = null
            store.put("stop_at", null)
            // Woken up long after: whatever plays now was started later.
            if (System.currentTimeMillis() - end > 60_000) return@launch
            timeUp = true
            hushed = true
            if (!pauseMusic()) message = "Time's up, but the music could not be stopped"
            delay(60_000)
            timeUp = false
        }
    }

    /** Pauses what the card shows. False if that didn't work. */
    private suspend fun pauseMusic(): Boolean = withContext(Dispatchers.IO) {
        if (demo) return@withContext true
        try {
            if (home?.isPlaying != true && mine?.isPlaying == true) { spotify.pause(); true } else deviceMusic.pause() || speakers.pause()
        } catch (_: java.io.IOException) {
            false
        }
    }

    fun choose(value: Corner) { corner = value; store.put("corner", value.name) }
    fun chooseLyricsLook(value: Look) { lyricsLook = value; store.put("lyrics_look", value.name) }
    fun choose(value: LyricsColor) { lyricsColor = value; store.put("lyrics_color", value.name) }
    fun choose(value: LyricsMotion) { lyricsMotion = value; store.put("lyrics_motion", value.name) }
    fun choose(value: WordMark) { wordMark = value; store.put("word_mark", value.name) }
    fun choose(value: Sound) { sound = value; hushed = false; store.put("sound", value.name) }

    /** Null sets it back. */
    fun moveLyrics(by: Long?) {
        val source = nowPlaying?.source ?: return
        val delay = if (by == null) 0 else (lyricsDelay + by).coerceIn(-15_000, 15_000)
        delays = delays + (source to delay)
        store.put("lyrics_delay_$source", if (delay == 0L) null else delay.toString())
    }
    fun videoStopped() { strain++ }
    fun choose(value: Quality) { quality = value; store.put("quality", value.name) }
    fun chooseSongBox(on: Boolean) { songBox = on; store.put("song_box", if (on) "on" else "off") }
    fun chooseLyricsBox(on: Boolean) { lyricsBox = on; store.put("lyrics_box", if (on) "on" else "off") }
    fun chooseClock(on: Boolean) { showClock = on; store.put("clock", if (on) "on" else "off") }
    fun chooseNight(on: Boolean) { night = on; store.put("night", if (on) "on" else "off") }
    fun chooseNext(count: Int) { nextCount = count; store.put("next", if (count == 0) "off" else "$count"); if (count == 0) queue = emptyList(); skips++ }
    fun chooseArrows(song: Boolean) { arrowsSkip = song; store.put("arrows", if (song) "song" else "video") }

    /** The next song, or the one before. Through your Spotify login if the card shows what that plays, or else at the device itself. */
    fun skip(forward: Boolean) {
        if (demo) return
        val account = spotifyConnected && nowPlaying?.isSameSong(mine) == true
        val here = home?.source == null || home?.source == "Spotify"
        viewModelScope.launch {
            message = if (forward) "Next song" else "Previous song"
            val done = withContext(Dispatchers.IO) {
                account && runCatching { spotify.skip(forward) }.isSuccess || here && deviceMusic.skip(forward) || !here && speakers.skip(forward)
            }
            if (done) skips++ else message = "This device doesn't let other apps change the song"
        }
    }

    /** How loud the music on the card is, from 0 to 100. Null while unknown, or if it can't be changed from here. */
    var musicVolume by mutableStateOf<Int?>(null); private set
    private val volumeTurn = Mutex()
    private var volumeSetAt = 0L

    private enum class VolumeOf { SPEAKER, ACCOUNT, DEVICE }
    private fun volumeOf() = when {
        home?.isPlaying != true && mine?.isPlaying == true -> VolumeOf.ACCOUNT
        home != null && home?.source != "Spotify" -> VolumeOf.SPEAKER
        spotifyConnected && mine != null -> VolumeOf.ACCOUNT
        else -> VolumeOf.DEVICE
    }

    private fun askVolume(): Int? = when (volumeOf()) {
        VolumeOf.SPEAKER -> speakers.volume()
        VolumeOf.ACCOUNT -> runCatching { spotify.volume() }.getOrNull()
        VolumeOf.DEVICE -> deviceMusic.volume()
    }

    /** Asks now and then while the volume is on screen, since it may be changed elsewhere too. */
    suspend fun followVolume() {
        musicVolume = if (demo) 30 else null
        while (true) {
            // Right after a change some still tell the old one.
            if (!demo) volumeTurn.withLock { if (System.currentTimeMillis() - volumeSetAt > 3_000) musicVolume = withContext(Dispatchers.IO) { askVolume() } }
            delay(3_000)
        }
    }

    /** From what it really is, so that it never jumps. */
    fun changeVolume(by: Int) {
        if (demo) { musicVolume = ((musicVolume ?: 0) + by).coerceIn(0, 100); return }
        viewModelScope.launch {
            volumeTurn.withLock {
                val done = withContext(Dispatchers.IO) {
                    val now = musicVolume?.takeIf { System.currentTimeMillis() - volumeSetAt < 3_000 } ?: askVolume() ?: return@withContext null
                    val next = (now + by).coerceIn(0, 100)
                    val ok = when (volumeOf()) {
                        VolumeOf.SPEAKER -> speakers.setVolume(next)
                        VolumeOf.ACCOUNT -> runCatching { spotify.setVolume(next) }.isSuccess
                        VolumeOf.DEVICE -> deviceMusic.setVolume(next)
                    }
                    next.takeIf { ok }
                }
                if (done == null) message = "The volume can't be changed from here" else { musicVolume = done; volumeSetAt = System.currentTimeMillis() }
            }
        }
    }
    fun chooseCardLook(value: Look) { cardLook = value; store.put("card_look", value.name) }
    fun choose(value: CardSize) { size = value; store.put("size", value.name) }

    /** Null turns the lyrics off. */
    fun chooseLyrics(place: LyricsPlace?) {
        showLyrics = place != null
        store.put("lyrics", if (place != null) "on" else "off")
        if (place != null) { lyricsPlace = place; store.put("lyrics_place", place.name) }
    }

    /** Logging in is only possible with your own app IDs, so without them there is nothing to show. */
    val canLogIn get() = !BuildConfig.STORE && !phone && (spotifyConnected || youtubeConnected || youtube.configured || spotify.clientId.isNotEmpty())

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
        startPolling()
    }

    private fun startPolling() {
        poller?.cancel()
        spotifyProblem = null
        if (demo) return
        mine = null
        queue = emptyList()
        poller = viewModelScope.launch {
            launch { followTheHome() }
            if (spotifyConnected) followSpotify()
        }
    }

    /** Adds the next songs, and music on devices that don't tell what they play. */
    private suspend fun followSpotify() {
        var askedFor: String? = null
        var askedCount = 0
        var askedAt = 0L
        while (true) {
            var wait = 5_000L
            try {
                val playing = withContext(Dispatchers.IO) { spotify.nowPlaying() }
                mine = playing
                spotifyProblem = null
                playing?.playlist?.takeIf { it !in playlistNames }?.let { id ->
                    // Empty when Spotify won't say, so that it isn't asked again and again.
                    val name = withContext(Dispatchers.IO) { try { spotify.playlistName(id) } catch (e: ApiException) { if (e.code == 429) throw e else "" } }
                    playlistNames = playlistNames + (id to name)
                }
                // At each new song, and now and then, since the queue may change.
                val song = playing?.let { it.title + it.artist }
                if (song == null) queue = emptyList()
                else if (showNext && (song != askedFor || nextCount != askedCount || System.currentTimeMillis() - askedAt > 30_000)) {
                    askedFor = song
                    askedCount = nextCount
                    askedAt = System.currentTimeMillis()
                    queue = try {
                        withContext(Dispatchers.IO) { spotify.next(playing.playlist, nextCount) }.also { queueProblem = null; queueFor = playing }
                    } catch (e: java.io.IOException) {
                        queueProblem = e.message
                        emptyList()
                    }
                }
                if (playing == null) wait = 10_000
                else if (playing.isPlaying) {
                    // Look again just after the song ends, so that the next one shows at once.
                    wait = (playing.durationMs - playing.progressMs + 700).coerceIn(1_000, 5_000)
                }
            } catch (e: LoginExpired) {
                spotifyConnected = false
                message = e.message
                mine = null
                return
            } catch (e: ApiException) {
                spotifyProblem = "Spotify: ${e.message}"
                wait = if (e.code == 429) e.retryAfter.coerceAtLeast(10) * 1000L else 15_000
            } catch (e: java.io.IOException) {
                spotifyProblem = "Can't reach Spotify"
                wait = 15_000
            }
            // Don't keep showing an old song when Spotify can't be reached.
            mine?.let { if (System.currentTimeMillis() - it.fetchedAt > it.durationMs + 60_000) mine = null }
            // The speaker tells about a new song sooner, so then ask at once.
            if (spotifyProblem != null) delay(wait)
            else withTimeoutOrNull(wait) { snapshotFlow { home?.title to skips }.drop(1).first(); delay(700) }
        }
    }

    /** Needs no login: the Spotify app on this TV, or else a speaker in the home network. */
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
        var title: String? = null
        var since = 0L
        while (true) {
            val here = try {
                withContext(Dispatchers.IO) { deviceMusic.nowPlaying() }.also { musicAccess = true }
            } catch (_: SecurityException) {
                musicAccess = false
                null
            }
            val next = if (here?.isPlaying == true) here else withContext(Dispatchers.IO) { speakers.nowPlaying() } ?: here
            val shown = home
            if (next == null || shown == null || !shown.stillShows(next)) home = next
            if (next?.title != title) { title = next?.title; since = System.currentTimeMillis() }
            // Often while a new song's position is being narrowed down, and then less, to spare small devices.
            delay(if (next?.isPlaying == true && System.currentTimeMillis() - since < 20_000) 1_000 else 2_000)
        }
    }

    // --- Pub

    private fun readPub() {
        barSources = pub.sources
        barSource = pub.source
        barPicture = pub.picture
        written = Pub.parse(pub.text)
    }

    fun choose(value: BarPlace) { barPlace = value; store.put("bar_place", value.name); followUntappd() }
    fun choose(value: BarSource) = pub.choose(value)
    fun chooseCheckins(on: Boolean) { showCheckins = on; store.put("checkins", if (on) "on" else "off"); followUntappd() }

    private fun followUntappd() {
        pubJob?.cancel()
        untappdProblem = null
        if (demoPub) return
        if (!untappdReady) { tapped = emptyList(); checkins = emptyList(); return }
        pubJob = viewModelScope.launch {
            var menuAt = 0L
            var known: Long? = null
            while (true) {
                try {
                    if (barPlace != BarPlace.OFF && barSource == BarSource.UNTAPPD && System.currentTimeMillis() - menuAt > 300_000) {
                        tapped = withContext(Dispatchers.IO) { pub.untappd.menu() }
                        menuAt = System.currentTimeMillis()
                    }
                    if (showCheckins) {
                        val latest = withContext(Dispatchers.IO) { pub.untappd.checkins() }
                        val new = latest.firstOrNull()?.takeIf { known != null && it.id > known!! }
                        if (new != null) message = "Cheers, ${new.who}! ${new.beer}"
                        known = latest.firstOrNull()?.id ?: known ?: 0
                        checkins = latest.take(2)
                    }
                    untappdProblem = null
                } catch (e: ApiException) {
                    untappdProblem = "Untappd: ${e.message}"
                } catch (_: java.io.IOException) {
                    untappdProblem = "Can't reach Untappd"
                } catch (_: org.json.JSONException) {
                    untappdProblem = "Untappd sent something unexpected"
                }
                delay(60_000)
            }
        }
    }

    // --- Photos

    private suspend fun readPhotos(new: Photo? = null) {
        val mine = withContext(Dispatchers.IO) { own.all }
        ownCount = mine.size
        googleCount = fromGoogle.size
        val all = mine + fromGoogle
        deck = if (new != null) deck.soon(new) else if (all.size == deck.photos.size && all.toSet() == deck.photos.toSet()) deck else deck.with(all)
    }

    fun turnPhoto(by: Int) { deck = deck.turn(by) }
    fun photoFailed(photo: Photo) { deck = deck.without(photo) }
    fun choose(value: PhotoShow) { photoShow = value; store.put("photo_show", value.name); followGooglePhotos() }
    fun choosePhotoSeconds(value: Int) { photoSeconds = value; store.put("photo_seconds", "$value") }

    /** Called from the phone page's thread. The same code for as long as it is valid. */
    @Synchronized
    private fun startPhotosLogin(): DeviceCode {
        photosCode?.takeIf { it.expiresAt > System.currentTimeMillis() + 60_000 }?.let { return it }
        val code = google.beginLogin()
        photosCode = code
        viewModelScope.launch {
            photosLogin?.cancel()
            photosLogin = launch {
                try {
                    if (await(google, code)) {
                        googleConnected = true
                        message = "Google Photos is connected"
                        if (photoShow == PhotoShow.OFF) choose(PhotoShow.NO_VIDEO) else followGooglePhotos()
                    } else message = "The Google code expired. Please try again"
                } catch (e: ApiException) {
                    message = "Google Photos login failed: ${e.message}"
                } finally {
                    if (photosCode === code) photosCode = null
                }
            }
        }
        return code
    }

    fun logoutGooglePhotos() {
        photosJob?.cancel()
        googleConnected = false
        googleReady = false
        googleAlbums = null
        fromGoogle = emptyList()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { google.logout() }
            // Google's photos may also be on disk, from the image loader.
            withContext(Dispatchers.IO) { coil3.SingletonImageLoader.get(getApplication<Application>()).run { diskCache?.clear(); memoryCache?.clear() } }
            readPhotos()
        }
    }

    /** Looks for other albums now and then, and gets the photos again before their addresses stop working. */
    private fun followGooglePhotos() {
        photosJob?.cancel()
        photosProblem = null
        if (!googleConnected) return
        photosJob = viewModelScope.launch {
            var albums: List<Pair<String, String>>? = null
            var fetchedAt = 0L
            val since = System.currentTimeMillis()
            while (true) {
                var wait = 60_000L
                try {
                    val screen = withContext(Dispatchers.IO) { google.screen() }
                    googleAlbums = screen.settings
                    googleReady = screen.ready
                    // Often while you are picking the albums on the phone, but not all evening.
                    if (!screen.ready && System.currentTimeMillis() - since < 900_000) wait = screen.pollSec * 1000
                    if (!screen.ready) { fromGoogle = emptyList(); readPhotos() }
                    else if (photoShow != PhotoShow.OFF && (screen.albums != albums || System.currentTimeMillis() - fetchedAt > 3_000_000)) {
                        fromGoogle = withContext(Dispatchers.IO) { google.photos(screen) }
                        albums = screen.albums
                        fetchedAt = System.currentTimeMillis()
                        readPhotos()
                    }
                    photosProblem = null
                } catch (e: LoginExpired) {
                    googleConnected = false
                    photosProblem = e.message
                    fromGoogle = emptyList()
                    readPhotos()
                    return@launch
                } catch (e: ApiException) {
                    photosProblem = "Google Photos: ${e.message}"
                    wait = if (e.code == 429) 3_600_000 else 120_000
                } catch (_: java.io.IOException) {
                    photosProblem = "Can't reach Google Photos"
                } catch (_: org.json.JSONException) {
                    photosProblem = "Google Photos sent something unexpected"
                    wait = 120_000
                }
                delay(wait)
            }
        }
    }

    // --- YouTube

    /** False when the code has expired. */
    private suspend fun await(login: GoogleLogin, code: DeviceCode): Boolean {
        var interval = code.intervalSec
        while (System.currentTimeMillis() < code.expiresAt) {
            delay(interval * 1000)
            val poll = try {
                withContext(Dispatchers.IO) { login.pollLogin(code) }
            } catch (e: ApiException) {
                throw e
            } catch (_: java.io.IOException) {
                GoogleLogin.Poll.WAITING // a network hiccup; the code is still valid
            }
            when (poll) {
                GoogleLogin.Poll.DONE -> return true
                GoogleLogin.Poll.SLOWER -> interval += 5
                GoogleLogin.Poll.WAITING -> Unit
            }
        }
        return false
    }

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
        try {
            if (await(youtube, code)) {
                youtubeConnected = true
                message = "YouTube is connected"
                loadPlaylists()
            } else message = "The YouTube code expired. Please try again"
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
        show("Results for “${query.trim()}”") { youtube.search(query.trim()) }
    }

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
        queue = listOf(NextSong("Snowed In", "The Example Band", "Kari"), NextSong("Last Log Standing", "Demo & the Tapes", "you"), NextSong("Midnight Cocoa", "Nobody Real", "Ola"))
        wifiCode = Guests.wifiCode("Example guests", "example-password")
        jamLink = "https://open.spotify.com/"
        if (BuildConfig.STORE) home = NowPlaying(title ?: "Embers in the Snow", "The Example Band", null, 214_000, 83_000, true, source = "Stereo")
        else mine = NowPlaying(title ?: "Embers in the Snow", "The Example Band", null, 214_000, 83_000, true, playlist = "demo")
        playlistNames = mapOf("demo" to "Winter evenings")
        if (!BuildConfig.STORE) home = null
    }

    /** Debug builds only: a made-up bar, since Untappd for Business needs a subscription. */
    fun showDemoPub() {
        demoPub = true
        pubJob?.cancel()
        written = Pub.parse("# On tap\nHarbour Pale - Citrus, 4.7% 89\nNight Shift Stout - Coffee and cocoa, 6.2% 95\nHaze Machine - New England IPA, 6.5% 105\nPlain Pilsner - 4.5% 79\nRaspberry Sour - 4.2% 99\n# Bottles\nTripel 23 - Belgian, 8.4% 115\nWinter Ale - Spiced, 7.0% 109\nFarmhouse - Saison, 6.0% 105\n# No alcohol\nEasy IPA - 0.4% 65\nGinger beer 55\nCola 45\n# Snacks\nPeanuts 35\nOlives 49\nPork rinds 45")
        barSource = BarSource.TEXT
        barPlace = BarPlace.BOTH
        checkins = listOf(Checkin(2, "Kari N.", "Night Shift Stout", "Example Brewing"), Checkin(1, "Ola H.", "Harbour Pale", "Example Brewing"))
        showCheckins = true
        barSources = listOf(BarSource.TEXT, BarSource.UNTAPPD)
    }

    override fun onCleared() = stop()

    companion object {
        private fun prefs(context: Context) = PrefsKeyValue(context.getSharedPreferences("hearth", Context.MODE_PRIVATE))
        fun wantsYouTubeApp(context: Context) = !BuildConfig.STORE && prefs(context).get("player") == Player.YOUTUBE.name
    }
}

private val DEMO_LYRICS = listOf(
    "Snow on the window, a light in the hall", "Embers are drawing their gold on the wall", "",
    "Stay for a while, let the evening be slow", "We'll be the last ones, embers in the snow",
).let { lines -> List(50) { LyricLine(it * 4_000L, lines[it % lines.size]) } }

private inline fun <reified T : Enum<T>> enumOf(name: String?, default: T) = enumValues<T>().firstOrNull { it.name == name } ?: default
