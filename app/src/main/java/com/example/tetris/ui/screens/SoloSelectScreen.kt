package com.example.tetris.ui.screens

import android.graphics.Canvas
import com.example.tetris.AppViewModel
import com.example.tetris.audio.Sfx
import com.example.tetris.input.ControllerManager
import com.example.tetris.input.MenuInput
import com.example.tetris.ui.MenuItem
import com.example.tetris.ui.MenuList
import com.example.tetris.ui.Renderer
import com.example.tetris.ui.action
import java.util.Locale

/**
 * "Solo – Wer spielt?"
 *
 * Liste aller angelegten Spieler (inkl. "+ Neuer Spieler" für Gäste). Mit ▲▼ wählt man
 * den Spieler, dann drückt man A auf dem Controller, mit dem gespielt werden soll –
 * egal welcher. Gespielt wird mit Name, Tastenbelegung und Rekord dieses Spielers.
 */
class SoloSelectScreen(app: AppViewModel) : Screen(app) {

    private val ctrl = app.controllers
    private val s = app.settings
    private var message: String? = null
    private var messageFrames = 0

    private val newItem = action("+ Neuer Spieler", description = "Z. B. für Gäste – der Rekord bleibt dauerhaft gespeichert") {
        app.push(NameEntryScreen(app, "Neuer Spieler", "") { name ->
            val p = s.addProfile(name)
            app.saveSettings()
            pendingSelectId = p.id
        })
    }
    private val backItem = action("Zurück") { app.pop() }
    private var pendingSelectId = -1
    private var profileIds: List<Int> = emptyList()
    private var menu = build()

    private fun build(): MenuList {
        profileIds = s.profiles.map { it.id }
        val items = s.profiles.map { p ->
            MenuItem(
                label = { p.name },
                value = {
                    app.records.bestScoreOf(p.id)?.let { "Rekord " + String.format(Locale.GERMANY, "%,d", it) } ?: "noch kein Rekord"
                },
            )
        } + newItem + backItem
        val m = MenuList(app, items)
        // Vorauswahl: Spieler auf Platz 1
        m.selected = profileIds.indexOf(s.slotProfileIds[0]).coerceAtLeast(0)
        return m
    }

    override fun onResume() {
        val sel = menu.selected
        menu = build()
        menu.selected = if (pendingSelectId >= 0) profileIds.indexOf(pendingSelectId).coerceAtLeast(0) else sel
        pendingSelectId = -1
    }

    private fun show(m: String) { message = m; messageFrames = 200 }

    override fun update() {
        app.backdrop.update()
        if (messageFrames > 0 && --messageFrames == 0) message = null
    }

    /** Startet Solo für Spieler [profileId] mit Controller [descriptor] (null = Fernbedienung). */
    private fun startWith(profileId: Int, descriptor: String?) {
        // Platz bestimmen: der Platz dieses Controllers, sonst der Platz des Spielers, sonst Platz 1
        var slot = if (descriptor != null) ctrl.slotOf(descriptor) else -1
        if (slot < 0) slot = s.slotOfProfile(profileId).takeIf { it >= 0 } ?: 0
        if (descriptor == null && !ctrl.isSlotConnected(slot)) {
            show("Für diesen Spieler ist kein Controller verbunden – A auf einem Gamepad drücken")
            return
        }
        s.setSlotProfile(slot, profileId)
        if (descriptor != null && ctrl.slots[slot] != descriptor) ctrl.assign(slot, descriptor)
        app.saveSettings()
        app.sfx(Sfx.MENU_SELECT)
        app.pop()
        app.startSoloAs(slot)
    }

    override fun onMenu(input: MenuInput, slot: Int, descriptor: String) {
        val confirm = input == MenuInput.CONFIRM || input == MenuInput.START
        val idx = menu.selected
        if (confirm && idx in profileIds.indices) {
            startWith(profileIds[idx], if (slot == ControllerManager.SLOT_REMOTE) null else descriptor)
            return
        }
        if (input == MenuInput.BACK) { app.sfx(Sfx.MENU_BACK); app.pop() } else menu.handle(input)
    }

    override fun draw(c: Canvas, r: Renderer) {
        drawTitle(c, r, "Solo – Wer spielt?")
        val t = r.theme
        val bottom = r.menu(c, menu, r.w / 2, r.safe.top + r.u * 17f, r.u * 84f, r.u * 7f, maxRows = 8)
        menu.current()?.description?.let { r.text(c, it, r.w / 2, bottom + r.u * 3.5f, r.u * 2.4f, t.textDim) }
        message?.let { r.text(c, it, r.w / 2, bottom + r.u * 9f, r.u * 2.8f, t.danger) }
        if (ctrl.connected.isEmpty()) {
            r.hint(c, "Kein Gamepad verbunden – bitte ein Bluetooth-Gamepad einschalten oder koppeln")
        } else {
            r.hint(c, "▲▼ Spieler wählen   ·   A auf dem Controller drücken, mit dem gespielt wird   ·   B Zurück")
        }
    }
}
