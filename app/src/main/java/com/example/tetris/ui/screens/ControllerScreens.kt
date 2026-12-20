package com.example.tetris.ui.screens

import android.graphics.Canvas
import android.graphics.Paint
import com.example.tetris.AppViewModel
import com.example.tetris.audio.Sfx
import com.example.tetris.data.HighscoreEntry
import com.example.tetris.data.Settings
import com.example.tetris.game.GameAction
import com.example.tetris.input.ControllerManager
import com.example.tetris.input.KeyNames
import com.example.tetris.input.MenuInput
import com.example.tetris.ui.ConfirmState
import com.example.tetris.ui.MenuItem
import com.example.tetris.ui.MenuList
import com.example.tetris.ui.Renderer
import com.example.tetris.ui.action
import com.example.tetris.ui.confirmAction
import java.util.Locale

private fun fmtScore(v: Long) = String.format(Locale.GERMANY, "%,d", v)

/** Nächster Spieler für einen Platz (◀▶) – den Spieler des anderen Platzes überspringen. */
private fun cycleSlotProfile(app: AppViewModel, slot: Int, delta: Int) {
    val s = app.settings
    val choices = s.profiles.filter { it.id != s.slotProfileIds[1 - slot] }
    if (choices.isEmpty()) return
    val cur = choices.indexOfFirst { it.id == s.slotProfileIds[slot] }.coerceAtLeast(0)
    s.setSlotProfile(slot, choices[(cur + delta).mod(choices.size)].id)
    app.saveSettings()
}

// ====================================================================== Lobby / Spieler & Controller

/**
 * Spieler & Controller. requiredPlayers: 0 = Verwaltung, 2 = Duell-Lobby.
 * Je Platz wählt man mit ◀▶ den Spieler; unbekannte Gamepads treten mit "A" bei.
 */
class ControllerScreen(app: AppViewModel, private val requiredPlayers: Int) : Screen(app) {

    private val ctrl = app.controllers
    private var message: String? = null
    private var messageFrames = 0

    private val isLobby get() = requiredPlayers > 0
    private fun ready() = (0 until requiredPlayers).all { ctrl.isSlotConnected(it) }
    private fun placeName(slot: Int) = if (slot == 0) "Platz 1 (links)" else "Platz 2 (rechts)"

    private val menu = MenuList(app, listOf(
        action(if (requiredPlayers == 2) "Duell starten" else "Spiel starten", visible = { isLobby && ready() }) {
            app.persistDevices()
            app.pop()
            if (requiredPlayers == 2) app.startDuelNow() else app.startSolo()
        },
    ) + (0..1).map { slot ->
        MenuItem(
            label = { placeName(slot) },
            value = { app.playerName(slot) },
            onAdjust = { cycleSlotProfile(app, slot, it) },
            onSelect = { app.push(PlayerSetupScreen(app, slot)) },
            description = "◀▶ anderen Spieler wählen   ·   A: Controller, Name und Tasten",
        )
    } + listOf(
        action("Spieler verwalten", description = "Neue Spieler anlegen (z. B. Gäste), umbenennen oder löschen") {
            app.push(ProfilesScreen(app))
        },
        action("Controller tauschen", description = "Die beiden Plätze tauschen ihre Controller – Spieler bleiben") {
            ctrl.swapControllers()
            app.saveSettings()
            show("Controller getauscht")
        },
        action("Controller-Zuordnung zurücksetzen", description = "Danach mit A auf dem Controller neu beitreten") {
            ctrl.slots[0] = null; ctrl.slots[1] = null
            app.persistDevices()
            show("Zurückgesetzt – Controller mit A neu beitreten")
        },
        action("Zurück") { app.persistDevices(); app.pop() },
    ))

    private fun show(m: String) { message = m; messageFrames = 180 }

    override fun update() {
        app.backdrop.update()
        if (messageFrames > 0 && --messageFrames == 0) message = null
    }

    override fun onMenu(input: MenuInput, slot: Int, descriptor: String) {
        // Unbekanntes Gamepad drückt A → beitreten (die Fernbedienung kann nicht beitreten)
        if (slot == -1 && (input == MenuInput.CONFIRM || input == MenuInput.START)) {
            val free = (0..1).firstOrNull { !ctrl.isSlotConnected(it) }
            if (free == null) {
                show("Beide Plätze haben schon einen Controller")
            } else {
                ctrl.assign(free, descriptor)
                app.persistDevices()
                app.sfx(Sfx.MENU_SELECT)
                show("Controller für ${app.playerName(free)} übernommen")
            }
            return
        }
        if (input == MenuInput.BACK) {
            app.sfx(Sfx.MENU_BACK); app.persistDevices(); app.pop(); return
        }
        menu.handle(input)
    }

