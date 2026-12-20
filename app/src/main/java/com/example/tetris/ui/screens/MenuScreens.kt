package com.example.tetris.ui.screens

import android.graphics.Canvas
import android.graphics.Paint
import com.example.tetris.AppViewModel
import com.example.tetris.audio.Sfx
import com.example.tetris.data.Settings
import com.example.tetris.input.MenuInput
import com.example.tetris.ui.ConfirmState
import com.example.tetris.ui.MenuItem
import com.example.tetris.ui.MenuList
import com.example.tetris.ui.Renderer
import com.example.tetris.ui.Themes
import com.example.tetris.ui.action
import com.example.tetris.ui.confirmAction
import com.example.tetris.ui.onOff
import com.example.tetris.ui.option
import java.util.Locale

private fun formatScore(v: Long) = String.format(Locale.GERMANY, "%,d", v)

/** 3x5-Pixelschrift für das Logo "BLOCKLY" (jede Zeile 3 Bit, links = höchstes Bit). */
private val LOGO_LETTERS = listOf(
    intArrayOf(0b110, 0b101, 0b110, 0b101, 0b110), // B
    intArrayOf(0b100, 0b100, 0b100, 0b100, 0b111), // L
    intArrayOf(0b111, 0b101, 0b101, 0b101, 0b111), // O
    intArrayOf(0b111, 0b100, 0b100, 0b100, 0b111), // C
    intArrayOf(0b101, 0b101, 0b110, 0b101, 0b101), // K
    intArrayOf(0b100, 0b100, 0b100, 0b100, 0b111), // L
    intArrayOf(0b101, 0b101, 0b111, 0b010, 0b010), // Y
)

/** Zeichnet das Blockly-Logo aus Spielsteinen; jeder Buchstabe in einer Steinfarbe. */
fun drawLogo(c: Canvas, r: Renderer, cx: Float, top: Float, cell: Float) {
    val totalCells = LOGO_LETTERS.size * 4 - 1
    var x = cx - totalCells * cell / 2
    LOGO_LETTERS.forEachIndexed { i, rows ->
        val color = r.theme.pieceColors[i % r.theme.pieceColors.size]
        for (row in 0 until 5) for (col in 0 until 3) {
            if (rows[row] and (0b100 shr col) != 0) r.block(c, x + col * cell, top + row * cell, cell, color)
        }
        x += cell * 4
    }
}

// ====================================================================== Hauptmenü

/** Startbildschirm: links die 5 Hauptpunkte, rechts eine Übersicht (Spieler, Controller, Rekorde). */
class MainMenuScreen(app: AppViewModel) : Screen(app) {

    private val menu = MenuList(app, listOf(
        action("Solo spielen", description = "Klassisch allein – mit jedem Level schneller") { app.startSolo() },
        action("2-Spieler-Duell", description = "Nebeneinander gegeneinander – mit Strafreihen und Bomben") { app.startDuel() },
        action("Rekorde", description = "Bestenliste und Statistik aller Spieler – auch von Gästen") { app.push(RecordsScreen(app)) },
        action("Einstellungen", description = "Spieler & Controller, Steuerung, Darstellung, Sound, Regeln …") {
            app.push(SettingsCategoryScreen(app))
        },
        action("Beenden", description = "Spiel schließen") { app.exitRequested = true },
    ))

    override fun update() {
        app.backdrop.update()
        // automatische Update-Prüfung hat eine neue Version gefunden → Angebot zeigen (nur hier, nie im Spiel)
        app.takeUpdateOffer()?.let { app.push(UpdateScreen(app, it)) }
    }

    override fun onMenu(input: MenuInput, slot: Int, descriptor: String) {
        menu.handle(input)
    }

