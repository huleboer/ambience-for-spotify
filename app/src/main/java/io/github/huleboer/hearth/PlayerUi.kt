package io.github.huleboer.hearth

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/** Keeps the right video on in the YouTube app below this screen: in step with the song, or in a loop. */
@Composable
internal fun BelowIsYouTube(model: AppModel, onPlaying: (Boolean) -> Unit) {
    val activity = LocalActivity.current ?: return
    val app = model.youtubeApp
    LaunchedEffect(model.volume == 0, model.running) { app.mute(model.running && model.volume == 0) }
    LaunchedEffect(model.opened) {
        var on: String? = null
        var resting = false
        var lag = .6 // how long a jump takes, learned along the way
        var jumped = 0L
        var links: Double? = null // when the links to other videos come up
        fun wanted() = (model.clip?.video ?: model.video).id
        fun song() = model.clipStart?.let { model.clip?.at((System.currentTimeMillis() - it) / 1000.0) }
        /** Waits, but not longer than until something else is wanted. Then it is false. */
        suspend fun stays(id: String, ms: Long) = withTimeoutOrNull(ms) { snapshotFlow { wanted() }.first { it != id } } == null

        while (true) {
            val id = wanted()
            if (id != on) {
                // Each change takes a few seconds in the YouTube app, so not for a video that is about to be replaced.
                if (!stays(id, if (model.clip != null) 300 else if (on == null && model.musicVideos) 7_000 else 1_500)) continue
                if (model.videoRests) { snapshotFlow { model.videoRests && wanted() == id }.first { !it }; continue }
                onPlaying(false)
                app.show(activity, id, song()?.plus(3)?.toInt() ?: 0)
                on = id
                resting = false
                jumped = 0
                // The YouTube app covers this screen, and then it comes back.
                withTimeoutOrNull(12_000) { snapshotFlow { model.running }.first { !it } }
                withTimeoutOrNull(5_000) { snapshotFlow { model.running }.first { it } }
                val asked = async(Dispatchers.IO) { runCatching { model.youtube.linksAt(id) ?: Double.MAX_VALUE }.getOrNull() }
                delay(1_500)
                model.linksUp = false
                onPlaying(true)
                links = withTimeoutOrNull(10_000) { asked.await() }
            }
            if (!stays(id, 1_000)) continue
            if (model.videoRests != resting) { resting = !resting; if (resting) app.pause() else app.play() }
            val now = if (resting) null else app.now()
            if (now == null) continue
            val time = System.currentTimeMillis()
            val last = links ?: (now.length - 20) // the most YouTube allows
            if (model.clip == null) {
                // Before its end, so that the app doesn't go on to another video.
                if (now.length > 60 && now.at > minOf(last - 2, now.length - 4) && time - jumped > 5_000) { jumped = time; app.seek(0.0) }
                continue
            }
            if (now.length > 60 && now.at > last - 1.5) model.linksUp = true
            val target = song() ?: continue
            if (now.length > 10 && target > now.length - 3) { model.clipEnded(); continue }
            val off = target - now.at
            if (BuildConfig.DEBUG) android.util.Log.d("hearth", "off %.2f lag %.2f".format(java.util.Locale.ROOT, off, lag))
            // Each jump makes the picture stop for a moment, so not for a trifle.
            if (now.playing && abs(off) > .7 && time - jumped > 7_000) {
                if (jumped > 0 && abs(off) < 4) lag = (lag + off * .7).coerceIn(0.0, 4.0)
                jumped = time
                app.seek(target + lag)
            }
        }
    }
}

@Composable
internal fun PlayerSettings(model: AppModel, onChange: (Player) -> Unit) = Column(Modifier.padding(horizontal = 48.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
    val current = if (model.over) Player.YOUTUBE else Player.BUILT_IN
    val installed = remember { model.youtubeApp.installed }
    Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
        Column {
            Setting("Player") {
                Player.entries.filter { it == Player.BUILT_IN || !model.phone && installed }.forEach { Choice(it.label, current == it, help = it.help, points = it.points) { if (it != current) onChange(it) } }
            }
        }
        Column {
            Setting("Music videos") {
                Choice("Off", !model.musicVideos, help = "Your own video or photos stay on, whatever plays.") { model.chooseMusicVideos(false) }
                Choice("On", model.musicVideos, help = "A song with an official video on YouTube shows that, in step with the song. Otherwise your own video or photos are back. Searches YouTube for each song.") { model.chooseMusicVideos(true) }
            }
        }
        if (model.over) Column {
            Setting("Sound from the video") {
                Choice("Off", model.sound == Sound.OFF, help = "Silences this TV box while the app is on screen. Play the music on another device.") { model.choose(Sound.OFF) }
                Choice("On", model.sound != Sound.OFF, help = "The video is as loud as the TV is set to. Silent during music videos, and while Spotify plays on this device.") { model.choose(Sound.FULL) }
            }
        }
    }
    if (!model.over) Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
        Column { Setting("Sound from the video") { Sound.entries.forEach { Choice(it.label, model.sound == it, help = it.help) { model.choose(it) } } } }
        Column { Setting("Video quality") { Quality.entries.forEach { Choice(it.label, model.quality == it, help = it.help) { model.choose(it) } } } }
    }
    val hint = when {
        model.soundWaits -> "The video is silent while Spotify plays on this device."
        model.over && !model.musicAccess -> "Give this app notification access, so that it can loop and wind the video in the YouTube app. See the README."
        model.musicVideos && model.nowPlaying?.isPlaying == true && model.clip == null -> "No music video found for this song, so your own video is on."
        else -> null
    }
    hint?.let { Text(it, color = Ember, fontSize = 14.sp) }
}

private val Player.help get() = if (this == Player.BUILT_IN) "Best for most TVs and for small devices." else "Best picture. For a powerful box such as the NVIDIA Shield."
private val Player.points get() = if (this == Player.BUILT_IN) listOf(
    "+  Needs only this app and the least memory", "+  Music videos keep closely in step with the song", "+  You choose the quality and the volume",
    "–  At most 1080p on most TV boxes, also from a 4K video, and no upscaling by the TV box",
) else listOf(
    "+  Real 4K, and AI upscaling where the box has it", "+  Also plays videos that may only be shown by YouTube, and uses the account you have there",
    "–  Two apps at once need more memory, and music videos are a little less in step", "–  Turning the video's sound off silences the whole TV box, so play the music on another device",
)
