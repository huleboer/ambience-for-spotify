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
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.text.TextStyle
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

private val Night = Color(0xFF1B1210)
private val Ember = Color(0xFFFFA45C)
private val Cream = Color(0xFFF6E9DC)
private val Ash = Color(0xFFC0A99B)
private val SpotifyGreen = Color(0xFF1ED760)

/** Lays everything out as on a TV, 540 dp high, and shrinks that to fit a phone. */
@Composable
fun HearthApp(model: AppModel, onPlayer: (PlayerView) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
    val density = LocalDensity.current
    val scale = if (model.phone) minOf(maxWidth / 960.dp, maxHeight / 540.dp) else 1f
    val fitted = if (model.phone) Density(density.density * scale, 1f) else density
    CompositionLocalProvider(LocalDensity provides fitted) { Screen(model, onPlayer) }
}

@Composable
private fun Screen(model: AppModel, onPlayer: (PlayerView) -> Unit) {
    var playing by remember { mutableStateOf(false) }
    // Stays up for a moment after playback starts, while YouTube still shows the title on top of the video.
    var covered by remember { mutableStateOf(true) }
    LaunchedEffect(model.video.id) { covered = true }
    LaunchedEffect(model.video.id, playing) { if (playing) { delay(3500); covered = false } }
    LaunchedEffect(model.message) { if (model.message != null) { delay(6000); model.message = null } }

    val root = remember { FocusRequester() }
    LaunchedEffect(model.menuOpen) { if (!model.menuOpen) root.requestFocus() }

    MaterialTheme(colorScheme = darkColorScheme(primary = Ember, onPrimary = Night, surface = Night, onSurface = Cream)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black).focusRequester(root).focusable(!model.menuOpen)
                .onKeyEvent {
                    val open = it.key in setOf(Key.DirectionCenter, Key.Enter, Key.Menu, Key.DirectionUp, Key.DirectionDown)
                    if (!model.menuOpen && open) {
                        if (it.type == KeyEventType.KeyUp) model.menuOpen = true
                        true
                    } else false
                }
        ) {
            AndroidView(
                factory = { context ->
                    PlayerView(context, { playing = it }, { code ->
                        model.message = when (code) {
                            100 -> "This video no longer exists. Please pick another one"
                            101, 150 -> "The owner doesn't allow this video outside YouTube. Please pick another one"
                            else -> "YouTube can't play this video (error $code)"
                        }
                    }).also(onPlayer)
                },
                update = { it.show(model.video.id) },
                modifier = Modifier.fillMaxSize(),
            )
            AnimatedVisibility(covered, enter = fadeIn(), exit = fadeOut(tween(1500))) { Cover(model.video.title) }
            BackHandler(!model.menuOpen) { model.menuOpen = true }
            var cardTab by remember { mutableStateOf(false) }
            NowPlayingCard(model, visible = !model.menuOpen || cardTab)
            if (model.showLyrics && !covered && (!model.menuOpen || cardTab)) SungLines(model)
            if (!model.menuOpen) Box(Modifier.fillMaxSize().onTap { model.menuOpen = true })
            AnimatedVisibility(model.menuOpen, enter = fadeIn(), exit = fadeOut()) { Menu(model) { cardTab = it } }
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
            SongCard(own.value, model.size.scale, model.cardLook.alpha)
        } }
    }
}

