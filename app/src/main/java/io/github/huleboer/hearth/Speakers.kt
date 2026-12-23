package io.github.huleboer.hearth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.IOException
import java.io.StringReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/** One part of what a speaker can be asked to do. */
data class Service(val control: HttpUrl, val type: String)
data class Speaker(val name: String, val location: HttpUrl, val control: HttpUrl, val service: String, val volume: Service? = null)

/**
 * Finds out when a song started, from answers in whole seconds. Each answer narrows it down, so that after a few of
 * them the position is known much better than to the second. Starts over when an answer doesn't fit, as after a jump.
 */
class StartedAt {
    private var song: Any? = null
    private var earliest = 0L
    private var latest = 0L

    /** The answer [seconds], in ms, was given somewhere between the times [asked] and [answered]. */
    @Synchronized
    fun narrow(song: Any, seconds: Long, asked: Long, answered: Long): Long {
        val from = asked - seconds - 1000
        val to = answered - seconds
        if (song != this.song || from > latest || to < earliest) { this.song = song; earliest = from; latest = to }
        else { earliest = maxOf(earliest, from); latest = minOf(latest, to) }
        return (earliest + latest) / 2
    }
}

/**
 * What stereos and speakers in the home network are playing. Many of them tell anyone who asks (UPnP), so this
 * needs no login. It only reads, except when you change the song or the volume, and when the countdown ends.
 */
class Speakers(client: OkHttpClient = http) {
    private val client = client.newBuilder().callTimeout(3, TimeUnit.SECONDS).followRedirects(false).build()

    @Volatile var found: List<Speaker> = emptyList(); private set
    private var followed: Speaker? = null
    private var last: NowPlaying? = null
    private var misses = 0
    private val starts = java.util.concurrent.ConcurrentHashMap<HttpUrl, StartedAt>()

    /** Asks the network who can play music. Takes a few seconds. */
    suspend fun discover() = coroutineScope {
        val new = search().map { async(Dispatchers.IO) { runCatching { describe(it) }.getOrNull() } }.awaitAll().filterNotNull()
        // Answers get lost now and then, so a speaker stays on the list once it is found.
        found = (new + found).distinctBy { it.location }.take(30)
    }

    /** The speaker that is playing. A paused one only counts if its song was already on screen. */
    suspend fun nowPlaying(): NowPlaying? {
        followed?.let { speaker ->
            try {
                last = song(speaker)
                misses = 0
            } catch (_: Exception) {
                if (++misses >= 5) last = null // a short hiccup doesn't take the card away
            }
            if (last?.isPlaying == true) return last
        }
        val other = coroutineScope {
            found.filter { it != followed }.map { speaker ->
                async(Dispatchers.IO) { runCatching { song(speaker) }.getOrNull()?.takeIf { it.isPlaying }?.let { speaker to it } }
            }.awaitAll().firstNotNullOfOrNull { it }
        }
        if (other != null) { followed = other.first; last = other.second; misses = 0 } else if (last == null) followed = null
        return last
    }

    /** Pauses the speaker on the card, and no other. Returns false if it still plays afterwards. */
    suspend fun pause(): Boolean {
        if (nowPlaying()?.isPlaying != true) return true
        val speaker = followed ?: return true
        if (!pause(speaker)) return false
        delay(2_000) // it may need a moment, or say yes and play on
        return runCatching { song(speaker) }.getOrNull()?.isPlaying != true
    }

    /** Not every device can pause everything it plays, but then it may still be able to stop. */
    fun pause(speaker: Speaker): Boolean = listOf("Pause", "Stop").any { runCatching { ask(speaker, it) }.isSuccess }

    /** Asks the speaker on the card for another song. */
    fun skip(forward: Boolean): Boolean = followed?.let { skip(it, forward) } == true
    fun skip(speaker: Speaker, forward: Boolean) = runCatching { ask(speaker, if (forward) "Next" else "Previous") }.isSuccess

    /** How loud the speaker on the card is, from 0 to 100, or null if it doesn't tell. */
    fun volume(): Int? = followed?.let(::volume)
    fun volume(speaker: Speaker): Int? = speaker.volume?.let { service ->
        runCatching { ask(service, "GetVolume", "<Channel>Master</Channel>").documentElement.text("CurrentVolume").toInt() }.getOrNull()?.takeIf { it in 0..100 }
    }
    fun setVolume(percent: Int): Boolean = followed?.let { setVolume(it, percent) } == true
    fun setVolume(speaker: Speaker, percent: Int): Boolean = speaker.volume?.let { service ->
        runCatching { ask(service, "SetVolume", "<Channel>Master</Channel><DesiredVolume>${percent.coerceIn(0, 100)}</DesiredVolume>") }.isSuccess
    } == true

