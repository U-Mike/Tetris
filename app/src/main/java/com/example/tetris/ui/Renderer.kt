package com.example.tetris.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.example.tetris.data.Settings
import com.example.tetris.game.Board
import com.example.tetris.game.ExplosionEffect
import com.example.tetris.game.LineClearEffect
import com.example.tetris.game.PieceType
import com.example.tetris.game.PlayerGame
import com.example.tetris.game.PopupEffect
import com.example.tetris.game.Tetromino
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Zeichenwerkzeuge auf Basis von android.graphics.Canvas.
 * Alle Paints/RectFs sind vorab alloziert → keine GC-Ruckler im 60-FPS-Loop.
 */
class Renderer(private val settings: Settings) {

    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val rect = RectF()
    private val rect2 = RectF()
    private val previewBox = RectF()

    /** Bildschirmgröße und Basiseinheit (1 % der Referenzhöhe). */
    var w = 0f; private set
    var h = 0f; private set
    var u = 0f; private set
    /** Sicherer Bereich (Display-Cutouts/Overscan). */
    val safe = RectF()

    val theme: Theme get() = Themes.get(settings.theme)
    var frame = 0L; private set

    fun begin(c: Canvas, insetL: Int, insetT: Int, insetR: Int, insetB: Int, frameCounter: Long) {
        w = c.width.toFloat(); h = c.height.toFloat()
        u = min(h, w * 0.5625f) / 100f
        // zusätzlich 2 % Overscan-Rand für TVs
        val m = u * 2f
        safe.set(insetL + m, insetT + m, w - insetR - m, h - insetB - m)
        frame = frameCounter
    }

    // ------------------------------------------------------------------ Basics

    fun background(c: Canvas) {
        c.drawColor(theme.background)
    }

    fun text(
        c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int,
        align: Paint.Align = Paint.Align.CENTER, alpha: Int = 255,
    ) {
        textPaint.textSize = size
        textPaint.color = color
        textPaint.alpha = (Color.alpha(color) * alpha / 255)
        textPaint.textAlign = align
        c.drawText(s, x, y, textPaint)
    }

    fun textWidth(s: String, size: Float): Float {
        textPaint.textSize = size
        return textPaint.measureText(s)
    }

    fun panel(c: Canvas, l: Float, t: Float, r: Float, b: Float, alpha: Int = 225) {
        rect.set(l, t, r, b)
        fill.color = withAlpha(darken(theme.background, 0.3f), alpha)
        c.drawRoundRect(rect, u * 1.5f, u * 1.5f, fill)
        stroke.color = withAlpha(theme.frameColor, 200)
        stroke.strokeWidth = u * 0.3f
        c.drawRoundRect(rect, u * 1.5f, u * 1.5f, stroke)
    }

    fun dim(c: Canvas, alpha: Int) {
        c.drawColor(Color.argb(alpha, 0, 0, 0))
    }

    // ------------------------------------------------------------------ Menü

    /**
     * Zeichnet eine vertikale Menüliste; liefert die Unterkante zurück.
     * Bei mehr als [maxRows] Einträgen wird ein Ausschnitt um die Auswahl gezeigt (mit ▲/▼).
     */
    fun menu(
        c: Canvas, menu: MenuList, cx: Float, top: Float, width: Float, rowH: Float = u * 7f,
        maxRows: Int = Int.MAX_VALUE,
    ): Float {
        val items = menu.visibleItems()
        val t = theme
        var y = top
        val textSize = rowH * 0.48f
        val selIdx = menu.selected.coerceIn(0, maxOf(0, items.size - 1))
        val start = if (items.size <= maxRows) 0 else (selIdx - maxRows / 2).coerceIn(0, items.size - maxRows)
        val end = minOf(items.size, start + maxRows)
        if (start > 0) text(c, "▲", cx + width / 2 + u * 2, top + rowH * 0.6f, textSize * 0.8f, t.textDim)
        for (i in start until end) {
            val item = items[i]
            val sel = i == selIdx
            if (sel) {
                rect.set(cx - width / 2, y, cx + width / 2, y + rowH * 0.88f)
                fill.color = withAlpha(t.accent, 60 + (20 * sin(frame / 8.0)).toInt())
                c.drawRoundRect(rect, u, u, fill)
                stroke.color = t.accent; stroke.strokeWidth = u * 0.3f
                c.drawRoundRect(rect, u, u, stroke)
            }
            val baseline = y + rowH * 0.6f
            val color = if (sel) t.accent else t.text
            val value = item.value?.invoke()
            if (value == null) {
                text(c, item.label(), cx, baseline, textSize, color)
            } else {
                text(c, item.label(), cx - width / 2 + u * 2, baseline, textSize, color, Paint.Align.LEFT)
                val v = if (item.onAdjust != null && sel) "◀ $value ▶" else value
                text(c, v, cx + width / 2 - u * 2, baseline, textSize, if (sel) t.accent else t.textDim, Paint.Align.RIGHT)
            }
            y += rowH
        }
        if (end < items.size) text(c, "▼", cx + width / 2 + u * 2, y - rowH * 0.4f, textSize * 0.8f, t.textDim)
        return y
    }

