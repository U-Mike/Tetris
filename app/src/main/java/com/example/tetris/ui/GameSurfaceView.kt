package com.example.tetris.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.os.Build
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.tetris.AppViewModel

/**
 * Zeichenfläche mit eigenem Render-Thread.
 * Fester Zeitschritt: Logik läuft exakt mit 60 Hz (unabhängig von der Display-Rate),
 * gezeichnet wird so oft wie das Display es erlaubt (VSync über lockHardwareCanvas).
 */
@SuppressLint("ViewConstructor")
class GameSurfaceView(context: Context, private val vm: AppViewModel) :
    SurfaceView(context), SurfaceHolder.Callback, Runnable {

    private companion object {
        const val STEP_NANOS = 1_000_000_000L / 60
        const val MAX_STEPS_PER_FRAME = 5
    }

    private val renderer = Renderer(vm.settings)
    private var thread: Thread? = null
    @Volatile private var running = false

    // Sichere Ränder (Display-Cutouts / Systemleisten)
    @Volatile private var insetL = 0
    @Volatile private var insetT = 0
    @Volatile private var insetR = 0
    @Volatile private var insetB = 0

    init {
        holder.addCallback(this)
        // Unter API 26 (z. B. Fire TV Stick 4K / Fire OS 6) gibt es kein lockHardwareCanvas:
        // Software-Rendering in 720p, das Hochskalieren erledigt der Hardware-Compositor gratis.
        if (Build.VERSION.SDK_INT < 26) {
            val dm = resources.displayMetrics
            val longSide = maxOf(dm.widthPixels, dm.heightPixels)
            if (longSide > 1280) {
                val shortSide = minOf(dm.widthPixels, dm.heightPixels) * 1280 / longSide
                if (dm.widthPixels >= dm.heightPixels) holder.setFixedSize(1280, shortSide)
                else holder.setFixedSize(shortSide, 1280)
            }
        }
        isFocusable = false // Eingaben laufen über die Activity → ControllerManager
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val i = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            insetL = i.left; insetT = i.top; insetR = i.right; insetB = i.bottom
            insets
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        running = true
        thread = Thread(this, "GameLoop").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        running = false
        try { thread?.join(500) } catch (_: InterruptedException) { }
        thread = null
    }

    override fun run() {
        var last = System.nanoTime()
        var accumulator = 0L
        while (running) {
            val loopStart = System.nanoTime()
            // Zuerst auf einen freien Bildpuffer warten (blockiert ggf. bis zum VSync) – erst
            // DANACH Eingaben und Logik verarbeiten. So landet ein Tastendruck schon im nächsten
            // Bild statt erst im übernächsten.
            val canvas = try {
                if (Build.VERSION.SDK_INT >= 26) holder.lockHardwareCanvas() else holder.lockCanvas()
            } catch (e: Exception) { null }

            val now = System.nanoTime()
            accumulator += now - last
            last = now
            // Nach Hängern nicht unendlich nachholen ("Spiral of death" vermeiden)
            if (accumulator > STEP_NANOS * MAX_STEPS_PER_FRAME) accumulator = STEP_NANOS * MAX_STEPS_PER_FRAME
            while (accumulator >= STEP_NANOS) {
                vm.tick()
                accumulator -= STEP_NANOS
            }

            if (vm.exitRequested) {
                vm.exitRequested = false
                post { (context as? Activity)?.finish() }
            }

            if (canvas != null) {
                try {
                    renderer.begin(canvas, insetL, insetT, insetR, insetB, vm.frame)
                    vm.render(canvas, renderer)
                } finally {
                    try { holder.unlockCanvasAndPost(canvas) } catch (_: Exception) { }
                }
            }

            // Nicht VSync-gebunden (z. B. Fläche fehlt) → CPU schonen
            val spent = System.nanoTime() - loopStart
            if (spent < STEP_NANOS / 2) {
                try { Thread.sleep((STEP_NANOS / 2 - spent) / 1_000_000L) } catch (_: InterruptedException) { }
            }
        }
    }
}
