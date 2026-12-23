package io.github.huleboer.hearth

import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class BarPlace(val label: String, val side: Boolean, val between: Boolean) {
    OFF("Off", false, false), SIDE("On the side", true, false), BETWEEN("Between songs", false, true), BOTH("Both", true, true)
}
enum class BarSource(val label: String) { TEXT("Text"), PICTURE("Picture"), UNTAPPD("Untappd") }

data class BarItem(val name: String, val detail: String = "", val price: String = "")
data class BarSection(val title: String, val items: List<BarItem>)
data class Checkin(val id: Long, val who: String, val beer: String, val brewery: String)
data class BarPlaceOnUntappd(val id: Long, val name: String)

/** The bar's menu, as written or photographed on the phone page, and the login to Untappd for Business. */
class Pub(private val store: KeyValue, private val folder: File, val untappd: Untappd = Untappd(store), private val onChange: () -> Unit = {}) {
    val text get() = store.get("bar_text").orEmpty()
    val picture: File? get() = store.get("bar_picture")?.let { File(folder, it) }?.takeIf { it.isFile }
    val source get() = BarSource.entries.firstOrNull { it.name == store.get("bar_source") } ?: BarSource.TEXT
    /** What there is to choose from. */
    val sources get() = BarSource.entries.filter {
        when (it) { BarSource.TEXT -> text.isNotEmpty(); BarSource.PICTURE -> picture != null; BarSource.UNTAPPD -> untappd.ready }
    }

    fun choose(source: BarSource) { store.put("bar_source", source.name); onChange() }

    fun write(text: String) { store.put("bar_text", text.trim().ifEmpty { null }); choose(BarSource.TEXT) }

    fun photograph(jpeg: ByteArray) {
        check(isJpeg(jpeg)) { "That is not a picture" }
        // A new name each time, so that the old picture isn't shown from memory.
        val file = File(folder, "menu-${System.currentTimeMillis()}.jpg")
        file.outputStream().use { it.write(jpeg); it.fd.sync() }
        folder.listFiles { it: File -> it.name.startsWith("menu-") && it != file }?.forEach { it.delete() }
        store.put("bar_picture", file.name)
        choose(BarSource.PICTURE)
    }

    fun follow(place: BarPlaceOnUntappd) { untappd.place = place.id; choose(BarSource.UNTAPPD) }
    fun leaveUntappd() { untappd.logout(); if (source == BarSource.UNTAPPD) choose(BarSource.TEXT) else onChange() }

    companion object {
        private val PRICE = Regex("""^(.*?\S)(?:\s*[.…]{2,}\s*|\s+)((?:kr\.?|[$€£])?\s?\d+(?:[.,]\d{1,2})?(?:,-|\s?(?:kr\.?|[$€£]))?)$""", RegexOption.IGNORE_CASE)

        /** A line for each drink. `# Beer` or `Beer:` starts a section, ` - ` a description, and a number at the end is the price. */
        fun parse(text: String): List<BarSection> {
            val sections = mutableListOf(BarSection("", emptyList()))
            text.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { line ->
                if (line.startsWith("#") || line.endsWith(":")) sections += BarSection(line.trim('#', ':', ' '), emptyList())
                else {
                    val priced = PRICE.matchEntire(line)
                    val words = priced?.groupValues?.get(1) ?: line
                    val item = BarItem(words.substringBefore(" - ").trim(), words.substringAfter(" - ", "").trim(), priced?.groupValues?.get(2).orEmpty())
                    sections[sections.lastIndex] = sections.last().let { it.copy(items = it.items + item) }
                }
            }
            return sections.filter { it.items.isNotEmpty() }
        }

        const val TITLE = 30
        fun height(item: BarItem) = if (item.detail.isEmpty()) 25 else 41

        /** Splits the menu into pages of at most [height] dp. A section that goes on gets its title again. */
        fun pages(menu: List<BarSection>, height: Int): List<List<BarSection>> {
            val pages = mutableListOf(mutableListOf<BarSection>())
            var left = height
            for (section in menu) {
                val title = if (section.title.isEmpty()) 0 else TITLE
                var fresh = true
                for (item in section.items) {
                    val needed = height(item) + if (fresh) title else 0
                    if (needed > left && pages.last().isNotEmpty()) { pages += mutableListOf<BarSection>(); left = height; fresh = true }
                    val page = pages.last()
                    if (fresh) { page += BarSection(section.title, listOf(item)); left -= title }
                    else page[page.lastIndex] = page.last().let { it.copy(items = it.items + item) }
                    left -= height(item)
                    fresh = false
                }
            }
            return pages.filter { it.isNotEmpty() }
        }
    }
}

