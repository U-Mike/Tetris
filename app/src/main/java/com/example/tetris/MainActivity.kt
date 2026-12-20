package com.example.tetris

import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModelProvider
import com.example.tetris.ui.GameSurfaceView

/**
 * Einzige Activity. Vollbild, Querformat, leitet Controller-Events an den
 * ControllerManager weiter. Die gesamte UI wird auf der GameSurfaceView gezeichnet.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var vm: AppViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        vm = ViewModelProvider(this)[AppViewModel::class.java]
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(GameSurfaceView(this, vm))
        hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemBars()
        } else {
            // Overlay/Home: Loslassen kommt nicht mehr an → nichts darf "hängen" bleiben
            vm.controllers.resetStates()
            vm.requestPause()
        }
    }

    override fun onResume() {
        super.onResume()
        vm.sound.setMusicActive(true)
        vm.onAppResumed() // zählt die Rückkehr (Update-Erlaubnis) und sucht ggf. nach Updates
    }

    override fun onPause() {
        vm.requestPause()
        vm.sound.setMusicActive(false)
        super.onPause()
    }

    /** Gamepad-Tasten abfangen, bevor das System sie verarbeitet (z. B. B → "Zurück"). */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        vm.controllers.onKeyEvent(event) || super.dispatchKeyEvent(event)

    /** D-Pad-Hat, Analogsticks und Trigger. */
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        vm.controllers.onMotionEvent(event) || super.dispatchGenericMotionEvent(event)
}
