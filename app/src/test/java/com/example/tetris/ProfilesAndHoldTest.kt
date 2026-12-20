package com.example.tetris

import com.example.tetris.data.Settings
import com.example.tetris.game.GameAction
import com.example.tetris.game.GameEventListener
import com.example.tetris.game.PlayerGame
import com.example.tetris.game.Rules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfilesAndHoldTest {

    private val noop = GameEventListener { _, _, _ -> }

    @Test
    fun holdParksPieceAndBringsItBack() {
        val g = PlayerGame(0, Rules(holdEnabled = true), 11L, noop)
        g.start()
        val first = g.current!!.type
        val next = g.nextQueue.first()
        g.press(GameAction.HOLD)
        assertEquals(first, g.holdPiece)
        assertEquals(next, g.current!!.type)
        // Zweites Parken für denselben Stein ist gesperrt
        g.press(GameAction.HOLD)
        assertEquals(first, g.holdPiece)
        // Nach dem Absetzen darf wieder getauscht werden
        g.press(GameAction.HARD_DROP)
        val now = g.current!!.type
        g.press(GameAction.HOLD)
        assertEquals(first, g.current!!.type)
        assertEquals(now, g.holdPiece)
    }

    @Test
    fun holdDisabledDoesNothing() {
        val g = PlayerGame(0, Rules(holdEnabled = false), 11L, noop)
        g.start()
        val first = g.current!!.type
        g.press(GameAction.HOLD)
        assertNull(g.holdPiece)
        assertEquals(first, g.current!!.type)
    }

    @Test
    fun guestProfileCanBeAddedAndPlacedOnSlot() {
        val s = Settings()
        val guest = s.addProfile("Max")
        assertEquals(3, s.profiles.size)
        s.setSlotProfile(0, guest.id)
        assertEquals("Max", s.profileForSlot(0).name)
        assertNotEquals(s.slotProfileIds[0], s.slotProfileIds[1])
    }

    @Test
    fun placingPlayerFromOtherSlotSwapsPlayers() {
        val s = Settings()
        val a = s.slotProfileIds[0]
        val b = s.slotProfileIds[1]
        s.setSlotProfile(0, b)
        assertEquals(b, s.slotProfileIds[0])
        assertEquals(a, s.slotProfileIds[1])
    }

    @Test
    fun atLeastTwoPlayersRemainAndSlotsStayValid() {
        val s = Settings()
        assertFalse(s.deleteProfile(s.profiles[0].id))
        val guest = s.addProfile("Gast")
        s.setSlotProfile(1, guest.id)
        assertTrue(s.deleteProfile(guest.id))
        assertEquals(2, s.profiles.size)
        assertTrue(s.profile(s.slotProfileIds[1]) != null)
        assertNotEquals(s.slotProfileIds[0], s.slotProfileIds[1])
    }

    @Test
    fun bindingsBelongToTheProfileOnTheSlot() {
        val s = Settings()
        val guest = s.addProfile("Gast")
        Settings.bind(guest.bindings, GameAction.HOLD, 999)
        s.setSlotProfile(1, guest.id)
        assertEquals(GameAction.HOLD, s.actionFor(1, 999))
        assertNull(s.actionFor(0, 999))
    }
}
