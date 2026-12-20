package com.example.tetris.data

import android.content.Context
import android.view.KeyEvent
import com.example.tetris.game.GameAction
import com.example.tetris.game.Rules
import org.json.JSONArray
import org.json.JSONObject

/** Ein angelegter Spieler (z. B. Papa, Tamo oder ein Gast) mit eigener Tastenbelegung. */
class PlayerProfile(val id: Int, var name: String, val bindings: IntArray = Settings.defaultBindings())

/**
 * Alle Benutzereinstellungen. Wird ausschließlich auf dem Spiel-Thread verändert
 * und als JSON in den SharedPreferences gespeichert.
 */
class Settings {
    // Optik
    var theme = 0
    var ghost = true
    var grid = true
    var nextCount = 3
    var holdEnabled = true
    /** Hintergrundbild während des Spiels (sonst einfarbig). */
    var gameBackdrop = true

    // Sound
    var musicVolume = 5
    var sfxVolume = 8

    // Spielregeln
    var bombsEnabled = true
    var bombCount = 3
    var bombsHitOpponent = true
    /** Kratergröße: 1 = 3x3, 2 = 5x5, 3 = 7x7 */
    var bombRadius = 2
    /** Sofortige Strafreihen beim Gegner pro Bombentreffer */
    var bombGarbage = 2
    var bombCooldownSec = 5
    var startLevel = 1
    var dasMs = DEFAULT_DAS
    var arrMs = DEFAULT_ARR
    var comboBonus = true

    // Duell-Regeln
    var bestOfThree = true
    var timeLimitMin = 0
    var targetLines = 0

    // Controller
    var playerDevices: Array<String?> = arrayOf(null, null)
    /** TV-Fernbedienung darf Menüs bedienen (gespielt wird nur mit Gamepad). */
    var remoteMenu = true
    /** Linker Analogstick wirkt wie das Steuerkreuz. */
    var stickEnabled = true
    /** Steuerkreuz: versehentliche Diagonalen ignorieren (z. B. ▼ drücken und ◀ streifen). */
    var dpadDiagonalFilter = true
    /** Eigene Namen für Controller, Schlüssel = InputDevice-Deskriptor. */
    val controllerNames = HashMap<String, String>()

    // ------------------------------------------------------------------ Spielerprofile

    /** Alle angelegten Spieler (mindestens 2). */
    val profiles = arrayListOf(PlayerProfile(1, "Spieler 1"), PlayerProfile(2, "Spieler 2"))
    /** Welcher Spieler sitzt auf Platz 1 / Platz 2 (links / rechts im Duell). */
    val slotProfileIds = intArrayOf(1, 2)
    private var nextProfileId = 3

    fun profile(id: Int): PlayerProfile? = profiles.firstOrNull { it.id == id }

    fun profileForSlot(slot: Int): PlayerProfile =
        profile(slotProfileIds[slot]) ?: profiles[slot.coerceIn(0, profiles.size - 1)]

    /** Platz, auf dem dieser Spieler gerade sitzt, oder -1. */
    fun slotOfProfile(id: Int): Int = slotProfileIds.indexOf(id)

    /** Setzt einen Spieler auf einen Platz; sitzt er schon auf dem anderen, tauschen beide. */
    fun setSlotProfile(slot: Int, id: Int) {
        val other = 1 - slot
        if (slotProfileIds[other] == id) slotProfileIds[other] = slotProfileIds[slot]
        slotProfileIds[slot] = id
    }

    fun addProfile(name: String): PlayerProfile {
        val p = PlayerProfile(nextProfileId++, name.trim().take(MAX_NAME_LENGTH))
        profiles.add(p)
        return p
    }

    /** Löscht einen Spieler (mindestens 2 bleiben). Bestenliste/Statistik bleiben erhalten. */
    fun deleteProfile(id: Int): Boolean {
        if (profiles.size <= 2) return false
        val p = profile(id) ?: return false
        profiles.remove(p)
        for (slot in 0..1) if (slotProfileIds[slot] == id) {
            slotProfileIds[slot] = profiles.first { it.id != slotProfileIds[1 - slot] }.id
        }
        return true
    }

