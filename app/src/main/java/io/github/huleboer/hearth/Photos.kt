package io.github.huleboer.hearth

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class PhotoShow(val label: String) { OFF("Off"), ALWAYS("All the time"), NO_VIDEO("When there is no music video"), BETWEEN("Between songs") }

/** Either a [file] on this device or an address at Google, which needs the login's [token]. */
data class Photo(val id: String, val file: File? = null, val url: String? = null, val token: String? = null)

fun isJpeg(bytes: ByteArray) = bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()

/** The photos that phones have sent. They stay on this device until somebody removes them. */
class OwnPhotos(private val folder: File, private val onChange: (new: Photo?) -> Unit = {}) {
    /** The newest first. */
    val all: List<Photo> get() = folder.listFiles().orEmpty().filter { NAME.matches(it.name) }.sortedByDescending { it.name }.map { Photo(it.name, it) }

    /** One at a time, so that the limits hold when several phones send at once. */
    @Synchronized
    fun add(jpeg: ByteArray) {
        check(isJpeg(jpeg)) { "That is not a picture" }
        val there = folder.listFiles().orEmpty()
        check(there.size < MOST && there.sumOf { it.length() } < MOST_BYTES) { "The TV is full of photos. Remove some first" }
        folder.mkdirs()
        var time = System.currentTimeMillis()
        while (File(folder, "photo-$time.jpg").exists()) time++
        val half = File(folder, "photo-$time.part")
        half.outputStream().use { it.write(jpeg); it.fd.sync() }
        val file = File(folder, "photo-$time.jpg")
        check(half.renameTo(file)) { "The photo could not be saved" }
        onChange(Photo(file.name, file))
    }

    fun find(name: String): File? = if (NAME.matches(name)) File(folder, name).takeIf { it.isFile } else null
    fun remove(name: String) { find(name)?.delete(); onChange(null) }
    fun clear() { folder.listFiles()?.forEach { it.delete() }; onChange(null) }

    companion object {
        private val NAME = Regex("photo-\\d{1,19}\\.jpg")
        const val MOST = 300
        const val MOST_BYTES = 200_000_000L
    }
}

/**
 * Albums from Google Photos, through Google's Ambient API, which is made for slideshows on TVs. You pick the albums in Google Photos
 * itself, and this app only ever sees those.
 */
