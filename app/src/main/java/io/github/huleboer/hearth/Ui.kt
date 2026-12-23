package io.github.huleboer.hearth

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.provider.Settings as SystemSettings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.tv.material3.*
import coil3.compose.AsyncImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.delay
import kotlin.math.abs

internal val Night = Color(0xFF1B1210)
internal val Ember = Color(0xFFFFA45C)
internal val Cream = Color(0xFFF6E9DC)
internal val Ash = Color(0xFFC0A99B)
private val SpotifyGreen = Color(0xFF1ED760)
/** Text in night mode: amber instead of white. */
internal val Amber = Color(0xFFD9A066)

/** Lays everything out as on a TV, 540 dp high, and shrinks that to fit a phone. */
@Composable
fun HearthApp(model: AppModel, onChange: (Player) -> Unit, onPlayer: (PlayerView?) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().background(if (model.over) Color.Transparent else Color.Black)) {
    val density = LocalDensity.current
    val scale = if (model.phone) minOf(maxWidth / 960.dp, maxHeight / 540.dp) else 1f
    val fitted = if (model.phone) Density(density.density * scale, 1f) else density
    CompositionLocalProvider(LocalDensity provides fitted) { Screen(model, onChange, onPlayer) }
}

@Composable
private fun Screen(model: AppModel, onChange: (Player) -> Unit, onPlayer: (PlayerView?) -> Unit) {
    var playing by remember { mutableStateOf(false) }
    // Stays up for a moment after playback starts, while YouTube still shows the title on top of the video.
    var covered by remember { mutableStateOf(!BuildConfig.STORE) }
    val video = model.clip?.video ?: model.video
    LaunchedEffect(video.id) { covered = !BuildConfig.STORE }
    LaunchedEffect(video.id, playing) { if (playing) { delay(3500); covered = false } }
    LaunchedEffect(model.message) { if (model.message != null) { delay(6000); model.message = null } }

    var player by remember { mutableStateOf<PlayerView?>(null) }
    var sought by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(sought) { if (sought != null) { delay(1800); sought = null } }

    val wind: (Int) -> Unit = { by -> if (BuildConfig.STORE) model.turnScene(if (by > 0) 1 else -1) else if (model.over) model.youtubeApp.wind(by) { at, length -> sought = at to length } else player?.seek(by) }
    if (model.over) BelowIsYouTube(model) { playing = it }

    var photos by remember { mutableStateOf(false) }

    val root = remember { FocusRequester() }
    LaunchedEffect(model.menuOpen) { if (!model.menuOpen) root.requestFocus() }

    MaterialTheme(colorScheme = darkColorScheme(primary = Ember, onPrimary = Night, surface = Night, onSurface = Cream)) {
        Box(
            Modifier.fillMaxSize().background(if (model.over) Color.Transparent else Color.Black).focusRequester(root).focusable(!model.menuOpen)
                .onKeyEvent {
                    val open = it.key in setOf(Key.DirectionCenter, Key.Enter, Key.Menu, Key.DirectionUp, Key.DirectionDown)
                    val direction = when (it.key) {
                        Key.DirectionRight, Key.MediaFastForward -> 1
                        Key.DirectionLeft, Key.MediaRewind -> -1
                        else -> 0
                    }
                    val song = when (it.key) {
                        Key.MediaNext, Key.MediaFastForward, Key.ChannelUp -> 1
                        Key.MediaPrevious, Key.MediaRewind, Key.ChannelDown -> -1
                        else -> if (model.arrowsSkip && !photos) direction else 0
                    }
                    // In the menu the arrows only move the marker, and the other keys must not reach the player below.
                    if (model.menuOpen) song != 0 && direction == 0 || it.key == Key.MediaFastForward || it.key == Key.MediaRewind
                    else if (song != 0 && model.nowPlaying != null) {
                        if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) model.skip(song > 0)
                        true
                    } else if (direction != 0) {
                        // Faster the longer you hold it: many of the videos last ten hours.
                        val held = it.nativeKeyEvent.repeatCount
                        if (it.type == KeyEventType.KeyDown && (held == 0 || !BuildConfig.STORE)) if (photos) { if (held == 0) model.turnPhoto(direction) } else if (model.clip != null) model.moveClip(direction * if (held < 5) 250L else 1_000L) else wind(direction * if (held < 5) 10 else if (held < 20) 60 else 180)
                        true
                    } else if (open) {
                        if (it.type == KeyEventType.KeyUp) model.menuOpen = true
                        true
                    } else false
                }
        ) {
            // A new player when Android has stopped the old one. Not at once, to let the memory shortage pass.
            var broken by remember { mutableStateOf(false) }
            LaunchedEffect(broken) { if (broken) { delay(3000); broken = false } }
            if (BuildConfig.STORE) { if (!model.photosFill) SceneView(model.scene, Modifier.fillMaxSize()) }
            else if (!broken && !model.over) AndroidView(
                onRelease = { it.destroy(); if (player === it) player = null; onPlayer(null) },
                factory = { context ->
                    PlayerView(context, { playing = it }, { code ->
                        if (model.clip != null) model.clipFailed() else model.message = when (code) {
                            100 -> "This video no longer exists. Please pick another one"
                            101, 150 -> "The owner doesn't allow this video outside YouTube. Please pick another one"
                            else -> "YouTube can't play this video (error $code)"
                        }
                    }, model::clipEnded, { at, length -> sought = at to length }, { covered = true; broken = true; model.videoStopped() }, model.weak).also { player = it; onPlayer(it) }
                },
                update = { it.cover(model.videoRests); it.night(model.night); it.quality(model.lines); it.volume(model.volume); it.show(video.id, if (model.clip != null) model.clipStart ?: 0 else null, model.clip?.skips.orEmpty()) },
                modifier = Modifier.fillMaxSize(),
            )
            // Another app's picture can't be changed, only covered.
            if ((model.over || BuildConfig.STORE) && model.night) Box(Modifier.fillMaxSize().background(Color(0xA8221004)))
            AnimatedVisibility(covered, enter = fadeIn(), exit = fadeOut(tween(1500))) { Cover(video.title) }
            Slideshow(model, waiting = covered && model.clip != null) { photos = it }
            CoverOverLinks(model, model.linksUp && !photos)
            BackHandler(!model.menuOpen) { model.menuOpen = true }
            var cardTab by remember { mutableStateOf(false) }
            NowPlayingCard(model, visible = !model.menuOpen || cardTab)
            if (!model.menuOpen) Clock(model)
            val beside = !model.menuOpen && (model.barPlace.side && model.hasBarMenu || model.showCheckins && model.checkins.isNotEmpty() || model.hasCodes)
            val right = model.corner == Corner.BOTTOM_LEFT || model.corner == Corner.TOP_LEFT
            val room = if (beside) BAR_WIDTH + 40.dp else 0.dp
            if (model.showLyrics && (!covered || photos) && (!model.menuOpen || cardTab)) Box(Modifier.fillMaxSize().padding(start = if (right) 0.dp else room, end = if (right) room else 0.dp)) { SungLines(model) }
            if (beside) BarSide(model, right)
            BarBetweenSongs(model)
            if (!model.menuOpen) Box(Modifier.fillMaxSize().onTap { model.menuOpen = true }.pointerInput(Unit) {
                var moved = 0f
                detectHorizontalDragGestures(onDragStart = { moved = 0f }) { _, by ->
                    moved += by
                    val steps = (moved / 16.dp.toPx()).toInt()
                    if (steps != 0 && BuildConfig.STORE && !photos) { if (abs(steps) >= 4) { wind(-steps); moved = 0f } }
                    else if (steps != 0) { if (photos) model.turnPhoto(-steps.coerceIn(-1, 1)) else if (model.clip != null) model.moveClip(steps * 250L) else wind(steps * 30); moved -= steps * 16.dp.toPx() }
                }
            })
            sought?.let { (at, length) -> if (!model.menuOpen) SeekBar(at, length) }
            AnimatedVisibility(model.menuOpen, enter = fadeIn(), exit = fadeOut()) { Menu(model, onChange) { cardTab = it } }
            model.message?.let { Notice(it) }
        }
    }
}

