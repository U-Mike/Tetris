package com.example.tetris.game

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/**
 * Komplette Spiel-Engine für EINEN Spieler. Wird 60x pro Sekunde über [tick] fortgeschrieben.
 * Eingaben kommen als [press]/[release] von [GameAction]s.
 */
class PlayerGame(
    val index: Int,
    private val rules: Rules,
    seed: Long,
    private val listener: GameEventListener,
) {
    companion object {
        const val LOCK_DELAY_FRAMES = 30
        const val MAX_LOCK_RESETS = 15
        const val QUEUE_SIZE = 5
        const val MAX_GARBAGE_PER_LOCK = 12
        private val LINE_SCORE = intArrayOf(0, 100, 300, 500, 800)

        /** Strafreihen je gelöschter Reihenanzahl: 2→1, 3→2, 4→4. */
        val ATTACK_TABLE = intArrayOf(0, 0, 1, 2, 4)

        /** Combo-Bonus (aufeinanderfolgende Clears). */
        fun comboBonus(combo: Int): Int = when {
            combo < 2 -> 0
            combo < 4 -> 1
            combo < 6 -> 2
            else -> 3
        }

        /** Gravitation in Zellen pro Frame (Guideline-Kurve). */
        fun gravityFor(level: Int): Float {
            val l = level.coerceIn(1, 20)
            val secondsPerRow = (0.8 - (l - 1) * 0.007).pow((l - 1).toDouble())
            return (1.0 / (secondsPerRow * 60.0)).toFloat().coerceAtMost(20f)
        }
    }

    val board = Board()
    private val bag = BagRandomizer(seed)
    private val garbageRandom = Random(seed * 31 + index * 7919L + 17)

    val nextQueue = ArrayDeque<PieceType>()
    var current: ActivePiece? = null
        private set
    var holdPiece: PieceType? = null
        private set
    var holdUsed = false
        private set

    var score = 0L
        private set
    var lines = 0
        private set
    var level = rules.startLevel
        private set
    var combo = -1
        private set
    var piecesPlaced = 0
        private set
    var isGameOver = false
        private set

    // --- Duell ---
    private val pending = ArrayList<IntArray>() // [Reihen, Lückenspalte]
    val pendingGarbage: Int get() = pending.sumOf { it[0] }
    private var outgoingAttack = 0
    private var lastHole = garbageRandom.nextInt(Board.WIDTH)
    var linesSent = 0
        private set

    // --- Bomben ---
    var bombsLeft = if (rules.bombsEnabled) rules.bombCount else 0
        private set
    var bombCooldown = 0
        private set
    var bombsThrown = 0
        private set
    private var bombRequested = false
    val bombCooldownProgress: Float
        get() = if (rules.bombCooldownFrames == 0) 0f else bombCooldown.toFloat() / rules.bombCooldownFrames

    // --- Effekte für den Renderer ---
    val effects = ArrayList<Effect>()
    var shakeFrames = 0
        private set

    // --- Eingabe / Timing ---
    private val held = BooleanArray(GameAction.entries.size)
    private var dasDir = 0
    private var dasTimer = 0
    private var arrTimer = 0
    private var gravityAcc = 0f
    private var lockTimer = 0
    private var lockResets = 0
    private var lowestY = 0

    /** Startet die Runde: Queue füllen und ersten Stein spawnen. */
    fun start() {
        refillQueue()
        spawn(nextQueue.removeFirst())
        refillQueue()
    }

    // ------------------------------------------------------------------ Eingabe

    fun press(action: GameAction) {
        if (isGameOver) return
        held[action.ordinal] = true
        when (action) {
            GameAction.MOVE_LEFT -> startDas(-1)
            GameAction.MOVE_RIGHT -> startDas(1)
            GameAction.SOFT_DROP -> Unit
            GameAction.HARD_DROP -> hardDrop()
            GameAction.ROTATE_CW -> rotate(1)
            GameAction.ROTATE_CCW -> rotate(-1)
            GameAction.HOLD -> hold()
            GameAction.BOMB -> requestBomb()
            GameAction.PAUSE -> Unit
        }
    }

    fun release(action: GameAction) {
        held[action.ordinal] = false
        when (action) {
            GameAction.MOVE_LEFT -> if (dasDir == -1) switchDas(if (held[GameAction.MOVE_RIGHT.ordinal]) 1 else 0)
            GameAction.MOVE_RIGHT -> if (dasDir == 1) switchDas(if (held[GameAction.MOVE_LEFT.ordinal]) -1 else 0)
            else -> Unit
        }
    }

    /** Alle gehaltenen Tasten loslassen (z. B. bei Pause). */
    fun releaseAll() {
        held.fill(false)
        dasDir = 0
    }

    private fun startDas(dir: Int) {
        dasDir = dir
        dasTimer = 0
        arrTimer = 0
        shift(dir)
    }

    private fun switchDas(dir: Int) {
        dasDir = dir
        dasTimer = 0
        arrTimer = 0
    }

    // ------------------------------------------------------------------ Frame-Update

    fun tick() {
        tickEffects()
        if (bombCooldown > 0) bombCooldown--
        if (isGameOver) return
        val p = current ?: return

        // Horizontales Auto-Repeat (DAS = Verzögerung, ARR = Wiederholrate)
        if (dasDir != 0) {
            dasTimer++
            if (dasTimer == rules.dasFrames) {
                if (rules.arrFrames == 0) shiftToWall(dasDir) else shift(dasDir)
            } else if (dasTimer > rules.dasFrames) {
                if (rules.arrFrames == 0) {
                    shiftToWall(dasDir)
                } else if (++arrTimer >= rules.arrFrames) {
                    arrTimer = 0
                    shift(dasDir)
                }
            }
        }

        // Gravitation (Soft-Drop = 20-fach, mind. 0,5 Zellen/Frame)
        val soft = held[GameAction.SOFT_DROP.ordinal]
        var g = gravityFor(level)
        if (soft) g = max(g * 20f, 0.5f).coerceAtMost(20f)
        gravityAcc += g
        while (gravityAcc >= 1f) {
            gravityAcc -= 1f
            if (tryMove(0, 1)) {
                if (soft) score += 1
                if (p.y > lowestY) {
                    lowestY = p.y
                    lockResets = 0
                }
            } else {
                gravityAcc = 0f
                break
            }
        }

        // Lock-Delay
        if (isGrounded()) {
            if (++lockTimer >= LOCK_DELAY_FRAMES) lockPiece()
        } else {
            lockTimer = 0
        }
    }

    private fun tickEffects() {
        if (shakeFrames > 0) shakeFrames--
        val it = effects.iterator()
        while (it.hasNext()) {
            val e = it.next()
            e.age++
            if (e.finished) it.remove()
        }
    }

    // ------------------------------------------------------------------ Bewegung

    private fun fits(type: PieceType, rot: Int, x: Int, y: Int) = board.fits(type, rot, x, y)

    private fun isGrounded(): Boolean {
        val p = current ?: return false
        return !fits(p.type, p.rot, p.x, p.y + 1)
    }

    private fun tryMove(dx: Int, dy: Int): Boolean {
        val p = current ?: return false
        if (!fits(p.type, p.rot, p.x + dx, p.y + dy)) return false
        p.x += dx
        p.y += dy
        return true
    }

    private fun shift(dir: Int): Boolean {
        if (!tryMove(dir, 0)) return false
        onManipulated()
        listener.onGameEvent(index, GameEvent.MOVE, dir)
        return true
    }

    private fun shiftToWall(dir: Int) {
        var guard = Board.WIDTH
        while (guard-- > 0 && shift(dir)) { /* bis zur Wand */ }
    }

    private fun rotate(dir: Int) {
        val p = current ?: return
        val to = (p.rot + dir + 4) % 4
        val k = Tetromino.kicks(p.type, p.rot, to)
        var i = 0
        while (i < k.size) {
            val nx = p.x + k[i]
            val ny = p.y + k[i + 1]
            if (fits(p.type, to, nx, ny)) {
                p.x = nx; p.y = ny; p.rot = to
                if (p.y > lowestY) {
                    lowestY = p.y
                    lockResets = 0
                }
                onManipulated()
                listener.onGameEvent(index, GameEvent.ROTATE, dir)
                return
            }
            i += 2
        }
    }

    /** Move-Reset des Lock-Timers (begrenzt, damit man nicht unendlich "spinnen" kann). */
    private fun onManipulated() {
        if (lockResets < MAX_LOCK_RESETS) {
            lockTimer = 0
            if (isGrounded()) lockResets++
        }
    }

    private fun hardDrop() {
        val p = current ?: return
        var d = 0
        while (fits(p.type, p.rot, p.x, p.y + 1)) {
            p.y++; d++
        }
        score += 2L * d
        listener.onGameEvent(index, GameEvent.HARD_DROP, d)
        lockPiece()
    }

    private fun hold() {
        if (!rules.holdEnabled || holdUsed) return
        val p = current ?: return
        val previous = holdPiece
        holdPiece = p.type
        if (previous == null) {
            spawn(nextQueue.removeFirst())
            refillQueue()
        } else {
            spawn(previous)
        }
        holdUsed = true
        listener.onGameEvent(index, GameEvent.HOLD, 0)
    }

    /** Y-Position des Ghost-Steins. */
    fun ghostY(): Int {
        val p = current ?: return 0
        var y = p.y
        while (fits(p.type, p.rot, p.x, y + 1)) y++
        return y
    }

    // ------------------------------------------------------------------ Spawn & Lock

    private fun refillQueue() {
        while (nextQueue.size < QUEUE_SIZE) nextQueue.addLast(bag.next())
    }

    private fun spawn(type: PieceType) {
        val box = Tetromino.boxSize(type)
        val x = (Board.WIDTH - box) / 2
        val y = 0 // Spawn in den versteckten Zeilen 0..1
        val piece = ActivePiece(type, 0, x, y)
        if (!fits(type, 0, x, y)) {
            current = piece
            topOut()
            return
        }
        current = piece
        // Wie in modernen Varianten: sofort eine Zeile tiefer, falls möglich (sichtbarer Spawn)
        if (fits(type, 0, x, y + 1)) piece.y++
        lowestY = piece.y
        lockTimer = 0
        lockResets = 0
        gravityAcc = 0f
    }

    private fun lockPiece() {
        val p = current ?: return
        val c = Tetromino.cells(p.type, p.rot)
        var allHidden = true
        for (i in 0 until 4) {
            val cy = p.y + c[i * 2 + 1]
            board[p.x + c[i * 2], cy] = p.type.cellValue
            if (cy >= Board.HIDDEN) allHidden = false
        }
        current = null
        piecesPlaced++
        listener.onGameEvent(index, GameEvent.LOCK, 0)

        val cleared = board.clearFullLines()
        if (cleared.isNotEmpty()) {
            onLinesCleared(cleared)
        } else {
            combo = -1
            applyPendingGarbage()
            if (isGameOver) return
            if (allHidden) { topOut(); return } // Lock-Out komplett über dem sichtbaren Feld
        }
        holdUsed = false
        spawn(nextQueue.removeFirst())
        refillQueue()
    }

    private fun onLinesCleared(rows: IntArray) {
        val n = rows.size
        combo++
        val oldLevel = level
        lines += n
        level = max(rules.startLevel, rules.startLevel + lines / 10)
        score += LINE_SCORE[min(n, 4)].toLong() * oldLevel
        if (combo > 0) score += 50L * combo * oldLevel
        effects.add(LineClearEffect(rows))
        when (n) {
            2 -> effects.add(PopupEffect("DOPPEL", false))
            3 -> effects.add(PopupEffect("DREIFACH", false))
            4 -> effects.add(PopupEffect("QUAD!", true))
        }
        if (combo >= 2) effects.add(PopupEffect("COMBO x$combo", false))
        listener.onGameEvent(index, GameEvent.LINE_CLEAR, n)
        if (level > oldLevel) listener.onGameEvent(index, GameEvent.LEVEL_UP, level)

        // Angriff berechnen und zuerst gegen eigene anstehende Strafreihen verrechnen
        var attack = ATTACK_TABLE[min(n, 4)] + if (rules.comboBonus) comboBonus(combo) else 0
        while (attack > 0 && pending.isNotEmpty()) {
            val g = pending[0]
            val cancel = min(attack, g[0])
            g[0] -= cancel
            attack -= cancel
            if (g[0] == 0) pending.removeAt(0)
        }
        if (attack > 0) outgoingAttack += attack
    }

    private fun applyPendingGarbage() {
        var budget = MAX_GARBAGE_PER_LOCK
        var added = 0
        while (pending.isNotEmpty() && budget > 0) {
            val g = pending[0]
            val n = min(g[0], budget)
            if (board.addGarbage(n, g[1])) {
                topOut()
                return
            }
            added += n
            budget -= n
            g[0] -= n
            if (g[0] == 0) pending.removeAt(0)
        }
        if (added > 0) {
            shakeFrames = 12
            listener.onGameEvent(index, GameEvent.GARBAGE_RISE, added)
        }
    }

    private fun topOut() {
        if (isGameOver) return
        isGameOver = true
        releaseAll()
        listener.onGameEvent(index, GameEvent.TOP_OUT, 0)
    }

    // ------------------------------------------------------------------ Duell-Schnittstelle

    /** Holt den seit dem letzten Aufruf erzeugten Angriff ab (von der [GameSession] aufgerufen). */
    fun takeOutgoingAttack(): Int {
        val a = outgoingAttack
        outgoingAttack = 0
        linesSent += a
        if (a > 0) listener.onGameEvent(index, GameEvent.ATTACK_SENT, a)
        return a
    }

    /** Kündigt Strafreihen an; sie steigen beim nächsten Lock ohne Clear auf. */
    fun receiveGarbage(lines: Int) {
        if (lines <= 0 || isGameOver) return
        // Lücke pro Angriff konsistent, zwischen Angriffen mit 30 % leicht versetzt
        if (garbageRandom.nextFloat() < 0.3f) {
            val offset = if (garbageRandom.nextBoolean()) 1 else -1
            lastHole = (lastHole + offset + Board.WIDTH) % Board.WIDTH
        }
        pending.add(intArrayOf(lines, lastHole))
        listener.onGameEvent(index, GameEvent.GARBAGE_INCOMING, lines)
    }

    private fun requestBomb() {
        if (!rules.bombsEnabled || bombsLeft <= 0 || bombCooldown > 0) return
        bombsLeft--
        bombsThrown++
        bombCooldown = rules.bombCooldownFrames
        bombRequested = true
        listener.onGameEvent(index, GameEvent.BOMB_THROWN, bombsLeft)
    }

    fun takeBombRequest(): Boolean {
        val r = bombRequested
        bombRequested = false
        return r
    }

    /**
     * Bombe schlägt auf diesem Feld ein: Krater ((2r+1)²) an der höchsten Stelle des Stapels,
     * darüberliegende Blöcke rutschen nach. Beim Gegner steigen zusätzlich sofort
     * [garbageRows] Strafreihen auf; im Eigen-Modus (garbageRows = 0) ist sie ein Rettungsanker.
     */
    fun receiveBomb(radius: Int = rules.bombRadius, garbageRows: Int = 0) {
        if (isGameOver) return
        val r = radius.coerceIn(1, 3)
        var bestCol = -1
        var bestRow = board.height
        for (x in 0 until board.width) {
            val t = board.topRow(x)
            if (t < bestRow) { bestRow = t; bestCol = x }
        }
        val cx: Int
        val cy: Int
        if (bestCol < 0) {
            cx = Board.WIDTH / 2; cy = board.height - 1 - r
        } else {
            // Oberkante des Kraters bündig mit der Stapelspitze
            cx = bestCol.coerceIn(r, board.width - 1 - r)
            cy = (bestRow + r).coerceIn(r, board.height - 1 - r)
            board.explode(cx, cy, r)
        }
        effects.add(ExplosionEffect(cx, cy, r))
        shakeFrames = 16 + r * 4

        // Zusätzlicher Schaden: Strafreihen steigen SOFORT auf (ohne Ankündigung)
        if (garbageRows > 0) {
            val hole = garbageRandom.nextInt(Board.WIDTH)
            if (board.addGarbage(garbageRows, hole)) {
                topOut()
                return
            }
            listener.onGameEvent(index, GameEvent.GARBAGE_RISE, garbageRows)
        }

        // Aktiven Stein bei Bedarf nach oben schieben, damit er nicht in Blöcken steckt
        current?.let { p ->
            var k = 0
            while (!fits(p.type, p.rot, p.x, p.y) && k < garbageRows + 4) { p.y--; k++ }
            if (!fits(p.type, p.rot, p.x, p.y)) topOut()
        }
        listener.onGameEvent(index, GameEvent.BOMB_HIT, r)
    }
}