    fun hint(c: Canvas, s: String) {
        text(c, s, w / 2, safe.bottom - u, u * 2.6f, theme.textDim)
    }

    // ------------------------------------------------------------------ Blöcke

    fun block(c: Canvas, l: Float, t: Float, s: Float, color: Int, alpha: Int = 255) {
        when (theme.style) {
            BlockStyle.BEVEL -> {
                rect.set(l + 0.5f, t + 0.5f, l + s - 0.5f, t + s - 0.5f)
                fill.color = withAlpha(color, alpha); c.drawRect(rect, fill)
                val e = s * 0.14f
                fill.color = withAlpha(lighten(color, 0.45f), alpha)
                rect.set(l + 0.5f, t + 0.5f, l + s - 0.5f, t + e); c.drawRect(rect, fill)
                rect.set(l + 0.5f, t + 0.5f, l + e, t + s - 0.5f); c.drawRect(rect, fill)
                fill.color = withAlpha(darken(color, 0.4f), alpha)
                rect.set(l + 0.5f, t + s - e, l + s - 0.5f, t + s - 0.5f); c.drawRect(rect, fill)
                rect.set(l + s - e, t + 0.5f, l + s - 0.5f, t + s - 0.5f); c.drawRect(rect, fill)
            }
            BlockStyle.GLOW -> {
                val g = s * 0.12f
                rect.set(l - g, t - g, l + s + g, t + s + g)
                fill.color = withAlpha(color, alpha * 55 / 255); c.drawRoundRect(rect, s * 0.3f, s * 0.3f, fill)
                rect.set(l + s * 0.08f, t + s * 0.08f, l + s * 0.92f, t + s * 0.92f)
                fill.color = withAlpha(darken(color, 0.6f), alpha); c.drawRoundRect(rect, s * 0.15f, s * 0.15f, fill)
                stroke.color = withAlpha(color, alpha); stroke.strokeWidth = s * 0.11f
                c.drawRoundRect(rect, s * 0.15f, s * 0.15f, stroke)
            }
            BlockStyle.OUTLINE -> {
                rect.set(l + s * 0.04f, t + s * 0.04f, l + s * 0.96f, t + s * 0.96f)
                fill.color = withAlpha(color, alpha); c.drawRect(rect, fill)
                stroke.color = withAlpha(Color.WHITE, alpha); stroke.strokeWidth = s * 0.09f
                rect.inset(s * 0.06f, s * 0.06f); c.drawRect(rect, stroke)
            }
        }
    }

    private fun ghostBlock(c: Canvas, l: Float, t: Float, s: Float, color: Int) {
        rect.set(l + s * 0.1f, t + s * 0.1f, l + s * 0.9f, t + s * 0.9f)
        fill.color = withAlpha(color, 45); c.drawRect(rect, fill)
        stroke.color = withAlpha(color, 150); stroke.strokeWidth = s * 0.08f
        c.drawRect(rect, stroke)
    }