@Composable
private fun SongCard(song: NowPlaying, s: Float, alpha: Float) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(song.fetchedAt) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val fade by animateFloatAsState(alpha * if (song.isPlaying) 1f else .6f, label = "card")

    Row(
        Modifier.alpha(fade).width((440 * s).dp).clip(RoundedCornerShape((16 * s).dp)).background(Night.copy(alpha = .78f)).padding((10 * s).dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size((48 * s).dp).clip(RoundedCornerShape((8 * s).dp))
                .background(Brush.linearGradient(listOf(Color(0xFF8A3B1C), Color(0xFF2E3B55)))),
            contentAlignment = Alignment.Center,
        ) {
            val art = song.artUrl ?: song.art
            if (art == null) Text("♪", color = Cream, fontSize = (22 * s).sp)
            else AsyncImage(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Column(Modifier.padding(start = (12 * s).dp, end = (4 * s).dp)) {
            Text(
                (if (song.isPlaying) "Playing on " else "Paused on ").plus(song.source).uppercase(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = SpotifyGreen, fontSize = (9 * s).sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold,
            )
            Text(song.title, color = Cream, fontSize = (17 * s).sp, lineHeight = (20 * s).sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(song.artist, color = Ash, fontSize = (13 * s).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(Modifier.padding(top = (7 * s).dp).fillMaxWidth().height((3 * s).dp).clip(CircleShape).background(Cream.copy(alpha = .2f))) {
                val part = if (song.durationMs > 0) song.progressAt(now).toFloat() / song.durationMs else 0f
                Box(Modifier.fillMaxHeight().fillMaxWidth(part).background(Ember))
            }
        }
    }
}

/** The line that is being sung, with the next one below it. */
@Composable
private fun BoxScope.SungLines(model: AppModel) {
    val song = model.nowPlaying ?: return
    val lines = model.lyrics?.ifEmpty { null } ?: return
    var index by remember(lines) { mutableIntStateOf(-1) }
    LaunchedEffect(lines, song.fetchedAt) {
        while (true) {
            val at = song.progressAt(System.currentTimeMillis())
            index = lines.indexOfLast { it.atMs <= at }
            delay(100)
        }
    }
    val s = model.size.scale
    val atBottom = model.corner == Corner.BOTTOM_LEFT || model.corner == Corner.BOTTOM_RIGHT
    val fade by animateFloatAsState(model.lyricsLook.alpha * if (song.isPlaying) 1f else .6f, label = "lyrics")
    // Clear of the card when that is at the same edge.
    val clear = (44 + 116 * s).dp
    val place = when (model.lyricsPlace) {
        LyricsPlace.TOP -> Modifier.align(Alignment.TopCenter).padding(top = if (atBottom) 36.dp else clear)
        LyricsPlace.MIDDLE -> Modifier.align(Alignment.Center)
        LyricsPlace.BOTTOM -> Modifier.align(Alignment.BottomCenter).padding(bottom = if (atBottom) clear else 36.dp)
    }
    Box(place.width(760.dp).alpha(fade)) {
        Crossfade(index, animationSpec = tween(350), label = "line") { i ->
            Column(
                Modifier.fillMaxWidth().wrapContentWidth().background(Night.copy(alpha = .6f), RoundedCornerShape((16 * s).dp)).padding((20 * s).dp, (8 * s).dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                LyricText(lines.getOrNull(i)?.text.orEmpty().ifEmpty { "♪" }, Cream, 28 * s, FontWeight.Bold)
                LyricText(lines.getOrNull(i + 1)?.text.orEmpty(), Ash, 18 * s, FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun LyricText(text: String, color: Color, size: Float, weight: FontWeight) = Text(
    text, color = color, fontSize = size.sp, lineHeight = (size * 1.25f).sp, fontWeight = weight, textAlign = TextAlign.Center,
    maxLines = 2, overflow = TextOverflow.Ellipsis, style = TextStyle(shadow = Shadow(Color.Black, blurRadius = 14f)),
    modifier = Modifier.padding(top = 4.dp),
)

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

private enum class Tab(val label: String) { VIDEOS("Videos"), ACCOUNTS("Accounts"), SETTINGS("Settings") }

@Composable
private fun Menu(model: AppModel, onCardTab: (Boolean) -> Unit) {
    var tab by remember { mutableStateOf(Tab.VIDEOS) }
    DisposableEffect(tab) { onCardTab(tab == Tab.SETTINGS); onDispose { onCardTab(false) } }
    val first = remember { FocusRequester() }
    BackHandler(model.menuOpen) { model.menuOpen = false }
    LaunchedEffect(Unit) { while (true) { model.refreshPairUrl(); delay(5000) } }
    LaunchedEffect(Unit) { first.requestFocus() }

    // The song card stays visible next to its own settings, so that you can see what you change.
    val shade = if (tab == Tab.SETTINGS) .35f else .9f
    Column(Modifier.fillMaxSize().background(Night.copy(alpha = shade)).padding(top = 28.dp)) {
        Row(Modifier.padding(horizontal = 48.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Tab.entries.filter { it != Tab.ACCOUNTS || model.canLogIn }.forEachIndexed { index, entry ->
                Choice(entry.label, tab == entry, if (index == 0) Modifier.focusRequester(first) else Modifier) { tab = entry }
            }
            if (model.phone) {
                val context = LocalContext.current
                Choice("Cast", false) { context.openCast(model) }
                Choice("Close menu", false) { model.menuOpen = false }
            }
            if (model.busy) Text("Loading…", color = Ash)
        }
        Spacer(Modifier.height(18.dp))
        when (tab) {
            Tab.VIDEOS -> Videos(model)
            Tab.ACCOUNTS -> Accounts(model)
            Tab.SETTINGS -> Settings(model)
        }
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        onClick, modifier.onTap(onClick),
        colors = ButtonDefaults.colors(
            containerColor = if (selected) Ember.copy(alpha = .3f) else Cream.copy(alpha = .1f), contentColor = Cream,
            focusedContainerColor = Ember, focusedContentColor = Night,
        ),
    ) { Text(label) }
}

@Composable
private fun Videos(model: AppModel) {
    LazyColumn(contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        if (model.youtube.configured) item { Search(model) }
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
            if (model.youtubeConnected) editing = true else model.askForYouTube()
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
                    model.spotifyProblem?.let { Text(it, color = Ember, fontSize = 14.sp) }
                    Choice("Log out", false) { model.logoutSpotify() }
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
                    Choice("Log out", false) { model.logoutYouTube() }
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
private fun PhoneCard(name: String, qr: String?, modifier: Modifier, below: @Composable () -> Unit) {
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
private fun QrCode(text: String, size: Int = 180) {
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
            .background(Night.copy(alpha = .85f), RoundedCornerShape(16.dp)).padding(20.dp),
        horizontalArrangement = Arrangement.spacedBy(32.dp),
    ) {
        Column(Modifier.width(570.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Setting("Song card") { Corner.entries.forEach { Choice(it.label, model.corner == it) { model.choose(it) } } }
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                Column(Modifier.width(306.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Setting("Size") { CardSize.entries.forEach { Choice(it.label, model.size == it) { model.choose(it) } } }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Setting("Card transparency") { Look.entries.forEach { Choice(it.label, model.cardLook == it) { model.chooseCardLook(it) } } }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                Column(Modifier.width(306.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Setting("Lyrics") {
                        Choice("Off", !model.showLyrics) { model.chooseLyrics(null) }
                        LyricsPlace.entries.forEach { Choice(it.label, model.showLyrics && model.lyricsPlace == it) { model.chooseLyrics(it) } }
                    }
                }
                if (model.showLyrics) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Setting("Lyrics transparency") { Look.entries.forEach { Choice(it.label, model.lyricsLook == it) { model.chooseLyricsLook(it) } } }
                }
            }
            val hint = when {
                model.nowPlaying == null && model.speakerNames.isNotEmpty() -> "Shows what plays on: " + model.speakerNames.joinToString(", ")
                model.nowPlaying == null -> "The card shows up when music is playing."
                model.showLyrics && model.lyrics?.isEmpty() == true -> "No timed lyrics found for this song."
                else -> null
            }
            hint?.let { Text(it, color = Ash, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        if (model.phone) Column(Modifier.width(200.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val context = LocalContext.current
            Text("Your own video", color = Cream, fontSize = 16.sp)
            Text("Tap Share in the YouTube app and pick this app.", color = Ash, fontSize = 13.sp)
            if (!model.musicAccess) {
                Text("Songs from Spotify", color = Cream, fontSize = 16.sp)
                Text("Give notification access, so that the app can see what Spotify plays. It reads no notifications.", color = Ash, fontSize = 13.sp)
                Choice("Give access", false) {
                    try {
                        context.startActivity(Intent(SystemSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    } catch (_: ActivityNotFoundException) {
                        model.message = "Look for Notification access in the phone's settings"
                    }
                }
            }
        }
        model.pairUrl?.let { url ->
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Your own video", color = Cream, fontSize = 16.sp)
                QrCode(url, 140)
                Text("Scan to send a YouTube link", color = Ash, fontSize = 12.sp)
                Text(url.removePrefix("http://"), color = Ash, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun Setting(name: String, choices: @Composable RowScope.() -> Unit) {
    Text(name, color = Cream, fontSize = 16.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), content = choices)
}