    override fun draw(c: Canvas, r: Renderer) {
        drawTitle(c, r, if (requiredPlayers == 2) "Duell – Wer spielt?" else "Spieler & Controller")
        val t = r.theme
        val cardW = r.u * 48f
        val cardTop = r.safe.top + r.u * 15f
        for (i in 0..1) {
            val cx = r.w / 2 + (i - 0.5f) * (cardW + r.u * 6f)
            r.panel(c, cx - cardW / 2, cardTop, cx + cardW / 2, cardTop + r.u * 17f)
            r.text(c, placeName(i).uppercase(Locale.GERMANY), cx, cardTop + r.u * 3.4f, r.u * 2f, t.textDim)
            r.text(c, app.playerName(i), cx, cardTop + r.u * 7.6f, r.u * 4f, PLAYER_COLORS[i])
            val desc = ctrl.slots[i]
            val (line, col) = when {
                ctrl.isConnected(desc) -> (app.controllerName(desc) ?: "Controller") to t.text
                desc != null -> "Getrennt – Controller einschalten" to t.danger
                else -> "Drücke A auf einem Controller" to t.textDim
            }
            r.text(c, line.take(34), cx, cardTop + r.u * 11f, r.u * 2.8f, col)
            r.fill.color = if (ctrl.isConnected(desc)) t.accent else t.danger
            c.drawCircle(cx, cardTop + r.u * 14f, r.u * 1.2f, r.fill)
        }

        val listTop = cardTop + r.u * 22f
        val bottom = r.menu(c, menu, r.w / 2, listTop, r.u * 72f, r.u * 5.8f)
        menu.current()?.description?.let { r.text(c, it, r.w / 2, bottom + r.u * 3f, r.u * 2.3f, t.textDim) }

        // Verbundene Geräte
        val all = ctrl.connected
        val x = r.safe.left + r.u * 2f
        var y = r.safe.bottom - r.u * (4f + all.size * 3.2f)
        r.text(c, "Verbunden: ${all.size}", x, y, r.u * 2.6f, t.textDim, Paint.Align.LEFT)
        for (info in all) {
            y += r.u * 3.2f
            val s = ctrl.slotOf(info.descriptor)
            val tag = if (s >= 0) "[${app.playerName(s)}] " else "[ – ] "
            r.text(c, tag + (app.controllerName(info.descriptor) ?: info.name), x, y, r.u * 2.4f, t.text, Paint.Align.LEFT)
        }
        if (all.isEmpty()) r.text(c, "Kein Controller gefunden – Bluetooth-Gamepad koppeln", r.w / 2, listTop - r.u * 2f, r.u * 3f, t.danger)
        message?.let { r.text(c, it, r.w / 2, listTop - r.u * 1.5f, r.u * 3f, t.accent) }
        if (isLobby && !ready()) r.hint(c, "Fehlt ein Controller? A auf dem Controller drücken, mit dem gespielt wird")
    }

    companion object {
        val PLAYER_COLORS = intArrayOf(0xFF4FC3F7.toInt(), 0xFFFF8A65.toInt())
    }
}

// ====================================================================== Platz einrichten

/** Ein Platz (1/2): welcher Spieler, welcher Controller, Name, Tastenbelegung. */
class PlayerSetupScreen(app: AppViewModel, private val slot: Int) : Screen(app) {

    private val s = app.settings
    private val ctrl = app.controllers
    private fun desc() = ctrl.slots[slot]
    private fun connected() = ctrl.isConnected(desc())
    private fun profile() = s.profileForSlot(slot)

    /** true = nächstes A auf einem Gamepad legt fest, welcher Controller zu diesem Platz gehört. */
    private var choosing = false

