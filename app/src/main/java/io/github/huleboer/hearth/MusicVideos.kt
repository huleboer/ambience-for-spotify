package io.github.huleboer.hearth

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.IOException
import java.security.MessageDigest
import java.text.Normalizer
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** A stretch of a video, in seconds. */
data class Part(val from: Double, val to: Double)

/**
 * A song's music video. [skips] are the parts without the song, such as a spoken intro, in order and apart from each other.
 * [lead] is how many seconds into the rest the song starts. It is negative when the video lacks the song's start.
 */
data class Clip(val video: Video, val skips: List<Part> = emptyList(), val lead: Double = 0.0) {
    /** Where in the video the song is, [seconds] after its start. */
    fun at(seconds: Double) = skips.fold(seconds.coerceAtLeast(0.0)) { at, part -> if (at >= part.from - .1) at + part.to - part.from else at }
}

/** Finds the official music video of a song on YouTube, and where in it the song isn't playing. */
class MusicVideos(private val youtube: YouTube, client: OkHttpClient = http, private val api: String = "https://sponsor.ajay.app") {
    private val client = client.newBuilder().callTimeout(3, TimeUnit.SECONDS).build()

    /** Best guess first, or nothing. */
    fun find(song: NowPlaying): List<Clip> {
        val found = pick(song, youtube.searchPage("${song.leadArtist} ${Lyrics.plainTitle(song.title)} official music video"))
        return fitting(song, found.map { Clip(it, runCatching { skips(it.id) }.getOrDefault(emptyList())) })
    }

    /** From SponsorBlock, where people mark such parts. It only gets the start of a fingerprint, so it isn't told which video it is. */
    fun skips(id: String): List<Part> {
        val print = MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).take(2).joinToString("") { "%02x".format(it) }
        val url = "$api/api/skipSegments/$print".toHttpUrl().newBuilder()
            .addQueryParameter("categories", """["music_offtopic"]""").addQueryParameter("actionTypes", """["skip"]""").build()
        val answer = client.newCall(Request.Builder().url(url).build()).execute().use {
            if (it.code == 404) return emptyList()
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            JSONArray(it.body.string())
        }
        val own = (0 until answer.length()).map { answer.getJSONObject(it) }.firstOrNull { it.optString("videoID") == id } ?: return emptyList()
        val segments = own.getJSONArray("segments")
        return joined((0 until segments.length()).map { segments.getJSONObject(it) }.filter { it.optInt("votes") >= 0 }
            .map { it.getJSONArray("segment").let { times -> Part(times.getDouble(0), times.getDouble(1)) } })
    }

    companion object {
        private val UNWANTED = setOf("lyric", "lyrics", "audio", "visualizer", "visualiser", "live", "cover", "covered", "reaction", "reacts", "karaoke",
            "teaser", "trailer", "remix", "making", "behind", "tutorial", "lesson", "instrumental", "playthrough", "concert", "fan", "parody")

        private val SHARP = setOf("hd", "4k", "uhd", "1080p", "remastered", "upgrade")

        private fun words(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

        private fun List<String>.holds(part: List<String>) = part.isNotEmpty() && windowed(part.size).any { it == part }

        /** How much longer than the song the video is, in seconds, or null for a live stream. */
        private fun extra(song: NowPlaying, video: Video): Double? =
            video.duration.split(':').fold(0L) { sum, part -> sum * 60 + (part.toLongOrNull() ?: return null) } - song.durationMs / 1000.0

        /** Rather none than a wrong one: the title, the artist and the word "video" must all be there, and on other
         * channels than the artist's and confirmed ones, such as the record company's, also "official": some upload what they made themselves. */
        fun pick(song: NowPlaying, found: List<Video>): List<Video> {
            val title = words(Lyrics.plainTitle(song.title))
            val artist = words(song.leadArtist)
            val unwanted = UNWANTED - title.toSet() - artist.toSet()
            // Channels are often called "ArtistVEVO", in one word.
            fun ownChannel(video: Video) = artist.isNotEmpty() && words(video.channel).joinToString("").startsWith(artist.joinToString(""))
            return found.filter { video ->
                val name = words(video.title)
                name.holds(title) && "video" in name && name.none { it in unwanted } &&
                    (ownChannel(video) || name.holds(artist) && (video.verified || "official" in name)) &&
                    (extra(song, video) ?: return@filter false) in -30.0..600.0
            }.sortedByDescending { video ->
                // Of two official ones, rather the sharp copy.
                val name = words(video.title)
                (if (ownChannel(video) || video.verified) 4 else 0) + (if ("official" in name) 2 else 0) + if (name.any { it in SHARP }) 1 else 0
            }.take(4)
        }

        /** Leaves out videos that are much longer than the song, also without their skipped parts, and skips that make the length fit worse. */
        fun fitting(song: NowPlaying, clips: List<Clip>): List<Clip> = clips.mapNotNull { clip ->
            val extra = extra(song, clip.video) ?: return@mapNotNull null
            val left = extra - clip.skips.sumOf { it.to - it.from }
            when {
                clip.skips.isNotEmpty() && abs(left) <= abs(extra) + 2 && left in -45.0..60.0 ->
                    // With a marked intro the start is known.
                    clip.copy(lead = if (clip.skips.first().from < 1) 0.0 else lead(left))
                extra <= 150 -> Clip(clip.video, lead = lead(extra))
                else -> null
            }
        }

        /** Nobody knows where the rest differs. Mostly the middle is the same, and the start and the end share the difference. */
        private fun lead(extra: Double) = if (abs(extra) < 3) 0.0 else extra / 2 // a second or two is mostly silence at the end

        fun joined(parts: List<Part>): List<Part> = parts.filter { it.from >= 0 && it.to > it.from }.sortedBy { it.from }
            .fold(emptyList()) { done, next ->
                val last = done.lastOrNull()
                if (last != null && next.from <= last.to + .5) done.dropLast(1) + Part(last.from, maxOf(last.to, next.to)) else done + next
            }
    }
}
