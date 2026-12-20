package com.example.tetris.game

/*
 * Grundtypen der Spiellogik. Dieses Paket hat bewusst KEINE Android-Abhängigkeiten,
 * damit es unabhängig von der Darstellung getestet werden kann.
 */

/** Die sieben Steine. Zellwert im Feld = ordinal + 1. */
enum class PieceType {
    I, O, T, S, Z, J, L;

    val cellValue: Int get() = ordinal + 1
}

object CellType {
    const val EMPTY = 0
    const val GARBAGE = 8
}

/** Spieleraktionen, die über die Controller-Tastenbelegung ausgelöst werden. */
enum class GameAction(val label: String) {
    MOVE_LEFT("Links"),
    MOVE_RIGHT("Rechts"),
    SOFT_DROP("Soft-Drop"),
    HARD_DROP("Hard-Drop"),
    ROTATE_CCW("Drehen links"),
    ROTATE_CW("Drehen rechts"),
    HOLD("Stein parken (Hold)"),
    BOMB("Bombe werfen"),
    PAUSE("Pause"),
}

/** Ereignisse für Sound und Statistik. */
enum class GameEvent {
    MOVE, ROTATE, LOCK, HARD_DROP, HOLD,
    LINE_CLEAR,        // value = Anzahl Reihen
    ATTACK_SENT,       // value = gesendete Strafreihen
    GARBAGE_INCOMING,  // value = angekündigte Strafreihen
    GARBAGE_RISE,      // value = tatsächlich eingefügte Reihen
    BOMB_THROWN,
    BOMB_HIT,
    LEVEL_UP,          // value = neues Level
    TOP_OUT,
    COUNTDOWN,         // player = -1, value = Sekunde (3,2,1)
    GO,                // player = -1
}

fun interface GameEventListener {
    fun onGameEvent(player: Int, event: GameEvent, value: Int)
}

/** Unveränderliche Regeln einer Partie (aus den Einstellungen abgeleitet). */
data class Rules(
    val startLevel: Int = 1,
    val holdEnabled: Boolean = true,
    val dasFrames: Int = 10,
    val arrFrames: Int = 2,
    val bombsEnabled: Boolean = true,
    val bombCount: Int = 3,
    val bombsHitOpponent: Boolean = true,
    val bombCooldownFrames: Int = 300,
    /** Krater-Radius: 1 = 3x3, 2 = 5x5, 3 = 7x7. */
    val bombRadius: Int = 2,
    /** Zusätzliche Strafreihen, die beim Gegner sofort aufsteigen (nur Bomben-Ziel "Gegner"). */
    val bombGarbage: Int = 2,
    val comboBonus: Boolean = true,
    val bestOfThree: Boolean = true,
    val timeLimitFrames: Int = 0,
    val targetLines: Int = 0,
)

/** Kurzlebige visuelle Effekte; die Logik altert sie, der Renderer zeichnet sie. */
sealed class Effect(val duration: Int) {
    var age = 0
    val progress: Float get() = age.toFloat() / duration
    val finished: Boolean get() = age >= duration
}

class LineClearEffect(val rows: IntArray) : Effect(20)
class ExplosionEffect(val cx: Int, val cy: Int, val radius: Int) : Effect(40)
class PopupEffect(val text: String, val big: Boolean) : Effect(70)
