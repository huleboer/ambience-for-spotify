package io.github.huleboer.hearth

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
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

    /** Throws [SecurityException] without notification access. */
    fun nowPlaying(): NowPlaying? {
        val spotify = sessions.getActiveSessions(ComponentName(context, MusicAccess::class.java))
            .firstOrNull { it.packageName.startsWith("com.spotify.") } ?: return null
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
        abs(progressAt(next.fetchedAt) - next.progressAt(next.fetchedAt)) < 1_500
