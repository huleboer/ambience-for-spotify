package io.github.huleboer.hearth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text

/** What guests can scan: your Wi-Fi, and your Jam in Spotify. Both come from the phone page, since no app may read them by itself. */
class Guests(private val store: KeyValue, private val onChange: () -> Unit = {}) {
    /** The text in the code. It holds the password, like any Wi-Fi code does. */
    val wifi: String? get() = store.get("guest_wifi")

    /** Without a [password] the network is open. An empty name removes the code. */
    fun writeWifi(name: String, password: String) {
        check(name.toByteArray().size <= 32) { "The name of a network has at most 32 letters" }
        check(password.isEmpty() || password.length in 8..63) { "A Wi-Fi password has 8 to 63 letters" }
        store.put("guest_wifi", if (name.isEmpty()) null else wifiCode(name, password))
        onChange()
    }

    /** Spotify ends a Jam without telling, so its code goes away after a day. */
    val jam: String? get() = store.get("guest_jam")?.takeIf { System.currentTimeMillis() - (store.get("guest_jam_at")?.toLongOrNull() ?: 0) in 0..86_400_000 }

    /** Takes the link out of what was pasted. Empty removes the code. */
    fun writeJam(text: String) {
        val link = if (text.isEmpty()) null else checkNotNull(jamLink(text)) { "I can't find a Spotify link in that" }
        store.put("guest_jam_at", "${System.currentTimeMillis()}")
        store.put("guest_jam", link)
        onChange()
    }

    companion object {
        private fun plain(text: String) = text.replace(Regex("""[\\;,:"]""")) { "\\" + it.value }
        fun wifiCode(name: String, password: String) = if (password.isEmpty()) "WIFI:T:nopass;S:${plain(name)};;" else "WIFI:T:WPA;S:${plain(name)};P:${plain(password)};;"
        fun jamLink(text: String) = Regex("""https://(?:open\.spotify\.com|spotify\.link|spotify\.app\.link)/[\w\-./?=&%~]{1,400}""").find(text)?.value
    }
}

private val AppModel.codes get() = listOfNotNull(wifiCode?.let { "Join the Wi-Fi" to it }, jamLink?.let { "Join the music" to it })
val AppModel.hasCodes get() = showCodes && codes.isNotEmpty()

/** Small, beside the video. */
@Composable
internal fun Codes(model: AppModel, modifier: Modifier) = Row(modifier, horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally)) {
    model.codes.forEach { (name, code) ->
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            QrCode(code, 104)
            Text(name, color = if (model.night) Amber else Cream, fontSize = 13.sp)
        }
    }
}

@Composable
internal fun GuestSettings(model: AppModel) = Column(Modifier.padding(horizontal = 48.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Setting(if (BuildConfig.STORE) "Codes beside the picture" else "Codes beside the video") {
        Choice("Off", !model.showCodes, help = "Guests only see the codes when you open this page.") { model.chooseCodes(false) }
        Choice("On", model.showCodes, help = "The codes for the Wi-Fi and the music stay on screen. Anyone who sees the TV can then join your network.") { model.chooseCodes(true) }
    }
    val pair = model.pairUrl
    if (pair == null) Text("Connect the TV to your home network first.", color = Cream)
    else Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        val card = Modifier.weight(1f)
        Code("Wi-Fi", model.wifiCode ?: "$pair/guests", if (model.wifiCode != null) "Scan to join" else "Not set up. Scan with your own phone and write the name and password once.", card)
        Code("Spotify Jam", model.jamLink ?: "$pair/guests", if (model.jamLink != null) "Scan to join, and add songs" else "Start a Jam in Spotify and copy its link. Then scan with your own phone and paste it.", card)
        model.guestUrl?.let { Code("Photos", it, "Scan to send photos to the TV", card) }
    }
    // Last, so that nobody gets here by accident.
    if (model.wifiCode != null || model.jamLink != null) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (model.wifiCode != null) Choice("Remove the Wi-Fi", false, help = "Removes the name and password of your network from this TV.") { model.removeWifi() }
        if (model.jamLink != null) Choice("Remove the Jam", false, help = "Removes the link to your Jam. Do this when the Jam is over.") { model.removeJam() }
    }
}

@Composable
private fun Code(name: String, code: String, text: String, modifier: Modifier) = Row(
    modifier.height(150.dp).background(Cream.copy(alpha = .08f), RoundedCornerShape(16.dp)).padding(12.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
) {
    QrCode(code, 126)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(name, color = Cream, fontSize = 17.sp)
        Text(text, color = Ash, fontSize = 13.sp, lineHeight = 17.sp)
    }
}
