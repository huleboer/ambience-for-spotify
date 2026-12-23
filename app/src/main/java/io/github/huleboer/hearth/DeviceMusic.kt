package io.github.huleboer.hearth

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import kotlin.math.abs

/**
 * Deliberately empty: it reads no notifications. Android only tells apps with notification access what other
 * apps are playing, and that access is given to a service like this one.
 */
class MusicAccess : NotificationListenerService()

/** What the Spotify app on this TV is playing. Needs no login, but notification access. */
class DeviceMusic(private val context: Context) {
    private val sessions = context.getSystemService(MediaSessionManager::class.java)

    private fun spotify() = sessions.getActiveSessions(ComponentName(context, MusicAccess::class.java))
        .firstOrNull { it.packageName.startsWith("com.spotify.") }

    /** Whether Spotify's sound comes from this very device, and not from a speaker that it controls. */
    fun soundsHere(): Boolean = try {
        spotify()?.let {
            it.playbackState?.state == PlaybackState.STATE_PLAYING && it.playbackInfo?.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL
        } == true
    } catch (_: SecurityException) {
        false
    }

    /** True if Spotify was playing here and is now asked to pause. */
    fun pause(): Boolean {
        val spotify = try { spotify() } catch (_: SecurityException) { null }
        if (spotify?.playbackState?.state != PlaybackState.STATE_PLAYING) return false
        spotify.transportControls.pause()
        return true
    }

    /** True if Spotify is on here and is now asked to change the song. */
    fun skip(forward: Boolean): Boolean {
        val controls = try { spotify()?.takeIf { it.metadata != null }?.transportControls } catch (_: SecurityException) { null } ?: return false
        if (forward) controls.skipToNext() else controls.skipToPrevious()
        return true
    }

    /** Only while Spotify here controls another speaker. Its sound from this device follows the remote's own volume buttons. */
    private fun remote() = try { spotify()?.takeIf { it.playbackInfo?.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE && it.playbackInfo!!.maxVolume > 0 } } catch (_: SecurityException) { null }
    fun volume(): Int? = remote()?.playbackInfo?.let { it.currentVolume * 100 / it.maxVolume }
    fun setVolume(percent: Int): Boolean {
        val remote = remote() ?: return false
        remote.setVolumeTo(Math.round(percent.coerceIn(0, 100) * remote.playbackInfo!!.maxVolume / 100f), 0)
        return true
    }

    /** Throws [SecurityException] without notification access. */
    fun nowPlaying(): NowPlaying? {
        val spotify = spotify() ?: return null
        val state = spotify.playbackState ?: return null
        if (state.state == PlaybackState.STATE_NONE || state.state == PlaybackState.STATE_STOPPED || state.state == PlaybackState.STATE_ERROR) return null
        val data = spotify.metadata ?: return null
        fun text(vararg keys: String) = keys.firstNotNullOfOrNull { key -> data.getString(key)?.ifBlank { null } }
        val title = text(MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: return null
        val artist = text(MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE).orEmpty()
        val playing = state.state == PlaybackState.STATE_PLAYING
        val since = if (playing) ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed).toLong() else 0
        return NowPlaying(
            title = title, artist = artist,
            artUrl = text(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_ART_URI, MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI),
            durationMs = data.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0),
            progressMs = (state.position + since).coerceAtLeast(0), isPlaying = playing,
            album = text(MediaMetadata.METADATA_KEY_ALBUM), leadArtist = artist.substringBefore(", "),
            art = data.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: data.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: data.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON),
        )
    }
}

/** True when [next] only says what the card already shows, so that it isn't redrawn every second. */
fun NowPlaying.stillShows(next: NowPlaying) =
    title == next.title && source == next.source && artist == next.artist && album == next.album && isPlaying == next.isPlaying &&
        durationMs == next.durationMs && artUrl == next.artUrl && (art == null) == (next.art == null) &&
        abs(progressAt(next.fetchedAt) - next.progressAt(next.fetchedAt)) < if (isPlaying) 250 else 1_500

/** The music in the room goes before what your account plays, which may be somewhere else. What plays goes before what is paused. */
fun onCard(home: NowPlaying?, account: NowPlaying?) = listOfNotNull(home, account).let { all -> all.firstOrNull { it.isPlaying } ?: all.firstOrNull() }

/** Speakers and Spotify may write the same title a little differently. */
fun NowPlaying.isSameSong(other: NowPlaying?) = other != null && Lyrics.plainTitle(title).equals(Lyrics.plainTitle(other.title), ignoreCase = true)
