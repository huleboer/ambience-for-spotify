package io.github.huleboer.hearth

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import kotlin.math.abs

data class LyricLine(val atMs: Long, val text: String)

/** Time-stamped lyrics from LRCLIB, a free and open database. Spotify's own API doesn't offer lyrics. */
class Lyrics(private val client: OkHttpClient = http, private val api: String = "https://lrclib.net") {

    /** The lines in the order they are sung, or an empty list when nobody has added timed lyrics for this song. */
    fun find(song: NowPlaying): List<LyricLine> {
        val exact = get("get", "track_name" to song.title, "artist_name" to song.leadArtist,
            "album_name" to song.album.orEmpty(), "duration" to (song.durationMs / 1000).toString())
        exact?.let { parse(JSONObject(it).text("syncedLyrics")) }?.takeIf { it.isNotEmpty() }?.let { return it }

        // Another release of the song will do, if it is as long: otherwise the lines would come at the wrong time.
        val found = JSONArray(get("search", "track_name" to plainTitle(song.title), "artist_name" to song.leadArtist) ?: "[]")
        return (0 until found.length()).map { found.getJSONObject(it) }
            .filter { abs(it.optDouble("duration", 0.0) * 1000 - song.durationMs) <= 3000 }
            .sortedBy { abs(it.optDouble("duration", 0.0) * 1000 - song.durationMs) }
            .firstNotNullOfOrNull { row -> parse(row.text("syncedLyrics")).ifEmpty { null } }.orEmpty()
    }

    private fun get(path: String, vararg query: Pair<String, String>): String? {
        val url = "$api/api/$path".toHttpUrl().newBuilder()
        query.forEach { (key, value) -> if (value.isNotEmpty()) url.addQueryParameter(key, value) }
        return client.newCall(Request.Builder().url(url.build()).build()).execute().use {
            if (it.code == 404) return null
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            it.body.string()
        }
    }

    private fun JSONObject.text(key: String) = if (isNull(key)) "" else optString(key)

    companion object {
        private val STAMP = Regex("""\[(\d+):(\d{2})(?:[.:](\d{1,3}))?]""")

        /** Reads the LRC format: `[01:23.45] text`, where a repeated line may have several stamps. */
        fun parse(lrc: String): List<LyricLine> = lrc.lines().flatMap { raw ->
            val line = raw.trim()
            val stamps = generateSequence(STAMP.matchAt(line, 0)) { STAMP.matchAt(line, it.range.last + 1) }.toList()
            val text = if (stamps.isEmpty()) "" else line.substring(stamps.last().range.last + 1).trim()
            stamps.map {
                val (min, sec, part) = it.destructured
                LyricLine(min.toLong() * 60_000 + sec.toLong() * 1000 + part.padEnd(3, '0').toLong(), text)
            }
        }.sortedBy { it.atMs }

        /** "Song (feat. X) - Remastered 2011" is usually filed as "Song". */
        fun plainTitle(title: String) = title.substringBefore(" - ")
            .replace(Regex("""\s*[(\[](feat|ft|with)\b[^)\]]*[)\]]""", RegexOption.IGNORE_CASE), "").trim().ifEmpty { title }
    }
}