    private val menu = MenuList(app, listOf(
        MenuItem(label = { "Spieler" }, value = { app.playerName(slot) },
            onAdjust = { cycleSlotProfile(app, slot, it) },
            description = "◀▶ anderen angelegten Spieler auf diesen Platz setzen"),
        MenuItem(
            label = { "Controller wählen" },
            value = { if (choosing) "A auf dem gewünschten Controller drücken" else app.controllerName(desc()) ?: "keiner" },
            onSelect = { choosing = true },
            description = "Jeder Controller geht – gehörte er dem anderen Platz, wird getauscht",
        ),
        MenuItem(label = { "Name ändern" }, value = { app.playerName(slot) }, onSelect = {
            val p = profile()
            app.push(NameEntryScreen(app, "Name für ${p.name}", p.name) { name -> app.renameProfile(p.id, name) })
        }),
        MenuItem(label = { "Controller umbenennen" }, value = { app.controllerName(desc()) ?: "–" },
            visible = { connected() }, onSelect = {
                desc()?.let { d ->
                    app.push(NameEntryScreen(app, "Name für diesen Controller", app.controllerName(d) ?: "",
                        maxLength = 20) { name ->
                        s.controllerNames[d] = name
                        app.saveSettings()
                    })
                }
            }),
        action("Original-Controllernamen verwenden", visible = { desc()?.let { s.controllerNames.containsKey(it) } == true }) {
            desc()?.let { s.controllerNames.remove(it) }
            app.saveSettings()
        },
        action("Tastenbelegung") { app.push(BindingScreen(app, profile().id)) },
        action("Zurück") { app.pop() },
    ))

    override fun update() = app.backdrop.update()

    override fun onMenu(input: MenuInput, slot: Int, descriptor: String) {
        if (choosing) {
            when {
                input == MenuInput.BACK -> { choosing = false; app.sfx(Sfx.MENU_BACK) }
                (input == MenuInput.CONFIRM || input == MenuInput.START) && slot != ControllerManager.SLOT_REMOTE -> {
                    ctrl.assign(this.slot, descriptor)
                    app.saveSettings()
                    app.sfx(Sfx.MENU_SELECT)
                    choosing = false
                }
            }
            return
        }
        if (input == MenuInput.BACK) { app.sfx(Sfx.MENU_BACK); app.pop() } else menu.handle(input)
    }

    override fun draw(c: Canvas, r: Renderer) {
        drawTitle(c, r, if (slot == 0) "Platz 1 (links)" else "Platz 2 (rechts)")
        val t = r.theme
        r.text(c, app.playerName(slot), r.w / 2, r.safe.top + r.u * 17f, r.u * 5f, ControllerScreen.PLAYER_COLORS[slot])
        val ctrlText = if (connected()) "Controller: ${app.controllerName(desc())}"
        else "Kein Controller verbunden – „Controller wählen“ und A drücken"
        r.text(c, ctrlText, r.w / 2, r.safe.top + r.u * 22f, r.u * 2.8f, if (connected()) t.textDim else t.danger)
        val bottom = r.menu(c, menu, r.w / 2, r.safe.top + r.u * 27f, r.u * 90f, r.u * 7f)
        menu.current()?.description?.let { r.text(c, it, r.w / 2, bottom + r.u * 4f, r.u * 2.4f, t.textDim) }
        r.hint(c, "A: Auswählen   ·   ◀▶ Ändern   ·   B: Zurück")
    }
}

// ====================================================================== Spieler verwalten

/** Liste aller angelegten Spieler + neuen Spieler anlegen. */
class ProfilesScreen(app: AppViewModel) : Screen(app) {

    private var menu = build()

    private fun build(): MenuList {
        val s = app.settings
        val items = ArrayList<MenuItem>()
        items += action("+ Neuen Spieler anlegen", description = "Z. B. für Gäste – Rekorde bleiben dauerhaft gespeichert") {
            app.push(NameEntryScreen(app, "Neuer Spieler", "") { name ->
                s.addProfile(name)
                app.saveSettings()
            })
        }
        for (p in s.profiles) {
            items += MenuItem(
                label = { p.name },
                value = {
                    val slot = s.slotOfProfile(p.id)
                    val best = app.records.bestScoreOf(p.id)
                    listOfNotNull(
                        if (slot >= 0) "Platz ${slot + 1}" else null,
                        best?.let { "Rekord ${fmtScore(it)}" },
                    ).joinToString("  ·  ").ifEmpty { "–" }
                },
                onSelect = { app.push(ProfileEditScreen(app, p.id)) },
            )
        }
        items += action("Zurück") { app.pop() }
        return MenuList(app, items)
    }