    override fun draw(c: Canvas, r: Renderer) {
        r.background(c)
        app.backdrop.draw(c, r)
        val t = r.theme
        val s = r.safe
        val u = r.u

        // Titel
        drawLogo(c, r, r.w / 2, s.top + u * 3f, u * 2f)

        // Linke Spalte: Hauptmenü
        val leftCx = s.left + s.width() * 0.30f
        val menuTop = s.top + u * 24f
        val bottom = r.menu(c, menu, leftCx, menuTop, u * 62f, u * 9.5f)
        menu.current()?.description?.let { r.text(c, it, leftCx, bottom + u * 4f, u * 2.4f, t.textDim) }

        // Rechte Spalte: Übersicht
        val px0 = s.left + s.width() * 0.57f
        val px1 = s.right - u * 3f
        val py0 = menuTop
        val py1 = menuTop + u * 50f
        r.panel(c, px0, py0, px1, py1)
        val x = px0 + u * 3f
        var y = py0 + u * 5f
        r.text(c, "SPIELER", x, y, u * 2.2f, t.textDim, Paint.Align.LEFT)
        val ctrl = app.controllers
        for (i in 0..1) {
            y += u * 6.5f
            val desc = ctrl.slots[i]
            val connected = ctrl.isConnected(desc)
            r.fill.color = when {
                connected -> t.accent
                desc != null -> t.danger
                else -> Renderer.withAlpha(t.textDim, 90)
            }
            c.drawCircle(x + u * 1.2f, y - u * 1.3f, u * 1.1f, r.fill)
            r.text(c, app.playerName(i), x + u * 4f, y, u * 3.6f, ControllerScreen.PLAYER_COLORS[i], Paint.Align.LEFT)
            val line = when {
                connected -> app.controllerName(desc) ?: "Controller"
                desc != null -> "Controller getrennt"
                else -> "A auf einem Gamepad drücken"
            }
            r.text(c, line.take(30), x + u * 4f, y + u * 3.2f, u * 2.2f, if (connected) t.textDim else t.danger, Paint.Align.LEFT)
            y += u * 3f
        }

        y += u * 6f
        r.text(c, "REKORD", x, y, u * 2.2f, t.textDim, Paint.Align.LEFT)
        val best = app.records.highscores.firstOrNull()
        y += u * 4.5f
        r.text(c, best?.let { "${formatScore(it.score)}  ·  ${it.name.ifEmpty { "–" }}" } ?: "noch keiner",
            x, y, u * 3.2f, t.text, Paint.Align.LEFT)

        y += u * 6f
        r.text(c, "DUELL-SIEGE", x, y, u * 2.2f, t.textDim, Paint.Align.LEFT)
        val ids = app.slotProfileIds()
        val w0 = app.records.duel[ids[0]]?.wins ?: 0
        val w1 = app.records.duel[ids[1]]?.wins ?: 0
        y += u * 4.5f
        r.text(c, "${app.playerName(0)}  $w0 : $w1  ${app.playerName(1)}", x, y, u * 3.2f, t.text, Paint.Align.LEFT)

        // Fußzeile
        if (ctrl.connected.isEmpty()) {
            r.text(c, "Kein Gamepad verbunden – bitte ein Bluetooth-Gamepad koppeln" +
                if (app.settings.remoteMenu) " (die Fernbedienung steuert nur die Menüs)" else "",
                r.w / 2, s.bottom - u, u * 2.4f, t.danger)
        } else {
            r.hint(c, "▲▼ Auswählen   ·   A Bestätigen")
        }
    }
}

// ====================================================================== Rekorde

class RecordsScreen(app: AppViewModel) : Screen(app) {
    private val menu = MenuList(app, listOf(
        action("Bestenliste (Solo)") { app.push(HighscoreScreen(app)) },
        action("Spieler-Statistik") { app.push(StatsScreen(app)) },
        action("Zurück") { app.pop() },
    ))

    override fun update() = app.backdrop.update()

    override fun onMenu(input: MenuInput, slot: Int, descriptor: String) {
        if (input == MenuInput.BACK) { app.sfx(Sfx.MENU_BACK); app.pop() } else menu.handle(input)
    }

    override fun draw(c: Canvas, r: Renderer) {
        drawTitle(c, r, "Rekorde")
        r.menu(c, menu, r.w / 2, r.safe.top + r.u * 24f, r.u * 70f, r.u * 9f)
        r.hint(c, "A Öffnen   ·   B Zurück")
    }
}

// ====================================================================== Einstellungen

/** Einstellungen, sortiert nach Themen in Unterordnern. */
class SettingsCategoryScreen(app: AppViewModel) : Screen(app) {
    private val s = app.settings

