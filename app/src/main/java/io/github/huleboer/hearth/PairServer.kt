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

    private val key = SecureRandom().let { random -> (1..8).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("") }

    fun url(): String? = localIp()?.let { "http://$it:$PAIR_PORT/$key" }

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
            return page("<div class='ok'>Spotify is connected. You can put your phone away.</div>")
        }
        if (!hasKey(session)) {
            return page("<div class='bad'>Please scan the QR code on the TV again.</div>", Response.Status.FORBIDDEN)
        }
        if (session.method != Method.POST) return page(home(session))

        check((session.headers["content-length"]?.toLongOrNull() ?: 0) in 0..16_384) { "That is too long" }
        session.parseBody(HashMap())
        fun field(name: String) = session.parameters[name]?.first()?.trim().orEmpty()

        var note = ""
        when (session.uri.substringAfterLast('/')) {
            "spotify" -> {
                val id = field("id")
                check(Regex("[0-9a-zA-Z]{32}").matches(id)) { "A Spotify Client ID has 32 letters and digits" }
                val redirect = field("redirect").ifEmpty { Spotify.DEFAULT_REDIRECT }
                check(redirect == Spotify.DEFAULT_REDIRECT || redirect.startsWith("https://")) { "The redirect address must start with https://" }
                spotify.clientId = id
                spotify.redirectUri = redirect
                val go = spotify.beginLogin("${localIp()}:$PAIR_PORT")
                return newFixedLengthResponse(Response.Status.REDIRECT_SEE_OTHER, MIME_HTML, "").apply { addHeader("Location", go) }
            }
            "paste" -> {
                spotify.finishLogin(field("address"))
                onSpotify()
                note = "Spotify is connected."
            }
            "google" -> {
                check(field("id").endsWith(".apps.googleusercontent.com")) { "A Google Client ID ends with .apps.googleusercontent.com" }
                youtube.clientId = field("id")
                if (field("secret").isNotEmpty()) youtube.clientSecret = field("secret")
                check(youtube.configured) { "Please fill in the client secret too" }
                startYouTubeLogin()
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

    private fun home(session: IHTTPSession): String {
        // Through `adb forward` the browser itself is 127.0.0.1, so Spotify's redirect arrives by itself.
        val loopback = session.headers["host"].orEmpty().startsWith("127.0.0.1")
        val needsPaste = !loopback && spotify.redirectUri == Spotify.DEFAULT_REDIRECT
        val code = currentCode()
        return """
<section><h2>Play a YouTube video</h2>
<form method=post action=/$key/video><input name=link placeholder="Paste a YouTube link" required autocomplete=off>
<button>Show on TV</button></form></section>

<section><h2>Spotify ${badge(spotify.loggedIn)}</h2>
<form method=post action=/$key/spotify ${if (needsPaste) "target=_blank" else ""}>
<label>Client ID<input name=id value="${esc(spotify.clientId)}" required autocomplete=off autocapitalize=off></label>
<details><summary>Redirect address</summary><p>Must be the same as in your Spotify app settings.</p>
<input name=redirect value="${esc(spotify.redirectUri)}"></details>
<button class=green>Log in with Spotify</button></form>
${if (needsPaste) """<p>After you tap <b>Agree</b>, the browser says it can't open <b>127.0.0.1</b>. That is expected:
copy that whole address, come back here and paste it.</p>
<form method=post action=/$key/paste><input name=address placeholder="http://127.0.0.1:$PAIR_PORT/callback?code=…" required autocomplete=off>
<button>Finish login</button></form>""" else ""}</section>

<section><h2>YouTube ${badge(youtube.loggedIn)}</h2>
${if (code != null) """<p>Your code:</p><div class=code>${esc(code.userCode)}</div>
<a class=button href="${esc(code.url)}" target=_blank rel=noreferrer>Open Google and enter the code</a>
<p>The TV continues by itself when you are done.</p>""" else """<p>For search and your own playlists.</p>"""}
<form method=post action=/$key/google>
<label>Client ID<input name=id value="${esc(youtube.clientId)}" required autocomplete=off autocapitalize=off></label>
<label>Client secret<input name=secret type=password placeholder="${if (youtube.clientSecret.isEmpty()) "" else "saved"}" autocomplete=off></label>
<button>${if (code == null) "Log in with Google" else "Get a new code"}</button></form></section>"""
    }

    private fun badge(on: Boolean) = if (on) "<small class=on>connected</small>" else "<small>not connected</small>"

    private fun page(body: String, status: Response.Status = Response.Status.OK) = newFixedLengthResponse(status, "text/html; charset=utf-8", """
<!doctype html><html lang=en><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1"><title>Hearth</title>
<style>body{background:#1b1210;color:#f6e9dc;font:17px/1.5 system-ui,sans-serif;max-width:32rem;margin:auto;padding:1rem}
h1{color:#ffa45c}h2{font-size:1.15rem;margin:0 0 .6rem}section{background:#2a1d18;border-radius:16px;padding:1.1rem;margin:1rem 0}
input{box-sizing:border-box;width:100%;padding:.8rem;margin:.3rem 0 .7rem;border-radius:10px;border:1px solid #6b5145;background:#1b1210;color:inherit;font-size:16px}
button,.button{display:block;box-sizing:border-box;width:100%;padding:.9rem;border:0;border-radius:999px;background:#ffa45c;color:#1b1210;font-size:1rem;font-weight:700;text-align:center;text-decoration:none}
.green{background:#1ed760}small{color:#c0a99b;font-weight:400}.on{color:#1ed760}.ok,.bad{padding:1rem;border-radius:12px;background:#1d3a25}.bad{background:#5a1f1a}
.code{font:700 2rem monospace;letter-spacing:.1em;text-align:center;margin:.5rem}details{margin-bottom:.8rem}p{color:#d8c4b6}</style>
<h1>Hearth</h1>$body</html>""".trimStart())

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
