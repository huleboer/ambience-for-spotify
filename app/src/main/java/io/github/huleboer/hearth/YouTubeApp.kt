package io.github.huleboer.hearth

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock

enum class Player(val label: String) { BUILT_IN("Built in"), YOUTUBE("YouTube app") }

/**
 * The same screen, but see-through and on top of the TV's own YouTube app. That app draws its video in a layer of its own, in
 * the TV's full resolution, where devices like the Shield can also upscale it. A web page inside an app can't do that.
 */
class OverYouTube : MainActivity()

/**
 * An invisible screen that opens a video in the YouTube app. That app comes to the front a few seconds later, on top of everything.
 * Android only lets a covered app come back right after one of its screens has closed, which is what this one does then.
 */
class Opener : Activity() {
    private var left = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra("id").orEmpty()
        if (savedInstanceState != null || !YouTube.ID.matches(id)) return finish()
        val video = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$id&t=${intent.getIntExtra("at", 0)}s")).setPackage(YouTubeApp.PACKAGE)
        try {
            startActivity(video.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION))
        } catch (_: ActivityNotFoundException) {
            return finish()
        }
        // Should the YouTube app not come, this must not stay in the way of the remote.
        window.decorView.postDelayed(::finish, 15_000)
    }

    /** Only for Home, thanks to the flag above. */
    override fun onUserLeaveHint() { left = true }

    override fun onStop() {
        super.onStop()
        if (isFinishing) return
        finish()
        if (!left) startActivity(Intent(this, OverYouTube::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** Shows videos in the YouTube app on this TV, and follows them. Following needs the same access as [DeviceMusic]. */
class YouTubeApp(private val context: Context) {
    private val sessions = context.getSystemService(MediaSessionManager::class.java)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val prefs = context.getSharedPreferences("youtube_app", Context.MODE_PRIVATE)
    private var muted = false

    init {
        // Android may stop this app without a word. Then the TV is still silent, and nobody would know why.
        if (prefs.getBoolean("muted", false)) { muted = true; mute(false) }
    }

    val installed get() = context.packageManager.getLeanbackLaunchIntentForPackage(PACKAGE) != null

    /** Starts the video, and puts [activity] back on top of it. */
    fun show(activity: Activity, id: String, seconds: Int) = activity.startActivity(Intent(activity, Opener::class.java).putExtra("id", id).putExtra("at", seconds))

    private fun session(): MediaController? = try {
        sessions.getActiveSessions(ComponentName(context, MusicAccess::class.java)).firstOrNull { it.packageName == PACKAGE }
    } catch (_: SecurityException) {
        null
    }

    data class Now(val at: Double, val length: Double, val playing: Boolean)

    /** Where the video is, in seconds, or null while that is unknown. */
    fun now(): Now? {
        val session = session() ?: return null
        val state = session.playbackState ?: return null
        val playing = state.state == PlaybackState.STATE_PLAYING
        val since = if (playing && state.lastPositionUpdateTime > 0) (SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed else 0f
        return Now((state.position + since) / 1000.0, (session.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0) / 1000.0, playing)
    }

    private var target: Double? = null
    private var windAt = 0L

    /** Several quick presses add up. */
    fun wind(by: Int, onSeek: (Int, Int) -> Unit) {
        val now = now()?.takeIf { it.length > 0 } ?: return
        val time = SystemClock.elapsedRealtime()
        val to = ((target?.takeIf { time - windAt < 1_500 } ?: now.at) + by).coerceIn(0.0, now.length - 5)
        target = to
        windAt = time
        onSeek(to.toInt(), now.length.toInt())
        seek(to)
    }

    fun seek(seconds: Double) { session()?.transportControls?.seekTo((seconds * 1000).toLong().coerceAtLeast(0)) }
    fun play() { session()?.transportControls?.play() }
    fun pause() { session()?.transportControls?.pause() }

    /** The app has no volume of its own to set, so this silences what the TV itself plays. Always undone when the screen is left. */
    fun mute(on: Boolean) {
        if (on == muted) return
        muted = on
        prefs.edit().putBoolean("muted", on).commit()
        runCatching { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (on) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE, 0) }
    }

    companion object {
        const val PACKAGE = "com.google.android.youtube.tv"
    }
}