class GooglePhotos(
    private val store: KeyValue,
    private val client: OkHttpClient = http,
    oauth: String = "https://oauth2.googleapis.com",
    private val api: String = "https://photosambient.googleapis.com/v1",
) : GoogleLogin(store, client, oauth, "Google Photos", "photos_refresh", "https://www.googleapis.com/auth/photosambient.mediaitems") {

    /** This TV, as it is listed in the user's Google Photos. */
    data class Screen(val settings: String?, val ready: Boolean, val pollSec: Long, val albums: List<Pair<String, String>>)

    /** With the same ID in the login and in [create], Google goes straight on from the login to the choice of albums. */
    override fun beginLogin(): DeviceCode {
        val request = UUID.randomUUID().toString()
        store.put("photos_request", request)
        store.put("photos_screen", null)
        return beginLogin(JSONObject().put("requestId", request).put("displayName", NAME).toString())
    }

    fun screen(): Screen = read(try {
        store.get("photos_screen")?.let { call("devices/$it") } ?: create()
    } catch (e: ApiException) {
        // Removed in Google Photos, so it has to be listed again.
        if (e.code != 404) throw e
        store.put("photos_screen", null)
        store.put("photos_request", null)
        create()
    })

    private fun create(): JSONObject {
        fun with(request: String) = call("devices?requestId=$request", "POST", JSONObject().put("displayName", NAME).toString())
        val made = try {
            with(store.get("photos_request") ?: UUID.randomUUID().toString())
        } catch (e: ApiException) {
            // The answer to an earlier try got lost.
            if (e.code != 409) throw e
            with(UUID.randomUUID().toString())
        }
        store.put("photos_screen", made.getString("id"))
        return made
    }

    private fun read(json: JSONObject) = Screen(
        json.optString("settingsUri").takeIf { it.toHttpUrlOrNull()?.run { isHttps && (host == "google.com" || host.endsWith(".google.com") || host == "photos.app.goo.gl") } == true },
        json.optBoolean("mediaSourcesSet"),
        json.optJSONObject("pollingConfig")?.optString("pollInterval")?.removeSuffix("s")?.toDoubleOrNull()?.toLong()?.coerceIn(3, 600) ?: 5,
        json.optJSONArray("mediaSources")?.let { array -> (0 until array.length()).map { array.getJSONObject(it) }.map { it.getString("id") to it.optString("displayName") } }.orEmpty(),
    )

    /** Google allows 240 requests a day, so at most [PAGES] at a time. The addresses work for an hour. */
    fun photos(screen: Screen): List<Photo> {
        val found = LinkedHashMap<String, Photo>()
        fun page(source: String?, next: String?): String? {
            val url = "$api/mediaItems".toHttpUrl().newBuilder().addQueryParameter("deviceId", store.get("photos_screen")).addQueryParameter("pageSize", "100")
            source?.let { url.addQueryParameter("mediaSourceId", it) }
            next?.let { url.addQueryParameter("pageToken", it) }
            val json = call(url.build().toString())
            val items = json.optJSONArray("mediaItems")
            for (i in 0 until (items?.length() ?: 0)) {
                val item = items!!.getJSONObject(i)
                val base = item.optJSONObject("mediaFile")?.optString("baseUrl").orEmpty()
                // The login's token goes with the request, so only to Google.
                if (base.toHttpUrlOrNull()?.run { isHttps && host.endsWith(".googleusercontent.com") } != true) continue
                found[item.getString("id")] = Photo(item.getString("id"), url = "$base=w1920-h1080", token = validToken())
            }
            return json.optString("nextPageToken").ifEmpty { null }
        }
        // "highlights" is Google's own choice of photos, and can't be asked for by name.
        var open: List<Pair<String?, String?>> = screen.albums.filter { it.first != "highlights" }.map { it.first to null }
        if (open.size < screen.albums.size || open.isEmpty()) open = listOf(null to null) + open
        var left = PAGES
        while (open.isNotEmpty() && left > 0) {
            // A page from each album first, then the second page of each.
            open = open.take(left).also { left -= it.size }.mapNotNull { (album, next) -> page(album, next)?.takeIf { it != next && album != null }?.let { album to it } }
        }
        return found.values.toList()
    }

    /** Also takes this TV off the list in Google Photos. */
    override fun logout() {
        runCatching { store.get("photos_screen")?.let { call("devices/$it", "DELETE") } }
        runCatching { store.get("photos_refresh")?.let { post("revoke", "token" to it) } }
        store.put("photos_screen", null)
        store.put("photos_request", null)
        super.logout()
    }

    private fun call(path: String, method: String = "GET", body: String? = null): JSONObject =
        client.json(Request.Builder().url(if ("://" in path) path else "$api/$path").header("Authorization", "Bearer ${validToken()}")
            .method(method, body?.toRequestBody("application/json".toMediaType())).build()) ?: JSONObject()

    companion object {
        const val PAGES = 6
        private const val NAME = "Ambience for Spotify"
    }
}

/** The photos in the order they are shown. */
data class Deck(val photos: List<Photo> = emptyList(), val at: Int = 0) {
    val now get() = photos.getOrNull(at)
    val next get() = if (photos.size > 1) photos[(at + 1) % photos.size] else null
    fun turn(by: Int) = if (photos.isEmpty()) this else copy(at = (at + by).mod(photos.size))
    fun without(photo: Photo): Deck {
        val index = photos.indexOfFirst { it.id == photo.id }
        if (index < 0) return this
        val rest = photos - photos[index]
        return Deck(rest, (if (index < at) at - 1 else at).let { if (it < rest.size) it else 0 })
    }

    /** A photo that somebody just sent comes right after the one on screen. */
    fun soon(photo: Photo) = if (photos.isEmpty()) Deck(listOf(photo)) else copy(photos = photos.take(at + 1) + photo + photos.drop(at + 1))

    /** New photos, shuffled. The one on screen stays. */
    fun with(all: List<Photo>): Deck {
        val on = all.firstOrNull { it.id == now?.id }
        return Deck(listOfNotNull(on) + (all - setOfNotNull(on)).shuffled())
    }
}
