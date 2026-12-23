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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay

val BAR_WIDTH = 290.dp

/** The bar menu and the last check-ins, on the side where the song card isn't. */
@Composable
internal fun BoxScope.BarSide(model: AppModel, right: Boolean) {
    // Moves a few pixels now and then, against burn-in.
    var step by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(120_000); step = (step + 1) % 3 } }
    val box = Modifier.width(BAR_WIDTH).clip(RoundedCornerShape(16.dp)).background(Night.copy(alpha = .78f))
    Column(
        // Below the clock.
        Modifier.align(if (right) Alignment.BottomEnd else Alignment.BottomStart).padding(28.dp + (step * 4).dp, 24.dp).padding(top = 56.dp).alpha(model.cardLook.alpha.coerceAtLeast(.65f)),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (model.barPlace.side && model.hasBarMenu) {
            if (model.barSource == BarSource.PICTURE) AsyncImage(
                model.barPicture, "Bar menu", box.heightIn(max = if (model.hasCodes) 190.dp else 330.dp), contentScale = ContentScale.Fit, colorFilter = if (model.night) NIGHT_LIGHT else null,
            ) else {
                val pages = remember(model.barMenu, model.hasCodes) { Pub.pages(model.barMenu, if (model.hasCodes) 140 else 290) }
                val page = turning(pages.size)
                Crossfade(page, box.padding(16.dp, 12.dp), tween(900), label = "menu") { shown -> BarPage(pages.getOrNull(shown).orEmpty(), model.night) }
            }
        }
        if (model.showCheckins && model.checkins.isNotEmpty()) Column(box.padding(16.dp, 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("CHECKED IN ON UNTAPPD", color = if (model.night) Amber.copy(alpha = .7f) else Ember, fontSize = 9.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold)
            model.checkins.forEach { Line(BarItem(it.beer, it.who + if (it.brewery.isEmpty()) "" else " · ${it.brewery}"), model.night) }
        }
        if (model.hasCodes) Codes(model, box.padding(12.dp))
    }
}

/** The page that is up now, out of [count]. */
@Composable
private fun turning(count: Int): Int {
    var page by remember(count) { mutableIntStateOf(0) }
    LaunchedEffect(count) { while (count > 1) { delay(12_000); page = (page + 1) % count } }
    return page
}

@Composable
private fun BarPage(sections: List<BarSection>, night: Boolean) = Column {
    sections.forEach { section ->
        if (section.title.isNotEmpty()) Box(Modifier.height(Pub.TITLE.dp), contentAlignment = Alignment.CenterStart) {
            Text(section.title.uppercase(), color = if (night) Amber.copy(alpha = .7f) else Ember, fontSize = 12.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        section.items.forEach { Line(it, night) }
    }
}

@Composable
private fun Line(item: BarItem, night: Boolean) = Row(Modifier.fillMaxWidth().height(Pub.height(item).dp), verticalAlignment = Alignment.Top) {
    Column(Modifier.weight(1f).padding(end = 10.dp)) {
        Text(item.name, color = if (night) Amber else Cream, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (item.detail.isNotEmpty()) Text(item.detail, color = if (night) Amber.copy(alpha = .7f) else Ash, fontSize = 11.sp, lineHeight = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Text(item.price, color = if (night) Amber else Cream, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, maxLines = 1)
}

/** The whole menu over the video for a moment at each new song. A long menu goes on where it was at the song before. */
@Composable
internal fun BarBetweenSongs(model: AppModel) {
    val song = model.nowPlaying?.let { it.title to it.artist }
    var last by remember { mutableStateOf(song) }
    var up by remember { mutableStateOf(false) }
    var round by remember { mutableIntStateOf(0) }
    LaunchedEffect(song, model.barPlace) {
        val new = song != null && last != null && song != last
        if (song != null) last = song
        if (new && model.barPlace.between && model.hasBarMenu) {
            round++
            up = true
            delay(12_000)
        }
        up = false
    }
    AnimatedVisibility(up && !model.menuOpen, enter = fadeIn(tween(700)), exit = fadeOut(tween(1200))) {
        Box(Modifier.fillMaxSize().background(Night.copy(alpha = .93f)).padding(48.dp, 32.dp), contentAlignment = Alignment.Center) {
            if (model.barSource == BarSource.PICTURE) AsyncImage(
                model.barPicture, "Bar menu", Modifier.fillMaxSize(), contentScale = ContentScale.Fit, colorFilter = if (model.night) NIGHT_LIGHT else null,
            ) else {
                val spreads = remember(model.barMenu) { Pub.pages(model.barMenu, 440).chunked(2) }
                Row(horizontalArrangement = Arrangement.spacedBy(56.dp)) {
                    spreads.getOrNull((round - 1).coerceAtLeast(0) % spreads.size.coerceAtLeast(1))?.forEach { Box(Modifier.width(380.dp)) { BarPage(it, model.night) } }
                }
            }
        }
    }
}

@Composable
internal fun PubSettings(model: AppModel) = Row(Modifier.padding(horizontal = 48.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Setting("Bar menu") { BarPlace.entries.forEach { Choice(it.label, model.barPlace == it, help = it.help) { model.choose(it) } } }
        if (model.barSources.size > 1) Setting("Show") { model.barSources.forEach { Choice(it.label, model.barSource == it, help = it.help) { model.choose(it) } } }
        if (model.untappdReady) Setting("Last two check-ins on Untappd") {
            Choice("Off", !model.showCheckins, help = "Nobody's check-ins are shown.") { model.chooseCheckins(false) }
            Choice("On", model.showCheckins, help = "Who last checked in a beer here, with first name and initial, and a short cheers for each new one.") { model.chooseCheckins(true) }
        }
        val hint = when {
            model.untappdProblem != null -> model.untappdProblem
            model.barSources.isEmpty() -> "There is no menu yet. Scan the code, open Bar menu, and write it or take a picture of it."
            !model.untappdReady -> "Beers and check-ins can come from Untappd too, if the bar has Untappd for Business. Connect it on your phone."
            else -> null
        }
        hint?.let { Text(it, color = Ash, fontSize = 14.sp) }
    }
    model.pairUrl?.let { url -> PhoneCard("Your bar menu", url, Modifier.width(260.dp)) { Text("Scan, then open Bar menu", color = Cream, fontSize = 14.sp) } }
}