    private val menu = MenuList(app, listOf(
        action("Spieler & Controller", description = "Spieler anlegen (auch Gäste), Plätze, Controller, Tastenbelegung") {
            app.push(ControllerScreen(app, requiredPlayers = 0))
        },
        folder("Steuerung", "Dauerlauf-Tempo, Analogstick, Fernbedienung") { controlItems() },
        folder("Darstellung", "Farbschema, Spielhintergrund, Ghost-Stein, Raster, Vorschau") { displayItems() },
        folder("Sound", "Musik und Soundeffekte") { soundItems() },
        folder("Spielregeln", "Startlevel, Hold-Stein, Combo-Bonus") { ruleItems() },
        folder("Bomben", "Anzahl, Sprengkraft, Ziel, Strafreihen, Abklingzeit") { bombItems() },
        folder("Duell", "Match-Modus, Zeitlimit, Ziel-Linien") { duelItems() },
        MenuItem(label = { "Daten & Zurücksetzen" }, description = "Bestenliste, Statistiken oder Optionen zurücksetzen",
            onSelect = { app.push(DataScreen(app)) }),
        MenuItem(label = { "Update" }, value = { "Version " + app.versionName },
            description = "Nach einer neuen Version suchen und sie installieren",
            onSelect = { app.push(UpdateScreen(app)) }),
        action("Zurück") { app.pop() },
    ))

    private fun folder(title: String, description: String, items: () -> List<MenuItem>) =
        MenuItem(label = { title }, description = description,
            onSelect = { app.push(SettingsListScreen(app, title, items())) })

    private fun wrap(v: Int, d: Int, min: Int, max: Int) = (v - min + d).mod(max - min + 1) + min
    private fun <T> cycle(list: List<T>, cur: T, d: Int): T = list[(list.indexOf(cur).coerceAtLeast(0) + d).mod(list.size)]
    private fun bar(v: Int) = "■".repeat(v) + "□".repeat(10 - v)
    private fun volumesChanged() = app.sound.setVolumes(s.musicVolume, s.sfxVolume)

    private fun controlItems() = listOf(
        action("Controller-Test", description = "Zeigt live, was jeder Controller sendet – z. B. ob der Stick von selbst auslöst") {
            app.push(ControllerTestScreen(app))
        },
        option("Diagonalen am Steuerkreuz ignorieren", { onOff(s.dpadDiagonalFilter) },
            "Verhindert, dass der Stein beim Drücken von ▼ seitlich wegrutscht") {
            s.dpadDiagonalFilter = !s.dpadDiagonalFilter
        },
        option("DAS – Verzögerung bis Dauerlauf", { "${s.dasMs} ms" },
            "Wie lange Links/Rechts gehalten werden muss, bis der Stein durchläuft") {
            s.dasMs = (s.dasMs + it * 10).coerceIn(50, 400)
        },
        option("ARR – Tempo im Dauerlauf", { if (s.arrMs == 0) "sofort" else "${s.arrMs} ms" },
            "Zeit pro Feld im Dauerlauf (höher = langsamer)") {
            s.arrMs = (s.arrMs + it * 10).coerceIn(0, 100)
        },
        option("Analogstick steuert mit", { onOff(s.stickEnabled) },
            "Aus, wenn der Stick ungewollt Bewegungen auslöst") { s.stickEnabled = !s.stickEnabled },
        option("Fernbedienung im Menü", { onOff(s.remoteMenu) },
            "TV-Fernbedienung darf Menüs bedienen (gespielt wird nur mit Gamepad)") { s.remoteMenu = !s.remoteMenu },
    )

    private fun displayItems() = listOf(
        option("Farbschema", { Themes.get(s.theme).name }) { s.theme = wrap(s.theme, it, 0, Themes.all.size - 1) },
        option("Ghost-Stein", { onOff(s.ghost) }, "Zeigt, wo der Stein landen wird") { s.ghost = !s.ghost },
        option("Raster", { onOff(s.grid) }) { s.grid = !s.grid },
        option("Vorschau (nächste Steine)", { "${s.nextCount}" }) { s.nextCount = wrap(s.nextCount, it, 1, 3) },
        option("Spielhintergrund", { if (s.gameBackdrop) "Bild" else "Einfarbig" },
            "Neon-Blöcke-Bild hinter dem Spielfeld (leicht unscharf)") { s.gameBackdrop = !s.gameBackdrop },
    )

