package com.pulsesweeper.ui

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.window.OnBackInvokedDispatcher
import com.pulsesweeper.PulseSweeper
import com.pulsesweeper.PulseSweeperConfig

/**
 * Ready-made immersive host for the game. Launch it with [PulseSweeper.launch].
 * Declared (non-exported) in the library manifest, so it merges into the host app automatically.
 */
class PulseSweeperActivity : Activity() {

    private lateinit var gameView: PulseSweeperView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cfg = PulseSweeperConfig.fromBundle(intent.getBundleExtra(EXTRA_CONFIG))
        window.decorView.setBackgroundColor(Theme.BG_BOTTOM)
        if (cfg.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        gameView = PulseSweeperView(this)
        gameView.config = cfg
        gameView.listener = PulseSweeper.listener
        gameView.onExitRequested = { finish() }
        setContentView(gameView)
        gameView.requestFocus()

        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
                onGameBack()
            }
        }
    }

    private fun onGameBack() {
        if (!gameView.handleBack()) gameView.exit()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        onGameBack()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_FULLSCREEN
            )
    }

    override fun onPause() {
        super.onPause()
        gameView.pause()
    }

    override fun onDestroy() {
        gameView.release()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_CONFIG = "com.pulsesweeper.EXTRA_CONFIG"
    }
}