    /** Stein-Vorschau zentriert in einem Rechteck. */
    fun piecePreview(c: Canvas, type: PieceType?, box: RectF, cell: Float, alpha: Int = 255) {
        rect2.set(box)
        fill.color = withAlpha(theme.boardBackground, 200)
        c.drawRoundRect(rect2, u * 0.8f, u * 0.8f, fill)
        stroke.color = withAlpha(theme.frameColor, 120); stroke.strokeWidth = u * 0.2f
        c.drawRoundRect(rect2, u * 0.8f, u * 0.8f, stroke)
        if (type == null) return
        val cells = Tetromino.cells(type, 0)
        var minX = 9; var maxX = -9; var minY = 9; var maxY = -9
        for (i in 0 until 4) {
            minX = min(minX, cells[i * 2]); maxX = maxOf(maxX, cells[i * 2])
            minY = min(minY, cells[i * 2 + 1]); maxY = maxOf(maxY, cells[i * 2 + 1])
        }
        val pw = (maxX - minX + 1) * cell
        val ph = (maxY - minY + 1) * cell
        val ox = box.centerX() - pw / 2
        val oy = box.centerY() - ph / 2
        val color = theme.pieceColors[type.ordinal]
        for (i in 0 until 4) {
            block(c, ox + (cells[i * 2] - minX) * cell, oy + (cells[i * 2 + 1] - minY) * cell, cell, color, alpha)
        }
    }

    // ------------------------------------------------------------------ Spielfeld