@Composable
private fun Cover(title: String) {
    Box(
        Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0xFF5A2A14), Night))),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(R.drawable.flame), null, Modifier.size(200.dp, 112.dp))
            Text(title, color = Cream, fontSize = 20.sp)
            Text("Press OK for the menu", color = Ash, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun BoxScope.Notice(text: String) {
    Text(
        text, color = Night, fontSize = 16.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.align(Alignment.TopCenter).padding(top = 28.dp).background(Ember, CircleShape)
            .padding(horizontal = 24.dp, vertical = 12.dp),
    )
}

@Composable
private fun BoxScope.SeekBar(at: Int, length: Int) {
    fun clock(s: Int) = "%d:%02d:%02d".format(java.util.Locale.ROOT, s / 3600, s / 60 % 60, s % 60)
    Column(
        Modifier.align(Alignment.Center).width(420.dp).background(Night.copy(alpha = .8f), RoundedCornerShape(16.dp)).padding(20.dp, 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("${clock(at)} / ${clock(length)}", color = Cream, fontSize = 20.sp, fontWeight = FontWeight.Medium)
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Cream.copy(alpha = .2f))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(if (length > 0) (at.toFloat() / length).coerceIn(0f, 1f) else 0f).background(Ember))
        }
    }
}

// --- Now playing

@Composable
private fun BoxScope.NowPlayingCard(model: AppModel, visible: Boolean) {
    val track = model.nowPlaying
    // Keeps the last song while the card fades out.
    var shown by remember { mutableStateOf(track) }
    if (track != null) shown = track

    // Moves the card a few pixels now and then, so that it can't burn in during a long evening.
    var step by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(120_000); step = (step + 1) % 4 } }
    val x by animateDpAsState(if (step == 1 || step == 2) 10.dp else 0.dp, tween(4000), label = "x")
    val y by animateDpAsState(if (step >= 2) 10.dp else 0.dp, tween(4000), label = "y")

    val place = when (model.corner) {
        Corner.BOTTOM_LEFT -> Alignment.BottomStart
        Corner.BOTTOM_RIGHT -> Alignment.BottomEnd
        Corner.TOP_LEFT -> Alignment.TopStart
        Corner.TOP_RIGHT -> Alignment.TopEnd
    }
    AnimatedVisibility(
        track != null && visible, Modifier.align(place).padding(32.dp + x, 24.dp + y),
        enter = fadeIn(tween(800)), exit = fadeOut(tween(800)),
    ) {
        shown?.let { song -> Crossfade(song.title to song.artist, animationSpec = tween(700), label = "song") { key ->
            // During the crossfade the outgoing half must keep its own text.
            val own = remember(key) { mutableStateOf(song) }
            if (song.title to song.artist == key) own.value = song
            SongCard(own.value, if (model.showNext && !model.menuOpen) model.nextSongs else emptyList(), model.playlistName, if (model.menuOpen) null else model.nextUnknown, model.size.scale, model.cardLook.alpha, model.night, model.songBox)
        } }
    }
}

