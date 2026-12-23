package io.github.huleboer.hearth

import android.content.SharedPreferences
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

/** Small key/value contract so the API clients can be tested without Android. */
interface KeyValue {
    fun get(key: String): String?
    fun put(key: String, value: String?)
}

class PrefsKeyValue(private val prefs: SharedPreferences) : KeyValue {
    override fun get(key: String): String? = prefs.getString(key, null)
    /** What comes from the phone page is on disk before the phone hears that it is saved, in case the TV is switched off right then. */
    override fun put(key: String, value: String?) {
        val change = prefs.edit().putString(key, value)
        if (Looper.myLooper() == Looper.getMainLooper()) change.apply() else change.commit()
    }
}

/** Answers with [defaults] for what hasn't been saved. */
class WithDefaults(private val store: KeyValue, defaults: Map<String, String>) : KeyValue by store {
    private val defaults = defaults.filterValues { it.isNotEmpty() }
    override fun get(key: String): String? = store.get(key) ?: defaults[key]
}

/** [verified] is whether YouTube has confirmed who the channel belongs to, such as an artist or a record company. Only known right after a search. */
data class Video(val id: String, val title: String, val channel: String = "", val duration: String = "", val verified: Boolean = false) {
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

/** The ready-made videos, a row for each kind. */
val SCENES = listOf(
    "Fireplaces" to listOf(
        Video("cdKop6aixVE", "Fireplace 10 Hours (4K)", "Fireplace 10 Hours", "10:00:05"),
        Video("HFOe1cjLzz8", "Whisky by the Fire, 10 Hours", "Nick Offerman", "10:32:45"),
        Video("qeWLeTQAjzU", "Cozy Fireplace 4K HDR", "Aura Video Art", "3:00:00"),
        Video("8KrLtLr-Gy8", "Campfire by the River 4K", "FOX NATURE", "3:00:00"),
        Video("g6Ye4xwXyAw", "Cozy Fireplace 4K, 12 Hours", "FOBOS PLANET", "11:54:56"),
        Video("L_LUpnjgPso", "Fireplace Ambience", "Fireplace Atmosphere", "10:01:25"),
    ),
    "Christmas" to listOf(
        Video("gQ-cY4KEtpY", "Christmas Fireplace Ambience 4K", "Wood Crackling", "10:17:41"),
        Video("9HZKswuHXD8", "Christmas Night, Falling Snow", "Cozy Fireplace Dreams", "3:00:00"),
        Video("JPLIFfltJcM", "Cosy Cotswolds Christmas", "Unwinding Stories", "2:00:00"),
        Video("w00ZW-h40xg", "Victorian Christmas Village", "Dreamscape Ambient", "10:00:00"),
        Video("JEYv04RnbSM", "Christmas Tree in the Forest", "nicebackgrounds", "2:00:00"),
        Video("5nKjxhvpykI", "Gingerbread Village", "Dreamlife Backgrounds", "1:00:00"),
        Video("6imqqoYrxEE", "Cozy Christmas Village", "The Grigoratosphere", "8:00:00"),
    ),
    "Winter" to listOf(
        Video("yj8Wx8QQ2yA", "Snowfall in the Forest", "WORLD OF COLORS", "2:00:22"),
        Video("OM4YoZBWq0o", "Snowy Trees", "Aerial Earth", "10:04:25"),
        Video("xSqxgBuN4ac", "Winter Forest 4K", "Relaxation Film", "3:03:55"),
        Video("vOKllABPt38", "Snowy Forest from Above", "Pine Zone", "3:00:11"),
        Video("QHtiYpC34A0", "Snowfall and Lanterns", "Dream Vision", "1:00:02"),
        Video("QBkYTxHbvnE", "Cabin on a Snowy Night", "VIAIMS", "2:00:00"),
    ),
    "Beach" to listOf(
        Video("nJKcstqqaQw", "Palm Trees and Blue Sea", "Nature Zilla", "10:10:41"),
        Video("ZTN6HekxswM", "Tropical Beach", "Relaxation Windows 4K Nature", "10:00:57"),
        Video("N-fxuoSb-3M", "Tropical Beach Sunset", "Relaxation Windows 4K Nature", "10:01:47"),
        Video("IJryYKxjKqk", "Deserted Beach", "Relaxation Windows 4K Nature", "10:00:07"),
        Video("pL_bnpVPAoo", "Beach with a Pier", "Relaxation Windows 4K Nature", "10:00:35"),
        Video("dh4KtUdVuYc", "Gentle Waves at Sunset", "Aerial Earth", "10:10:21"),
    ),
    "Forest and waterfalls" to listOf(
        Video("c7cTf3IzxkI", "Waterfall in Japan", "Nature Zilla", "10:06:06"),
        Video("6yx8R687ya8", "Tropical Forest Stream", "Nature Zilla", "10:05:46"),
        Video("wX2L28WZwHo", "Forest Waterfall", "Cat Trumpet", "8:00:23"),
        Video("ltrrliwgTLI", "Mountain River", "FOBOS PLANET", "3:03:32"),
    ),
    "Northern lights" to listOf(
        Video("g4XVFIRcfa0", "Real Northern Lights", "Timo Oksanen Productions", "6:04:49"),
        Video("jkNm2Vc2Luo", "Northern Lights Night", "RelaxSceneTV", "11:11:53"),
        Video("miqbNFmbN2Q", "Aurora Borealis 4K", "Relaxing Music Source", "3:00:25"),
    ),
    "Space" to listOf(
        Video("NyGg9PI6VB4", "Earth from the Window", "UncleUnivers", "10:00:00"),
        Video("lStcOxw3n7E", "Lost in Space", "Surrealism", "12:00:00"),
        Video("cWGDYeoFYzI", "Planets and Galaxies", "SMARTGUY", "2:07:08"),
        Video("g_z2-4gxU4o", "Silent Cosmos", "Relaxing Screensavers", "4:00:00"),
        Video("gHy5o3GjDow", "Star Travel", "Relaxing Screensavers", "2:00:00"),
    ),
    "Aquarium" to listOf(
        Video("NccwPo4NWVA", "Coral Reef, 12 Hours", "ASMRService", "12:00:00"),
        Video("HqJvPp8Zgmk", "Coral Reef, 8 Hours", "ASMRService", "8:00:00"),
        Video("zQ8caaUxIvY", "Tropical Fish", "Above Relaxation", "10:02:16"),
        Video("ppeWG-oiJkg", "Aquarium 4K HDR", "Balu", "1:56:18"),
    ),
    "Halloween" to listOf(
        Video("jIqtaJu6bmE", "Haunted Mansion", "Hernes Oak", "3:03:55"),
        Video("jBfEJZpkEOs", "Haunted Village in the Rain", "Ambient Renders", "8:00:00"),
        Video("-xep_T_LX80", "Haunted House and Pumpkins", "CozyFlameTV", "1:02:14"),
        Video("qiujwPBjHlI", "Vintage Halloween", "88 Prints", "2:00:00"),
        Video("pdVEyZl_k80", "Village under the Moon", "San Junipero", "1:00:00"),
        Video("jzqcbehEqk8", "Jack-o'-Lanterns", "Ethereal Backdrops", "0:30:08"),
    ),
    "Satanic" to listOf(
        Video("8F00jb7X7PI", "Summoning Lucifer", "Prophetikat", "1:00:00"),
        Video("KX2nR54_m-k", "The Gates of Hell", "COZY CORNER AMBiENT", "1:00:00"),
        Video("SdCU27bfe50", "Crimson Cathedral", "Mythera Ambience", "0:43:17"),
        Video("66xDADlzMCc", "Hell Fire", "CozyFlameTV", "2:52:37"),
        Video("8PW22-okBuY", "Hell", "The Ambient Timer", "1:00:08"),
        Video("pdDJdfeY_xQ", "Evil Fortress", "Michael Ghelfi Studios", "1:00:01"),
    ),
)
val PRESETS = SCENES.flatMap { it.second }
