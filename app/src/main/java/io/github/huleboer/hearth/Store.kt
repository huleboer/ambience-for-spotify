package io.github.huleboer.hearth

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Small key/value contract so the API clients can be tested without Android. */
interface KeyValue {
    fun get(key: String): String?
    fun put(key: String, value: String?)
}

class PrefsKeyValue(private val prefs: SharedPreferences) : KeyValue {
    override fun get(key: String): String? = prefs.getString(key, null)
    override fun put(key: String, value: String?) = prefs.edit().putString(key, value).apply()
}

data class Video(val id: String, val title: String, val channel: String = "", val duration: String = "") {
    val thumbnail get() = "https://i.ytimg.com/vi/$id/hqdefault.jpg"

    fun toJson(): JSONObject = JSONObject().put("id", id).put("title", title).put("channel", channel).put("duration", duration)

    companion object {
        fun listToJson(videos: List<Video>) = JSONArray(videos.map { it.toJson() }).toString()
        fun listFromJson(json: String?): List<Video> = runCatching {
            val array = JSONArray(json ?: "[]")
            (0 until array.length()).map { array.getJSONObject(it) }.map {
                Video(it.getString("id"), it.getString("title"), it.optString("channel"), it.optString("duration"))
            }
        }.getOrDefault(emptyList())
    }
}

val PRESETS = listOf(
    Video("cdKop6aixVE", "Fireplace 10 Hours (4K)", "Fireplace 10 Hours", "10:00:05"),
    Video("gQ-cY4KEtpY", "Christmas Fireplace Ambience 4K", "Wood Crackling", "10:17:41"),
    Video("qeWLeTQAjzU", "Cozy Fireplace 4K HDR", "Aura Video Art", "3:00:00"),
    Video("9HZKswuHXD8", "Christmas Night, Falling Snow", "Cozy Fireplace Dreams", "3:00:00"),
    Video("8KrLtLr-Gy8", "Campfire by the River 4K", "FOX NATURE", "3:00:00"),
    Video("JPLIFfltJcM", "Cosy Cotswolds Christmas", "Unwinding Stories", "2:00:00"),
    Video("g6Ye4xwXyAw", "Cozy Fireplace 4K, 12 Hours", "FOBOS PLANET", "11:54:56"),
    Video("L_LUpnjgPso", "Fireplace Ambience", "Fireplace Atmosphere", "10:01:25"),
)
