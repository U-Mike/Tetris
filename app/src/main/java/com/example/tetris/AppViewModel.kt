package com.example.tetris

import android.app.Application
import android.graphics.Canvas
import androidx.lifecycle.AndroidViewModel
import com.example.tetris.audio.Sfx
import com.example.tetris.audio.SoundManager
import com.example.tetris.data.RecordsRepository
import com.example.tetris.data.SettingsRepository
import com.example.tetris.input.ControllerManager
import com.example.tetris.input.KeyNames
import com.example.tetris.input.MenuInput
import com.example.tetris.input.RawInput
import com.example.tetris.ui.MenuBackdrop
import com.example.tetris.ui.Renderer
import com.example.tetris.ui.screens.ControllerScreen
import com.example.tetris.ui.screens.GameScreen
import com.example.tetris.ui.screens.MainMenuScreen
import com.example.tetris.ui.screens.Screen
import com.example.tetris.ui.screens.SoloSelectScreen
import com.example.tetris.update.AppUpdate

/**
 * Zentrales ViewModel: hält Einstellungen, Bestenliste, Audio, Controller und den
 * Screen-Stack. Überlebt Konfigurationswechsel; die View ruft nur [tick] und [render] auf.
 *
 * Threading: Alle Methoden außer [requestPause] werden ausschließlich vom Spiel-Thread
 * (GameSurfaceView) aufgerufen. Eingaben kommen thread-sicher über die Queue des
 * [ControllerManager].
 */