    /** Nach Anlegen/Löschen Liste neu aufbauen (Auswahl möglichst behalten). */
    override fun onResume() {
        val sel = menu.selected
        menu = build()
        menu.selected = sel.coerceIn(0, menu.items.size - 1)
    }

    override fun update() = app.backdrop.update()

    override fun onMenu(input: MenuInput, slot: Int, descriptor: String) {
        if (input == MenuInput.BACK) { app.sfx(Sfx.MENU_BACK); app.pop() } else menu.handle(input)
    }

    override fun draw(c: Canvas, r: Renderer) {
        drawTitle(c, r, "Spieler verwalten")
        val bottom = r.menu(c, menu, r.w / 2, r.safe.top + r.u * 17f, r.u * 90f, r.u * 7f, maxRows = 9)
        menu.current()?.description?.let { r.text(c, it, r.w / 2, bottom + r.u * 3.5f, r.u * 2.4f, r.theme.textDim) }
        r.hint(c, "A: Öffnen   ·   B: Zurück   ·   ${app.settings.profiles.size} Spieler angelegt")
    }
}

/** Einen Spieler bearbeiten: Name, Tasten, auf einen Platz setzen, löschen. */
class ProfileEditScreen(app: AppViewModel, private val id: Int) : Screen(app) {
    private val s = app.settings
    private val confirm = ConfirmState()
    private var message: String? = null
    private var messageFrames = 0
    private fun name() = s.profile(id)?.name ?: "?"

    private val menu = MenuList(app, listOf(
        MenuItem(label = { "Name ändern" }, value = { name() }, onSelect = {
            app.push(NameEntryScreen(app, "Name für ${name()}", name()) { n -> app.renameProfile(id, n) })
        }),
        action("Tastenbelegung") { app.push(BindingScreen(app, id)) },
        action("Auf Platz 1 (links) setzen", visible = { s.slotProfileIds[0] != id }) {
            s.setSlotProfile(0, id); app.saveSettings(); show("${name()} sitzt jetzt auf Platz 1")
        },
        action("Auf Platz 2 (rechts) setzen", visible = { s.slotProfileIds[1] != id }) {
            s.setSlotProfile(1, id); app.saveSettings(); show("${name()} sitzt jetzt auf Platz 2")
        },
        confirmAction(confirm, "Spieler löschen", "Bestenliste und Statistik dieses Spielers bleiben erhalten") {
            if (s.deleteProfile(id)) {
                app.saveSettings()
                app.sfx(Sfx.MENU_BACK)
                app.pop()
            } else {
                show("Es müssen mindestens 2 Spieler angelegt bleiben")
            }
        },
        action("Zurück") { app.pop() },
    ))

    private fun show(m: String) { message = m; messageFrames = 180 }

    override fun update() {
        app.backdrop.update()
        if (messageFrames > 0 && --messageFrames == 0) message = null
    }

    override fun onMenu(input: MenuInput, slot: Int, descriptor: String) {
        if (input == MenuInput.UP || input == MenuInput.DOWN) confirm.armed = null
        if (input == MenuInput.BACK) { app.sfx(Sfx.MENU_BACK); app.pop() } else menu.handle(input)
    }

    override fun draw(c: Canvas, r: Renderer) {
        drawTitle(c, r, name())
        val t = r.theme
        val best = app.records.bestScoreOf(id)
        val d = app.records.duel[id]
        val info = listOfNotNull(
            best?.let { "Solo-Rekord ${fmtScore(it)}" },
            d?.let { "Duell: ${it.wins} Siege, ${it.losses} Niederlagen" },
        ).joinToString("   ·   ").ifEmpty { "Noch keine Spiele" }
        r.text(c, info, r.w / 2, r.safe.top + r.u * 16f, r.u * 2.8f, t.textDim)
        val bottom = r.menu(c, menu, r.w / 2, r.safe.top + r.u * 21f, r.u * 80f, r.u * 7.5f)
        menu.current()?.description?.let { r.text(c, it, r.w / 2, bottom + r.u * 3.5f, r.u * 2.4f, t.textDim) }
        message?.let { r.text(c, it, r.w / 2, bottom + r.u * 9f, r.u * 3f, t.accent) }
        r.hint(c, "A: Auswählen   ·   B: Zurück")
    }
}

// ====================================================================== Tastenbelegung

/** Frei konfigurierbare Tastenbelegung eines Spielers (gehört zur Person, nicht zum Platz). */
class BindingScreen(app: AppViewModel, private val profileId: Int) : Screen(app) {