/**
 * The bar's own menu and the check-ins there, from Untappd for Business. It needs that subscription, and a read-only key is enough.
 * Untappd's ordinary API doesn't have menus.
 */
class Untappd(private val store: KeyValue, private val client: OkHttpClient = http, private val api: String = "https://business.untappd.com") {
    val connected get() = store.get("untappd_token") != null
    val ready get() = connected && store.get("untappd_place") != null
    var place: Long
        get() = store.get("untappd_place")?.toLongOrNull() ?: 0
        set(value) = store.put("untappd_place", "$value")

    /** Only keeps the key if it works. Returns the places it is for. */
    fun login(email: String, token: String): List<BarPlaceOnUntappd> {
        val found = list("locations", Credentials.basic(email, token)).map { BarPlaceOnUntappd(it.getLong("id"), it.text("name")) }
        check(found.isNotEmpty()) { "Untappd knows no place for this key" }
        store.put("untappd_place", null)
        store.put("untappd_email", email)
        store.put("untappd_token", token)
        return found
    }

    fun places() = list("locations").map { BarPlaceOnUntappd(it.getLong("id"), it.text("name")) }
    fun logout() = listOf("untappd_token", "untappd_email", "untappd_place").forEach { store.put(it, null) }

    fun menu(): List<BarSection> = list("locations/$place/menus", name = "menus")
        .filter { !it.optBoolean("unpublished") && !it.optBoolean("draft") }.sortedBy { it.optInt("position") }.take(5)
        .flatMap { read("menus/${it.getLong("id")}?full=true").getJSONObject("menu").all("sections") }
        .filter { it.optBoolean("public", true) }
        .map { section -> BarSection(section.text("name"), section.all("items").sortedBy { it.optInt("position") }.map(::drink)) }
        .filter { it.items.isNotEmpty() }

    /** The newest first. Only a first name and an initial, since anyone in the bar can see them. Comments are left out for the same reason. */
    fun checkins(): List<Checkin> = list("locations/$place/checkins", name = "checkins").mapNotNull {
        val beer = it.optJSONObject("beer") ?: return@mapNotNull null
        val user = it.optJSONObject("user")
        val who = listOf(user?.text("first_name").orEmpty().trim(), user?.text("last_name").orEmpty().trim().take(1).let { i -> if (i.isEmpty()) "" else "$i." })
        Checkin(it.getLong("id"), who.filter(String::isNotEmpty).joinToString(" ").ifEmpty { "Someone" }.take(40), beer.text("name"), beer.text("brewery"))
    }.sortedByDescending { it.id }

    private fun drink(item: JSONObject): BarItem {
        val strength = item.text("abv").toDoubleOrNull()?.takeIf { it > 0 }?.let { "%.1f%%".format(java.util.Locale.ROOT, it) }.orEmpty()
        val price = item.all("containers").sortedBy { it.optInt("position") }.firstNotNullOfOrNull { it.text("price").ifEmpty { null } }.orEmpty()
        return BarItem(item.text("name"), listOf(item.text("brewery"), item.text("style"), strength).filter { it.isNotEmpty() }.joinToString(" · "), price.removeSuffix(".00"))
    }

    private fun read(path: String, login: String = Credentials.basic(store.get("untappd_email").orEmpty(), store.get("untappd_token").orEmpty())): JSONObject = try {
        client.json(Request.Builder().url("$api/api/v1/$path".toHttpUrl()).header("Authorization", login).build())
            ?: throw ApiException(204, "", "Untappd sent an empty answer")
    } catch (e: ApiException) {
        throw if (e.code == 401) ApiException(401, e.error, "Untappd doesn't accept this email and key") else e
    }

    private fun list(path: String, login: String? = null, name: String = path) = (if (login == null) read(path) else read(path, login)).all(name)

    private companion object {
        fun JSONObject.text(key: String) = if (isNull(key)) "" else optString(key)
        fun JSONObject.all(key: String) = (optJSONArray(key) ?: JSONArray()).let { array -> (0 until array.length()).mapNotNull { array.optJSONObject(it) } }
    }
}
