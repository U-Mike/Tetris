package com.example.tetris.ui

import android.graphics.Color

enum class BlockStyle { BEVEL, GLOW, OUTLINE }

/** Farbschema. pieceColors-Reihenfolge entspricht PieceType (I,O,T,S,Z,J,L). */
class Theme(
    val name: String,
    val background: Int,
    val boardBackground: Int,
    val gridColor: Int,
    val frameColor: Int,
    val text: Int,
    val textDim: Int,
    val accent: Int,
    val danger: Int,
    val pieceColors: IntArray,
    val garbage: Int,
    val style: BlockStyle,
) {
    fun colorForCell(v: Int): Int = if (v in 1..7) pieceColors[v - 1] else garbage
}

object Themes {
    private fun c(hex: String) = Color.parseColor(hex)

    val all = listOf(
        Theme(
            name = "Klassisch",
            background = c("#12121C"), boardBackground = c("#05050A"), gridColor = c("#1E1E2C"),
            frameColor = c("#5C6BC0"), text = Color.WHITE, textDim = c("#9FA8DA"),
            accent = c("#FFD54F"), danger = c("#FF5252"),
            pieceColors = intArrayOf(c("#00C8E6"), c("#F0D000"), c("#A000F0"), c("#00D040"), c("#F02020"), c("#2050F0"), c("#F08C00")),
            garbage = c("#7A7A80"), style = BlockStyle.BEVEL,
        ),
        Theme(
            name = "Neon",
            background = c("#06010F"), boardBackground = c("#0A0420"), gridColor = c("#221046"),
            frameColor = c("#FF33FF"), text = c("#F5E9FF"), textDim = c("#B388FF"),
            accent = c("#39FF14"), danger = c("#FF3131"),
            pieceColors = intArrayOf(c("#00FFFF"), c("#FFFF33"), c("#FF33FF"), c("#39FF14"), c("#FF3131"), c("#3D7BFF"), c("#FF9F1C")),
            garbage = c("#5A4A7A"), style = BlockStyle.GLOW,
        ),
        Theme(
            name = "Kontrast",
            background = Color.BLACK, boardBackground = Color.BLACK, gridColor = c("#2A2A2A"),
            frameColor = Color.WHITE, text = Color.WHITE, textDim = c("#DDDDDD"),
            accent = c("#FFFF00"), danger = c("#FF6E40"),
            // farbfehlsichtigkeits-freundliche Palette (Okabe-Ito)
            pieceColors = intArrayOf(c("#56B4E9"), c("#F0E442"), c("#CC79A7"), c("#009E73"), c("#D55E00"), c("#0072B2"), c("#E69F00")),
            garbage = c("#9E9E9E"), style = BlockStyle.OUTLINE,
        ),
    )

    fun get(index: Int): Theme = all[index.coerceIn(0, all.size - 1)]
}