    private fun search(): Set<HttpUrl> = DatagramSocket().use { socket ->
        val locations = LinkedHashSet<HttpUrl>()
        val ask = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\n" +
            "ST: urn:schemas-upnp-org:service:AVTransport:1\r\n\r\n").toByteArray()
        repeat(2) { socket.send(DatagramPacket(ask, ask.size, InetAddress.getByName("239.255.255.250"), 1900)) }
        socket.soTimeout = 500
        val end = System.nanoTime() + 3_500_000_000
        val answer = DatagramPacket(ByteArray(4096), 4096)
        while (System.nanoTime() < end && locations.size < 30) {
            answer.length = 4096
            try { socket.receive(answer) } catch (_: SocketTimeoutException) { continue }
            val address = Regex("(?im)^LOCATION:\\s*(\\S+)").find(String(answer.data, 0, answer.length))?.groupValues?.get(1)?.toHttpUrlOrNull()
            // A device may only speak for itself.
            if (address != null && answer.address.isSiteLocalAddress && address.host == answer.address.hostAddress) locations += address
        }
        locations
    }

    fun describe(location: HttpUrl): Speaker? {
        val xml = parse(read(Request.Builder().url(location).build()))
        fun service(name: String) = xml.all("service").firstOrNull { ":service:$name:" in it.text("serviceType") }?.let { service ->
            location.resolve(service.text("controlURL"))?.takeIf { it.host == location.host }?.let { Service(it, service.text("serviceType")) }
        }
        val music = service("AVTransport") ?: return null
        val root = xml.documentElement
        val name = root.text("roomName").ifEmpty { root.text("friendlyName") }.ifEmpty { "Speaker" }
        return Speaker(name.take(40), location, music.control, music.type, service("RenderingControl"))
    }

    fun song(speaker: Speaker): NowPlaying? {
        val playing = when (ask(speaker, "GetTransportInfo").documentElement.text("CurrentTransportState")) {
            "PLAYING", "TRANSITIONING" -> true
            "PAUSED_PLAYBACK" -> false
            else -> return null
        }
        val asked = System.currentTimeMillis()
        val position = ask(speaker, "GetPositionInfo").documentElement
        val at = System.currentTimeMillis()
        val track = position.text("TrackMetaData").takeIf { it.startsWith("<") }?.let(::parse)?.documentElement ?: return null
        if ("videoItem" in track.text("class")) return null
        val title = track.text("title").plain().ifEmpty { return null }
        val artist = track.text("artist").ifEmpty { track.text("creator") }.plain()
        val seconds = millis(position.text("RelTime"))
        val started = starts.getOrPut(speaker.location) { StartedAt() }.narrow(title to playing, seconds, asked, at)
        return NowPlaying(
            title = title, artist = artist,
            artUrl = track.text("albumArtURI").plain().takeIf { it.startsWith("http") || it.startsWith("/") }?.let { speaker.location.resolve(it) }?.toString(),
            durationMs = millis(position.text("TrackDuration")),
            progressMs = if (playing) (at - started).coerceAtLeast(0) else seconds + 500,
            isPlaying = playing, fetchedAt = at,
            album = track.text("album").plain().ifEmpty { null }, leadArtist = artist.substringBefore(", "),
            source = speaker.name,
        )
    }

    private fun ask(speaker: Speaker, action: String) = ask(Service(speaker.control, speaker.service), action)
    private fun ask(service: Service, action: String, values: String = ""): Document {
        val body = """<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:$action xmlns:u="${PairServer.esc(service.type)}"><InstanceID>0</InstanceID>$values</u:$action></s:Body></s:Envelope>"""
        return parse(read(Request.Builder().url(service.control).header("SOAPACTION", "\"${service.type}#$action\"")
            .post(body.toRequestBody("text/xml; charset=\"utf-8\"".toMediaType())).build()))
    }

    private fun read(request: Request): String = client.newCall(request).execute().use {
        if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
        if (it.body.source().request(MAX_SIZE)) throw IOException("Too long")
        it.body.string()
    }

    private companion object {
        const val MAX_SIZE = 512L * 1024

        fun parse(text: String): Document {
            if ("<!DOCTYPE" in text || "<!ENTITY" in text || depth(text) > 60) throw IOException("Unexpected XML")
            return DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(InputSource(StringReader(text.trim())))
        }

        /** How deep the tags are nested. Thousands of levels would crash the parser, and so the app. */
        private fun depth(text: String): Int {
            var now = 0
            var most = 0
            for (i in 0 until text.length - 1) {
                if (text[i] == '<') { if (text[i + 1] == '/') now-- else if (text[i + 1] != '?' && text[i + 1] != '!') most = maxOf(most, ++now) }
                else if (text[i] == '/' && text[i + 1] == '>') now--
            }
            return most
        }

        fun Document.all(name: String) = getElementsByTagNameNS("*", name).let { list -> List(list.length) { list.item(it) as Element } }
        fun Element.text(name: String) = getElementsByTagNameNS("*", name).item(0)?.textContent?.trim().orEmpty()

        /** Some devices escape their texts twice. */
        fun String.plain() = replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'").replace("&amp;", "&").trim().take(2_000)

        /** "0:04:50" or "00:04:50.000"; anything else, such as NOT_IMPLEMENTED, is 0. */
        fun millis(time: String): Long {
            val parts = time.substringBefore('.').split(':').map { it.toLongOrNull() ?: return 0 }
            return parts.fold(0L) { sum, part -> sum * 60 + part } * 1000
        }
    }
}
