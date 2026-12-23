package io.github.huleboer.hearth

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

data class NowPlaying(
    val title: String,
    val artist: String,
    val artUrl: String?,
    val durationMs: Long,
    val progressMs: Long,
    val isPlaying: Boolean,
    val fetchedAt: Long = System.currentTimeMillis(),
    /** Null for podcasts. */
    val album: String? = null,
    val leadArtist: String = artist,
    /** The cover as a picture, when there is no address for it. */
    val art: Any? = null,
    /** What it plays on, for the card. */
    val source: String = "Spotify",
    /** The playlist it plays from, if any. */
    val playlist: String? = null,
) {
    fun progressAt(now: Long) =
        (if (isPlaying) progressMs + now - fetchedAt else progressMs).coerceIn(0, durationMs.coerceAtLeast(0))
}

data class NextSong(val title: String, val artist: String, val addedBy: String?)

/** Spotify login (Authorization Code with PKCE, so no client secret) and the currently playing track. */
class Spotify(
    private val store: KeyValue,
    private val client: OkHttpClient = http,
    private val accounts: String = "https://accounts.spotify.com",
    private val api: String = "https://api.spotify.com",
) {
    private class Pending(val state: String, val verifier: String, val redirect: String)

    @Volatile private var pending: Pending? = null
    private var accessToken: String? = null
    private var expiresAt = 0L

    var clientId: String
        get() = store.get("spotify_client_id").orEmpty()
        set(value) = store.put("spotify_client_id", value)
    var redirectUri: String
        get() = store.get("spotify_redirect") ?: DEFAULT_REDIRECT
        set(value) = store.put("spotify_redirect", value)
    val loggedIn get() = store.get("spotify_refresh") != null

    /**
     * Starts a login and returns the Spotify page to open. [tvAddress] (host:port) travels in `state`,
     * so that the optional HTTPS relay page knows which TV to hand the answer to.
     */
    fun beginLogin(tvAddress: String): String {
        val verifier = randomToken(48)
        val state = randomToken(16) + "." + base64(tvAddress.toByteArray())
        pending = Pending(state, verifier, redirectUri)
        return "$accounts/authorize".toHttpUrl().newBuilder()
            .addQueryParameter("client_id", clientId)
            .addQueryParameter("response_type", "code")
            .addQueryParameter("redirect_uri", redirectUri)
            .addQueryParameter("scope", "user-read-currently-playing user-read-playback-state user-modify-playback-state playlist-read-private playlist-read-collaborative")
            .addQueryParameter("state", state)
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("code_challenge", challenge(verifier))
            .build().toString()
    }

    /** Completes a login from the full address that Spotify redirected to. */
    fun finishLogin(address: String) {
        val url = address.trim().toHttpUrlOrNull() ?: error("That is not a web address")
        finishLogin(url.queryParameter("code"), url.queryParameter("state"), url.queryParameter("error"))
    }

    @Synchronized
    fun finishLogin(code: String?, state: String?, error: String?) {
        val login = pending ?: error("No login in progress. Please start again")
        check(state == login.state) { "This answer belongs to another login. Please start again" }
        pending = null
        check(error == null) { "Spotify said: $error" }
        checkNotNull(code) { "The address holds no login code" }
        save(token("grant_type" to "authorization_code", "code" to code,
            "redirect_uri" to login.redirect, "code_verifier" to login.verifier))
    }

    @Synchronized
    fun logout() {
        store.put("spotify_refresh", null)
        accessToken = null
    }

    fun nowPlaying(): NowPlaying? {
        return get("/v1/me/player/currently-playing?additional_types=track,episode")?.let(::parse)
    }

    fun pause() {
        if (nowPlaying()?.isPlaying == true) send("/v1/me/player/pause") { put(form()) }
    }

    /** How loud the device that plays is, from 0 to 100, or null if Spotify can't change it there. */
    fun volume(): Int? = get("/v1/me/player")?.optJSONObject("device")?.takeIf { it.optBoolean("supports_volume", true) && !it.isNull("volume_percent") }?.getInt("volume_percent")
    fun setVolume(percent: Int) { send("/v1/me/player/volume?volume_percent=${percent.coerceIn(0, 100)}") { put(form()) } }
    fun skip(forward: Boolean) = send("/v1/me/player/" + if (forward) "next" else "previous") { post(form()) }

    fun playlistName(id: String): String = if (id == LIKED) "Liked Songs" else get("/v1/playlists/$id?fields=name")?.optString("name").orEmpty().trim().take(100)

    /** The songs that come next. Spotify's own queue, so in the order it will play them, shuffled or not. */
    fun next(playlist: String?, count: Int): List<NextSong> {
        val queue = get("/v1/me/player/queue")?.optJSONArray("queue") ?: return emptyList()
        val adders = playlist?.takeIf { it != LIKED && it != DJ }?.let(::addersOf).orEmpty()
        return (0 until minOf(queue.length(), count)).mapNotNull { queue.optJSONObject(it) }.map { song ->
            val artists = song.optJSONArray("artists")
            NextSong(
                song.optString("name"),
                artists?.let { list -> (0 until list.length()).joinToString(", ") { list.getJSONObject(it).optString("name") } }
                    ?: song.optJSONObject("show")?.optString("name").orEmpty(),
                adders[song.optString("uri")]?.let(::nameOf),
            )
        }
    }


    private class Adders(val playlist: String, val bySong: Map<String, String>, val readAt: Long)
    @Volatile private var adders: Adders? = null
    private var ownId: String? = null

    /** Who added each song. Spotify only tells for playlists of your own, so it may be empty. */
    private fun addersOf(playlist: String): Map<String, String> {
        adders?.let { if (it.playlist == playlist && System.currentTimeMillis() - it.readAt < 600_000) return it.bySong }
        val found = HashMap<String, String>()
        try {
            if (ownId == null) ownId = get("/v1/me")?.optString("id")
            for (page in 0 until 20) {
                val json = get("/v1/playlists/$playlist/items?limit=100&offset=${page * 100}&fields=next,items(added_by(id),item(uri))") ?: break
                val items = json.optJSONArray("items") ?: break
                for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    val song = item.optJSONObject("item")?.optString("uri").orEmpty()
                    val who = item.optJSONObject("added_by")?.optString("id").orEmpty()
                    if (song.isNotEmpty() && who.isNotEmpty()) found[song] = who
                }
                if (json.isNull("next")) break
            }
        } catch (_: ApiException) {
            // Not your playlist, or too many questions. The songs are shown without names.
        }
        adders = Adders(playlist, found, System.currentTimeMillis())
        return found
    }

    /** Spotify gives no names of other people, only their IDs, so you can name them yourself on the phone page. */
    val people: List<String> get() = adders?.bySong?.values?.distinct().orEmpty().filter { it != ownId }.sorted()
    private fun names() = runCatching { JSONObject(store.get("spotify_names") ?: "{}") }.getOrDefault(JSONObject())
    fun givenName(id: String): String = names().optString(id)
    fun giveName(id: String, name: String) = store.put("spotify_names", names().put(id, name.trim().take(40)).toString())
    private fun nameOf(id: String) = givenName(id).ifEmpty { if (id == ownId) "you" else id }

    private fun get(path: String) = send(path) { this }

    private fun send(path: String, how: Request.Builder.() -> Request.Builder): JSONObject? {
        fun fetch() = client.json(Request.Builder().url(api + path).how().header("Authorization", "Bearer ${validToken()}").build())
        return try {
            fetch()
        } catch (e: ApiException) {
            if (e.code != 401) throw e
            synchronized(this) { accessToken = null }
            fetch()
        }
    }

    @Synchronized
    private fun validToken(): String {
        accessToken?.let { if (System.currentTimeMillis() < expiresAt) return it }
        val refresh = store.get("spotify_refresh") ?: throw LoginExpired("Spotify")
        try {
            save(token("grant_type" to "refresh_token", "refresh_token" to refresh))
        } catch (e: ApiException) {
            // Only invalid_grant means that the login is gone. Anything else may pass, so keep the token.
            if (e.error != "invalid_grant") throw e
            logout()
            throw LoginExpired("Spotify")
        }
        return accessToken!!
    }

    private fun token(vararg fields: Pair<String, String>) = client.json(
        Request.Builder().url("$accounts/api/token").post(form("client_id" to clientId, *fields)).build()
    ) ?: throw ApiException(204, "", "Spotify sent an empty answer")

    private fun save(json: JSONObject) {
        accessToken = json.getString("access_token")
        expiresAt = System.currentTimeMillis() + (json.optLong("expires_in", 3600) - 60) * 1000
        json.optString("refresh_token").takeIf { it.isNotEmpty() }?.let { store.put("spotify_refresh", it) }
    }

    companion object {
        /** Spotify's DJ, which looks like a playlist. It picks one song at a time, so nobody can tell what comes next. */
        const val DJ = "37i9dQZF1EYkqdzj48dyYq"
        const val LIKED = "liked"
        const val DEFAULT_REDIRECT = "http://127.0.0.1:$PAIR_PORT/callback"

        fun parse(json: JSONObject): NowPlaying? {
            val item = json.optJSONObject("item") ?: return null
            val show = item.optJSONObject("show")
            val artists = item.optJSONArray("artists")
            val images = item.optJSONObject("album")?.optJSONArray("images")
                ?: item.optJSONArray("images") ?: show?.optJSONArray("images")
            return NowPlaying(
                title = item.optString("name"),
                artist = if (artists != null) {
                    (0 until artists.length()).joinToString(", ") { artists.getJSONObject(it).optString("name") }
                } else show?.optString("name").orEmpty(),
                artUrl = images?.optJSONObject(0)?.optString("url")?.ifEmpty { null },
                durationMs = item.optLong("duration_ms"),
                progressMs = json.optLong("progress_ms"),
                isPlaying = json.optBoolean("is_playing"),
                album = item.optJSONObject("album")?.optString("name"),
                leadArtist = artists?.optJSONObject(0)?.optString("name").orEmpty(),
                playlist = json.optJSONObject("context")?.optString("uri")?.let { if (it.endsWith(":collection")) LIKED else if (":playlist:" in it) it.substringAfterLast(':') else null },
            )
        }

        fun challenge(verifier: String) =
            base64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
    }
}

fun base64(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
fun randomToken(bytes: Int) = base64(ByteArray(bytes).also { SecureRandom().nextBytes(it) })
