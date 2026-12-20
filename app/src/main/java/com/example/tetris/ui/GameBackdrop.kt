package com.example.tetris.ui

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import com.example.tetris.R
import kotlin.math.max

/**
 * Hintergrundbild während des Spiels (res/drawable-nodpi/game_background.jpg).
 *
 * Wird einmalig pro Bildschirmgröße aufbereitet – passend zugeschnitten (center-crop),
 * leicht weichgezeichnet und abgedunkelt, damit Spielfelder und Werte lesbar bleiben –
 * und gecacht. Pro Frame wird nur noch ein fertiges Bitmap 1:1 kopiert
 * (günstig auch für den Fire TV Stick).
 */
class GameBackdrop(private val resources: Resources) {

    private companion object {
        const val MAX_WORK_WIDTH = 1280 // Arbeitsauflösung (max.) für Abdunkeln/Unschärfe
        const val BLUR_FACTOR = 2       // Verkleinerung für die Unschärfe: 2 = nur ganz leicht unscharf
        const val DIM_ALPHA = 125       // Abdunkelung (0 = keine, 255 = schwarz)
    }

    private var bitmap: Bitmap? = null
    private var cacheKey = ""
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    fun draw(c: Canvas, r: Renderer) {
        val key = "${c.width}x${c.height}"
        if (bitmap == null || key != cacheKey) {
            // altes Bitmap nicht recyclen: der Hardware-Canvas könnte es noch referenzieren
            bitmap = build(c.width, c.height)
            cacheKey = key
        }
        val b = bitmap
        if (b != null) c.drawBitmap(b, 0f, 0f, null) else r.background(c)
    }

    private fun build(w: Int, h: Int): Bitmap? {
        val source = try {
            BitmapFactory.decodeResource(resources, R.drawable.game_background, BitmapFactory.Options().apply {
                inScaled = false
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        } catch (e: Exception) { null } ?: return null

        // 1) Center-Crop auf das Seitenverhältnis des Bildschirms, in Arbeitsauflösung
        val sw = minOf(max(1, w), MAX_WORK_WIDTH)
        val sh = max(1, sw * h / max(1, w))
        val targetRatio = sw.toFloat() / sh
        val srcRatio = source.width.toFloat() / source.height
        val src = if (srcRatio > targetRatio) {
            val cw = (source.height * targetRatio).toInt()
            val x0 = (source.width - cw) / 2
            Rect(x0, 0, x0 + cw, source.height)
        } else {
            val ch = (source.width / targetRatio).toInt()
            val y0 = (source.height - ch) / 2
            Rect(0, y0, source.width, y0 + ch)
        }
        val work = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
        val cv = Canvas(work)
        cv.drawBitmap(source, src, Rect(0, 0, sw, sh), paint)
        source.recycle()

        // 2) Abdunkeln + Vignette
        cv.drawColor(Color.argb(DIM_ALPHA, 0, 0, 0))
        paint.shader = RadialGradient(sw / 2f, sh / 2f, sw * 0.65f,
            Color.TRANSPARENT, Color.argb(160, 0, 0, 0), Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, sw.toFloat(), sh.toFloat(), paint)
        paint.shader = null

        // 3) Weichzeichnen: stufenweise verkleinern und stufenweise bilinear vergrößern
        var cur = work
        var cw = sw
        var ch = sh
        val targetW = max(1, sw / BLUR_FACTOR)
        while (cw / 2 >= targetW) {
            cw /= 2; ch = max(1, ch / 2)
            cur = scaleStep(cur, cw, ch)
        }
        while (cw * 2 <= sw) {
            cw *= 2; ch *= 2
            cur = scaleStep(cur, cw, ch)
        }
        return scaleStep(cur, w, h)
    }

    /** Skaliert bilinear und gibt das Zwischenbild frei. */
    private fun scaleStep(src: Bitmap, w: Int, h: Int): Bitmap {
        val out = Bitmap.createScaledBitmap(src, w, h, true)
        if (out != src) src.recycle()
        return out
    }
}
