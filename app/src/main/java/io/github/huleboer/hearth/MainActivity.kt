package io.github.huleboer.hearth

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()
    private var player: PlayerView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (BuildConfig.DEBUG && intent.getBooleanExtra("demo", false)) model.showDemoSong()
        setContent { HearthApp(model) { player = it } }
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
