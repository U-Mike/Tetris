package com.example.tetris.ui.screens

import android.graphics.Canvas
import com.example.tetris.AppViewModel
import com.example.tetris.input.MenuInput
import com.example.tetris.ui.Renderer

/**
 * Basisklasse aller Bildschirme. Ein Screen hält seinen UI-Zustand, reagiert auf
 * Menü-/Spiel-Eingaben und zeichnet sich selbst über den [Renderer].
 */
abstract class Screen(protected val app: AppViewModel) {
    open fun onEnter() {}
    open fun onResume() {}
    open fun onExit() {}
    open fun update() {}

    /** Menü-Eingabe. slot = Spielerplatz (0/1) oder -1 für nicht zugewiesene Controller. */
    open fun onMenu(input: MenuInput, slot: Int, descriptor: String) {}

    /** true → Rohtasten zugewiesener Spieler gehen an [onGameKey] statt an [onMenu]. */
    open fun acceptsGameInput(): Boolean = false
    open fun onGameKey(slot: Int, keyCode: Int, down: Boolean) {}

    /** Rohes Controller-Ereignis vor jeder Zuordnung; true = verbraucht. */
    open fun onRawInput(ev: com.example.tetris.input.RawInput): Boolean = false

    /** App ging in den Hintergrund. */
    open fun onAppPaused() {}

    abstract fun draw(c: Canvas, r: Renderer)

    /** Gemeinsamer Kopf für Menü-Screens. */
    protected fun drawTitle(c: Canvas, r: Renderer, title: String) {
        r.background(c)
        app.backdrop.draw(c, r)
        r.text(c, title, r.w / 2, r.safe.top + r.u * 9f, r.u * 7f, r.theme.accent)
    }
}
