package io.github.huleboer.hearth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text

/** What the choice that has the focus does, so that you know it before you press OK. */
data class Help(val title: String, val text: String, val points: List<String> = emptyList())

internal val LocalHelp = compositionLocalOf<MutableState<Help?>> { mutableStateOf(null) }
/** The name of the setting around a choice. */
internal val LocalSettingName = compositionLocalOf { "" }

/** Always as high, so that nothing moves when the text changes. */
@Composable
internal fun HelpPanel(modifier: Modifier = Modifier, height: Dp = 74.dp) {
    val help = LocalHelp.current.value
    Column(
        modifier.fillMaxWidth().heightIn(min = height).background(Cream.copy(alpha = .08f), RoundedCornerShape(14.dp)).padding(18.dp, 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (help == null) return@Column
        Text(help.title, color = Ember, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Text(help.text, color = Cream, fontSize = 14.sp, lineHeight = 18.sp)
        help.points.forEach { Text(it, color = Ash, fontSize = 14.sp, lineHeight = 18.sp) }
    }
}

internal val Corner.help get() = "Puts the song card in this corner. The clock and the bar menu keep out of its way."
internal val CardSize.help get() = when (this) {
    CardSize.SMALL -> "Takes the least room. Best when you sit close."
    CardSize.MEDIUM -> "Fits most rooms."
    CardSize.LARGE -> "Easy to read from across the room. The clock and the lyrics grow too."
}
internal fun Look.help(what: String) = when (this) {
    Look.NONE -> "$what stands out clearly."
    Look.SOME -> "The background shines a little through."
    Look.MORE -> "The background shines through a lot, so $what draws little attention."
}
internal val LyricsPlace.help get() = when (this) {
    LyricsPlace.TOP -> "Shows the line being sung, and the next one, at the top."
    LyricsPlace.MIDDLE -> "Shows the line being sung, and the next one, in the middle, as for karaoke."
    LyricsPlace.BOTTOM -> "Shows the line being sung, and the next one, at the bottom, like subtitles."
}
internal val LyricsColor.help get() = if (this == LyricsColor.WHITE) "Best on dark videos, such as a fireplace or space." else "Best on bright videos, such as snow or a beach."
internal val LyricsMotion.help get() = when (this) {
    LyricsMotion.FADE -> "One line fades into the next."
    LyricsMotion.UP -> "The lines roll upwards, like the credits of a film."
    LyricsMotion.SIDEWAYS -> "The lines glide past from right to left."
    LyricsMotion.NONE -> "The lines just change. Easiest for a small device."
}
internal val WordMark.help get() = when (this) {
    WordMark.BOLD -> "The word being sung gets thicker letters."
    WordMark.COLOR -> "The word being sung gets a colour."
    WordMark.SUNG -> "Words get their colour as they are sung, so you see how far the line has come."
}
internal val Sound.help get() = when (this) {
    Sound.OFF -> "Only the music is heard."
    Sound.LOW -> "The fire or the waves can just be heard behind the music."
    Sound.MEDIUM -> "The fire or the waves are clearly heard."
    Sound.FULL -> "The video is as loud as the TV is set to."
} + if (this == Sound.OFF) "" else " Silent during music videos, and while Spotify plays on this device."
internal val Quality.help get() = when (this) {
    Quality.AUTO -> "Picks what this device can take, and goes lower if it runs short of memory."
    Quality.BEST -> "Up to 4K, if the video has it. Needs a strong device and a fast network."
    Quality.HD -> "As sharp as most TV boxes can draw it."
    Quality.MEDIUM -> "Less data and less work. For slower networks and small devices."
    Quality.LOW -> "The least data and work, but clearly blurry."
}
internal val PhotoShow.help get() = when (this) {
    PhotoShow.OFF -> "No photos. The photos stay on the TV."
    PhotoShow.ALWAYS -> "Photos all the time, instead of the usual background. The least work for the device."
    PhotoShow.NO_VIDEO -> "Music videos when a song has one, and photos the rest of the time. Needs Music videos under Player."
    PhotoShow.BETWEEN -> "Three photos at each new song, then the video again."
}
internal val BarPlace.help get() = when (this) {
    BarPlace.OFF -> "No bar menu. It stays on the TV, ready for next time."
    BarPlace.SIDE -> "The menu is always beside the picture, on the other side than the song. A long one turns its pages."
    BarPlace.BETWEEN -> "The whole menu for a moment at each new song."
    BarPlace.BOTH -> "Beside the picture all the time, and large at each new song."
}
internal val BarSource.help get() = when (this) {
    BarSource.TEXT -> "The menu you wrote on the phone page."
    BarSource.PICTURE -> "The picture you sent from the phone page."
    BarSource.UNTAPPD -> "The menu your bar has published on Untappd. Follows along when it changes."
}
