package io.github.huleboer.hearth

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.request.allowRgb565

/** With the player "YouTube app" this only passes on to [OverYouTube]. */
open class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()
    private var player: PlayerView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val tv = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        if (this !is OverYouTube && tv && AppModel.wantsYouTubeApp(this) && enterYouTubeApp(intent)) return
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        model.over = this is OverYouTube
        model.phone = !tv ||
            BuildConfig.DEBUG && intent.getBooleanExtra("phone", false)
        // The same wide picture as on a TV, also when the phone's screen is mirrored to one.
        if (model.phone) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        if (savedInstanceState == null) openShared(intent)
        if (BuildConfig.DEBUG && intent.getBooleanExtra("demo", false)) model.showDemoSong(intent.getStringExtra("title"))
        if (BuildConfig.DEBUG && intent.getBooleanExtra("pub", false)) model.showDemoPub()
        // Coil would take a quarter of the memory for covers and thumbnails.
        SingletonImageLoader.setSafe { context ->
            ImageLoader.Builder(context).memoryCache { MemoryCache.Builder().maxSizePercent(context, .08).build() }.allowRgb565(true).build()
        }
        setContent { HearthApp(model, ::changePlayer) { player = it } }
    }

    /** False if the YouTube app isn't there after all. */
    private fun enterYouTubeApp(from: Intent?): Boolean {
        if (!YouTubeApp(this).installed) return false
        startActivity(Intent(this, OverYouTube::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtras(from?.extras ?: Bundle.EMPTY).putExtra("action", from?.action.orEmpty()))
        finish()
        return true
    }

    private fun changePlayer(to: Player) {
        model.choose(to)
        model.stop() // the phone page must be free for the other screen
        if (to == Player.YOUTUBE) { if (!enterYouTubeApp(null)) { model.choose(Player.BUILT_IN); model.start() } }
        else { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (this is OverYouTube && intent.hasExtra("action")) model.opened++
        openShared(intent)
    }

    private fun openShared(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND || this is OverYouTube && intent.getStringExtra("action") == Intent.ACTION_SEND) model.playShared(intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && model.phone) WindowCompat.getInsetsController(window, window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onStart() {
        super.onStart()
        player?.onResume()
        model.start()
    }

    override fun onStop() {
        player?.onPause()
        model.stop()
        super.onStop()
    }
}
