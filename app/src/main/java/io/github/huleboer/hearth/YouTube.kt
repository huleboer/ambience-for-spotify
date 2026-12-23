package io.github.huleboer.hearth

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

data class Playlist(val id: String, val title: String)

/** Search, and with a login the user's own playlists. */
class YouTube(
    store: KeyValue,
    private val client: OkHttpClient = http,
    oauth: String = "https://oauth2.googleapis.com",
    private val api: String = "https://www.googleapis.com/youtube/v3",
    private val site: String = "https://www.youtube.com",
) : GoogleLogin(store, client, oauth, "YouTube", "google_refresh", "https://www.googleapis.com/auth/youtube.readonly") {

    fun search(query: String): List<Video> = if (loggedIn) searchApi(query) else searchPage(query)

    /** Without a login: reads YouTube's ordinary results page, as a browser would. */
    fun searchPage(query: String): List<Video> {
        val url = "$site/results".toHttpUrl().newBuilder().addQueryParameter("search_query", query).build()
        return parseResults(page(url))
    }

    /** When a video's links to other videos come up, in seconds, or null if it has none. YouTube puts them over the last part of the picture. */
    fun linksAt(id: String): Double? = parseLinks(page("$site/watch".toHttpUrl().newBuilder().addQueryParameter("v", id).build()))

    private fun page(url: okhttp3.HttpUrl): String {
        val request = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/130.0 Safari/537.36")
            .header("Accept-Language", "en").header("Cookie", "SOCS=CAI").build() // else Europe gets a consent page
        return client.newCall(request).execute().use {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            it.body.string()
        }
    }

    private fun searchApi(query: String): List<Video> {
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

    companion object {
        val ID = Regex("[A-Za-z0-9_-]{11}")

        private val LINK = Regex(""""endscreenElementRenderer":\{.*?"startMs":"(\d+)"""")

        fun parseLinks(page: String): Double? {
            if (""""playabilityStatus":{"status":"OK"""" !in page) throw IOException("YouTube didn't show the video's page")
            return LINK.findAll(page).minOfOrNull { it.groupValues[1].toLong() }?.let { it / 1000.0 }
        }

        fun parseResults(page: String): List<Video> {
            val start = "var ytInitialData = "
            if (start !in page) throw IOException("YouTube's results page has changed")
            val data = try {
                JSONObject(page.substringAfter(start).substringBefore(";</script>"))
            } catch (_: JSONException) {
                throw IOException("YouTube's results page has changed")
            }
            fun text(json: JSONObject?) = json?.optString("simpleText")?.ifEmpty { null }
                ?: json?.optJSONArray("runs")?.let { runs -> (0 until runs.length()).joinToString("") { runs.getJSONObject(it).optString("text") } }.orEmpty()
            val found = LinkedHashMap<String, Video>()
            fun walk(node: Any?) {
                when (node) {
                    is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i))
                    is JSONObject -> {
                        val video = node.optJSONObject("videoRenderer")
                        val id = video?.optString("videoId").orEmpty()
                        if (video != null && ID.matches(id)) {
                            found[id] = Video(id, text(video.optJSONObject("title")).ifEmpty { id }, text(video.optJSONObject("ownerText")),
                                text(video.optJSONObject("lengthText")).ifEmpty { "LIVE" }, "_VERIFIED" in video.optJSONArray("ownerBadges")?.toString().orEmpty())
                        } else node.keys().forEach { walk(node.opt(it)) }
                    }
                }
            }
            walk(data)
            return found.values.take(25)
        }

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
