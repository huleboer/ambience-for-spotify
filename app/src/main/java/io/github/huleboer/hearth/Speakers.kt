package io.github.huleboer.hearth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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

data class Speaker(val name: String, val location: HttpUrl, val control: HttpUrl, val service: String)

/**
 * What stereos and speakers in the home network are playing. Many of them tell anyone who asks (UPnP), so this
 * needs no login. It only reads, and never controls anything.
 */
class Speakers(client: OkHttpClient = http) {
    private val client = client.newBuilder().callTimeout(3, TimeUnit.SECONDS).followRedirects(false).build()

    @Volatile var found: List<Speaker> = emptyList(); private set
    private var followed: Speaker? = null
    private var last: NowPlaying? = null
    private var misses = 0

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
        val service = xml.all("service").firstOrNull { ":service:AVTransport:" in it.text("serviceType") } ?: return null
        val control = location.resolve(service.text("controlURL"))?.takeIf { it.host == location.host } ?: return null
        val root = xml.documentElement
        val name = root.text("roomName").ifEmpty { root.text("friendlyName") }.ifEmpty { "Speaker" }
        return Speaker(name.take(40), location, control, service.text("serviceType"))
    }

    fun song(speaker: Speaker): NowPlaying? {
        val playing = when (ask(speaker, "GetTransportInfo").documentElement.text("CurrentTransportState")) {
            "PLAYING", "TRANSITIONING" -> true
            "PAUSED_PLAYBACK" -> false
            else -> return null
        }
        val position = ask(speaker, "GetPositionInfo").documentElement
        val at = System.currentTimeMillis()
        val track = position.text("TrackMetaData").takeIf { it.startsWith("<") }?.let(::parse)?.documentElement ?: return null
        if ("videoItem" in track.text("class")) return null
        val title = track.text("title").plain().ifEmpty { return null }
        val artist = track.text("artist").ifEmpty { track.text("creator") }.plain()
        return NowPlaying(
            title = title, artist = artist,
            artUrl = track.text("albumArtURI").plain().takeIf { it.startsWith("http") || it.startsWith("/") }?.let { speaker.location.resolve(it) }?.toString(),
            durationMs = millis(position.text("TrackDuration")),
            progressMs = millis(position.text("RelTime")) + 500, // whole seconds, so half a second off on average
            isPlaying = playing, fetchedAt = at,
            album = track.text("album").plain().ifEmpty { null }, leadArtist = artist.substringBefore(", "),
            source = speaker.name,
        )
    }

    private fun ask(speaker: Speaker, action: String): Document {
        val body = """<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:$action xmlns:u="${PairServer.esc(speaker.service)}"><InstanceID>0</InstanceID></u:$action></s:Body></s:Envelope>"""
        return parse(read(Request.Builder().url(speaker.control).header("SOAPACTION", "\"${speaker.service}#$action\"")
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
            if ("<!DOCTYPE" in text || "<!ENTITY" in text) throw IOException("Unexpected XML")
            return DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(InputSource(StringReader(text.trim())))
        }

        fun Document.all(name: String) = getElementsByTagNameNS("*", name).let { list -> List(list.length) { list.item(it) as Element } }
        fun Element.text(name: String) = getElementsByTagNameNS("*", name).item(0)?.textContent?.trim().orEmpty()

        /** Some devices escape their texts twice. */
        fun String.plain() = replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'").replace("&amp;", "&").trim()

        /** "0:04:50" or "00:04:50.000"; anything else, such as NOT_IMPLEMENTED, is 0. */
        fun millis(time: String): Long {
            val parts = time.substringBefore('.').split(':').map { it.toLongOrNull() ?: return 0 }
            return parts.fold(0L) { sum, part -> sum * 60 + part } * 1000
        }
    }
}
