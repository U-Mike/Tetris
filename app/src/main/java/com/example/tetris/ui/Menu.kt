package com.example.tetris.ui

import com.example.tetris.AppViewModel
import com.example.tetris.audio.Sfx
import com.example.tetris.input.MenuInput

/** Ein Menüeintrag: entweder Aktion (onSelect) oder einstellbarer Wert (value + onAdjust). */
class MenuItem(
    val label: () -> String,
    val value: (() -> String)? = null,
    val onAdjust: ((Int) -> Unit)? = null,
    val onSelect: (() -> Unit)? = null,
    val visible: () -> Boolean = { true },
    /** Kurze Erklärung, die der Screen unter der Liste anzeigt. */
    val description: String? = null,
)

fun action(label: String, visible: () -> Boolean = { true }, description: String? = null, onSelect: () -> Unit) =
    MenuItem(label = { label }, onSelect = onSelect, visible = visible, description = description)

fun dynamicAction(label: () -> String, visible: () -> Boolean = { true }, onSelect: () -> Unit) =
    MenuItem(label = label, onSelect = onSelect, visible = visible)

fun option(label: String, value: () -> String, description: String? = null, onAdjust: (Int) -> Unit) =
    MenuItem(label = { label }, value = value, onAdjust = onAdjust, description = description)

/** Merkt sich, welche Sicherheitsabfrage gerade "scharf" ist. */
class ConfirmState {
    var armed: MenuItem? = null
}

/** Aktion mit Sicherheitsabfrage: erstes A fragt nach, zweites A führt aus. */
fun confirmAction(state: ConfirmState, label: String, description: String? = null, onConfirm: () -> Unit): MenuItem {
    lateinit var item: MenuItem
    item = MenuItem(
        label = { if (state.armed === item) "$label – wirklich? A drücken" else label },
        onSelect = {
            if (state.armed === item) { state.armed = null; onConfirm() } else state.armed = item
        },
        description = description,
    )
    return item
}

fun onOff(b: Boolean) = if (b) "An" else "Aus"

/** Navigierbare Liste – komplett per D-Pad/Stick + A/B bedienbar. */
class MenuList(private val app: AppViewModel, val items: List<MenuItem>) {
    var selected = 0

    fun visibleItems(): List<MenuItem> = items.filter { it.visible() }

    /** Aktuell markierter Eintrag. */
    fun current(): MenuItem? = visibleItems().let { if (it.isEmpty()) null else it[selected.coerceIn(0, it.size - 1)] }

    /** @return true, wenn die Eingabe verarbeitet wurde. */
    fun handle(input: MenuInput): Boolean {
        val vis = visibleItems()
        if (vis.isEmpty()) return false
        selected = selected.coerceIn(0, vis.size - 1)
        val item = vis[selected]
        return when (input) {
            MenuInput.UP -> { selected = (selected - 1 + vis.size) % vis.size; app.sfx(Sfx.MENU_MOVE); true }
            MenuInput.DOWN -> { selected = (selected + 1) % vis.size; app.sfx(Sfx.MENU_MOVE); true }
            MenuInput.LEFT, MenuInput.RIGHT -> {
                val adj = item.onAdjust ?: return false
                adj(if (input == MenuInput.LEFT) -1 else 1)
                app.sfx(Sfx.MENU_MOVE)
                true
            }
            MenuInput.CONFIRM, MenuInput.START -> {
                val sel = item.onSelect
                if (sel != null) { app.sfx(Sfx.MENU_SELECT); sel() }
                else item.onAdjust?.let { it(1); app.sfx(Sfx.MENU_MOVE) }
                true
            }
            MenuInput.BACK -> false
        }
    }
}

/** Dekorative fallende Blöcke im Menühintergrund. */
class MenuBackdrop {
    private val n = 28
    private val xs = FloatArray(n) { Math.random().toFloat() }
    private val ys = FloatArray(n) { Math.random().toFloat() }
    private val speeds = FloatArray(n) { 0.0008f + Math.random().toFloat() * 0.0025f }
    private val sizes = FloatArray(n) { 0.5f + Math.random().toFloat() }
    private val colors = IntArray(n) { (Math.random() * 7).toInt() }

    fun update() {
        for (i in 0 until n) {
            ys[i] += speeds[i]
            if (ys[i] > 1.1f) { ys[i] = -0.1f; xs[i] = Math.random().toFloat() }
        }
    }

    fun draw(c: android.graphics.Canvas, r: Renderer) {
        val s = r.u * 5f
        for (i in 0 until n) {
            r.block(c, xs[i] * r.w, ys[i] * r.h, s * sizes[i], r.theme.pieceColors[colors[i]], 45)
        }
    }
}