    private fun soundItems() = listOf(
        option("Musik", { bar(s.musicVolume) }) { s.musicVolume = (s.musicVolume + it).coerceIn(0, 10); volumesChanged() },
        option("Soundeffekte", { bar(s.sfxVolume) }) { s.sfxVolume = (s.sfxVolume + it).coerceIn(0, 10); volumesChanged() },
        option("Musik stumm", { onOff(s.musicVolume == 0) }) {
            s.musicVolume = if (s.musicVolume == 0) 5 else 0; volumesChanged()
        },
        option("Effekte stumm", { onOff(s.sfxVolume == 0) }) {
            s.sfxVolume = if (s.sfxVolume == 0) 8 else 0; volumesChanged()
        },
    )

    private fun ruleItems() = listOf(
        option("Startlevel", { "${s.startLevel}" }, "Höheres Level = schnellerer Start") {
            s.startLevel = (s.startLevel + it).coerceIn(1, 15)
        },
        option("Stein parken (Hold)", { onOff(s.holdEnabled) },
            "Aktuellen Stein zur Seite legen und später holen – einmal pro Stein") {
            s.holdEnabled = !s.holdEnabled
        },
        option("Combo-Bonus", { onOff(s.comboBonus) }, "Extra-Strafreihen für mehrere Clears hintereinander") {
            s.comboBonus = !s.comboBonus
        },
    )

    private fun bombItems() = listOf(
        option("Bomben", { onOff(s.bombsEnabled) }) { s.bombsEnabled = !s.bombsEnabled },
        option("Anzahl pro Spieler/Runde", { "${s.bombCount}" }) { s.bombCount = (s.bombCount + it).coerceIn(0, 10) },
        option("Sprengkraft", { Settings.bombSizeName(s.bombRadius) }, "Größe des Kraters") {
            s.bombRadius = (s.bombRadius + it).coerceIn(1, 3)
        },
        option("Ziel im Duell", { if (s.bombsHitOpponent) "Gegner" else "Eigenes Feld" },
            "Gegner = Angriff, Eigenes Feld = Rettung aus der Not") { s.bombsHitOpponent = !s.bombsHitOpponent },
        option("Strafreihen bei Treffer", { if (s.bombGarbage == 0) "keine" else "+${s.bombGarbage}" },
            "Steigen beim Gegner sofort zusätzlich auf") { s.bombGarbage = (s.bombGarbage + it).coerceIn(0, 4) },
        option("Abklingzeit", { "${s.bombCooldownSec} s" }, "Wartezeit bis zur nächsten Bombe") {
            s.bombCooldownSec = cycle(Settings.BOMB_COOLDOWNS, s.bombCooldownSec, it)
        },
    )

    private fun duelItems() = listOf(
        option("Match-Modus", { if (s.bestOfThree) "Best of 3" else "Freies Duell" }) { s.bestOfThree = !s.bestOfThree },
        option("Zeitlimit", { if (s.timeLimitMin == 0) "Aus" else "${s.timeLimitMin} Min" },
            "Bei Ablauf gewinnt, wer mehr Linien hat") {
            s.timeLimitMin = cycle(Settings.TIME_LIMITS, s.timeLimitMin, it)
        },
        option("Ziel-Linien", { if (s.targetLines == 0) "Aus" else "${s.targetLines}" },
            "Wer zuerst so viele Linien hat, gewinnt die Runde") {
            s.targetLines = cycle(Settings.TARGET_LINES, s.targetLines, it)
        },
    )

    override fun update() = app.backdrop.update()

    override fun onMenu(input: MenuInput, slot: Int, descriptor: String) {
        if (input == MenuInput.BACK) { app.sfx(Sfx.MENU_BACK); app.pop() } else menu.handle(input)
    }

