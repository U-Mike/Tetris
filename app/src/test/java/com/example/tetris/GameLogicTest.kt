package com.example.tetris

import com.example.tetris.game.Board
import com.example.tetris.game.CellType
import com.example.tetris.game.GameAction
import com.example.tetris.game.GameEventListener
import com.example.tetris.game.GameSession
import com.example.tetris.game.PlayerGame
import com.example.tetris.game.Rules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GameLogicTest {

    private val noop = GameEventListener { _, _, _ -> }

    @Test
    fun fullLinesAreClearedAndRowsShiftDown() {
        val b = Board()
        for (x in 0 until b.width) { b[x, 21] = 1; b[x, 20] = 2 }
        b[0, 19] = 3
        val cleared = b.clearFullLines()
        assertEquals(2, cleared.size)
        assertEquals(3, b[0, 21])
        assertEquals(CellType.EMPTY, b[1, 21])
    }

    @Test
    fun garbageHasExactlyOneHole() {
        val b = Board()
        assertFalse(b.addGarbage(2, 4))
        for (y in 20..21) {
            var empty = 0
            for (x in 0 until b.width) if (b[x, y] == CellType.EMPTY) empty++
            assertEquals(1, empty)
            assertEquals(CellType.EMPTY, b[4, y])
        }
    }

    @Test
    fun explosionRemovesCraterAndBlocksAboveSlideDown() {
        val b = Board()
        for (y in 15..21) for (x in 0 until b.width) b[x, y] = 1
        b[5, 14] = 7 // Block über dem Krater
        val removed = b.explode(5, 16, 1)
        assertEquals(9, removed) // Krater Zeilen 15–17, Spalten 4–6, alle belegt
        // Block oberhalb rutscht um die Kraterhöhe (3) nach unten
        assertEquals(7, b[5, 17])
        assertEquals(CellType.EMPTY, b[5, 14])
    }

    @Test
    fun biggerBombRadiusRemovesBiggerCrater() {
        val b = Board()
        for (y in 10..21) for (x in 0 until b.width) b[x, y] = 1
        assertEquals(25, b.explode(5, 15, 2)) // 5x5
        val c = Board()
        for (y in 10..21) for (x in 0 until c.width) c[x, y] = 1
        assertEquals(49, c.explode(5, 15, 3)) // 7x7
    }

    @Test
    fun bombOnOpponentAddsGarbageImmediately() {
        val g = PlayerGame(1, Rules(), 3L, noop)
        g.start()
        g.receiveBomb(radius = 2, garbageRows = 2)
        var garbageRows = 0
        for (y in 0 until g.board.height) if ((0 until g.board.width).any { g.board[it, y] == CellType.GARBAGE }) garbageRows++
        assertEquals(2, garbageRows)
        assertFalse(g.isGameOver)
    }

    @Test
    fun attackTableMatchesRules() {
        assertEquals(0, PlayerGame.ATTACK_TABLE[1])
        assertEquals(1, PlayerGame.ATTACK_TABLE[2])
        assertEquals(2, PlayerGame.ATTACK_TABLE[3])
        assertEquals(4, PlayerGame.ATTACK_TABLE[4])
    }

    @Test
    fun hardDropLocksPieceAndSpawnsNext() {
        val g = PlayerGame(0, Rules(), 42L, noop)
        g.start()
        val first = g.current!!.type
        g.press(GameAction.HARD_DROP)
        assertEquals(1, g.piecesPlaced)
        assertTrue(g.current != null)
        assertTrue(g.score > 0)
        assertTrue(first.cellValue in 1..7)
    }

    @Test
    fun receivedGarbageRisesOnNextLock() {
        val g = PlayerGame(0, Rules(), 7L, noop)
        g.start()
        g.receiveGarbage(3)
        assertEquals(3, g.pendingGarbage)
        g.press(GameAction.HARD_DROP)
        assertEquals(0, g.pendingGarbage)
        var garbageRows = 0
        for (y in 0 until g.board.height) if ((0 until g.board.width).any { g.board[it, y] == CellType.GARBAGE }) garbageRows++
        assertEquals(3, garbageRows)
    }

    @Test
    fun duelBothPlayersGetSamePieceSequence() {
        val s = GameSession(true, Rules(), 99L, noop)
        assertEquals(s.players[0].current!!.type, s.players[1].current!!.type)
        assertEquals(s.players[0].nextQueue.toList(), s.players[1].nextQueue.toList())
    }

    @Test
    fun bombIsConsumedAndHitsOpponent() {
        val s = GameSession(true, Rules(bombCount = 2), 5L, noop)
        repeat(GameSession.COUNTDOWN_FRAMES + 1) { s.tick() }
        assertEquals(GameSession.Phase.PLAYING, s.phase)
        s.players[1].receiveGarbage(4)
        s.players[1].press(GameAction.HARD_DROP) // Garbage steigt bei Spieler 2 auf
        s.press(0, GameAction.BOMB)
        s.tick()
        assertEquals(1, s.players[0].bombsLeft)
        assertTrue(s.players[0].bombCooldown > 0)
        s.press(0, GameAction.BOMB) // Cooldown → kein zweiter Wurf
        assertEquals(1, s.players[0].bombsLeft)
    }
}
