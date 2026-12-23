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

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()
    private var player: PlayerView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        model.phone = !packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
            BuildConfig.DEBUG && intent.getBooleanExtra("phone", false)
        // The same wide picture as on a TV, also when the phone's screen is mirrored to one.
        if (model.phone) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        if (savedInstanceState == null) openShared(intent)
        if (BuildConfig.DEBUG && intent.getBooleanExtra("demo", false)) model.showDemoSong(intent.getStringExtra("title"))
        setContent { HearthApp(model) { player = it } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openShared(intent)
    }

    private fun openShared(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND) model.playShared(intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty())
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

    override fun onDestroy() {
        player?.destroy()
        player = null
        super.onDestroy()
    }
}
