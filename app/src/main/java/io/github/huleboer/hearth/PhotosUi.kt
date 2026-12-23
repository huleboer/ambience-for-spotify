package io.github.huleboer.hearth

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import kotlinx.coroutines.delay

private fun request(context: android.content.Context, photo: Photo, width: Int, height: Int) = ImageRequest.Builder(context)
    .data(photo.file ?: photo.url).size(width, height).allowRgb565(false) // that shows stripes in a sky
    .memoryCacheKey("${photo.id} $width").apply {
        // Google's address changes every hour, the photo doesn't.
        if (photo.url != null) diskCacheKey(photo.id)
        photo.token?.let { httpHeaders(NetworkHeaders.Builder().set("Authorization", "Bearer $it").build()) }
    }.build()

/** Photos over the video. [waiting] is while the music video that comes next is still loading. */
@Composable
internal fun Slideshow(model: AppModel, waiting: Boolean, onShown: (Boolean) -> Unit) {
    val song = model.nowPlaying?.let { it.title to it.artist }
    var last by remember { mutableStateOf(song) }
    var between by remember { mutableStateOf(false) }
    LaunchedEffect(song, model.photoShow) {
        between = false
        val new = song != null && last != null && song != last
        if (song != null) last = song
        if (new && model.photoShow == PhotoShow.BETWEEN) {
            // After the bar menu, if that comes between the songs too.
            if (model.barPlace.between && model.hasBarMenu) delay(12_500)
            between = true
            delay(3 * BETWEEN_SECONDS * 1_000L)
            between = false
        }
    }
    val up = model.deck.now != null && (between || model.photosFill || waiting && model.photoShow == PhotoShow.NO_VIDEO || model.linksUp && model.photoShow != PhotoShow.OFF)
    LaunchedEffect(up) { onShown(up) }
    val context = LocalContext.current
    val photo = model.deck.now
    LaunchedEffect(photo?.id, up, model.photoSeconds) {
        if (!up || photo == null) return@LaunchedEffect
        model.deck.next?.let { SingletonImageLoader.get(context).enqueue(request(context, it, 1920, 1080)) }
        delay((if (between) BETWEEN_SECONDS else model.photoSeconds) * 1_000L)
        model.turnPhoto(1)
    }
    AnimatedVisibility(up, enter = fadeIn(tween(1500)), exit = fadeOut(tween(1500))) {
        // Keeps the last one while it fades out.
        var shown by remember { mutableStateOf(photo) }
        if (photo != null) shown = photo
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            Crossfade(shown, animationSpec = tween(1500), label = "photo") { it?.let { Picture(it, model) } }
        }
    }
}

/** The song's cover in place of YouTube's links to other videos, when there are no photos to show. */
@Composable
internal fun CoverOverLinks(model: AppModel, up: Boolean) = AnimatedVisibility(up, enter = fadeIn(tween(900)), exit = fadeOut(tween(1500))) {
    val art = model.nowPlaying?.let { it.artUrl ?: it.art }
    val filter = if (model.night) NIGHT_LIGHT else null
    Box(Modifier.fillMaxSize().background(Night), contentAlignment = Alignment.Center) {
        Crossfade(art, animationSpec = tween(900), label = "cover") {
            if (it != null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val context = LocalContext.current
                AsyncImage(remember(it) { ImageRequest.Builder(context).data(it).size(32, 18).memoryCacheKey("$it small").build() }, null, Modifier.fillMaxSize().alpha(.35f), contentScale = ContentScale.Crop, colorFilter = filter)
                AsyncImage(it, null, Modifier.size(300.dp).clip(RoundedCornerShape(16.dp)), contentScale = ContentScale.Crop, colorFilter = filter)
            }
        }
    }
}

/** The whole photo, with a blurred copy of it around: a tiny picture, stretched. */
@Composable
private fun Picture(photo: Photo, model: AppModel) = Box(Modifier.fillMaxSize()) {
    val context = LocalContext.current
    val filter = if (model.night) NIGHT_LIGHT else null
    AsyncImage(remember(photo.id) { request(context, photo, 32, 18) }, null, Modifier.fillMaxSize().alpha(.45f), contentScale = ContentScale.Crop, colorFilter = filter)
    AsyncImage(
        remember(photo.id) { request(context, photo, 1920, 1080) }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, colorFilter = filter,
        onError = { model.photoFailed(photo) },
    )
}

private const val BETWEEN_SECONDS = 6

@Composable
internal fun PhotoSettings(model: AppModel) = Row(Modifier.padding(horizontal = 48.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Show photos", color = Cream, fontSize = 16.sp)
        PhotoShow.entries.filter { !BuildConfig.STORE || it == PhotoShow.OFF || it == PhotoShow.ALWAYS }.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { row.forEach { Choice(it.label, model.photoShow == it, help = it.help) { model.choose(it) } } }
        }
        Setting("A new photo every") { listOf(8 to "8 s", 15 to "15 s", 30 to "30 s", 60 to "1 min").forEach { (s, name) -> Choice(name, model.photoSeconds == s, help = "Each photo stays for this long." + if (BuildConfig.STORE) "" else " Between songs it is always 6 seconds.") { model.choosePhotoSeconds(s) } } }
        val count = listOfNotNull(
            model.ownCount.takeIf { it > 0 }?.let { "$it sent from phones" }, model.googleCount.takeIf { it > 0 }?.let { "$it from Google Photos" },
        ).joinToString(", ")
        Text(
            when {
                model.photosProblem != null -> model.photosProblem!!
                count.isEmpty() -> "There are no photos yet. Scan a code to add some."
                model.photoShow == PhotoShow.NO_VIDEO && !model.musicVideos -> "$count. Music videos are off, so the photos are always on. You can turn them on under Player."
                else -> "$count. Left and right change the photo while they are on screen."
            }, color = if (model.photosProblem != null) Ember else Ash, fontSize = 14.sp,
        )
        if (!model.google.configured && !BuildConfig.STORE) Text("Albums from Google Photos need a Google app ID, see the README.", color = Ash, fontSize = 13.sp)
    }
    model.guestUrl?.let { PhoneCard("From phones", it, Modifier.width(230.dp)) { Text("Guests can scan this too. It only lets them send photos.", color = Cream, fontSize = 13.sp) } }
    if (model.google.configured) PhoneCard("Google Photos", if (model.googleConnected) model.googleAlbums else model.googleUrl, Modifier.width(230.dp)) {
        if (model.googleConnected) {
            Text(if (model.googleReady) "Connected. Scan to change the albums" else "Scan to pick the albums", color = Cream, fontSize = 13.sp)
            Choice("Disconnect", false, help = "Removes the login and Google's photos from this TV. Your albums aren't touched.") { model.logoutGooglePhotos() }
        } else {
            Text("Scan to log in and pick albums", color = Cream, fontSize = 13.sp)
        }
    }
}