    // ------------------------------------------------------------------ Tastenbelegung

    fun actionFor(slot: Int, keyCode: Int): GameAction? {
        val idx = profileForSlot(slot).bindings.indexOf(keyCode)
        return if (idx >= 0) GameAction.entries[idx] else null
    }

    fun resetAllBindings() = profiles.forEach { defaultBindings().copyInto(it.bindings) }

    /** Setzt alle Spieloptionen zurück. Spieler, Controller und Tastenbelegung bleiben erhalten. */
    fun resetOptionsToDefaults() {
        val d = Settings()
        theme = d.theme; ghost = d.ghost; grid = d.grid; nextCount = d.nextCount
        holdEnabled = d.holdEnabled; gameBackdrop = d.gameBackdrop
        musicVolume = d.musicVolume; sfxVolume = d.sfxVolume
        bombsEnabled = d.bombsEnabled; bombCount = d.bombCount; bombsHitOpponent = d.bombsHitOpponent
        bombRadius = d.bombRadius; bombGarbage = d.bombGarbage; bombCooldownSec = d.bombCooldownSec
        startLevel = d.startLevel; dasMs = d.dasMs; arrMs = d.arrMs; comboBonus = d.comboBonus
        bestOfThree = d.bestOfThree; timeLimitMin = d.timeLimitMin; targetLines = d.targetLines
        remoteMenu = d.remoteMenu; stickEnabled = d.stickEnabled; dpadDiagonalFilter = d.dpadDiagonalFilter
    }

    fun toRules(duel: Boolean): Rules = Rules(
        startLevel = startLevel,
        holdEnabled = holdEnabled,
        dasFrames = (dasMs * 60 / 1000).coerceAtLeast(1),
        arrFrames = arrMs * 60 / 1000,
        bombsEnabled = bombsEnabled && bombCount > 0,
        bombCount = bombCount,
        bombsHitOpponent = duel && bombsHitOpponent,
        bombCooldownFrames = bombCooldownSec * 60,
        bombRadius = bombRadius,
        bombGarbage = bombGarbage,
        comboBonus = comboBonus,
        bestOfThree = bestOfThree,
        timeLimitFrames = if (duel) timeLimitMin * 60 * 60 else 0,
        targetLines = if (duel) targetLines else 0,
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("ver", CONFIG_VERSION)
        put("theme", theme); put("ghost", ghost); put("grid", grid)
        put("nextCount", nextCount); put("hold", holdEnabled); put("bg3d", gameBackdrop)
        put("remote", remoteMenu); put("stick", stickEnabled); put("diag", dpadDiagonalFilter)
        put("ctrlNames", JSONObject().apply { controllerNames.forEach { (k, v) -> put(k, v) } })
        put("music", musicVolume); put("sfx", sfxVolume)
        put("bombs", bombsEnabled); put("bombCount", bombCount); put("bombsHitOpponent", bombsHitOpponent)
        put("bombRadius", bombRadius); put("bombGarbage", bombGarbage); put("bombCooldown", bombCooldownSec)
        put("startLevel", startLevel); put("das", dasMs); put("arr", arrMs); put("combo", comboBonus)
        put("bo3", bestOfThree); put("timeLimit", timeLimitMin); put("targetLines", targetLines)
        put("profiles", JSONArray().apply {
            profiles.forEach { p ->
                put(JSONObject().put("id", p.id).put("name", p.name)
                    .put("bindings", JSONArray().apply { p.bindings.forEach { put(it) } }))
            }
        })
        put("slotProfiles", JSONArray().apply { slotProfileIds.forEach { put(it) } })
        put("nextProfileId", nextProfileId)
        put("devices", JSONArray().apply { playerDevices.forEach { put(it ?: "") } })
    }