    override fun draw(c: Canvas, r: Renderer) {
        drawTitle(c, r, "Einstellungen")
        val bottom = r.menu(c, menu, r.w / 2, r.safe.top + r.u * 17f, r.u * 70f, r.u * 6.6f)
        menu.current()?.description?.let { r.text(c, it, r.w / 2, bottom + r.u * 3.5f, r.u * 2.6f, r.theme.textDim) }
        r.hint(c, "▲▼ Auswählen   ·   A Öffnen   ·   B Zurück   ·   Änderungen werden sofort gespeichert")
    }
}

/** Generische Liste einstellbarer Werte eines Ordners. */
class SettingsListScreen(app: AppViewModel, private val title: String, items: List<MenuItem>) : Screen(app) {
    private val menu = MenuList(app, items + action("Zurück") { app.pop() })

    override fun update() = app.backdrop.update()

    override fun onExit() = app.saveSettings()

    override fun onMenu(input: MenuInput, slot: Int, descriptor: String) {
        if (input == MenuInput.BACK) { app.sfx(Sfx.MENU_BACK); app.pop() } else menu.handle(input)
    }

    override fun draw(c: Canvas, r: Renderer) {
        drawTitle(c, r, title)
        val rowH = r.u * 7.5f
        r.panel(c, r.w / 2 - r.u * 55f, r.safe.top + r.u * 16f, r.w / 2 + r.u * 55f,
            r.safe.top + r.u * 18f + rowH * menu.visibleItems().size)
        val bottom = r.menu(c, menu, r.w / 2, r.safe.top + r.u * 17f, r.u * 106f, rowH)
        menu.current()?.description?.let { r.text(c, it, r.w / 2, bottom + r.u * 5f, r.u * 2.6f, r.theme.textDim) }
        r.hint(c, "▲▼ Auswählen   ·   ◀▶ Ändern   ·   B Zurück")
    }
}

/** Zurücksetzen mit Sicherheitsabfrage. */
class DataScreen(app: AppViewModel) : Screen(app) {
    private val confirm = ConfirmState()
    private var message: String? = null
    private var messageFrames = 0

    private fun done(msg: String) { message = msg; messageFrames = 150; app.sfx(Sfx.MENU_SELECT) }

    private val menu = MenuList(app, listOf(
        confirmAction(confirm, "Bestenliste löschen", "Alle Solo-Einträge entfernen") {
            app.records.resetHighscores(); done("Bestenliste gelöscht")
        },
        confirmAction(confirm, "Duell-Statistiken löschen", "Siege, Niederlagen, Bomben und Reihen auf 0") {
            app.records.resetDuelStats(); done("Duell-Statistiken gelöscht")
        },
        confirmAction(confirm, "Tastenbelegung auf Standard", "Für alle angelegten Spieler") {
            app.settings.resetAllBindings(); app.saveSettings()
            done("Tastenbelegung zurückgesetzt")
        },
        confirmAction(confirm, "Alle Optionen auf Standard",
            "Steuerung, Darstellung, Sound und Regeln – Namen und Controller bleiben") {
            app.settings.resetOptionsToDefaults(); app.saveSettings()
            app.sound.setVolumes(app.settings.musicVolume, app.settings.sfxVolume)
            done("Optionen zurückgesetzt")
        },
        action("Zurück") { app.pop() },
    ))

    override fun update() {
        app.backdrop.update()
        if (messageFrames > 0 && --messageFrames == 0) message = null
    }

    override fun onMenu(input: MenuInput, slot: Int, descriptor: String) {
        if (input == MenuInput.UP || input == MenuInput.DOWN) confirm.armed = null
        if (input == MenuInput.BACK) { app.sfx(Sfx.MENU_BACK); app.pop() } else menu.handle(input)
    }

    override fun draw(c: Canvas, r: Renderer) {
        drawTitle(c, r, "Daten & Zurücksetzen")
        val bottom = r.menu(c, menu, r.w / 2, r.safe.top + r.u * 20f, r.u * 90f, r.u * 8f)
        menu.current()?.description?.let { r.text(c, it, r.w / 2, bottom + r.u * 4f, r.u * 2.6f, r.theme.textDim) }
        message?.let { r.text(c, "✓ $it", r.w / 2, bottom + r.u * 10f, r.u * 3.4f, r.theme.accent) }
        r.hint(c, "Löschen erfordert zweimal A")
    }
}