class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepo = SettingsRepository(application)
    val settings = settingsRepo.load()
    /** Zuletzt gespeicherter Stand – gespeichert wird nur bei echten Änderungen. */
    private var lastSavedSettings = settings.toJson().toString()
    val records = RecordsRepository(application)
    val sound = SoundManager(application)
    val controllers = ControllerManager(application)
    val backdrop = MenuBackdrop()
    /** Hintergrundbild während des Spiels (aufbereitet und gecacht). */
    val gameBackdrop = com.example.tetris.ui.GameBackdrop(application.resources)

    /** Installierte Version (Einstellungen → Update). */
    val versionName: String = AppUpdate.installedName(application)
    /** Zählt jede Rückkehr in die App (UI-Thread schreibt, Spiel-Thread liest) – Update wartet darauf. */
    @Volatile var resumeCount = 0
        private set
    /** Von der automatischen Prüfung gefundene neue Version – das Hauptmenü holt sie ab. */
    @Volatile private var updateOffer: AppUpdate.Info? = null
    @Volatile private var updateCheckRunning = false

    private val stack = ArrayList<Screen>()
    val top: Screen get() = stack.last()

    /** Wird vom Spiel-Thread gesetzt, von der View auf dem UI-Thread ausgewertet. */
    @Volatile var exitRequested = false
    @Volatile private var pauseRequested = false

    var frame = 0L
        private set

    // Aktuell gedrückte (Controller, Taste)-Paare – filtert doppelte Meldungen
    private val pressed = HashSet<Long>()

    // Auto-Repeat für Menü-Richtungen
    private var repeatInput: MenuInput? = null
    private var repeatKey = 0L
    private var repeatSlot = -1
    private var repeatDescriptor = ""
    private var repeatTimer = 0

    // Tastenbelegung: wartet auf nächste Taste
    private var captureSlot = -1
    private var captureCallback: ((Int) -> Unit)? = null
    private var captureFrames = 0
    val isCapturing: Boolean get() = captureCallback != null
    val captureSecondsLeft: Int get() = ((CAPTURE_TIMEOUT - captureFrames) / 60).coerceAtLeast(0) + 1

    private companion object {
        const val REPEAT_DELAY = 22
        const val REPEAT_RATE = 5
        const val CAPTURE_TIMEOUT = 6 * 60
    }

    init {
        for (i in 0..1) settings.playerDevices[i]?.let { controllers.slots[i] = it }
        sound.setVolumes(settings.musicVolume, settings.sfxVolume)
        controllers.allowRemoteMenu = settings.remoteMenu
        controllers.stickEnabled = settings.stickEnabled
        controllers.diagonalFilter = settings.dpadDiagonalFilter
        records.migrateLegacy(slotProfileIds(), slotNames())
        stack.add(MainMenuScreen(this))
    }

    // ------------------------------------------------------------------ Loop

    /** Ein Logik-Schritt (1/60 s). */
    fun tick() {
        frame++
        while (true) {
            val ev = controllers.queue.poll() ?: break
            handleRaw(ev)
        }
        if (pauseRequested) {
            pauseRequested = false
            // Loslassen-Ereignisse gehen verloren, solange die App nicht im Vordergrund ist
            pressed.clear()
            repeatInput = null
            top.onAppPaused()
            saveSettings()
        }
        repeatInput?.let { input ->
            repeatTimer++
            if (repeatTimer >= REPEAT_DELAY && (repeatTimer - REPEAT_DELAY) % REPEAT_RATE == 0) {
                top.onMenu(input, repeatSlot, repeatDescriptor)
            }
        }
        if (captureCallback != null && ++captureFrames > CAPTURE_TIMEOUT) cancelCapture()
        top.update()
    }

    fun render(c: Canvas, r: Renderer) = top.draw(c, r)

    /** Vom UI-Thread (onPause) – wird beim nächsten Tick ausgewertet. */
    fun requestPause() {
        pauseRequested = true
    }

    // ------------------------------------------------------------------ Eingabe-Routing

    private fun handleRaw(ev: RawInput) {
        // Schlüssel über den Deskriptor: ein physischer Controller kann mehrere Geräte-IDs haben
        val key = (ev.descriptor.hashCode().toLong() shl 32) or (ev.keyCode.toLong() and 0xFFFFFFFFL)
        if (ev.down) {
            if (!pressed.add(key)) return
        } else {
            if (!pressed.remove(key)) return
            // Menü-Dauerfeuer immer beenden – auch wenn das Loslassen ans Spiel geht
            if (key == repeatKey) repeatInput = null
        }

        // 0) TV-Fernbedienung: ausschließlich Menünavigation
        if (ev.remote) {
            if (captureCallback != null) return
            routeMenu(ev, key, ControllerManager.SLOT_REMOTE)
            return
        }

        // 1) Tastenbelegung erfassen
        val cb = captureCallback
        if (cb != null) {
            if (!ev.down) return
            val target = if (captureSlot in 0..1) controllers.slots[captureSlot] else null
            if (target == null || !controllers.isConnected(target) || target == ev.descriptor) {
                captureCallback = null
                cb(ev.keyCode)
                sfx(Sfx.MENU_SELECT)
                saveSettings()
            }
            return
        }

        // 1b) Bildschirme, die rohe Controller-Daten brauchen (Controller-Test)
        if (top.onRawInput(ev)) return

        // 2) Ersteinrichtung: Hat Spieler 1 noch nie einen Controller gehabt, wird der erste
        //    gedrückte Controller seiner. Sonst wählt man den Controller frei (Solo-Auswahl,
        //    Spieler einrichten) – bestehende Zuordnungen werden nicht überschrieben.
        var slot = controllers.slotOf(ev.descriptor)
        if (ev.down && slot < 0 && controllers.slots[0] == null) {
            controllers.assign(0, ev.descriptor)
            slot = 0
            saveSettings()
        }

        // 3) Spiel-Eingaben gemäß Tastenbelegung
        val screen = top
        if (slot >= 0 && screen.acceptsGameInput()) {
            screen.onGameKey(slot, ev.keyCode, ev.down)
            return
        }

        // 4) Feste Menü-Navigation
        routeMenu(ev, key, slot)
    }

    private fun routeMenu(ev: RawInput, key: Long, slot: Int) {
        val mi = KeyNames.menuInputFor(ev.keyCode)
        if (ev.down) {
            if (mi == null) return
            if (mi == MenuInput.UP || mi == MenuInput.DOWN || mi == MenuInput.LEFT || mi == MenuInput.RIGHT) {
                repeatInput = mi; repeatKey = key; repeatTimer = 0
                repeatSlot = slot; repeatDescriptor = ev.descriptor
            }
            top.onMenu(mi, slot, ev.descriptor)
            saveSettings() // jede Menüänderung sofort dauerhaft speichern (nur wenn geändert)
        } else if (key == repeatKey) {
            repeatInput = null
        }
    }

    fun beginCapture(slot: Int, callback: (Int) -> Unit) {
        captureSlot = slot
        captureFrames = 0
        captureCallback = callback
    }

    fun cancelCapture() {
        captureCallback = null
    }

    // ------------------------------------------------------------------ Navigation

    fun push(s: Screen) {
        repeatInput = null
        stack.add(s)
        s.onEnter()
    }

    fun pop() {
        if (stack.size <= 1) return
        repeatInput = null
        stack.removeAt(stack.size - 1).onExit()
        top.onResume()
    }

    fun resetTo(s: Screen) {
        repeatInput = null
        while (stack.isNotEmpty()) stack.removeAt(stack.size - 1).onExit()
        stack.add(s)
        s.onEnter()
    }

    /** Solo: zuerst fragen, wer (mit welchem Controller) spielt. */
    fun startSolo() = push(SoloSelectScreen(this))

    /** Startet Solo für den gewählten Spielerplatz (Controller, Name, Tastenbelegung). */
    fun startSoloAs(slot: Int) = push(GameScreen(this, duel = false, soloSlot = slot))

    /** Duell: zuerst die Lobby – dort wählt man Spieler und Controller und startet. */
    fun startDuel() = push(ControllerScreen(this, requiredPlayers = 2))

    /** Startet das Duell direkt (aus der Lobby). */
    fun startDuelNow() = push(GameScreen(this, duel = true))

    // ------------------------------------------------------------------ Helfer

    /**
     * Übernimmt Laufzeitwerte (Controller-Zuweisung, Lautstärke, Eingabeoptionen) und
     * speichert die Einstellungen dauerhaft – aber nur, wenn sich wirklich etwas geändert hat.
     */
    fun saveSettings() {
        controllers.allowRemoteMenu = settings.remoteMenu
        controllers.stickEnabled = settings.stickEnabled
        controllers.diagonalFilter = settings.dpadDiagonalFilter
        settings.playerDevices[0] = controllers.slots[0]
        settings.playerDevices[1] = controllers.slots[1]
        val json = settings.toJson().toString()
        if (json == lastSavedSettings) return
        lastSavedSettings = json
        sound.setVolumes(settings.musicVolume, settings.sfxVolume)
        settingsRepo.save(json)
    }

    fun persistDevices() = saveSettings()

    /** Name des Spielers, der gerade auf Platz [slot] sitzt. */
    fun playerName(slot: Int): String = settings.profileForSlot(slot).name

    fun slotProfileIds(): IntArray = intArrayOf(settings.profileForSlot(0).id, settings.profileForSlot(1).id)
    fun slotNames(): Array<String> = arrayOf(playerName(0), playerName(1))

    /** Spieler umbenennen – Bestenliste und Statistik ziehen mit. */
    fun renameProfile(id: Int, name: String) {
        val p = settings.profile(id) ?: return
        p.name = name.trim().take(com.example.tetris.data.Settings.MAX_NAME_LENGTH)
        records.renameProfile(id, p.name)
        saveSettings()
    }

    /** Eigener Controller-Name, sonst der vom Gerät gemeldete Name; null = nicht verbunden. */
    fun controllerName(descriptor: String?): String? {
        if (descriptor == null) return null
        val system = controllers.nameOf(descriptor) ?: return null
        return settings.controllerNames[descriptor] ?: system
    }

    fun sfx(s: Sfx) = sound.play(s)

    // ------------------------------------------------------------------ Updates

    /** Vom UI-Thread (onResume): Rückkehr zählen und – höchstens alle 6 h – nach einer neuen Version fragen. */
    fun onAppResumed() {
        resumeCount++
        val app = getApplication<Application>()
        if (updateCheckRunning || !AppUpdate.checkDue(app)) return
        updateCheckRunning = true
        Thread({
            try {
                val info = AppUpdate.fetch(app)
                if (info != null && info.code > AppUpdate.installedCode(app)) updateOffer = info
            } finally {
                updateCheckRunning = false
            }
        }, "UpdateCheck").apply { isDaemon = true }.start()
    }

    /** Das Hauptmenü holt ein gefundenes Update genau einmal ab und zeigt das Angebot. */
    fun takeUpdateOffer(): AppUpdate.Info? {
        val offer = updateOffer ?: return null
        updateOffer = null
        return offer
    }


    override fun onCleared() {
        sound.release()
        controllers.release()
    }
}