    companion object {
        const val CONFIG_VERSION = 3
        const val DEFAULT_DAS = 220
        const val DEFAULT_ARR = 50
        const val MAX_NAME_LENGTH = 12

        val THEME_NAMES = listOf("Klassisch", "Neon", "Kontrast")
        val TIME_LIMITS = listOf(0, 1, 2, 3, 5)
        val TARGET_LINES = listOf(0, 10, 20, 40)
        val BOMB_COOLDOWNS = listOf(3, 5, 8, 10, 15)
        fun bombSizeName(radius: Int) = when (radius) { 1 -> "Klein (3×3)"; 2 -> "Mittel (5×5)"; else -> "Groß (7×7)" }

        /** Neue Belegung; ist die Taste schon einer anderen Aktion zugewiesen, werden beide getauscht. */
        fun bind(bindings: IntArray, action: GameAction, keyCode: Int) {
            val existing = bindings.indexOf(keyCode)
            if (existing >= 0 && existing != action.ordinal) bindings[existing] = bindings[action.ordinal]
            bindings[action.ordinal] = keyCode
        }

        /** Standardbelegung (= Papas Belegung): für neue Spieler und "Standard wiederherstellen". */
        fun defaultBindings(): IntArray {
            val b = IntArray(GameAction.entries.size)
            b[GameAction.MOVE_LEFT.ordinal] = KeyEvent.KEYCODE_DPAD_LEFT
            b[GameAction.MOVE_RIGHT.ordinal] = KeyEvent.KEYCODE_DPAD_RIGHT
            b[GameAction.SOFT_DROP.ordinal] = KeyEvent.KEYCODE_DPAD_DOWN
            b[GameAction.HARD_DROP.ordinal] = KeyEvent.KEYCODE_BUTTON_A
            b[GameAction.ROTATE_CCW.ordinal] = KeyEvent.KEYCODE_BUTTON_X
            b[GameAction.ROTATE_CW.ordinal] = KeyEvent.KEYCODE_BUTTON_B
            b[GameAction.HOLD.ordinal] = KeyEvent.KEYCODE_DPAD_UP
            b[GameAction.BOMB.ordinal] = KeyEvent.KEYCODE_BUTTON_Y
            b[GameAction.PAUSE.ordinal] = KeyEvent.KEYCODE_BUTTON_START
            return b
        }

        private fun readBindings(arr: JSONArray?, into: IntArray) {
            if (arr == null || arr.length() != GameAction.entries.size) return
            for (i in 0 until arr.length()) into[i] = arr.optInt(i)
        }

        fun fromJson(o: JSONObject): Settings = Settings().apply {
            val ver = o.optInt("ver", 1)
            theme = o.optInt("theme", theme).coerceIn(0, THEME_NAMES.size - 1)
            ghost = o.optBoolean("ghost", ghost)
            grid = o.optBoolean("grid", grid)
            nextCount = o.optInt("nextCount", nextCount).coerceIn(1, 3)
            holdEnabled = o.optBoolean("hold", holdEnabled)
            // Migration v3: "Stein parken" war bei vielen versehentlich aus → einmalig wieder an
            if (ver < 3) holdEnabled = true
            gameBackdrop = o.optBoolean("bg3d", gameBackdrop)
            remoteMenu = o.optBoolean("remote", remoteMenu)
            stickEnabled = o.optBoolean("stick", stickEnabled)
            dpadDiagonalFilter = o.optBoolean("diag", dpadDiagonalFilter)
            o.optJSONObject("ctrlNames")?.let { obj ->
                obj.keys().forEach { k -> obj.optString(k).trim().takeIf { it.isNotEmpty() }?.let { controllerNames[k] = it } }
            }
            musicVolume = o.optInt("music", musicVolume).coerceIn(0, 10)
            sfxVolume = o.optInt("sfx", sfxVolume).coerceIn(0, 10)
            bombsEnabled = o.optBoolean("bombs", bombsEnabled)
            bombCount = o.optInt("bombCount", bombCount).coerceIn(0, 10)
            bombsHitOpponent = o.optBoolean("bombsHitOpponent", bombsHitOpponent)
            bombRadius = o.optInt("bombRadius", bombRadius).coerceIn(1, 3)
            bombGarbage = o.optInt("bombGarbage", bombGarbage).coerceIn(0, 4)
            bombCooldownSec = o.optInt("bombCooldown", bombCooldownSec).takeIf { it in BOMB_COOLDOWNS } ?: 5
            startLevel = o.optInt("startLevel", startLevel).coerceIn(1, 15)
            dasMs = o.optInt("das", dasMs).coerceIn(50, 400)
            arrMs = o.optInt("arr", arrMs).coerceIn(0, 100)
            // Migration v2: alte, zu empfindliche Standardwerte (170/30) auf die neuen anheben
            if (ver < 2 && dasMs == 170 && arrMs == 30) {
                dasMs = DEFAULT_DAS
                arrMs = DEFAULT_ARR
            }
            comboBonus = o.optBoolean("combo", comboBonus)
            bestOfThree = o.optBoolean("bo3", bestOfThree)
            timeLimitMin = o.optInt("timeLimit", timeLimitMin).takeIf { it in TIME_LIMITS } ?: 0
            targetLines = o.optInt("targetLines", targetLines).takeIf { it in TARGET_LINES } ?: 0

            // Spielerprofile
            val arr = o.optJSONArray("profiles")
            if (arr != null && arr.length() >= 2) {
                profiles.clear()
                for (i in 0 until arr.length()) {
                    val po = arr.optJSONObject(i) ?: continue
                    val name = po.optString("name").trim().take(MAX_NAME_LENGTH).ifEmpty { "Spieler" }
                    val p = PlayerProfile(po.optInt("id"), name)
                    readBindings(po.optJSONArray("bindings"), p.bindings)
                    profiles.add(p)
                }
                o.optJSONArray("slotProfiles")?.let { sp ->
                    for (s in 0..1) if (s < sp.length()) slotProfileIds[s] = sp.optInt(s)
                }
                nextProfileId = maxOf(o.optInt("nextProfileId", 3), (profiles.maxOfOrNull { it.id } ?: 0) + 1)
            } else {
                // Migration von Version <= 2: zwei feste Plätze mit Namen und Belegung → zwei Profile
                o.optJSONArray("names")?.let { names ->
                    for (p in 0 until minOf(2, names.length())) {
                        names.optString(p).trim().take(MAX_NAME_LENGTH).takeIf { it.isNotEmpty() }?.let { profiles[p].name = it }
                    }
                }
                o.optJSONArray("bindings")?.let { b ->
                    for (p in 0 until minOf(2, b.length())) readBindings(b.optJSONArray(p), profiles[p].bindings)
                }
            }
            // Plätze müssen auf existierende, verschiedene Profile zeigen
            for (s in 0..1) if (profile(slotProfileIds[s]) == null) slotProfileIds[s] = profiles[s].id
            if (slotProfileIds[0] == slotProfileIds[1]) slotProfileIds[1] = profiles.first { it.id != slotProfileIds[0] }.id

            o.optJSONArray("devices")?.let { d ->
                for (p in 0 until minOf(2, d.length())) playerDevices[p] = d.optString(p).ifEmpty { null }
            }
        }
    }
}

/** Persistenz der Einstellungen (JSON in SharedPreferences). */
class SettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun load(): Settings = try {
        prefs.getString(KEY, null)?.let { Settings.fromJson(JSONObject(it)) } ?: Settings()
    } catch (e: Exception) {
        Settings()
    }

    private val io = java.util.concurrent.Executors.newSingleThreadExecutor()

    /**
     * Speichert einen JSON-Schnappschuss. commit() schreibt synchron auf die Platte –
     * aber auf einem eigenen Thread, damit der Spiel-Loop nicht blockiert.
     */
    fun save(json: String) {
        io.execute { prefs.edit().putString(KEY, json).commit() }
    }

    private companion object {
        const val KEY = "settings_json"
    }
}