    private val s = app.settings
    private var capturing: GameAction? = null
    private fun bindings(): IntArray = s.profile(profileId)?.bindings ?: Settings.defaultBindings()

    private val menu = MenuList(app,
        GameAction.entries.map { a ->
            MenuItem(
                label = { a.label },
                value = { if (capturing == a) "Taste drücken… (${app.captureSecondsLeft})" else KeyNames.name(bindings()[a.ordinal]) },
                onSelect = { startCapture(a) },
            )
        } + listOf(
            action("Standard wiederherstellen") { Settings.defaultBindings().copyInto(bindings()); app.saveSettings() },
            action("Zurück") { app.pop() },
        ))

    private fun startCapture(a: GameAction) {
        capturing = a
        // Sitzt der Spieler auf einem Platz, zählt nur dessen Controller; sonst jeder Controller
        app.beginCapture(s.slotOfProfile(profileId)) { key ->
            Settings.bind(bindings(), a, key)
            capturing = null
            app.saveSettings()
        }
    }

    override fun update() {
        app.backdrop.update()
        if (capturing != null && !app.isCapturing) capturing = null // Timeout
    }

    override fun onExit() {
        app.cancelCapture()
        app.saveSettings()
    }

    override fun onMenu(input: MenuInput, slot: Int, descriptor: String) {
        if (input == MenuInput.BACK) { app.sfx(Sfx.MENU_BACK); app.pop() } else menu.handle(input)
    }

    override fun draw(c: Canvas, r: Renderer) {
        val name = s.profile(profileId)?.name ?: "?"
        drawTitle(c, r, "Tastenbelegung – $name")
        r.menu(c, menu, r.w / 2, r.safe.top + r.u * 16f, r.u * 84f, r.u * 6.3f)
        r.hint(c, if (capturing != null) "Gewünschte Taste auf dem Controller drücken"
        else "A: Taste neu belegen   ·   B: Zurück   ·   Start/Menü pausiert immer")
    }
}

// ====================================================================== Rekorde

/** Solo-Bestenliste (Top 10) – Einträge bleiben auch nach dem Löschen eines Spielers. */
class HighscoreScreen(app: AppViewModel) : Screen(app) {
    override fun update() = app.backdrop.update()

    override fun onMenu(input: MenuInput, slot: Int, descriptor: String) {
        if (input == MenuInput.BACK || input == MenuInput.CONFIRM) { app.sfx(Sfx.MENU_BACK); app.pop() }
    }

    override fun draw(c: Canvas, r: Renderer) {
        drawTitle(c, r, "Bestenliste – Solo")
        val t = r.theme
        val list = app.records.highscores
        val top = r.safe.top + r.u * 17f
        r.panel(c, r.w / 2 - r.u * 60f, top - r.u * 3f, r.w / 2 + r.u * 60f, top + r.u * 64f)
        val cols = floatArrayOf(-55f, -47f, -16f, 12f, 30f, 55f)
        val heads = listOf("#", "NAME", "PUNKTE", "LINIEN", "LEVEL", "DATUM")
        heads.forEachIndexed { i, h ->
            r.text(c, h, r.w / 2 + cols[i] * r.u, top + r.u * 2f, r.u * 2.8f, t.textDim,
                if (i == 5) Paint.Align.RIGHT else Paint.Align.LEFT)
        }
        if (list.isEmpty()) r.text(c, "Noch keine Einträge", r.w / 2, top + r.u * 25f, r.u * 4f, t.textDim)
        val fmt = java.text.SimpleDateFormat("dd.MM.yy", Locale.GERMANY)
        list.forEachIndexed { i, e ->
            val y = top + r.u * (8f + i * 5.6f)
            val col = if (i == 0) t.accent else t.text
            r.text(c, "${i + 1}.", r.w / 2 + cols[0] * r.u, y, r.u * 3.4f, col, Paint.Align.LEFT)
            r.text(c, e.name.ifEmpty { "–" }, r.w / 2 + cols[1] * r.u, y, r.u * 3.4f, col, Paint.Align.LEFT)
            r.text(c, fmtScore(e.score), r.w / 2 + cols[2] * r.u, y, r.u * 3.4f, col, Paint.Align.LEFT)
            r.text(c, e.lines.toString(), r.w / 2 + cols[3] * r.u, y, r.u * 3.4f, col, Paint.Align.LEFT)
            r.text(c, e.level.toString(), r.w / 2 + cols[4] * r.u, y, r.u * 3.4f, col, Paint.Align.LEFT)
            r.text(c, fmt.format(java.util.Date(e.date)), r.w / 2 + cols[5] * r.u, y, r.u * 3.4f, col, Paint.Align.RIGHT)
        }
        r.hint(c, "B: Zurück")
    }
}