@Composable
private fun SongCard(song: NowPlaying, next: List<NextSong>, playlist: String?, nextUnknown: String?, s: Float, alpha: Float, night: Boolean, box: Boolean) = ProvideTextStyle(
    // Straight on the video the text needs a shadow to be readable.
    if (box) LocalTextStyle.current else LocalTextStyle.current.copy(shadow = Shadow(Color.Black, blurRadius = 10f)),
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(song.fetchedAt) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val fade by animateFloatAsState(alpha * if (song.isPlaying) 1f else .6f, label = "card")
    val ink = if (night) Amber else Cream
    val faint = if (night) Amber.copy(alpha = .7f) else Ash

    Row(
        Modifier.alpha(fade).width((440 * s).dp).clip(RoundedCornerShape((16 * s).dp)).background(if (box) Night.copy(alpha = .78f) else Color.Transparent).padding((10 * s).dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size((48 * s).dp).clip(RoundedCornerShape((8 * s).dp))
                .background(Brush.linearGradient(listOf(Color(0xFF8A3B1C), Color(0xFF2E3B55)))),
            contentAlignment = Alignment.Center,
        ) {
            val art = song.artUrl ?: song.art
            if (art == null) Text("♪", color = Cream, fontSize = (22 * s).sp)
            else AsyncImage(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, colorFilter = if (night) NIGHT_LIGHT else null)
        }
        Column(Modifier.padding(start = (12 * s).dp, end = (4 * s).dp)) {
            Text(
                (if (song.isPlaying) "Playing on " else "Paused on ").plus(song.source).uppercase(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (night) faint else SpotifyGreen, fontSize = (9 * s).sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold,
            )
            Text(song.title, color = ink, fontSize = (17 * s).sp, lineHeight = (20 * s).sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(song.artist, color = faint, fontSize = (13 * s).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            playlist?.let { Text("Playlist: $it", color = faint, fontSize = (12 * s).sp, lineHeight = (16 * s).sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Box(Modifier.padding(top = (7 * s).dp).fillMaxWidth().height((3 * s).dp).clip(CircleShape).background(Cream.copy(alpha = .2f))) {
                val part = if (song.durationMs > 0) song.progressAt(now).toFloat() / song.durationMs else 0f
                Box(Modifier.fillMaxHeight().fillMaxWidth(part).background(if (night) faint else Ember))
            }
            if (next.isNotEmpty() || nextUnknown != null) Column(Modifier.padding(top = (7 * s).dp)) {
                Text("NEXT", color = faint, fontSize = (9 * s).sp, lineHeight = (14 * s).sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold)
                if (next.isEmpty()) Text(nextUnknown.orEmpty(), color = faint, fontSize = (12.5f * s).sp, lineHeight = (18 * s).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                next.forEach { song ->
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(color = ink, fontWeight = FontWeight.Bold)) { append(song.title) }
                            append("  ${song.artist}" + song.addedBy?.let { " · added by $it" }.orEmpty())
                        },
                        color = faint, fontSize = (12.5f * s).sp, lineHeight = (18 * s).sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

internal val NIGHT_LIGHT = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
    .333f, .197f, .020f, 0f, 0f,
    .043f, .343f, .014f, 0f, 0f,
    .019f, .064f, .097f, 0f, 0f,
    0f, 0f, 0f, 1f, 0f,
)))

/** The time and the countdown. Top right, or top left when the song card is there. Follows the TV's 12 or 24 hour setting. */
@Composable
private fun BoxScope.Clock(model: AppModel) {
    val format = android.text.format.DateFormat.getTimeFormat(LocalContext.current)
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val end = model.stopAt
    LaunchedEffect(end) {
        while (true) {
            now = System.currentTimeMillis()
            // Every second only while something counts down, in step with it.
            delay(if (end != null) (end - now).mod(1000L) + 5 else 60_000 - now % 60_000 + 20)
        }
    }
    // A few pixels to the side each minute, against burn-in.
    val shift = (now / 60_000 % 4).toInt().let { if (it == 3) 1 else it } * 4
    val left = model.corner == Corner.TOP_RIGHT
    val s = model.size.scale
    val color = if (model.night) Amber else Cream
    @Composable
    fun Line(text: String, size: Float, color: Color) =
        Text(text, color = color, fontSize = (size * s).sp, fontWeight = FontWeight.Medium, style = TextStyle(shadow = Shadow(Color.Black, blurRadius = 14f)))
    Column(
        Modifier.align(if (left) Alignment.TopStart else Alignment.TopEnd).padding(32.dp + shift.dp, 24.dp)
            .alpha(if (end != null || model.timeUp) .85f else maxOf(model.cardLook.alpha, .5f)),
        horizontalAlignment = if (left) Alignment.Start else Alignment.End,
    ) {
        if (model.showClock) Line(format.format(java.util.Date(now)), 26f, color)
        if (end != null) {
            Line(timeLeft(end - now), 34f, if (end - now < 60_000) Ember else color)
            Line("Music stops at ${format.format(java.util.Date(end))}", 13f, color)
        } else if (model.timeUp) Line("Time's up", 34f, Ember)
    }
}

/** "29:59" or "1:29:59", rounded up so that it starts at the full time and ends at 0. */
fun timeLeft(ms: Long): String {
    val s = (ms.coerceAtLeast(0) + 999) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(java.util.Locale.ROOT, s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(java.util.Locale.ROOT, s / 60, s % 60)
}

/** The next [count] full and half hours. */
fun halfHours(now: java.time.ZonedDateTime, count: Int): List<Long> {
    val hour = now.truncatedTo(java.time.temporal.ChronoUnit.HOURS)
    val first = hour.plusMinutes(if (now.minute < 30) 30 else 60)
    return List(count) { first.plusMinutes(30L * it).toInstant().toEpochMilli() }
}

/** The line that is being sung, with the next one below it. */
@Composable
private fun BoxScope.SungLines(model: AppModel) {
    val song = model.nowPlaying ?: return
    val lines = model.lyrics?.ifEmpty { null } ?: return
    var index by remember(lines) { mutableIntStateOf(-1) }
    var word by remember(lines) { mutableIntStateOf(0) }
    fun words(line: Int) = lines.getOrNull(line)?.text.orEmpty().split(' ').filter { it.isNotEmpty() }
    val late = model.lyricsDelay
    LaunchedEffect(lines, song.fetchedAt, late) {
        while (true) {
            val at = song.progressAt(System.currentTimeMillis()) - late
            val line = lines.indexOfLast { it.atMs <= at }
            if (line >= 0) word = wordAt(words(line), at - lines[line].atMs, (lines.getOrNull(line + 1)?.atMs ?: song.durationMs) - lines[line].atMs)
            index = line
            delay(100)
        }
    }
    val s = model.size.scale
    val black = model.lyricsColor == LyricsColor.BLACK
    val atBottom = model.corner == Corner.BOTTOM_LEFT || model.corner == Corner.BOTTOM_RIGHT
    val fade by animateFloatAsState(model.lyricsLook.alpha * if (song.isPlaying) 1f else .6f, label = "lyrics")
    // Clear of the card when that is at the same edge.
    val next = if (!model.showNext || model.menuOpen) 0 else if (model.nextUnknown != null) 1 else model.nextSongs.size
    val clear = (44 + (116 + (if (model.playlistName != null) 16 else 0) + if (next > 0) 21 + 18 * next else 0) * s).dp
    val place = when (model.lyricsPlace) {
        LyricsPlace.TOP -> Modifier.align(Alignment.TopCenter).padding(top = if (atBottom) 36.dp else clear)
        LyricsPlace.MIDDLE -> Modifier.align(Alignment.Center)
        LyricsPlace.BOTTOM -> Modifier.align(Alignment.BottomCenter).padding(bottom = if (atBottom) clear else 36.dp)
    }
    val ink = if (black) Night else if (model.night) Amber else Color.White
    val plate = if (!model.lyricsBox) Color.Transparent else (if (!black) Night else if (model.night) Color(0xFFB08A60) else Cream).copy(alpha = .6f)
    val shape = RoundedCornerShape((16 * s).dp)
    Box(place.width(760.dp).alpha(fade)) {
        when (model.lyricsMotion) {
            LyricsMotion.UP -> RollingUp(lines.size, index, Modifier.background(plate, shape), s) { i, current ->
                LyricText(words(i).ifEmpty { listOf("♪") }, if (current) word else -1, model.wordMark, ink, 28 * s)
            }
            LyricsMotion.SIDEWAYS -> RollingSideways(
                lines.size, index, Modifier.background(plate, shape), s,
                sung = {
                    val line = lines[index.coerceIn(lines.indices)]
                    val length = (lines.getOrNull(index + 1)?.atMs ?: song.durationMs) - line.atMs
                    val time = sungTime(words(index), length).ifZero(length.toDouble())
                    ((song.progressAt(System.currentTimeMillis()) - late - line.atMs) / time).toFloat().coerceIn(0f, 1f)
                },
            ) { i, current -> LyricText(words(i).ifEmpty { listOf("♪") }, if (current) word else -1, model.wordMark, ink, 28 * s, wrap = false) }
            else -> Crossfade(index, animationSpec = if (model.lyricsMotion == LyricsMotion.NONE) snap() else tween(350), label = "line") { i ->
                Column(
                    Modifier.fillMaxWidth().wrapContentWidth().background(plate, shape).padding((20 * s).dp, (8 * s).dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    LyricText(words(i).ifEmpty { listOf("♪") }, if (i == index) word else -1, model.wordMark, ink, 28 * s)
                    LyricText(words(i + 1), -1, model.wordMark, ink, 18 * s)
                }
            }
        }
    }
}

private fun Double.ifZero(other: Double) = if (this > 0) this else other.coerceAtLeast(1.0)

/** All the lines below each other. They glide up as the song goes on, with the one being sung at the top. */
@Composable
private fun RollingUp(count: Int, index: Int, modifier: Modifier, s: Float, line: @Composable (Int, Boolean) -> Unit) {
    val state = rememberLazyListState(index.coerceAtLeast(0))
    LaunchedEffect(index) {
        val to = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
        if (to != null) state.animateScrollBy(to.offset.toFloat(), tween(700)) else state.scrollToItem(index.coerceAtLeast(0))
    }
    LazyColumn(modifier.fillMaxWidth().height((104 * s).dp).padding((20 * s).dp, (6 * s).dp), state, userScrollEnabled = false) {
        items(count) { i ->
            val size by animateFloatAsState(if (i == index) 1f else .7f, tween(700), label = "size")
            Box(Modifier.fillMaxWidth().padding(bottom = (6 * s).dp).scale(size).alpha(if (i == index) 1f else .75f), contentAlignment = Alignment.Center) { line(i, i == index) }
        }
        item { Spacer(Modifier.height((104 * s).dp)) } // room for the last line to reach the top
    }
}

/** All the lines after each other, on a band that glides to the left with what is being sung in the middle. */
@Composable
private fun RollingSideways(count: Int, index: Int, modifier: Modifier, s: Float, sung: () -> Float, line: @Composable (Int, Boolean) -> Unit) {
    val state = rememberLazyListState(index.coerceAtLeast(0))
    val part by rememberUpdatedState(sung)
    val at by rememberUpdatedState(index.coerceAtLeast(0))
    LaunchedEffect(state) {
        while (true) {
            withFrameNanos { }
            val info = state.layoutInfo
            val now = info.visibleItemsInfo.firstOrNull { it.index == at }
            if (now == null) {
                if (info.totalItemsCount > 0) state.scrollToItem(at)
                continue
            }
            val away = now.offset + now.size * part() - (info.viewportStartOffset + info.viewportEndOffset) / 2f
            if (kotlin.math.abs(away) > 1f) state.scrollBy(away * .06f)
        }
    }
    BoxWithConstraints(modifier.fillMaxWidth().clip(RoundedCornerShape((16 * s).dp)).padding(vertical = (8 * s).dp)) {
        LazyRow(state = state, userScrollEnabled = false, contentPadding = PaddingValues(horizontal = maxWidth / 2), horizontalArrangement = Arrangement.spacedBy((44 * s).dp)) {
            items(count) { i -> Box(Modifier.alpha(if (i == index) 1f else .6f)) { line(i, i == index) } }
        }
    }
}

/** One line, with the word at [current] marked. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LyricText(words: List<String>, current: Int, mark: WordMark, color: Color, size: Float, wrap: Boolean = true) {
    // Dark enough for the light background of black lyrics.
    val accent = if (color == Night) Color(0xFFB03A00) else if (color == Amber) Color(0xFFFF7A33) else Ember
    val style = TextStyle(shadow = Shadow(if (color == Night) Color.White else Color.Black, blurRadius = 14f))
    val gap = Arrangement.spacedBy((size * .2f).dp, Alignment.CenterHorizontally)
    val all = @Composable {
        words.forEachIndexed { index, word ->
            Box(contentAlignment = Alignment.Center) {
                // Always takes the room of the heavy type, so that the line doesn't move from word to word.
                if (mark == WordMark.BOLD) Text(word, Modifier.alpha(0f), fontSize = size.sp, lineHeight = (size * 1.25f).sp, fontWeight = FontWeight.Black)
                val marked = index == current || mark == WordMark.SUNG && index < current
                Text(word, color = if (marked && mark != WordMark.BOLD) accent else color, fontSize = size.sp, lineHeight = (size * 1.25f).sp, style = style,
                    fontWeight = if (mark != WordMark.BOLD) FontWeight.Medium else if (marked) FontWeight.Black else FontWeight.Normal)
            }
        }
    }
    if (wrap) FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = gap) { all() }
    else Row(Modifier.padding(top = 4.dp), horizontalArrangement = gap) { all() }
}

// --- Menu

/** The TV components only listen to the remote. */
@Composable
private fun Modifier.onTap(action: () -> Unit): Modifier {
    val latest by rememberUpdatedState(action)
    return pointerInput(Unit) { detectTapGestures { latest() } }
}

/** Android's own list of screens to mirror to. It finds the ones on the network you are on. */
private fun Context.openCast(model: AppModel) {
    try {
        startActivity(Intent(SystemSettings.ACTION_CAST_SETTINGS))
    } catch (_: ActivityNotFoundException) {
        model.message = "Open the Google Home app, pick the TV and tap Cast my screen"
    }
}

private enum class Tab(val label: String, val help: String) {
    VIDEOS("Videos", "Pick what to have in the background."),
    MUSIC("Music", "The volume, the next song, and a countdown that stops the music."),
    PHOTOS("Photos", "Your own slideshow, from phones or Google Photos."),
    GUESTS("Guests", "Codes for your guests: the Wi-Fi, your Spotify Jam and photos."),
    ACCOUNTS("Accounts", "Connect Spotify and YouTube. Most things work without."),
    LYRICS("Lyrics", "The words of the song, while they are sung."),
    PUB("Pub", "For bars: the menu on the screen, and check-ins from Untappd."),
    PLAYER("Player", "What plays the videos, music videos, sound and quality."),
    SETTINGS("Settings", "The song card, the clock, night mode and the remote.");

    fun shown(model: AppModel) = when (this) {
        ACCOUNTS -> model.canLogIn
        LYRICS, PLAYER -> !BuildConfig.STORE
        PHOTOS, GUESTS, PUB -> !model.phone
        else -> true
    }
}

@Composable
private fun Menu(model: AppModel, onChange: (Player) -> Unit, onCardTab: (Boolean) -> Unit) {
    var tab by remember { mutableStateOf(Tab.VIDEOS) }
    DisposableEffect(tab) { onCardTab(tab == Tab.SETTINGS || tab == Tab.LYRICS); onDispose { onCardTab(false) } }
    val first = remember { FocusRequester() }
    BackHandler(model.menuOpen) { model.menuOpen = false }
    LaunchedEffect(Unit) { while (true) { model.refreshPairUrl(); delay(5000) } }
    LaunchedEffect(Unit) { first.requestFocus() }

    // The song card stays visible next to its own settings, so that you can see what you change.
    val help = remember { mutableStateOf<Help?>(null) }
    CompositionLocalProvider(LocalHelp provides help) {
    val shade = if (tab == Tab.SETTINGS || tab == Tab.LYRICS) .35f else .9f
    Column(Modifier.fillMaxSize().background(Night.copy(alpha = shade)).padding(top = 28.dp)) {
        Row(Modifier.padding(horizontal = 48.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Tab.entries.filter { it.shown(model) }.forEachIndexed { index, entry ->
                Choice(if (BuildConfig.STORE && entry == Tab.VIDEOS) "Scenes" else entry.label, tab == entry, if (index == 0) Modifier.focusRequester(first) else Modifier, entry.help) { tab = entry }
            }
            if (model.phone) {
                val context = LocalContext.current
                Choice("Cast", false) { context.openCast(model) }
                Choice("Close menu", false) { model.menuOpen = false }
            }
            if (model.busy) Text("Loading…", color = Ash)
        }
        Spacer(Modifier.height(18.dp))
        val own = tab == Tab.VIDEOS && !BuildConfig.STORE || tab == Tab.SETTINGS || tab == Tab.LYRICS // no room, or inside the panel
        Box(Modifier.weight(1f)) { when (tab) {
            Tab.VIDEOS -> if (BuildConfig.STORE) Scenes(model) else Videos(model)
            Tab.PHOTOS -> PhotoSettings(model)
            Tab.MUSIC -> Music(model)
            Tab.GUESTS -> GuestSettings(model)
            Tab.ACCOUNTS -> Accounts(model)
            Tab.LYRICS -> LyricsSettings(model)
            Tab.PUB -> PubSettings(model)
            Tab.PLAYER -> PlayerSettings(model, onChange)
            Tab.SETTINGS -> Settings(model)
        } }
        if (!own) HelpPanel(Modifier.padding(horizontal = 48.dp).padding(bottom = 24.dp), if (tab == Tab.PLAYER) 160.dp else 74.dp)
    }
    }
}

@Composable
internal fun Choice(label: String, selected: Boolean, modifier: Modifier = Modifier, help: String? = null, points: List<String> = emptyList(), onClick: () -> Unit) {
    val shown = LocalHelp.current
    val setting = LocalSettingName.current
    Button(
        onClick, modifier.onFocusChanged { if (it.isFocused) shown.value = help?.let { text -> Help(if (setting.isEmpty()) label else "$setting: $label", text, points) } }.onTap(onClick),
        colors = ButtonDefaults.colors(
            containerColor = if (selected) Ember.copy(alpha = .3f) else Cream.copy(alpha = .1f), contentColor = Cream,
            focusedContainerColor = Ember, focusedContentColor = Night,
        ),
    ) { Text(label) }
}

@Composable
private fun Scenes(model: AppModel) = Column(Modifier.padding(horizontal = 48.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
    val help = LocalHelp.current
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Scene.entries.forEach { scene ->
            val choose = { model.choose(scene); model.menuOpen = false }
            Card(
                choose, Modifier.width(196.dp).onFocusChanged { if (it.isFocused) help.value = Help(scene.label, scene.help) }.onTap(choose),
                colors = CardDefaults.colors(containerColor = Cream.copy(alpha = .08f), contentColor = Cream, focusedContainerColor = Cream, focusedContentColor = Night),
                border = CardDefaults.border(focusedBorder = Border(androidx.compose.foundation.BorderStroke(3.dp, Ember))), scale = CardDefaults.scale(focusedScale = 1.06f),
            ) {
                SceneView(scene, Modifier.fillMaxWidth().aspectRatio(16f / 9), moving = false)
                Text(scene.label, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(10.dp, 8.dp))
            }
        }
    }
    Text(if (model.phone) "Swipe sideways to change the scene." else "Left and right change the scene too. For your own pictures, open Photos.", color = Ash, fontSize = 14.sp)
}

@Composable
private fun Videos(model: AppModel) {
    LazyColumn(contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        item { Search(model) }
        if (model.resultsTitle.isNotEmpty()) item(key = "results") { VideoRow(model.resultsTitle, model.results, model) }
        if (model.recent.isNotEmpty()) item(key = "recent") { VideoRow("Recently shown", model.recent, model) }
        SCENES.forEach { (name, videos) -> item(key = name) { VideoRow(name, videos, model) } }
        if (model.playlists.isNotEmpty()) item(key = "playlists") {
            Column {
                Heading("Your YouTube")
                LazyRow(contentPadding = PaddingValues(horizontal = 48.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(model.playlists, key = { it.id }) { list -> Choice(list.title, model.resultsTitle == list.title) { model.open(list) } }
                }
            }
        }
    }
}

@Composable
private fun Heading(text: String) =
    Text(text, color = Cream, fontSize = 18.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 48.dp, bottom = 2.dp))

@Composable
private fun Search(model: AppModel) {
    val query = rememberTextFieldState()
    // A button until you press OK on it. A text field would open the keyboard whenever the focus passes by.
    var editing by remember { mutableStateOf(false) }
    var edited by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    val button = remember { FocusRequester() }
    BackHandler(editing) { editing = false }
    LaunchedEffect(editing) {
        if (editing) { edited = true; field.requestFocus() } else if (edited) button.requestFocus()
    }
    Row(Modifier.padding(horizontal = 48.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (editing) BasicTextField(
            query, Modifier.width(300.dp).focusRequester(field), lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = TextStyle(color = Cream, fontSize = 16.sp), cursorBrush = SolidColor(Ember),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            onKeyboardAction = { model.search(query.text.toString()); editing = false },
            decorator = { inner ->
                Box(Modifier.background(Cream.copy(alpha = .1f), CircleShape).border(2.dp, Ember, CircleShape).padding(horizontal = 20.dp, vertical = 11.dp)) { inner() }
            },
        ) else Choice(query.text.toString().ifBlank { "Search YouTube…" }, false, Modifier.width(300.dp).focusRequester(button)) {
            editing = true
        }
        listOf("Fireplace 4K", "Christmas", "Winter forest", "Tropical beach").forEach { word ->
            Choice(word, false) { model.search(if (word == "Christmas") "Christmas fireplace 4K" else word) }
        }
    }
}

@Composable
private fun VideoRow(title: String, videos: List<Video>, model: AppModel) {
    Column {
        Heading(title)
        LazyRow(contentPadding = PaddingValues(horizontal = 48.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            itemsIndexed(videos, key = { index, video -> "$index${video.id}" }) { _, video -> VideoCard(video, video.id == model.video.id) { model.play(video) } }
        }
    }
}

@Composable
private fun VideoCard(video: Video, current: Boolean, onClick: () -> Unit) {
    Card(
        onClick, Modifier.width(196.dp).onTap(onClick),
        colors = CardDefaults.colors(containerColor = Cream.copy(alpha = .08f), contentColor = Cream, focusedContainerColor = Cream, focusedContentColor = Night),
        border = CardDefaults.border(focusedBorder = Border(androidx.compose.foundation.BorderStroke(3.dp, Ember))),
        scale = CardDefaults.scale(focusedScale = 1.06f),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9)) {
            AsyncImage(video.thumbnail, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            val tag = Modifier.padding(6.dp).clip(RoundedCornerShape(4.dp))
            if (video.duration.isNotEmpty()) {
                Text(video.duration, color = Cream, fontSize = 11.sp, modifier = Modifier.align(Alignment.BottomEnd).then(tag).background(Night.copy(alpha = .85f)).padding(5.dp, 1.dp))
            }
            if (current) Text("On screen", color = Night, fontSize = 11.sp, modifier = Modifier.align(Alignment.TopStart).then(tag).background(Ember).padding(5.dp, 1.dp))
        }
        Column(Modifier.padding(10.dp, 8.dp)) {
            Text(video.title, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(video.channel, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.alpha(.7f))
        }
    }
}

@Composable
private fun Music(model: AppModel) {
    val format = android.text.format.DateFormat.getTimeFormat(LocalContext.current)
    val end = model.stopAt
    fun start(at: Long) { model.stopMusicAt(at); model.menuOpen = false }
    val row = PaddingValues(horizontal = 48.dp, vertical = 8.dp)
    LaunchedEffect(Unit) { model.followVolume() }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column {
            Heading(model.nowPlaying?.let { "Volume" + (if (it.source == "Spotify") "" else " on ${it.source}") + (model.musicVolume?.let { now -> ": $now %" } ?: "") } ?: "Volume")
            Row(Modifier.padding(row), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Choice("–  Quieter", false, help = "Turns the music down a little. The volume buttons on the remote are still for the TV.") { model.changeVolume(-3) }
                Choice("+  Louder", false, help = "Turns the music up a little. The volume buttons on the remote are still for the TV.") { model.changeVolume(3) }
                Box(Modifier.width(220.dp).height(6.dp).background(Cream.copy(alpha = .2f), RoundedCornerShape(3.dp))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth((model.musicVolume ?: 0) / 100f).background(Ember, RoundedCornerShape(3.dp)))
                }
                Spacer(Modifier.width(10.dp))
                Choice("Previous song", false, help = "Back to the start of the song, or to the one before. Rewind on the remote does the same.") { model.skip(false) }
                Choice("Next song", false, help = "On to the next song. Fast forward on the remote does the same.") { model.skip(true) }
            }
        }
        Column {
            Heading("Stop the music in")
            LazyRow(contentPadding = row, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(listOf(5, 10, 15, 20, 30, 45, 60, 90, 120)) { Choice("$it min", false, help = "Pauses the music on the song card in $it minutes. Leave this app open until then.") { start(System.currentTimeMillis() + it * 60_000L) } }
            }
        }
        Column {
            Heading("Stop the music at")
            val times = remember { halfHours(java.time.ZonedDateTime.now(), 24) }
            LazyRow(contentPadding = row, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(times) { Choice(format.format(java.util.Date(it)), it == end, help = "Pauses the music on the song card at this time. Leave this app open until then.") { start(it) } }
            }
        }
        if (end != null) Column {
            Heading("The music stops at ${format.format(java.util.Date(end))}")
            Row(Modifier.padding(row), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Choice("5 min earlier", false, help = "The music stops five minutes sooner.") { if (end - 300_000 > System.currentTimeMillis()) model.stopMusicAt(end - 300_000) }
                Choice("5 min later", false, help = "Five more minutes of music.") { model.stopMusicAt(end + 300_000) }
                Choice("Cancel the countdown", false, help = "The music plays on.") { model.stopMusicAt(null); model.menuOpen = false }
            }
        }
        if (!model.phone && !model.musicAccess) Column(Modifier.padding(horizontal = 48.dp).width(620.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { MusicAccessChoice(model) }
    }
}

/** Says what the access is for before Android asks, as Google Play wants. */
@Composable
private fun MusicAccessChoice(model: AppModel) {
    val context = LocalContext.current
    Text("Songs from Spotify on this device", color = Cream, fontSize = 16.sp)
    Text("To show the song and change it, the app needs notification access. It only uses it to ask Android what Spotify plays. It reads no notifications, and nothing leaves the device.", color = Ash, fontSize = 13.sp)
    Choice("Give access", false, help = "Opens Android's own list, where you turn it on or off. The app works without it, with stereos in your home network.") {
        try {
            context.startActivity(Intent(SystemSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            model.message = "Look for Notification access in Android's settings, under Apps and Special app access"
        }
    }
}

@Composable
private fun Accounts(model: AppModel) {
    if (model.pairUrl == null) {
        Text("Connect the TV to your home network to log in with your phone.", color = Cream, modifier = Modifier.padding(horizontal = 48.dp))
        return
    }
    Row(Modifier.padding(horizontal = 48.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        PhoneCard("Music", if (model.spotifyConnected) null else model.spotifyUrl, Modifier.weight(1f)) {
            when {
                model.spotifyConnected -> {
                    Text("Connected", color = SpotifyGreen, fontSize = 16.sp)
                    (model.whyNoNext ?: model.spotifyProblem)?.let { Text(it, color = Ember, fontSize = 14.sp) }
                    Choice("Log out", false, help = "Removes the Spotify login from this TV. Songs from speakers still show.") { model.logoutSpotify() }
                }
                model.spotifyUrl != null -> Text("Scan to log in with Spotify", color = Cream, fontSize = 15.sp)
                else -> {
                    Text("No login needed", color = SpotifyGreen, fontSize = 16.sp)
                    Text("Play music on a stereo in your home network" + (if (model.musicAccess) ", or in Spotify on this TV" else "") + ". The song shows up by itself.", color = Cream, fontSize = 15.sp)
                    Text(if (model.speakerNames.isEmpty()) "Looking for stereos…" else "Found: " + model.speakerNames.joinToString(", "), color = Ash, fontSize = 14.sp)
                }
            }
        }
        if (model.youtube.configured) PhoneCard("YouTube", if (model.youtubeConnected) null else model.youtubeUrl, Modifier.weight(1f)) {
            when {
                model.youtubeConnected -> {
                    Text("Connected", color = SpotifyGreen, fontSize = 16.sp)
                    Choice("Log out", false, help = "Removes the YouTube login from this TV. Search still works.") { model.logoutYouTube() }
                }
                else -> {
                    Text("Scan to log in with YouTube", color = Cream, fontSize = 15.sp)
                    model.deviceCode?.let { Text(it.userCode, color = Ember, fontSize = 24.sp, fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

@Composable
internal fun PhoneCard(name: String, qr: String?, modifier: Modifier, below: @Composable () -> Unit) {
    Column(
        modifier.background(Cream.copy(alpha = .08f), RoundedCornerShape(16.dp)).padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(name, color = Cream, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        qr?.let { QrCode(it) }
        below()
    }
}

@Composable
internal fun QrCode(text: String, size: Int = 180) {
    val image = remember(text) {
        val bits = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2))
        Bitmap.createBitmap(bits.width, bits.height, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until height) for (x in 0 until width) setPixel(x, y, if (bits[x, y]) 0xFF1B1210.toInt() else -1)
        }.asImageBitmap()
    }
    Image(image, "QR code", Modifier.size(size.dp).clip(RoundedCornerShape(12.dp)), filterQuality = FilterQuality.None)
}

@Composable
private fun Settings(model: AppModel) {
    // At the other edge than the song card, so that you can see what you change.
    val atBottom = model.corner == Corner.BOTTOM_LEFT || model.corner == Corner.BOTTOM_RIGHT
    Row(
        Modifier.fillMaxSize().padding(bottom = 24.dp).wrapContentSize(BiasAlignment(0f, if (atBottom) -1f else 1f))
            .background(Night.copy(alpha = .85f), RoundedCornerShape(16.dp)).padding(20.dp, 14.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Column(Modifier.width(680.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Setting("Song card") { Corner.entries.forEach { Choice(it.label, model.corner == it, help = it.help) { model.choose(it) } } }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Setting("Clock") {
                        Choice("Off", !model.showClock, help = "No clock. A countdown still shows.") { model.chooseClock(false) }
                        Choice("On", model.showClock, help = "The time in the corner above, with 12 or 24 hours as the TV is set.") { model.chooseClock(true) }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                Column(Modifier.width(244.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Setting("Size") { CardSize.entries.forEach { Choice(it.label, model.size == it, help = it.help) { model.choose(it) } } }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Setting("Song transparency") { Look.entries.forEach { Choice(it.label, model.cardLook == it, help = it.help("The song card")) { model.chooseCardLook(it) } } }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Setting("Song box") {
                        Choice("Off", !model.songBox, help = "The text lies straight on the background, with a shadow.") { model.chooseSongBox(false) }
                        Choice("On", model.songBox, help = "A dark box behind the text. Easiest to read.") { model.chooseSongBox(true) }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Setting("Night mode") {
                        Choice("Off", !model.night, help = "Normal colours.") { model.chooseNight(false) }
                        Choice("On", model.night, help = "Like lamplight: dim, warm and with little blue. Calmer late in the evening.") { model.chooseNight(true) }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (model.spotifyConnected) Setting("Next songs") {
                        listOf(0, 3, 5, 10).forEach { Choice(if (it == 0) "Off" else "$it", model.nextCount == it, help = if (it == 0) "Only the song that plays now." else "The next $it songs below the song, with who added them. Spotify doesn't tell them for all its own playlists.") { model.chooseNext(it) } }
                    } else if (!BuildConfig.STORE) {
                        Text("Next songs", color = Cream, fontSize = 16.sp)
                        Text("Needs a Spotify login, see the README.", color = Ash, fontSize = 13.sp, modifier = Modifier.width(190.dp))
                    }
                }
                if (!model.phone) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Setting("Left and right keys") {
                Choice(if (BuildConfig.STORE) "Change scene" else "Wind video", !model.arrowsSkip, help = if (BuildConfig.STORE) "Left and right change the scene, or the photo while photos are on. Rewind and fast forward change the song." else "Left and right wind the video, or move a music video a little if it is out of step. Rewind and fast forward still change the song.") { model.chooseArrows(false) }
                Choice("Change song", model.arrowsSkip, help = "Right is the next song and left the one before. For remotes without rewind and fast forward.") { model.chooseArrows(true) }
            } }
            }
            val hint = when {
                model.nowPlaying == null && model.speakerNames.isNotEmpty() -> "Shows what plays on: " + model.speakerNames.joinToString(", ")
                model.nowPlaying == null -> "The card shows up when music is playing."
                else -> null
            }
            hint?.let { Text(it, color = Ash, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            HelpPanel()
        }
        if (model.phone) Column(Modifier.width(200.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val context = LocalContext.current
            if (!BuildConfig.STORE) {
                Text("Your own video", color = Cream, fontSize = 16.sp)
                Text("Tap Share in the YouTube app and pick this app.", color = Ash, fontSize = 13.sp)
            }
            if (!model.musicAccess) MusicAccessChoice(model)
        }
        if (!BuildConfig.STORE) model.pairUrl?.let { url ->
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Your own video", color = Cream, fontSize = 16.sp)
                QrCode(url, 140)
                Text("Scan to send a YouTube link", color = Ash, fontSize = 12.sp)
                Text(url.removePrefix("http://"), color = Ash, fontSize = 11.sp)
            }
        }
    }
}

/** Low enough to leave the lyrics in sight, so that you can see what you change and hear when they fit. */
@Composable
private fun LyricsSettings(model: AppModel) {
    val atBottom = model.lyricsPlace == LyricsPlace.BOTTOM
    Column(
        Modifier.fillMaxSize().padding(bottom = 24.dp).wrapContentSize(BiasAlignment(0f, if (atBottom) -1f else 1f))
            .background(Night.copy(alpha = .85f), RoundedCornerShape(16.dp)).padding(20.dp, 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Setting("Lyrics") {
                    Choice("Off", !model.showLyrics, help = "No lyrics. Then nothing about your songs is sent to the lyrics database.") { model.chooseLyrics(null) }
                    LyricsPlace.entries.forEach { Choice(it.label, model.showLyrics && model.lyricsPlace == it, help = it.help) { model.chooseLyrics(it) } }
                }
            }
            if (model.showLyrics) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Setting("Text colour") { LyricsColor.entries.forEach { Choice(it.label, model.lyricsColor == it, help = it.help) { model.choose(it) } } }
            }
            if (model.showLyrics) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Setting("Effect") { LyricsMotion.entries.forEach { Choice(it.label, model.lyricsMotion == it, help = it.help) { model.choose(it) } } }
            }
        }
        if (model.showLyrics) Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Setting("The word being sung") { WordMark.entries.forEach { Choice(it.label, model.wordMark == it, help = it.help) { model.choose(it) } } }
            }
            if (model.nowPlaying != null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val late = model.lyricsDelay
                    Setting(if (late == 0L) "Timing" else "Timing %+.2f s".format(java.util.Locale.ROOT, late / 1000f)) {
                        Choice("Earlier", false, help = "Press this if the words come after the singing. Remembered for this speaker.") { model.moveLyrics(-250) }
                        Choice("Later", false, help = "Press this if the words come before the singing. Remembered for this speaker.") { model.moveLyrics(250) }
                        Choice("Reset", false, help = "Back to the timing the speaker tells.") { model.moveLyrics(null) }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Setting("Transparency") { Look.entries.forEach { Choice(it.label, model.lyricsLook == it, help = it.help("The text")) { model.chooseLyricsLook(it) } } }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Setting("Box") {
                    Choice("Off", !model.lyricsBox, help = "The words lie straight on the background, with a shadow.") { model.chooseLyricsBox(false) }
                    Choice("On", model.lyricsBox, help = "A dark box behind the words. Easiest to read.") { model.chooseLyricsBox(true) }
                }
            }
        }
        if (model.showLyrics && model.lyrics?.isEmpty() == true) Text("No timed lyrics found for this song.", color = Ash, fontSize = 13.sp)
        HelpPanel(Modifier.width(860.dp))
    }
}

@Composable
internal fun Setting(name: String, choices: @Composable RowScope.() -> Unit) {
    Text(name, color = Cream, fontSize = 16.sp)
    CompositionLocalProvider(LocalSettingName provides name.substringBefore(" +").substringBefore(" -")) { Row(horizontalArrangement = Arrangement.spacedBy(10.dp), content = choices) }
}
