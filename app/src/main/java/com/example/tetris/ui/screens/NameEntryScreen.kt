package com.example.tetris.ui.screens

import android.graphics.Canvas
import android.graphics.RectF
import com.example.tetris.AppViewModel
import com.example.tetris.audio.Sfx
import com.example.tetris.data.Settings
import com.example.tetris.input.MenuInput
import com.example.tetris.ui.Renderer

/**
 * Bildschirmtastatur für Namen – komplett per Steuerkreuz bedienbar.
 *  A = Zeichen / Taste auslösen, B = löschen (bei leerem Feld: abbrechen),
 *  Start = übernehmen.
 */
class NameEntryScreen(
    app: AppViewModel,
    private val title: String,
    initial: String,
    private val maxLength: Int = Settings.MAX_NAME_LENGTH,
    private val onDone: (String) -> Unit,
) : Screen(app) {

    private companion object {
        val CHAR_ROWS = listOf("ABCDEFGHIJ", "KLMNOPQRST", "UVWXYZÄÖÜ-", "0123456789")
        val ACTIONS = listOf("Leerzeichen", "⌫ Löschen", "Aa", "✓ OK")
        const val ACTION_ROW = 4
    }

    private val text = StringBuilder(initial.take(maxLength))
    private var upper = initial.isEmpty()
    private var row = 0
    private var col = 0
    private val key = RectF()

    private fun rowSize(r: Int) = if (r == ACTION_ROW) ACTIONS.size else CHAR_ROWS[r].length

    override fun update() = app.backdrop.update()

    override fun onMenu(input: MenuInput, slot: Int, descriptor: String) {
        when (input) {
            MenuInput.UP, MenuInput.DOWN -> {
                val from = row
                row = if (input == MenuInput.UP) (row + 4) % 5 else (row + 1) % 5
                // Spalte proportional zwischen Zeichen- und Aktionszeile übertragen
                col = when {
                    row == ACTION_ROW && from != ACTION_ROW -> col * ACTIONS.size / 10
                    row != ACTION_ROW && from == ACTION_ROW -> col * 10 / ACTIONS.size + 1
                    else -> col
                }.coerceIn(0, rowSize(row) - 1)
                app.sfx(Sfx.MENU_MOVE)
            }
            MenuInput.LEFT, MenuInput.RIGHT -> {
                val n = rowSize(row)
                col = (col + (if (input == MenuInput.LEFT) -1 else 1) + n) % n
                app.sfx(Sfx.MENU_MOVE)
            }
            MenuInput.CONFIRM -> press()
            MenuInput.BACK -> if (text.isNotEmpty()) backspace() else { app.sfx(Sfx.MENU_BACK); app.pop() }
            MenuInput.START -> finish()
        }
    }

    private fun press() {
        if (row == ACTION_ROW) {
            when (col) {
                0 -> type(' ')
                1 -> backspace()
                2 -> { upper = !upper; app.sfx(Sfx.MENU_MOVE) }
                3 -> finish()
            }
            return
        }
        val ch = CHAR_ROWS[row][col]
        type(if (upper) ch else ch.lowercaseChar())
        if (upper && ch.isLetter()) upper = false // nach dem ersten Großbuchstaben klein weiter
    }

    private fun type(ch: Char) {
        if (text.length >= maxLength) return
        if (ch == ' ' && (text.isEmpty() || text.last() == ' ')) return
        text.append(ch)
        app.sfx(Sfx.MENU_SELECT)
    }

    private fun backspace() {
        if (text.isEmpty()) return
        text.deleteCharAt(text.length - 1)
        if (text.isEmpty()) upper = true
        app.sfx(Sfx.MENU_BACK)
    }

    private fun finish() {
        val name = text.toString().trim()
        if (name.isNotEmpty()) onDone(name)
        app.sfx(Sfx.MENU_SELECT)
        app.pop()
    }

    override fun draw(c: Canvas, r: Renderer) {
        drawTitle(c, r, title)
        val t = r.theme

        // Eingabefeld mit blinkendem Cursor
        val fieldW = r.u * 70f
        val fieldTop = r.safe.top + r.u * 15f
        r.panel(c, r.w / 2 - fieldW / 2, fieldTop, r.w / 2 + fieldW / 2, fieldTop + r.u * 10f)
        val cursor = if ((r.frame / 30) % 2 == 0L) "▏" else " "
        r.text(c, text.toString() + cursor, r.w / 2, fieldTop + r.u * 7f, r.u * 5.5f, t.text)
        r.text(c, "${text.length}/$maxLength", r.w / 2 + fieldW / 2 - r.u * 1.5f, fieldTop + r.u * 9f,
            r.u * 1.8f, t.textDim, android.graphics.Paint.Align.RIGHT)

        // Zeichentasten
        val keySize = r.u * 8f
        val gap = r.u * 1.2f
        val gridW = 10 * keySize + 9 * gap
        val left = r.w / 2 - gridW / 2
        var top = fieldTop + r.u * 14f
        for (ri in CHAR_ROWS.indices) {
            val chars = CHAR_ROWS[ri]
            for (ci in chars.indices) {
                val x = left + ci * (keySize + gap)
                val sel = ri == row && ci == col
                drawKey(c, r, x, top, keySize, keySize, sel)
                val ch = if (upper) chars[ci] else chars[ci].lowercaseChar()
                r.text(c, ch.toString(), x + keySize / 2, top + keySize * 0.68f, keySize * 0.5f, if (sel) t.accent else t.text)
            }
            top += keySize + gap
        }
        // Aktionstasten
        val aw = (gridW - 3 * gap) / 4
        for (ai in ACTIONS.indices) {
            val x = left + ai * (aw + gap)
            val sel = row == ACTION_ROW && ai == col
            drawKey(c, r, x, top, aw, keySize, sel)
            val label = if (ai == 2) (if (upper) "ABC → abc" else "abc → ABC") else ACTIONS[ai]
            r.text(c, label, x + aw / 2, top + keySize * 0.64f, keySize * 0.36f, if (sel) t.accent else t.text)
        }
        r.hint(c, "A: Eingeben   ·   B: Löschen   ·   Start: Übernehmen")
    }

    private fun drawKey(c: Canvas, r: Renderer, x: Float, y: Float, w: Float, h: Float, selected: Boolean) {
        val t = r.theme
        key.set(x, y, x + w, y + h)
        r.fill.color = if (selected) Renderer.withAlpha(t.accent, 80) else Renderer.withAlpha(t.boardBackground, 220)
        c.drawRoundRect(key, r.u, r.u, r.fill)
        r.stroke.color = if (selected) t.accent else Renderer.withAlpha(t.frameColor, 120)
        r.stroke.strokeWidth = if (selected) r.u * 0.4f else r.u * 0.2f
        c.drawRoundRect(key, r.u, r.u, r.stroke)
    }
}
