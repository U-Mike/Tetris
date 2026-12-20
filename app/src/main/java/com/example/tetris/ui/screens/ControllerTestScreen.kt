package com.example.tetris.ui.screens

import android.graphics.Canvas
import android.os.SystemClock
import android.view.KeyEvent
import com.example.tetris.AppViewModel
import com.example.tetris.audio.Sfx
import com.example.tetris.input.KeyNames
import com.example.tetris.input.MenuInput
import com.example.tetris.input.RawInput
import com.example.tetris.ui.Renderer
import java.util.Locale
import kotlin.math.abs

/**
 * Zeigt live, was jeder verbundene Controller sendet: gedrückte Tasten, Stick-Ausschlag,
 * Trigger und wie spät die Eingaben in der App ankommen. Hilft bei "der Stein bewegt sich
 * von selbst" (Stick-Drift, Diagonalen) und "reagiert verzögert" (Bluetooth-Störungen).
 * Verlassen: Start-, Menü- oder Ansicht-Taste (bzw. Zurück auf der Fernbedienung).
 */
class ControllerTestScreen(app: AppViewModel) : Screen(app) {

    private class Info {
        val held = LinkedHashSet<Int>()
        var events = 0
        var lastKey = 0
        var lastLatency = 0L
        var maxLatency = 0L
    }

    private val infos = HashMap<String, Info>()

    private companion object {
        val EXIT_KEYS = setOf(KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_BACK)
        /** Ab diesem Ausschlag löst der Stick eine Richtung aus (wie im ControllerManager). */
        const val STICK_TRIGGER = 0.65f
    }

    override fun onRawInput(ev: RawInput): Boolean {
        if (ev.remote) return false
        val info = infos.getOrPut(ev.descriptor) { Info() }
        info.events++
        val latency = (SystemClock.uptimeMillis() - ev.time).coerceAtLeast(0)
        info.lastLatency = latency
        if (latency > info.maxLatency) info.maxLatency = latency
        if (ev.down) {
            if (ev.keyCode in EXIT_KEYS) {
                app.sfx(Sfx.MENU_BACK)
                app.pop()
                return true
            }
            info.held.add(ev.keyCode)
            info.lastKey = ev.keyCode
        } else {
            info.held.remove(ev.keyCode)
        }
        return true
    }

    override fun onMenu(input: MenuInput, slot: Int, descriptor: String) {
        if (input == MenuInput.BACK || input == MenuInput.START) { app.sfx(Sfx.MENU_BACK); app.pop() }
    }

    override fun update() = app.backdrop.update()

    override fun draw(c: Canvas, r: Renderer) {
        drawTitle(c, r, "Controller-Test")
        val list = app.controllers.connected
        val t = r.theme
        if (list.isEmpty()) {
            r.text(c, "Kein Controller verbunden – bitte einschalten", r.w / 2, r.h / 2, r.u * 4f, t.textDim)
            r.hint(c, "Zurück: Fernbedienung ◀ Zurück")
            return
        }
        val n = minOf(list.size, 4)
        val gap = r.u * 3f
        val left = r.safe.left + r.u * 4f
        val colW = (r.safe.width() - r.u * 8f - gap * (n - 1)) / n
        val top = r.safe.top + r.u * 16f
        val bottom = r.safe.bottom - r.u * 8f
        for (i in 0 until n) {
            val ctrl = list[i]
            val info = infos[ctrl.descriptor]
            val l = left + i * (colW + gap)
            r.panel(c, l, top, l + colW, bottom)
            val cx = l + colW / 2
            var y = top + r.u * 5f
            r.text(c, app.controllerName(ctrl.descriptor) ?: ctrl.name, cx, y, r.u * 3.4f, t.accent)
            y += r.u * 4f
            val slot = app.controllers.slotOf(ctrl.descriptor)
            r.text(c, if (slot >= 0) "Spieler: ${app.playerName(slot)}" else "keinem Spieler zugeordnet",
                cx, y, r.u * 2.6f, t.textDim)

            // Gedrückte Tasten
            y += r.u * 6f
            r.text(c, "GEDRÜCKT", cx, y, r.u * 2.4f, t.textDim)
            y += r.u * 4.5f
            val held = info?.held?.joinToString("  ") { KeyNames.name(it) } ?: ""
            r.text(c, held.ifEmpty { "–" }, cx, y, r.u * 3.6f, if (held.isEmpty()) t.textDim else t.text)

            // Linker Stick als Feld mit Punkt; Kreis = Auslöseschwelle
            y += r.u * 4f
            val axes = app.controllers.liveAxes[ctrl.descriptor]
            val sx = axes?.x ?: 0f
            val sy = axes?.y ?: 0f
            val box = minOf(colW * 0.42f, r.u * 18f)
            val bx = cx - box / 2
            val by = y
            r.stroke.color = t.frameColor
            r.stroke.strokeWidth = r.u * 0.3f
            c.drawRect(bx, by, bx + box, by + box, r.stroke)
            r.stroke.color = t.textDim
            c.drawCircle(cx, by + box / 2, box / 2 * STICK_TRIGGER, r.stroke)
            val active = abs(sx) >= STICK_TRIGGER || abs(sy) >= STICK_TRIGGER
            r.fill.color = if (active) t.danger else t.accent
            c.drawCircle(cx + sx * box / 2, by + box / 2 + sy * box / 2, r.u * 1.1f, r.fill)
            y += box + r.u * 4f
            val stickState = when {
                !app.settings.stickEnabled -> "Stick ist ausgeschaltet"
                active -> "Stick löst aus!"
                abs(sx) > 0.25f || abs(sy) > 0.25f -> "Stick nicht in Ruhe"
                else -> "Stick in Ruhe"
            }
            r.text(c, "Stick  X ${fmt(sx)}  Y ${fmt(sy)}", cx, y, r.u * 2.6f, t.text)
            y += r.u * 3.6f
            r.text(c, stickState, cx, y, r.u * 2.6f, if (active && app.settings.stickEnabled) t.danger else t.textDim)
            y += r.u * 4.5f
            r.text(c, "Steuerkreuz X ${fmt(axes?.hatX ?: 0f)}  Y ${fmt(axes?.hatY ?: 0f)}", cx, y, r.u * 2.6f, t.text)
            y += r.u * 3.6f
            r.text(c, "Trigger L ${fmt(axes?.lt ?: 0f)}  R ${fmt(axes?.rt ?: 0f)}", cx, y, r.u * 2.6f, t.text)

            // Ankunftszeit in der App
            y += r.u * 5.5f
            val lat = info?.lastLatency ?: 0L
            val max = info?.maxLatency ?: 0L
            r.text(c, "Verzögerung: $lat ms  (höchste $max ms)", cx, y, r.u * 2.6f,
                if (max > 60) t.danger else t.text)
            y += r.u * 3.6f
            r.text(c, "Ereignisse: ${info?.events ?: 0}", cx, y, r.u * 2.4f, t.textDim)
        }
        r.hint(c, "Tasten drücken und Stick bewegen   ·   Start / Menü ☰ = Zurück")
    }

    private fun fmt(v: Float) = String.format(Locale.GERMANY, "%+.2f", v)
}
