package io.github.huleboer.hearth

import android.graphics.Bitmap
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
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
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

@Composable
fun HearthApp(model: AppModel, onPlayer: (PlayerView) -> Unit) {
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
            var cardTab by remember { mutableStateOf(false) }
            NowPlayingCard(model, visible = !model.menuOpen || cardTab)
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
            SongCard(own.value, model.size.scale)
        } }
    }
}

@Composable
private fun SongCard(song: NowPlaying, s: Float) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(song.fetchedAt) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val fade by animateFloatAsState(if (song.isPlaying) 1f else .6f, label = "paused")

    Row(
        Modifier.alpha(fade).width((330 * s).dp).clip(RoundedCornerShape((16 * s).dp)).background(Night.copy(alpha = .78f)).padding((10 * s).dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size((76 * s).dp).clip(RoundedCornerShape((8 * s).dp))
                .background(Brush.linearGradient(listOf(Color(0xFF8A3B1C), Color(0xFF2E3B55)))),
            contentAlignment = Alignment.Center,
        ) {
            if (song.artUrl == null) Text("♪", color = Cream, fontSize = (34 * s).sp)
            else AsyncImage(song.artUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Column(Modifier.padding(start = (12 * s).dp, end = (4 * s).dp)) {
            Text(
                if (song.isPlaying) "PLAYING ON SPOTIFY" else "PAUSED ON SPOTIFY",
                color = SpotifyGreen, fontSize = (9 * s).sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold,
            )
            Text(song.title, color = Cream, fontSize = (17 * s).sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.artist, color = Ash, fontSize = (13 * s).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(Modifier.padding(top = (7 * s).dp).fillMaxWidth().height((3 * s).dp).clip(CircleShape).background(Cream.copy(alpha = .2f))) {
                val part = if (song.durationMs > 0) song.progressAt(now).toFloat() / song.durationMs else 0f
                Box(Modifier.fillMaxHeight().fillMaxWidth(part).background(Ember))
            }
        }
    }
}

// --- Menu

private enum class Tab(val label: String) { VIDEOS("Videos"), ACCOUNTS("Accounts"), CARD("Song card") }

@Composable
private fun Menu(model: AppModel, onCardTab: (Boolean) -> Unit) {
    var tab by remember { mutableStateOf(Tab.VIDEOS) }
    DisposableEffect(tab) { onCardTab(tab == Tab.CARD); onDispose { onCardTab(false) } }
    val first = remember { FocusRequester() }
    BackHandler { model.menuOpen = false }
    LaunchedEffect(Unit) { first.requestFocus() }

    // The song card stays visible next to its own settings, so that you can see what you change.
    val shade = if (tab == Tab.CARD) .35f else .9f
    Column(Modifier.fillMaxSize().background(Night.copy(alpha = shade)).padding(top = 28.dp)) {
        Row(Modifier.padding(horizontal = 48.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Tab.entries.forEachIndexed { index, entry ->
                Choice(entry.label, tab == entry, if (index == 0) Modifier.focusRequester(first) else Modifier) { tab = entry }
            }
            if (model.busy) Text("Loading…", color = Ash)
        }
        Spacer(Modifier.height(18.dp))
        when (tab) {
            Tab.VIDEOS -> Videos(model)
            Tab.ACCOUNTS -> Accounts(model)
            Tab.CARD -> CardSettings(model)
        }
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        onClick, modifier,
        colors = ButtonDefaults.colors(
            containerColor = if (selected) Ember.copy(alpha = .3f) else Cream.copy(alpha = .1f), contentColor = Cream,
            focusedContainerColor = Ember, focusedContentColor = Night,
        ),
    ) { Text(label) }
}

@Composable
private fun Videos(model: AppModel) {
    LazyColumn(contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        item { Search(model) }
        if (model.resultsTitle.isNotEmpty()) item(key = "results") { VideoRow(model.resultsTitle, model.results, model) }
        item(key = "presets") { VideoRow("Fireplaces", PRESETS, model) }
        if (model.recent.isNotEmpty()) item(key = "recent") { VideoRow("Recently shown", model.recent, model) }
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
        listOf("Fireplace 4K", "Christmas", "Campfire", "Aquarium").forEach { word ->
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
        onClick, Modifier.width(196.dp),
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
    LaunchedEffect(Unit) { while (true) { model.refreshPairUrl(); delay(5000) } }
    Row(Modifier.padding(horizontal = 48.dp), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
        val code = model.deviceCode
        Column(Modifier.width(270.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val url = if (code != null) code.url else model.pairUrl
            if (url == null) Text("Connect the TV to your home network to log in with your phone.", color = Cream)
            else {
                QrCode(url)
                Text(
                    if (code != null) "Scan and enter this code" else "Scan with your phone to log in",
                    color = Cream, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 12.dp),
                )
                if (code != null) Text(code.userCode, color = Ember, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text(url.removePrefix("http://").removePrefix("https://"), color = Ash, fontSize = 13.sp)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Account("Spotify", "Shows the song that is playing, on any of your devices.", model.spotifyConnected, model.spotifyProblem) {
                if (model.spotifyConnected) Choice("Log out", false) { model.logoutSpotify() }
            }
            Account("YouTube", "For search and your own playlists. The fireplaces work without it.", model.youtubeConnected, null) {
                if (model.youtubeConnected) Choice("Log out", false) { model.logoutYouTube() }
                else if (model.youtube.configured && code == null) Choice("Get a login code", false) { model.loginYouTube() }
            }
            Text("The phone page can also send any YouTube link to the TV.", color = Ash, fontSize = 14.sp)
        }
    }
}

@Composable
private fun Account(name: String, about: String, connected: Boolean, problem: String?, action: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Cream.copy(alpha = .08f), RoundedCornerShape(16.dp)).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, color = Cream, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(if (connected) "Connected" else "Not connected", color = if (connected) SpotifyGreen else Ash, fontSize = 14.sp, modifier = Modifier.padding(start = 12.dp))
        }
        Text(about, color = Ash, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))
        problem?.let { Text(it, color = Ember, fontSize = 14.sp, modifier = Modifier.padding(bottom = 10.dp)) }
        action()
    }
}

@Composable
private fun QrCode(text: String) {
    val image = remember(text) {
        val bits = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2))
        Bitmap.createBitmap(bits.width, bits.height, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until height) for (x in 0 until width) setPixel(x, y, if (bits[x, y]) 0xFF1B1210.toInt() else -1)
        }.asImageBitmap()
    }
    Image(image, "QR code", Modifier.size(210.dp).clip(RoundedCornerShape(12.dp)), filterQuality = FilterQuality.None)
}

@Composable
private fun CardSettings(model: AppModel) {
    // Centred, to stay clear of the card in every corner.
    Column(Modifier.fillMaxSize().wrapContentSize(BiasAlignment(0f, -.35f)).background(Night.copy(alpha = .85f), RoundedCornerShape(16.dp)).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Where", color = Cream, fontSize = 18.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Corner.entries.forEach { Choice(it.label, model.corner == it) { model.choose(it) } } }
        Text("Size", color = Cream, fontSize = 18.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { CardSize.entries.forEach { Choice(it.label, model.size == it) { model.choose(it) } } }
        if (model.nowPlaying == null) Text("The card shows up when Spotify is playing.", color = Ash, fontSize = 14.sp)
    }
}
