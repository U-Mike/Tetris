package com.example.tetris.game

/**
 * Eine Partie (Solo oder Duell). Verwaltet Countdown, Runden, Match-Stand,
 * Zeitlimit/Ziel-Linien sowie den Austausch von Strafreihen und Bomben.
 */
class GameSession(
    val duel: Boolean,
    val rules: Rules,
    private var seed: Long,
    private val listener: GameEventListener,
) {
    enum class Phase { COUNTDOWN, PLAYING, ROUND_OVER, MATCH_OVER, GAME_OVER }

    companion object {
        const val COUNTDOWN_FRAMES = 180
        const val DRAW = -2
        const val NONE = -1
    }

    var players: List<PlayerGame> = emptyList()
        private set
    var phase = Phase.COUNTDOWN
        private set
    var countdownFrames = COUNTDOWN_FRAMES
        private set
    /** Frames seit Rundenbeginn (nach dem Countdown). */
    var elapsedFrames = 0
        private set
    var round = 0
        private set
    val roundWins = IntArray(2)
    var roundWinner = NONE
        private set
    var matchWinner = NONE
        private set

    /** Über alle Runden summiert (für Statistiken). */
    val totalLinesSent = IntArray(2)
    val totalBombs = IntArray(2)

    init {
        startRound()
    }

    /** Startet eine neue Runde. Beide Spieler bekommen dieselbe Steinfolge (fair). */
    fun startRound() {
        round++
        seed = seed * 6364136223846793005L + 1442695040888963407L
        val count = if (duel) 2 else 1
        players = List(count) { PlayerGame(it, rules, seed, listener) }
        players.forEach { it.start() }
        phase = Phase.COUNTDOWN
        countdownFrames = COUNTDOWN_FRAMES
        elapsedFrames = 0
        roundWinner = NONE
    }

    /** Nach Match-Ende komplett neu (Zähler zurück). */
    fun restartMatch() {
        round = 0
        roundWins.fill(0)
        matchWinner = NONE
        startRound()
    }

    val remainingFrames: Int
        get() = if (rules.timeLimitFrames > 0) (rules.timeLimitFrames - elapsedFrames).coerceAtLeast(0) else 0

    fun press(player: Int, action: GameAction) {
        if (phase == Phase.PLAYING) players.getOrNull(player)?.press(action)
    }

    fun release(player: Int, action: GameAction) {
        players.getOrNull(player)?.release(action)
    }

    fun releaseAll() = players.forEach { it.releaseAll() }

    fun tick() {
        when (phase) {
            Phase.COUNTDOWN -> {
                if (countdownFrames % 60 == 0) listener.onGameEvent(-1, GameEvent.COUNTDOWN, countdownFrames / 60)
                countdownFrames--
                if (countdownFrames <= 0) {
                    phase = Phase.PLAYING
                    listener.onGameEvent(-1, GameEvent.GO, 0)
                }
            }
            Phase.PLAYING -> tickPlaying()
            else -> players.forEach { it.tick() } // Effekte weiterlaufen lassen
        }
    }

    private fun tickPlaying() {
        elapsedFrames++
        players.forEach { it.tick() }

        if (duel) {
            // Angriffe austauschen
            for (i in 0..1) {
                val atk = players[i].takeOutgoingAttack()
                if (atk > 0) players[1 - i].receiveGarbage(atk)
            }
        } else {
            players[0].takeOutgoingAttack() // im Solo ohne Wirkung
        }
        // Bomben
        for (i in players.indices) {
            if (players[i].takeBombRequest()) {
                if (duel && rules.bombsHitOpponent) {
                    players[1 - i].receiveBomb(rules.bombRadius, rules.bombGarbage)
                } else {
                    players[i].receiveBomb(rules.bombRadius, 0) // eigenes Feld: nur Krater
                }
            }
        }
        checkEnd()
    }

    private fun checkEnd() {
        if (!duel) {
            if (players[0].isGameOver) phase = Phase.GAME_OVER
            return
        }
        val a = players[0].isGameOver
        val b = players[1].isGameOver
        val winner: Int = when {
            a && b -> DRAW
            a -> 1
            b -> 0
            rules.targetLines > 0 && (players[0].lines >= rules.targetLines || players[1].lines >= rules.targetLines) -> compare()
            rules.timeLimitFrames > 0 && elapsedFrames >= rules.timeLimitFrames -> compare()
            else -> return
        }
        endRound(winner)
    }

    /** Vergleich bei Zeit-/Linienziel: mehr Linien, dann mehr Punkte. */
    private fun compare(): Int {
        val p0 = players[0]
        val p1 = players[1]
        return when {
            p0.lines != p1.lines -> if (p0.lines > p1.lines) 0 else 1
            p0.score != p1.score -> if (p0.score > p1.score) 0 else 1
            else -> DRAW
        }
    }

    private fun endRound(winner: Int) {
        roundWinner = winner
        if (winner >= 0) roundWins[winner]++
        for (i in 0..1) {
            totalLinesSent[i] += players[i].linesSent
            totalBombs[i] += players[i].bombsThrown
        }
        phase = if (rules.bestOfThree && roundWins.any { it >= 2 }) {
            matchWinner = if (roundWins[0] >= 2) 0 else 1
            Phase.MATCH_OVER
        } else {
            Phase.ROUND_OVER
        }
        players.forEach { it.releaseAll() }
    }
}
