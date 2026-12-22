package io.github.huleboer.hearth

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

data class DeviceCode(val deviceCode: String, val userCode: String, val url: String, val intervalSec: Long, val expiresAt: Long)
data class Playlist(val id: String, val title: String)

/** YouTube login (Google's code-on-TV device flow), search and the user's own playlists. */
class YouTube(
    private val store: KeyValue,
    private val client: OkHttpClient = http,
    private val oauth: String = "https://oauth2.googleapis.com",
    private val api: String = "https://www.googleapis.com/youtube/v3",
    private val site: String = "https://www.youtube.com",
) {
    private var accessToken: String? = null
    private var expiresAt = 0L

    var clientId: String
        get() = store.get("google_client_id").orEmpty()
        set(value) = store.put("google_client_id", value)
    var clientSecret: String
        get() = store.get("google_client_secret").orEmpty()
        set(value) = store.put("google_client_secret", value)
    val configured get() = clientId.isNotEmpty() && clientSecret.isNotEmpty()
    val loggedIn get() = store.get("google_refresh") != null

    fun beginLogin(): DeviceCode {
        val json = post("device/code", "client_id" to clientId, "scope" to "https://www.googleapis.com/auth/youtube.readonly")
        return DeviceCode(
            json.getString("device_code"), json.getString("user_code"),
            json.optString("verification_url").ifEmpty { "https://www.google.com/device" },
            json.optLong("interval", 5), System.currentTimeMillis() + json.optLong("expires_in", 1800) * 1000,
        )
    }

    enum class Poll { DONE, WAITING, SLOWER }

    fun pollLogin(code: DeviceCode): Poll = try {
        save(post("token", "client_id" to clientId, "client_secret" to clientSecret,
            "device_code" to code.deviceCode, "grant_type" to "urn:ietf:params:oauth:grant-type:device_code"))
        Poll.DONE
    } catch (e: ApiException) {
        when (e.error) {
            "authorization_pending" -> Poll.WAITING
            "slow_down" -> Poll.SLOWER
            else -> throw e
        }
    }

    @Synchronized
    fun logout() {
        store.put("google_refresh", null)
        accessToken = null
    }

    fun search(query: String): List<Video> {
        val items = items("search", "part" to "snippet", "type" to "video", "videoEmbeddable" to "true",
            "maxResults" to "25", "q" to query)
        return withDurations(items.mapNotNull { toVideo(it.optJSONObject("id")?.optString("videoId"), it) })
    }

    fun playlists(): List<Playlist> = listOf(Playlist("LL", "Liked videos")) +
        items("playlists", "part" to "snippet", "mine" to "true", "maxResults" to "25")
            .map { Playlist(it.getString("id"), it.getJSONObject("snippet").optString("title")) }

    fun playlist(id: String): List<Video> = withDurations(
        items("playlistItems", "part" to "snippet", "playlistId" to id, "maxResults" to "50").mapNotNull {
            toVideo(it.optJSONObject("snippet")?.optJSONObject("resourceId")?.optString("videoId"), it)
        })

    /** Looks up title and channel without needing a login. */
    fun lookUp(id: String): Video {
        val url = "$site/oembed".toHttpUrl().newBuilder().addQueryParameter("format", "json")
            .addQueryParameter("url", "https://www.youtube.com/watch?v=$id").build()
        val json = client.json(Request.Builder().url(url).build())
        return Video(id, json?.optString("title").orEmpty().ifEmpty { id }, json?.optString("author_name").orEmpty())
    }

    private fun withDurations(videos: List<Video>): List<Video> {
        if (videos.isEmpty()) return videos
        val lengths = items("videos", "part" to "contentDetails", "maxResults" to "50", "id" to videos.joinToString(",") { it.id })
            .associate { it.getString("id") to duration(it.optJSONObject("contentDetails")?.optString("duration").orEmpty()) }
        // Deleted and private videos have no entry, so this drops them too.
        return videos.mapNotNull { video -> lengths[video.id]?.let { video.copy(duration = it) } }
    }

    private fun toVideo(id: String?, item: JSONObject): Video? {
        if (id == null || !ID.matches(id)) return null
        val snippet = item.optJSONObject("snippet") ?: return null
        return Video(id, unescape(snippet.optString("title")),
            snippet.optString("videoOwnerChannelTitle").ifEmpty { snippet.optString("channelTitle") })
    }

    private fun items(path: String, vararg query: Pair<String, String>): List<JSONObject> {
        val url = "$api/$path".toHttpUrl().newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        val json = client.json(Request.Builder().url(url).header("Authorization", "Bearer ${validToken()}").build())
        val array = json?.optJSONArray("items") ?: return emptyList()
        return (0 until array.length()).map { array.getJSONObject(it) }
    }

    @Synchronized
    private fun validToken(): String {
        accessToken?.let { if (System.currentTimeMillis() < expiresAt) return it }
        val refresh = store.get("google_refresh") ?: throw LoginExpired("YouTube")
        try {
            save(post("token", "client_id" to clientId, "client_secret" to clientSecret,
                "refresh_token" to refresh, "grant_type" to "refresh_token"))
        } catch (e: ApiException) {
            if (e.error != "invalid_grant") throw e
            logout()
            throw LoginExpired("YouTube")
        }
        return accessToken!!
    }

    private fun post(path: String, vararg fields: Pair<String, String>) =
        client.json(Request.Builder().url("$oauth/$path").post(form(*fields)).build())
            ?: throw ApiException(204, "", "Google sent an empty answer")

    @Synchronized
    private fun save(json: JSONObject) {
        accessToken = json.getString("access_token")
        expiresAt = System.currentTimeMillis() + (json.optLong("expires_in", 3600) - 60) * 1000
        json.optString("refresh_token").takeIf { it.isNotEmpty() }?.let { store.put("google_refresh", it) }
    }

    companion object {
        val ID = Regex("[A-Za-z0-9_-]{11}")

        /** Accepts a bare id or any usual YouTube address, also inside shared text. */
        fun videoId(text: String): String? {
            val trimmed = text.trim()
            if (ID.matches(trimmed)) return trimmed
            val link = trimmed.split(Regex("\\s+")).firstOrNull { "youtu" in it } ?: return null
            val url = (if ("://" in link) link else "https://$link").toHttpUrlOrNull() ?: return null
            val id = when {
                url.host == "youtu.be" -> url.pathSegments.firstOrNull()
                url.host != "youtube.com" && !url.host.endsWith(".youtube.com") -> null
                url.pathSegments.first() in setOf("shorts", "embed", "live") -> url.pathSegments.getOrNull(1)
                else -> url.queryParameter("v")
            }
            return id?.takeIf(ID::matches)
        }

        /** PT10H0M5S becomes 10:00:05. */
        fun duration(iso: String): String {
            val match = Regex("P(?:(\\d+)D)?T?(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?").matchEntire(iso) ?: return ""
            val (d, h, m, s) = match.groupValues.drop(1).map { it.toIntOrNull() ?: 0 }
            val hours = d * 24 + h
            return when {
                hours + m + s == 0 -> "LIVE"
                hours > 0 -> "%d:%02d:%02d".format(hours, m, s)
                else -> "%d:%02d".format(m, s)
            }
        }

        private fun unescape(text: String) = text.replace("&#39;", "'").replace("&quot;", "\"")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
    }
}
