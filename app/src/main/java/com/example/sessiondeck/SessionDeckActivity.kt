package com.example.sessiondeck

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.example.ShizuMacroApp
import com.example.dualweb.DualWebActivity
import com.example.ui.theme.ShizuMacroTheme
import kotlinx.coroutines.launch

/**
 * Dedicated 6-Slot Party Session Deck Activity:
 * - Mounts the Application-scoped [SessionDeckPool.hostContainer] so all 6 isolated party slots
 *   remain attached & `View.VISIBLE` at full `MATCH_PARENT`.
 * - Supports Picture-in-Picture (PiP) 16:9 Mini-Deck so pressing Home keeps the Activity resumed
 *   while all 6 slots stay maximally cooled (`viewedSlotIndex = null`).
 * - Supports OLED Stealth Mode (`FLAG_KEEP_SCREEN_ON`, `screenBrightness = 0.01f`, `#000000` cover).
 * - Never calls `webView.onPause()` or `WebView.pauseTimers()` in `onPause()`; only flushes cookies.
 */
class SessionDeckActivity : ComponentActivity() {

    private lateinit var app: ShizuMacroApp
    private var isInPipMode by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        app = application as ShizuMacroApp
        isInPipMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            isInPictureInPictureMode
        } else {
            false
        }

        // Keep auto-enter PiP synced whenever at least 1 party slot is active on API 31+
        lifecycleScope.launch {
            app.sessionDeckPool.state.collect { st ->
                updateAutoPipParams(enableAutoEnter = st.activeCount > 0)
            }
        }

        setContent {
            val state by app.sessionDeckPool.state.collectAsState()

            LaunchedEffect(state.stealthModeActive) {
                applyStealthWindowAttributes(state.stealthModeActive)
            }

            ShizuMacroTheme {
                SessionDeckScreen(
                    pool = app.sessionDeckPool,
                    state = state,
                    isInPipMode = isInPipMode,
                    onEnterPip = { enterMiniDeckPip() },
                    onJumpToDualFlyff = {
                        app.sessionDeckPool.setStealthMode(false)
                        app.sessionDeckPool.setViewedSlot(null)
                        app.sessionDeckPool.flushAllCookies()
                        startActivity(DualWebActivity.createIntent(this, startAdjacentSplit = false))
                    },
                    onExitToHome = {
                        app.sessionDeckPool.setStealthMode(false)
                        app.sessionDeckPool.setViewedSlot(null)
                        finish()
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        isInPipMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            isInPictureInPictureMode
        } else {
            false
        }
        applyStealthWindowAttributes(app.sessionDeckPool.state.value.stealthModeActive)
    }

    override fun onPause() {
        // NEVER pause WebViews or WebView timers — only flush cookies to disk.
        app.sessionDeckPool.flushAllCookies()
        super.onPause()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.O..Build.VERSION_CODES.R) {
            if (app.sessionDeckPool.state.value.activeCount > 0) {
                enterMiniDeckPip()
            }
        }
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipMode = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            app.sessionDeckPool.setStealthMode(false)
            app.sessionDeckPool.setViewedSlot(null)
        }
    }

    private fun enterMiniDeckPip() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        app.sessionDeckPool.setStealthMode(false)
        app.sessionDeckPool.setViewedSlot(null)
        runCatching {
            val builder = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                builder.setAutoEnterEnabled(app.sessionDeckPool.state.value.activeCount > 0)
            }
            enterPictureInPictureMode(builder.build())
        }
    }

    private fun updateAutoPipParams(enableAutoEnter: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        runCatching {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .setAutoEnterEnabled(enableAutoEnter)
                .build()
            setPictureInPictureParams(params)
        }
    }

    private fun applyStealthWindowAttributes(stealthActive: Boolean) {
        if (stealthActive) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        window.attributes = window.attributes.apply {
            screenBrightness = if (stealthActive) {
                0.01f
            } else {
                WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
        }
    }

    companion object {
        fun createIntent(context: Context): Intent =
            Intent(context, SessionDeckActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
    }
}
