package io.github.huleboer.hearth

import fi.iki.elonen.NanoHTTPD
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

const val PAIR_PORT = 8765

/**
 * The page you open by scanning the QR code. It runs on the TV, on the home network only, and only while
 * the app is on screen. Every request needs the key from the QR code, except Spotify's callback, which
 * is protected by the unguessable `state` of the login in progress.
 */
class PairServer(
    private val spotify: Spotify,
    private val youtube: YouTube,
    private val startYouTubeLogin: () -> DeviceCode,
    private val currentCode: () -> DeviceCode?,
    private val onSpotify: () -> Unit,
    private val onVideo: (Video) -> Unit,
) : NanoHTTPD(PAIR_PORT) {

    internal val key = SecureRandom().let { random -> (1..8).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("") }

    fun url(): String? = localIp()?.let { "http://$it:$PAIR_PORT/$key" }

    /** Opens Spotify's own login, or null until that can work without typing anything. */
    fun spotifyUrl(): String? = url()?.takeIf { spotify.clientId.isNotEmpty() && spotify.redirectUri != Spotify.DEFAULT_REDIRECT }?.let { "$it/spotify" }

    /** Shows the code and a button to Google's own login, or null without the app's IDs. */
    fun youtubeUrl(): String? = url()?.takeIf { youtube.configured }?.let { "$it/youtube" }

    override fun serve(session: IHTTPSession): Response {
        val response = try {
            route(session)
        } catch (e: Exception) {
            page("<div class='bad'>${esc(e.message ?: "Something went wrong")}</div>" + if (hasKey(session)) home(session) else "")
        }
        response.addHeader("Cache-Control", "no-store")
        response.addHeader("Referrer-Policy", "no-referrer") // the address holds the key
        response.addHeader("X-Frame-Options", "DENY")
        return response
    }

    private fun hasKey(session: IHTTPSession) = session.uri.trim('/').substringBefore('/') == key

    private fun route(session: IHTTPSession): Response {
        val query = session.parameters
        if (session.uri == "/callback") {
            spotify.finishLogin(query["code"]?.first(), query["state"]?.first(), query["error"]?.first())
            onSpotify()
            return page("<div class='ok'>Spotify is connected. You can put your phone away.</div><p><a href=/$key>Send a video to the TV</a></p>")
        }
        if (!hasKey(session)) {
            return page("<div class='bad'>Please scan the QR code on the TV again.</div>", Response.Status.FORBIDDEN)
        }
        if (session.method != Method.POST) return when (session.uri.substringAfterLast('/')) {
            "spotify" -> if (spotifyUrl() != null) toSpotify() else page(home(session))
            "youtube" -> if (youtube.configured && !youtube.loggedIn) {
                page("<section><h2>Connect YouTube</h2>${codeStep(currentCode() ?: startYouTubeLogin())}</section>")
            } else page(home(session))
            else -> page(home(session))
        }

        check((session.headers["content-length"]?.toLongOrNull() ?: 0) in 0..16_384) { "That is too long" }
        session.parseBody(HashMap())
        fun field(name: String) = session.parameters[name]?.first()?.trim().orEmpty()

        var note = ""
        when (session.uri.substringAfterLast('/')) {
            "spotify" -> {
                if ("id" in session.parameters) { // from the setup; the login button sends nothing
                    val id = field("id")
                    check(Regex("[0-9a-zA-Z]{32}").matches(id)) { "A Spotify Client ID has 32 letters and digits" }
                    val redirect = field("redirect").ifEmpty { Spotify.DEFAULT_REDIRECT }
                    check(redirect == Spotify.DEFAULT_REDIRECT || redirect.startsWith("https://")) { "The redirect address must start with https://" }
                    spotify.clientId = id
                    spotify.redirectUri = redirect
                }
                check(spotify.clientId.isNotEmpty()) { "Spotify needs the one-time setup first" }
                return toSpotify()
            }
            "paste" -> {
                spotify.finishLogin(field("address"))
                onSpotify()
                note = "Spotify is connected."
            }
            "google" -> {
                if ("id" in session.parameters) {
                    check(field("id").endsWith(".apps.googleusercontent.com")) { "A Google Client ID ends with .apps.googleusercontent.com" }
                    youtube.clientId = field("id")
                    if (field("secret").isNotEmpty()) youtube.clientSecret = field("secret")
                    check(youtube.configured) { "Please fill in the client secret too" }
                }
                check(youtube.configured) { "YouTube needs the one-time setup first" }
                return page(home(session, startYouTubeLogin()))
            }
            "video" -> {
                val id = checkNotNull(YouTube.videoId(field("link"))) { "I can't find a YouTube video in that link" }
                val video = youtube.lookUp(id)
                onVideo(video)
                note = "Now showing: ${video.title}"
            }
        }
        return page((if (note.isEmpty()) "" else "<div class='ok'>${esc(note)}</div>") + home(session))
    }

    private fun toSpotify(): Response {
        val go = spotify.beginLogin("${localIp()}:$PAIR_PORT")
        return newFixedLengthResponse(Response.Status.REDIRECT_SEE_OTHER, MIME_HTML, "").apply { addHeader("Location", go) }
    }

    private fun codeStep(code: DeviceCode) = """<p>Your code:</p><div class=code id=code>${esc(code.userCode)}</div>
<a class=button href="${esc(code.url)}" target=_blank rel=noreferrer onclick="getSelection().selectAllChildren(document.getElementById('code'));document.execCommand('copy')">Copy the code and open Google</a>
<p>Paste the code there. The TV continues by itself when you are done.</p>"""

    private fun home(session: IHTTPSession, code: DeviceCode? = currentCode()): String {
        // Through `adb forward` the browser itself is 127.0.0.1, so Spotify's redirect arrives by itself.
        val loopback = session.headers["host"].orEmpty().startsWith("127.0.0.1")
        val needsPaste = !loopback && spotify.redirectUri == Spotify.DEFAULT_REDIRECT
        val target = if (needsPaste) "target=_blank" else ""
        val spotifyReady = spotify.clientId.isNotEmpty()
        val spotifyLogin = when {
            spotify.loggedIn -> ""
            !spotifyReady -> ""
            else -> "<form method=post action=/$key/spotify $target><button class=green>Log in with Spotify</button></form>" +
                if (needsPaste) """<details><summary>The browser can't open 127.0.0.1?</summary>
<p>That is expected without a relay page. Copy that whole address and paste it here.</p>
<form method=post action=/$key/paste><input name=address placeholder="http://127.0.0.1:$PAIR_PORT/callback?code=…" required autocomplete=off>
<button>Finish login</button></form></details>""" else ""
        }
        val youtubeLogin = when {
            youtube.loggedIn -> ""
            code != null -> codeStep(code)
            !youtube.configured -> ""
            else -> "<form method=post action=/$key/google><button>Log in with YouTube</button></form>"
        }
        return """
${if (spotifyReady) "<section><h2>Spotify ${badge(spotify.loggedIn)}</h2>$spotifyLogin</section>" else ""}
${if (youtube.configured) "<section><h2>YouTube ${badge(youtube.loggedIn)}</h2><p>For search and your own playlists.</p>$youtubeLogin</section>" else ""}

<section><h2>Play a YouTube video</h2>
<form method=post action=/$key/video><input name=link placeholder="Paste a YouTube link" required autocomplete=off>
<button>Show on TV</button></form></section>

<section><details><summary>${if (spotifyReady && youtube.configured) "Change the app IDs" else "One-time setup (optional)"}</summary>
<p>The IDs of your own Spotify and Google apps. The README explains how to get them, and how to build them into the app.</p>
<h2>Spotify</h2><form method=post action=/$key/spotify $target>
<label>Client ID<input name=id value="${esc(spotify.clientId)}" required autocomplete=off autocapitalize=off></label>
<label>Redirect address, the same as in your Spotify app<input name=redirect value="${esc(spotify.redirectUri)}"></label>
<button>Save and log in</button></form>
<h2 class=next>YouTube</h2><form method=post action=/$key/google>
<label>Client ID<input name=id value="${esc(youtube.clientId)}" required autocomplete=off autocapitalize=off></label>
<label>Client secret<input name=secret type=password placeholder="${if (youtube.clientSecret.isEmpty()) "" else "saved"}" autocomplete=off></label>
<button>Save and log in</button></form></details></section>"""
    }

    private fun badge(on: Boolean) = if (on) "<small class=on>connected</small>" else "<small>not connected</small>"

    private fun page(body: String, status: Response.Status = Response.Status.OK) = newFixedLengthResponse(status, "text/html; charset=utf-8", """
<!doctype html><html lang=en><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1"><title>Ambience for Spotify</title>
<style>body{background:#1b1210;color:#f6e9dc;font:17px/1.5 system-ui,sans-serif;max-width:32rem;margin:auto;padding:1rem}
h1{color:#ffa45c}h2{font-size:1.15rem;margin:0 0 .6rem}section{background:#2a1d18;border-radius:16px;padding:1.1rem;margin:1rem 0}
input{box-sizing:border-box;width:100%;padding:.8rem;margin:.3rem 0 .7rem;border-radius:10px;border:1px solid #6b5145;background:#1b1210;color:inherit;font-size:16px}
button,.button{display:block;box-sizing:border-box;width:100%;padding:.9rem;border:0;border-radius:999px;background:#ffa45c;color:#1b1210;font-size:1rem;font-weight:700;text-align:center;text-decoration:none}
.green{background:#1ed760}small{color:#c0a99b;font-weight:400}.on{color:#1ed760}.ok,.bad{padding:1rem;border-radius:12px;background:#1d3a25}.bad{background:#5a1f1a}
.code{font:700 2rem monospace;letter-spacing:.1em;text-align:center;margin:.5rem}a{color:#ffa45c}.button{color:#1b1210}details{margin-top:.8rem}.next{margin-top:1.5rem}p{color:#d8c4b6}</style>
<h1>Ambience for Spotify</h1>$body</html>""".trimStart())

    companion object {
        private const val ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"

        fun esc(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;").replace("'", "&#39;")

        fun localIp(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .sortedBy { if (it.name.startsWith("eth")) 0 else if (it.name.startsWith("wlan")) 1 else 2 }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
        }.getOrNull()
    }
}
