package io.github.huleboer.hearth

import fi.iki.elonen.NanoHTTPD
import java.io.DataInputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URLDecoder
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
    private val pub: Pub,
    private val guests: Guests,
    private val photos: OwnPhotos,
    private val google: GooglePhotos,
    private val startYouTubeLogin: () -> DeviceCode,
    private val currentCode: () -> DeviceCode?,
    private val startPhotosLogin: () -> DeviceCode,
    private val onSpotify: () -> Unit,
    private val onVideo: (Video) -> Unit,
) : NanoHTTPD(PAIR_PORT) {

    internal val key = newKey()
    /** Only good for sending photos. */
    internal val guestKey = newKey()

    private val nonce = randomToken(16)

    fun url(): String? = localIp()?.let { "http://$it:$PAIR_PORT/$key" }

    fun guestUrl(): String? = localIp()?.let { "http://$it:$PAIR_PORT/$guestKey" }
    fun googlePhotosUrl(): String? = url()?.takeIf { google.configured }?.let { "$it/album" }

    /** Opens Spotify's own login, or null until that can work without typing anything. */
    fun spotifyUrl(): String? = url()?.takeIf { spotify.clientId.isNotEmpty() && spotify.redirectUri != Spotify.DEFAULT_REDIRECT }?.let { "$it/spotify" }

    /** Shows the code and a button to Google's own login, or null without the app's IDs. */
    fun youtubeUrl(): String? = url()?.takeIf { youtube.configured }?.let { "$it/youtube" }

    override fun serve(session: IHTTPSession): Response {
        val response = try {
            route(session)
        } catch (e: Exception) {
            page("<div class='bad'>${esc(e.message ?: "Something went wrong")}</div>" + if (first(session) == key) home(session) else "")
        }
        // What is left of a refused form must not be read as the next request.
        if (session.method != Method.GET) response.closeConnection(true)
        response.addHeader("Cache-Control", "no-store")
        response.addHeader("Referrer-Policy", "no-referrer") // the address holds the key
        response.addHeader("X-Frame-Options", "DENY")
        response.addHeader("X-Content-Type-Options", "nosniff")
        // Only this page's own script may run, should a title or name ever get past `esc`.
        response.addHeader("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; img-src 'self' https://i.ytimg.com; script-src 'nonce-$nonce'; connect-src 'self'; base-uri 'none'; frame-ancestors 'none'")
        return response
    }

    private fun first(session: IHTTPSession) = session.uri.trim('/').substringBefore('/')

    private fun route(session: IHTTPSession): Response {
        val query = session.parameters
        // Not in the store edition, not even for who knows the address.
        if (BuildConfig.STORE && session.uri.substringAfterLast('/') in setOf("callback", "spotify", "paste", "google", "youtube", "search", "video", "names")) return page("<p>That isn't in this edition.</p>", Response.Status.NOT_FOUND)
        if (session.uri == "/callback") {
            spotify.finishLogin(query["code"]?.first(), query["state"]?.first(), query["error"]?.first())
            onSpotify()
            return page("<div class='ok'>Spotify is connected. You can put your phone away.</div><p><a href=/$key>Send a video to the TV</a></p>")
        }
        if (first(session) == guestKey) {
            return if (session.method == Method.POST && session.uri == "/$guestKey/photo") upload(session, photos::add) else page("<section><h2>Send photos to the TV</h2>${sender(guestKey)}</section>")
        }
        if (first(session) != key) {
            return page("<div class='bad'>Please scan the QR code on the TV again.</div>", Response.Status.FORBIDDEN)
        }
        if (session.method != Method.POST) return when (session.uri.substringAfterLast('/')) {
            "spotify" -> if (spotifyUrl() != null) toSpotify() else page(home(session))
            "youtube" -> if (youtube.configured && !youtube.loggedIn) {
                page("<section><h2>Connect YouTube</h2>${codeStep(currentCode() ?: startYouTubeLogin())}</section>")
            } else page(home(session))
            "album" -> if (google.configured && !google.loggedIn) {
                page("<section><h2>Google Photos</h2>${codeStep(startPhotosLogin(), "Then pick the albums to show.")}</section>")
            } else page(home(session))
            "photos" -> page(album())
            "guests" -> page("<p><a href=/$key>Back</a></p>" + guestCodes())
            else -> photos.find(session.uri.substringAfterLast('/'))?.let { newFixedLengthResponse(Response.Status.OK, "image/jpeg", it.inputStream(), it.length()) } ?: page(home(session))
        }

        if (session.uri.endsWith("/picture")) return upload(session, pub::photograph)
        if (session.uri.endsWith("/photo")) return upload(session, photos::add)
        val fields = fields(session)
        fun field(name: String) = fields[name]?.trim().orEmpty()

        var note = ""
        when (session.uri.substringAfterLast('/')) {
            "spotify" -> {
                if ("id" in fields) { // from the setup; the login button sends nothing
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
                if ("id" in fields) {
                    check(field("id").endsWith(".apps.googleusercontent.com")) { "A Google Client ID ends with .apps.googleusercontent.com" }
                    youtube.clientId = field("id")
                    if (field("secret").isNotEmpty()) youtube.clientSecret = field("secret")
                    check(youtube.configured) { "Please fill in the client secret too" }
                }
                check(youtube.configured) { "YouTube needs the one-time setup first" }
                return page(home(session, startYouTubeLogin()))
            }
            "search" -> {
                val videos = youtube.search(field("query").take(100).ifEmpty { error("Please write what to search for") })
                val rows = videos.joinToString("") { """<form method=post action=/$key/video><input type=hidden name=link value="${esc(it.id)}">
<button class=result><img src="${esc(it.thumbnail)}" alt=""><span>${esc(it.title)}<small>${esc(it.channel)} · ${esc(it.duration)}</small></span></button></form>""" }
                return page("<p><a href=/$key>Back</a></p><section><h2>${esc(field("query"))}</h2>${rows.ifEmpty { "<p>Nothing found.</p>" }}</section>")
            }
            "remove" -> {
                photos.remove(field("name"))
                return page(album())
            }
            "clear" -> {
                photos.clear()
                return page(album())
            }
            "names" -> {
                spotify.people.forEach { id -> fields["name_$id"]?.let { spotify.giveName(id, it) } }
                note = "The names are saved."
            }
            "wifi" -> {
                guests.writeWifi(field("name"), fields["password"].orEmpty())
                return page("<div class='ok'>${if (field("name").isEmpty()) "The code is removed." else "Saved. The code is under Guests on the TV."}</div><p><a href=/$key>Back</a></p>" + guestCodes())
            }
            "jam" -> {
                guests.writeJam(field("link"))
                return page("<div class='ok'>${if (field("link").isEmpty()) "The code is removed." else "Saved. The code is under Guests on the TV."}</div><p><a href=/$key>Back</a></p>" + guestCodes())
            }
            "menu" -> {
                pub.write(field("text"))
                note = "The bar menu is saved. Turn it on under Pub on the TV."
            }
            "untappd" -> {
                val places = pub.untappd.login(field("email"), field("token"))
                if (places.size > 1) return page("<section><h2>Which place?</h2>" + places.joinToString("") {
                    "<form method=post action=/$key/place><input type=hidden name=id value=${it.id}><button>${esc(it.name)}</button></form>"
                } + "</section>")
                pub.follow(places.first())
                note = "Untappd is connected."
            }
            "place" -> {
                pub.follow(pub.untappd.places().first { "${it.id}" == field("id") })
                note = "Untappd is connected."
            }
            "leave" -> {
                pub.leaveUntappd()
                note = "Untappd is disconnected."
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

    /** The phone has already made it a small JPEG. */
    private fun upload(session: IHTTPSession, keep: (ByteArray) -> Unit): Response = try {
        keep(body(session, 4_000_000))
        newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, "")
    } catch (e: Exception) {
        newFixedLengthResponse(Response.Status.BAD_REQUEST, "text/plain; charset=utf-8", (e as? IllegalStateException)?.message.orEmpty())
    }

    private fun body(session: IHTTPSession, most: Int): ByteArray {
        val length = session.headers["content-length"]?.toLongOrNull() ?: 0
        check(length in 0..most) { "That is too long" }
        return ByteArray(length.toInt()).also { DataInputStream(session.inputStream).readFully(it) }
    }

    /** The form that was sent. Not NanoHTTPD's own parser: that one also takes uploads, and writes them to files. */
    private fun fields(session: IHTTPSession): Map<String, String> {
        val body = body(session, 32_768).toString(Charsets.UTF_8)
        return body.split('&').filter { '=' in it }.associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
    }

    private fun toSpotify(): Response {
        val go = spotify.beginLogin("${localIp()}:$PAIR_PORT")
        return newFixedLengthResponse(Response.Status.REDIRECT_SEE_OTHER, MIME_HTML, "").apply { addHeader("Location", go) }
    }

    /** Makes the pictures small on the phone, one at a time. That also leaves out where they were taken. */
    private val shrink = """async function shrink(f){var b=await createImageBitmap(f),k=Math.min(1,1920/Math.max(b.width,b.height)),c=document.createElement('canvas');c.width=b.width*k;c.height=b.height*k;
var g=c.getContext('2d');g.fillStyle='#fff';g.fillRect(0,0,c.width,c.height);g.drawImage(b,0,0,c.width,c.height);b.close();return new Promise(function(r){c.toBlob(r,'image/jpeg',.88)})}"""

    private fun sender(key: String) = """<p>They are only sent to this TV, and stay there until somebody removes them. The place they were taken isn't sent.</p>
<label class=button>Choose photos<input type=file accept="image/*" multiple hidden id=photos></label><p id=photosSent></p>
<script nonce="$nonce">$shrink
document.getElementById('photos').onchange=async function(){var s=document.getElementById('photosSent'),all=Array.from(this.files),n=0,bad='';
for(var f of all){s.textContent='Sending '+(n+1)+' of '+all.length+'…';try{var a=await fetch('/$key/photo',{method:'POST',body:await shrink(f)});if(a.ok)n++;else bad=await a.text()}catch(e){bad='Some could not be read.'}}
s.textContent=(n?n+' on the TV. ':'')+bad;this.value=''}</script>"""

    /** What is saved is never shown here again, only on the TV. */
    private fun guestCodes() = """<section><h2>Wi-Fi for guests</h2>
<p>Guests scan a code on the TV to join. It holds the password, so rather use your guest network if you have one. It is only stored on the TV.</p>
<form method=post action=/$key/wifi><label>Name of the network<input name=name maxlength=32 required autocomplete=off autocapitalize=off></label>
<label>Password, empty if it has none<input name=password type=password maxlength=63 autocomplete=off></label><button>Save</button></form></section>
<section><h2>Spotify Jam</h2>
<p>Start a Jam in Spotify, pick Invite and then Share link, copy it, and paste it here. Each Jam has a new link, and the code goes away after a day.</p>
<form method=post action=/$key/jam><input name=link placeholder="Paste the link" required autocomplete=off><button>Show the code on the TV</button></form></section>"""

    /** Everything on the TV, to look through and clean up. */
    private fun album() = "<p><a href=/$key>Back</a></p><section><h2>Photos on the TV</h2>${sender(key)}</section>" + photos.all.let { all ->
        if (all.isEmpty()) "" else """<section><h2>${all.size} sent from phones</h2><div class=grid>${all.joinToString("") { """<form method=post action=/$key/remove><input type=hidden name=name value="${esc(it.id)}"><img loading=lazy src="/$key/${esc(it.id)}" alt=""><button>Remove</button></form>""" }}</div>
<details><summary>Remove all</summary><form method=post action=/$key/clear><button>Yes, remove all ${all.size}</button></form></details></section>"""
    }

    private fun codeStep(code: DeviceCode, then: String = "The TV continues by itself when you are done.") = """<p>Your code:</p><div class=code id=code>${esc(code.userCode)}</div>
<a class=button href="${esc(code.url)}" target=_blank rel=noreferrer id=copy>Copy the code and open Google</a>
<script nonce="$nonce">document.getElementById('copy').onclick=function(){getSelection().selectAllChildren(document.getElementById('code'));document.execCommand('copy')}</script>
<p>Paste the code there. $then</p>"""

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

${if (spotify.loggedIn && spotify.people.isNotEmpty()) """<section><details><summary>Who added the songs?</summary>
<p>Spotify only tells their IDs. Give them names here.</p><form method=post action=/$key/names>
${spotify.people.joinToString("") { """<label>${esc(it)}<input name="name_${esc(it)}" value="${esc(spotify.givenName(it))}" autocomplete=off></label>""" }}
<button>Save</button></form></details></section>""" else ""}
${if (BuildConfig.STORE) "" else """<section><h2>Search YouTube</h2>
<form method=post action=/$key/search><input name=query type=search placeholder="Rainy window, train ride, …" required autocomplete=off>
<button>Search</button></form></section>

<section><h2>Play a YouTube video</h2>
<form method=post action=/$key/video><input name=link placeholder="Paste a YouTube link" required autocomplete=off>
<button>Show on TV</button></form></section>"""}

<section><h2>Photos</h2><p>Your own slideshow on the TV.</p><a class=button href=/$key/photos>Photos from this phone</a>
${if (google.configured) "<h2 class=next>Google Photos ${badge(google.loggedIn)}</h2>" + if (google.loggedIn) "<p>Change the albums under Photos on the TV.</p>" else "<a class=button href=/$key/album>Log in and pick albums</a>" else ""}</section>

<section><h2>Guests</h2><p>Codes on the TV for your Wi-Fi and your Spotify Jam.</p><a class=button href=/$key/guests>Set up the codes</a></section>

<section><details><summary>Bar menu</summary>
<p>For pub mode on the TV. One drink on each line. <b># Beer</b> starts a section, a dash a description, and a number at the end is the price.</p>
<form method=post action=/$key/menu><textarea name=text rows=9 placeholder="# On tap&#10;Pale Ale - 4.7%, citrus 89&#10;Stout - 6.2% 95">${esc(pub.text)}</textarea>
<button>Save</button></form>
<p>Or a picture of it:</p><input type=file accept="image/*" id=photo><p id=sent></p>
<script nonce="$nonce">$shrink
document.getElementById('photo').onchange=async function(){var s=document.getElementById('sent');s.textContent='Sending…';try{
var j=await shrink(this.files[0]),a=await fetch('/$key/picture',{method:'POST',body:j});
s.textContent=a.ok?'The TV has the picture. Turn it on under Pub.':'The TV did not accept it.'}catch(e){s.textContent='That did not work. Try another picture.'}}</script>
<h2 class=next>Untappd for Business ${badge(pub.untappd.ready)}</h2>
${if (pub.untappd.ready) "<form method=post action=/$key/leave><button>Disconnect</button></form>" else """<p>Fetches your bar's own menu and check-ins. Needs their subscription. Use the <b>read only</b> key from <i>API Access Tokens</i>.</p>
<form method=post action=/$key/untappd><label>Email<input name=email type=email required autocomplete=off></label>
<label>Read only key<input name=token type=password required autocomplete=off></label><button>Connect</button></form>"""}</details></section>

${if (BuildConfig.STORE) "" else """<section><details><summary>${if (spotifyReady && youtube.configured) "Change the app IDs" else "One-time setup (optional)"}</summary>
<p>The IDs of your own Spotify and Google apps. The README explains how to get them, and how to build them into the app.</p>
<h2>Spotify</h2><form method=post action=/$key/spotify $target>
<label>Client ID<input name=id value="${esc(spotify.clientId)}" required autocomplete=off autocapitalize=off></label>
<label>Redirect address, the same as in your Spotify app<input name=redirect value="${esc(spotify.redirectUri)}"></label>
<button>Save and log in</button></form>
<h2 class=next>YouTube</h2><form method=post action=/$key/google>
<label>Client ID<input name=id value="${esc(youtube.clientId)}" required autocomplete=off autocapitalize=off></label>
<label>Client secret<input name=secret type=password placeholder="${if (youtube.clientSecret.isEmpty()) "" else "saved"}" autocomplete=off></label>
<button>Save and log in</button></form></details></section>"""}"""
    }

    private fun badge(on: Boolean) = if (on) "<small class=on>connected</small>" else "<small>not connected</small>"

    private fun page(body: String, status: Response.Status = Response.Status.OK) = newFixedLengthResponse(status, "text/html; charset=utf-8", """
<!doctype html><html lang=en><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1"><title>$APP</title>
<style>textarea{box-sizing:border-box;width:100%;padding:.8rem;border-radius:10px;border:1px solid #6b5145;background:#1b1210;color:inherit;font:16px/1.4 system-ui,sans-serif;margin-bottom:.7rem}body{background:#1b1210;color:#f6e9dc;font:17px/1.5 system-ui,sans-serif;max-width:32rem;margin:auto;padding:1rem}
h1{color:#ffa45c}h2{font-size:1.15rem;margin:0 0 .6rem}section{background:#2a1d18;border-radius:16px;padding:1.1rem;margin:1rem 0}
input{box-sizing:border-box;width:100%;padding:.8rem;margin:.3rem 0 .7rem;border-radius:10px;border:1px solid #6b5145;background:#1b1210;color:inherit;font-size:16px}
button,.button{display:block;box-sizing:border-box;width:100%;padding:.9rem;border:0;border-radius:999px;background:#ffa45c;color:#1b1210;font-size:1rem;font-weight:700;text-align:center;text-decoration:none}
.green{background:#1ed760}small{color:#c0a99b;font-weight:400}.on{color:#1ed760}.ok,.bad{padding:1rem;border-radius:12px;background:#1d3a25}.bad{background:#5a1f1a}
.code{font:700 2rem monospace;letter-spacing:.1em;text-align:center;margin:.5rem}.result{display:flex;gap:.8rem;align-items:center;text-align:left;border-radius:12px;padding:.5rem;margin:.5rem 0;background:#1b1210;color:inherit;font-weight:500}.result img{width:7.5rem;border-radius:8px}.result small{display:block}a{color:#ffa45c}.button{color:#1b1210}details{margin-top:.8rem}.next{margin-top:1.5rem}.grid{display:grid;grid-template-columns:1fr 1fr;gap:.7rem}.grid img{width:100%;aspect-ratio:4/3;object-fit:cover;border-radius:8px}.grid button{padding:.4rem;background:#6b5145;color:inherit}p{color:#d8c4b6}</style>
<h1>$APP</h1>$body</html>""".trimStart())

    companion object {
        private val APP = if (BuildConfig.STORE) "Ambience TV" else "Ambience for Spotify"
        private const val ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"

        private fun newKey() = SecureRandom().let { random -> (1..8).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("") }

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