/** Statistik aller Spieler (auch gelöschter): persönlicher Rekord und Duell-Bilanz. */
class StatsScreen(app: AppViewModel) : Screen(app) {
    private var scroll = 0
    private val visibleRows = 9

    private class Row(val name: String, val best: HighscoreEntry?, val wins: Int, val losses: Int, val draws: Int,
                      val bombs: Int, val sent: Int)

    private fun rows(): List<Row> {
        val rec = app.records
        val ids = LinkedHashSet<Int>()
        app.settings.profiles.forEach { ids += it.id }
        ids += rec.duel.keys
        ids += rec.personalBest.keys
        return ids.map { id ->
            val d = rec.duel[id]
            val pb = rec.personalBest[id]
            val name = app.settings.profile(id)?.name ?: d?.name ?: pb?.name ?: "?"
            Row(name, pb, d?.wins ?: 0, d?.losses ?: 0, d?.draws ?: 0, d?.bombsThrown ?: 0, d?.linesSent ?: 0)
        }.sortedWith(compareByDescending<Row> { it.wins }.thenByDescending { it.best?.score ?: -1L })
    }

    override fun update() = app.backdrop.update()

    override fun onMenu(input: MenuInput, slot: Int, descriptor: String) {
        when (input) {
            MenuInput.UP -> scroll = (scroll - 1).coerceAtLeast(0)
            MenuInput.DOWN -> scroll = (scroll + 1).coerceAtMost(maxOf(0, rows().size - visibleRows))
            MenuInput.BACK, MenuInput.CONFIRM -> { app.sfx(Sfx.MENU_BACK); app.pop() }
            else -> Unit
        }
    }

    override fun draw(c: Canvas, r: Renderer) {
        drawTitle(c, r, "Spieler-Statistik")
        val t = r.theme
        val u = r.u
        val top = r.safe.top + u * 17f
        r.panel(c, r.w / 2 - u * 75f, top - u * 3f, r.w / 2 + u * 75f, top + u * 62f)
        val cols = floatArrayOf(-70f, -30f, 0f, 18f, 36f, 54f, 72f)
        val heads = listOf("SPIELER", "SOLO-REKORD", "SIEGE", "NIEDERL.", "UNENTSCH.", "BOMBEN", "REIHEN")
        heads.forEachIndexed { i, h ->
            r.text(c, h, r.w / 2 + cols[i] * u, top + u * 2f, u * 2.4f, t.textDim,
                if (i == 0) Paint.Align.LEFT else Paint.Align.RIGHT)
        }
        val all = rows()
        all.drop(scroll).take(visibleRows).forEachIndexed { i, row ->
            val y = top + u * (8.5f + i * 5.6f)
            val col = if (scroll + i == 0 && row.wins > 0) t.accent else t.text
            val values = listOf(row.best?.let { fmtScore(it.score) } ?: "–", "${row.wins}", "${row.losses}",
                "${row.draws}", "${row.bombs}", "${row.sent}")
            r.text(c, row.name, r.w / 2 + cols[0] * u, y, u * 3.2f, col, Paint.Align.LEFT)
            values.forEachIndexed { k, v -> r.text(c, v, r.w / 2 + cols[k + 1] * u, y, u * 3.2f, col, Paint.Align.RIGHT) }
        }
        if (scroll > 0) r.text(c, "▲", r.w / 2 + u * 77f, top + u * 8f, u * 2.6f, t.textDim)
        if (scroll + visibleRows < all.size) r.text(c, "▼", r.w / 2 + u * 77f, top + u * 58f, u * 2.6f, t.textDim)
        val rec = app.records
        r.text(c, "Duelle gesamt: ${rec.duelsPlayed}   ·   Solo-Spiele: ${rec.soloGames}   ·   Linien gesamt: ${rec.soloLinesTotal}",
            r.w / 2, top + u * 66f, u * 2.4f, t.textDim)
        r.hint(c, "▲▼ Blättern   ·   B: Zurück")
    }
}