    /**
     * Zeichnet das komplette Spielfeld eines Spielers inkl. Hold, Next-Queue, Punkte,
     * Bomben, Strafreihen-Anzeige und Effekte in den Bereich [area].
     */
    fun playfield(
        c: Canvas, g: PlayerGame, area: RectF, title: String, titleColor: Int,
        controllerOk: Boolean, roundWins: Int, showWins: Boolean, bombsEnabled: Boolean, koText: String?,
    ) {
        val t = theme
        val header = area.height() * 0.07f
        val cell = min((area.height() - header) * 0.94f / Board.VISIBLE, area.width() / 22.5f)
        val boardW = cell * Board.WIDTH
        val boardH = cell * Board.VISIBLE
        var bx = area.centerX() - boardW / 2
        val by = area.top + header + (area.height() - header - boardH) / 2
        if (g.shakeFrames > 0) bx += sin(g.shakeFrames * 1.7f) * cell * 0.25f * (g.shakeFrames / 12f)

        // Titelzeile
        text(c, title, bx + boardW / 2, by - cell * 0.55f, cell * 0.85f, titleColor)
        if (!controllerOk) text(c, "Controller fehlt!", bx + boardW / 2, by - cell * 1.5f, cell * 0.6f, t.danger)
        if (showWins) {
            for (i in 0 until 2) {
                val cx = bx + boardW / 2 + (i - 0.5f) * cell * 1.1f
                val cy = by - cell * 1.6f - (if (!controllerOk) cell * 0.7f else 0f)
                fill.color = if (i < roundWins) t.accent else withAlpha(t.textDim, 70)
                c.drawCircle(cx, cy, cell * 0.3f, fill)
            }
        }

        // Feldhintergrund + Raster
        rect.set(bx, by, bx + boardW, by + boardH)
        fill.color = t.boardBackground; c.drawRect(rect, fill)
        if (settings.grid) {
            stroke.color = t.gridColor; stroke.strokeWidth = 1f
            for (x in 1 until Board.WIDTH) c.drawLine(bx + x * cell, by, bx + x * cell, by + boardH, stroke)
            for (y in 1 until Board.VISIBLE) c.drawLine(bx, by + y * cell, bx + boardW, by + y * cell, stroke)
        }

        // Gelockte Blöcke
        val b = g.board
        for (y in Board.HIDDEN until b.height) for (x in 0 until b.width) {
            val v = b[x, y]
            if (v != 0) block(c, bx + x * cell, by + (y - Board.HIDDEN) * cell, cell, t.colorForCell(v))
        }

        // Ghost + aktiver Stein
        g.current?.let { p ->
            val cells = Tetromino.cells(p.type, p.rot)
            val color = t.pieceColors[p.type.ordinal]
            if (settings.ghost && !g.isGameOver) {
                val gy = g.ghostY()
                if (gy != p.y) for (i in 0 until 4) {
                    val yy = gy + cells[i * 2 + 1]
                    if (yy >= Board.HIDDEN) ghostBlock(c, bx + (p.x + cells[i * 2]) * cell, by + (yy - Board.HIDDEN) * cell, cell, color)
                }
            }
            for (i in 0 until 4) {
                val yy = p.y + cells[i * 2 + 1]
                if (yy >= Board.HIDDEN) block(c, bx + (p.x + cells[i * 2]) * cell, by + (yy - Board.HIDDEN) * cell, cell, color)
            }
        }

        // Effekte
        for (e in g.effects) when (e) {
            is LineClearEffect -> {
                val a = ((1f - e.progress) * 230).toInt()
                for (row in e.rows) {
                    if (row < Board.HIDDEN) continue
                    val ry = by + (row - Board.HIDDEN) * cell
                    val grow = e.progress * cell * 0.4f
                    rect.set(bx, ry - grow, bx + boardW, ry + cell + grow)
                    fill.color = Color.argb(a, 255, 255, 255); c.drawRect(rect, fill)
                }
            }
            is ExplosionEffect -> {
                val ex = bx + (e.cx + 0.5f) * cell
                val ey = by + (e.cy - Board.HIDDEN + 0.5f) * cell
                val p = e.progress
                val a = ((1f - p) * 220).toInt()
                val rad = e.radius
                fill.color = Color.argb(a, 255, 140, 0); c.drawCircle(ex, ey, cell * (0.6f + p * (1.5f + rad * 1.5f)), fill)
                fill.color = Color.argb(a, 255, 240, 120); c.drawCircle(ex, ey, cell * (0.3f + p * (0.8f + rad * 0.8f)), fill)
                val sparks = 10 + rad * 6
                for (k in 0 until sparks) {
                    val ang = k * (Math.PI * 2 / sparks) + k * 0.37
                    val dist = cell * (0.5f + p * (2f + rad * 1.5f + (k % 3)))
                    fill.color = Color.argb(a, 255, 200 - (k % 3) * 60, 40)
                    c.drawCircle(ex + (cos(ang) * dist).toFloat(), ey + (sin(ang) * dist).toFloat(), cell * 0.18f * (1f - p), fill)
                }
            }
            is PopupEffect -> Unit // unten, damit Text über allem liegt
        }

        // Rahmen
        rect.set(bx, by, bx + boardW, by + boardH)
        stroke.color = t.frameColor; stroke.strokeWidth = cell * 0.12f
        c.drawRect(rect, stroke)

        // Strafreihen-Anzeige (rote Leiste links am Feld)
        val pending = g.pendingGarbage
        if (pending > 0) {
            val mh = min(pending, Board.VISIBLE) * cell
            rect.set(bx - cell * 0.45f, by + boardH - mh, bx - cell * 0.15f, by + boardH)
            val pulse = (180 + 75 * sin(frame / 4.0)).toInt()
            fill.color = withAlpha(t.danger, pulse); c.drawRect(rect, fill)
        }

        // Linkes Panel: Hold + Werte + Bomben
        val lx = bx - cell * 5.6f
        val lw = cell * 4.6f
        var y = by + cell * 0.7f
        val labelSize = cell * 0.55f
        val valueSize = cell * 0.85f
        if (settings.holdEnabled) {
            text(c, "GEPARKT", lx + lw / 2, y, labelSize, t.textDim)
            previewBox.set(lx, y + cell * 0.3f, lx + lw, y + cell * 3.3f)
            piecePreview(c, g.holdPiece, previewBox, cell * 0.8f, if (g.holdUsed) 90 else 255)
            y += cell * 4.6f
        }
        fun stat(label: String, value: String) {
            text(c, label, lx + lw / 2, y, labelSize, t.textDim)
            text(c, value, lx + lw / 2, y + cell * 1.0f, valueSize, t.text)
            y += cell * 2.1f
        }
        stat("PUNKTE", g.score.toString())
        stat("LINIEN", g.lines.toString())
        stat("LEVEL", g.level.toString())
        if (bombsEnabled) {
            text(c, "BOMBEN", lx + lw / 2, y, labelSize, t.textDim)
            y += cell * 0.5f
            val r = cell * 0.32f
            val total = maxOf(g.bombsLeft, 1)
            val perRow = 5
            for (i in 0 until g.bombsLeft) {
                val cx = lx + r + (i % perRow) * (lw - 2 * r) / (perRow - 1)
                val cy = y + r + (i / perRow) * r * 2.4f
                fill.color = if (g.bombCooldown > 0) withAlpha(t.textDim, 120) else t.accent
                c.drawCircle(cx, cy, r, fill)
                stroke.color = t.danger; stroke.strokeWidth = r * 0.3f
                c.drawLine(cx + r * 0.5f, cy - r * 0.5f, cx + r, cy - r * 1.1f, stroke)
            }
            if (g.bombsLeft == 0) text(c, "keine", lx + lw / 2, y + r * 1.6f, labelSize, t.textDim)
            y += r * 2.4f * ((total + perRow - 1) / perRow) + cell * 0.2f
            // Aufladebalken nur, wenn überhaupt noch eine Bombe kommen kann
            if (g.bombsLeft > 0 && g.bombCooldown > 0) {
                rect.set(lx, y, lx + lw, y + cell * 0.35f)
                fill.color = withAlpha(t.textDim, 60); c.drawRect(rect, fill)
                rect.right = lx + lw * (1f - g.bombCooldownProgress)
                fill.color = t.accent; c.drawRect(rect, fill)
            } else if (g.bombsLeft > 0) {
                text(c, "BEREIT", lx + lw / 2, y + cell * 0.45f, labelSize * 0.9f, t.accent)
            }
        }

        // Rechtes Panel: Next-Queue
        val rx = bx + boardW + cell * 1.0f
        text(c, "NÄCHSTE", rx + lw / 2, by + cell * 0.7f, labelSize, t.textDim)
        var ny = by + cell * 1.0f
        g.nextQueue.take(settings.nextCount.coerceIn(1, 3)).forEachIndexed { i, type ->
            val scale = if (i == 0) 0.85f else 0.65f
            val hgt = if (i == 0) cell * 3.0f else cell * 2.4f
            previewBox.set(rx, ny, rx + lw, ny + hgt)
            piecePreview(c, type, previewBox, cell * scale)
            ny += hgt + cell * 0.35f
        }
        if (pending > 0) {
            text(c, "+$pending ▼", rx + lw / 2, ny + cell * 0.9f, labelSize * 1.1f, t.danger)
        }

        // Popups
        var py = by + boardH * 0.38f
        for (e in g.effects) if (e is PopupEffect) {
            val a = if (e.progress > 0.7f) ((1f - e.progress) / 0.3f * 255).toInt() else 255
            val size = if (e.big) cell * 1.5f else cell * 0.95f
            text(c, e.text, bx + boardW / 2, py - e.progress * cell * 1.5f, size, if (e.big) t.accent else t.text, alpha = a)
            py += size * 1.2f
        }

        // K.O. / Game Over über dem Feld
        if (koText != null) {
            rect.set(bx, by, bx + boardW, by + boardH)
            fill.color = Color.argb(150, 0, 0, 0); c.drawRect(rect, fill)
            text(c, koText, bx + boardW / 2, by + boardH / 2, cell * 1.4f, t.danger)
        }
    }

    // ------------------------------------------------------------------ Farb-Helfer

    companion object {
        fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

        fun lighten(color: Int, f: Float): Int = Color.rgb(
            (Color.red(color) + (255 - Color.red(color)) * f).toInt(),
            (Color.green(color) + (255 - Color.green(color)) * f).toInt(),
            (Color.blue(color) + (255 - Color.blue(color)) * f).toInt(),
        )

        fun darken(color: Int, f: Float): Int = Color.rgb(
            (Color.red(color) * (1 - f)).toInt(),
            (Color.green(color) * (1 - f)).toInt(),
            (Color.blue(color) * (1 - f)).toInt(),
        )
    }
}
