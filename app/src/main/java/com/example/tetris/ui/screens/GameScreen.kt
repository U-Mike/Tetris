package com.example.tetris.ui.screens

import android.graphics.Canvas
import android.graphics.RectF
import com.example.tetris.AppViewModel
import com.example.tetris.audio.Sfx
import com.example.tetris.data.HighscoreEntry
import com.example.tetris.game.GameAction
import com.example.tetris.game.GameEvent
import com.example.tetris.game.GameEventListener
import com.example.tetris.game.GameSession
import com.example.tetris.game.GameSession.Phase
import com.example.tetris.game.PopupEffect
import android.view.KeyEvent
import com.example.tetris.input.ControllerManager
import com.example.tetris.input.MenuInput
import com.example.tetris.ui.MenuList
import com.example.tetris.ui.Renderer
import com.example.tetris.ui.action
import com.example.tetris.ui.dynamicAction

/**
 * Spielbildschirm für Solo und Duell (Split-Screen). Verbindet die [GameSession]
 * mit Eingabe, Sound, Persistenz und Darstellung.
 *
 * @param soloSlot Im Solo: welcher Spielerplatz (0/1) spielt – bestimmt Controller,
 *                 Name und Tastenbelegung. Im Duell ohne Bedeutung.
 */
class GameScreen(app: AppViewModel, private val duel: Boolean, private val soloSlot: Int = 0) : Screen(app) {

    /** Spielerplatz (Controller/Name/Belegung) für Feld [player] der Session. */
    private fun slotOf(player: Int) = if (duel) player else soloSlot

    private val listener = GameEventListener { p, e, v -> onGameEvent(p, e, v) }
    private var session = GameSession(duel, app.settings.toRules(duel), System.nanoTime(), listener)

    private var paused = false
    private var pauseReason: String? = null
    private var endFrames = 0           // Frames seit Runden-/Spielende
    private var endHandled = false
    private var soloRank = -1

    private val pauseMenu = MenuList(app, listOf(
        action("Weiter") { resume() },
        action("Neu starten") { restart() },
        action("Hauptmenü") { toMenu() },
    ))

    private val endMenu = MenuList(app, listOf(
        dynamicAction({ if (duel && session.phase == Phase.ROUND_OVER) "Nächste Runde" else "Nochmal spielen" }) { onEndContinue() },
        action("Hauptmenü") { toMenu() },
    ))

    private companion object {
        val ALWAYS_PAUSE_KEYS = setOf(
            KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_SELECT,
        )
    }

    private val leftArea = RectF()
    private val rightArea = RectF()

    private val isRunning get() = session.phase == Phase.COUNTDOWN || session.phase == Phase.PLAYING
    private val isEnded get() = session.phase == Phase.ROUND_OVER || session.phase == Phase.MATCH_OVER || session.phase == Phase.GAME_OVER

    // ------------------------------------------------------------------ Ablauf

    override fun update() {
        // Controller während des Spiels getrennt → automatisch pausieren
        if (isRunning && !paused) {
            for (i in session.players.indices) {
                if (!app.controllers.isSlotConnected(slotOf(i))) {
                    pause("Controller von ${app.playerName(slotOf(i))} getrennt")
                    break
                }
            }
        }
        if (paused) return
        val before = session.phase
        session.tick()
        if (session.phase != before && isEnded) onEnded()
        if (isEnded) endFrames++
    }

    private fun onEnded() {
        if (endHandled) return
        endHandled = true
        endFrames = 0
        endMenu.selected = 0
        if (!duel) {
            val p = session.players[0]
            soloRank = app.records.addSoloResult(
                HighscoreEntry(p.score, p.lines, p.level, System.currentTimeMillis(),
                    app.playerName(soloSlot), app.settings.profileForSlot(soloSlot).id))
            app.sfx(Sfx.GAME_OVER)
        } else {
            val p = session.players
            val ids = app.slotProfileIds()
            val names = app.slotNames()
            app.records.addDuelRoundStats(ids, names,
                intArrayOf(p[0].bombsThrown, p[1].bombsThrown),
                intArrayOf(p[0].linesSent, p[1].linesSent),
            )
            // Best-of-3: ein Duell = ein Match. Freies Duell: jede Runde zählt als Duell.
            if (session.phase == Phase.MATCH_OVER) app.records.addDuelResult(ids, names, session.matchWinner)
            else if (!session.rules.bestOfThree) app.records.addDuelResult(ids, names, session.roundWinner)
            app.sfx(Sfx.WIN)
        }
    }

    private fun onEndContinue() {
        if (duel && session.phase == Phase.ROUND_OVER) {
            session.startRound()
            endHandled = false
        } else {
            restart()
        }
    }

    private fun restart() {
        session = GameSession(duel, app.settings.toRules(duel), System.nanoTime(), listener)
        paused = false
        pauseReason = null
        endHandled = false
        soloRank = -1
    }

    private fun toMenu() = app.resetTo(MainMenuScreen(app))

    private fun pause(reason: String?) {
        if (paused || !isRunning) return
        paused = true
        pauseReason = reason
        pauseMenu.selected = 0
        session.releaseAll()
        app.sfx(Sfx.MENU_SELECT)
    }

    private fun resume() {
        val missing = session.players.indices.map { slotOf(it) }.firstOrNull { !app.controllers.isSlotConnected(it) }
        if (missing != null) {
            pauseReason = "Controller von ${app.playerName(missing)} fehlt – bitte verbinden"
            return
        }
        paused = false
        pauseReason = null
        session.releaseAll()
    }

    override fun onAppPaused() = pause(null)

    // ------------------------------------------------------------------ Eingabe

    override fun acceptsGameInput(): Boolean = !paused && isRunning

    override fun onGameKey(slot: Int, keyCode: Int, down: Boolean) {
        // Solo: nur der gewählte Controller steuert (Feld 0); Duell: Platz = Feld
        val player = if (duel) slot else if (slot == soloSlot) 0 else return
        if (player >= session.players.size) return
        val action = app.settings.actionFor(slot, keyCode)
        // Start/Menü/Ansicht pausieren immer (Xbox-Controller senden "Menü" statt "Start")
        if (action == GameAction.PAUSE || (action == null && keyCode in ALWAYS_PAUSE_KEYS)) {
            if (down) pause(null)
            return
        }
        if (action == null) return
        // Parken ist in den Einstellungen aus → kurz erklären statt einfach nichts zu tun
        if (action == GameAction.HOLD && down && !session.rules.holdEnabled) {
            session.players[player].effects.add(PopupEffect("PARKEN IST AUS", false))
            return
        }
        if (down) session.press(player, action) else session.release(player, action)
    }

    override fun onMenu(input: MenuInput, slot: Int, descriptor: String) {
        when {
            // Fernbedienung während des Spiels: Zurück/Menü/Play pausiert
            !paused && isRunning -> if (slot == ControllerManager.SLOT_REMOTE &&
                (input == MenuInput.BACK || input == MenuInput.START)) pause(null)
            paused -> when (input) {
                MenuInput.START, MenuInput.BACK -> resume()
                else -> pauseMenu.handle(input)
            }
            isEnded && endFrames > 40 -> when (input) {
                MenuInput.BACK -> toMenu()
                else -> endMenu.handle(input)
            }
        }
    }

    // ------------------------------------------------------------------ Sound

    @Suppress("UNUSED_PARAMETER")
    private fun onGameEvent(player: Int, e: GameEvent, value: Int) {
        when (e) {
            GameEvent.MOVE -> app.sfx(Sfx.MOVE)
            GameEvent.ROTATE -> app.sfx(Sfx.ROTATE)
            GameEvent.LOCK -> app.sfx(Sfx.LOCK)
            GameEvent.HARD_DROP -> app.sfx(Sfx.HARD_DROP)
            GameEvent.HOLD -> app.sfx(Sfx.HOLD)
            GameEvent.LINE_CLEAR -> app.sfx(if (value >= 4) Sfx.QUAD else Sfx.CLEAR)
            GameEvent.ATTACK_SENT -> app.sfx(Sfx.ATTACK)
            GameEvent.GARBAGE_INCOMING -> Unit
            GameEvent.GARBAGE_RISE -> app.sfx(Sfx.GARBAGE)
            GameEvent.BOMB_THROWN -> app.sfx(Sfx.BOMB_THROW)
            GameEvent.BOMB_HIT -> app.sfx(Sfx.BOMB)
            GameEvent.LEVEL_UP -> app.sfx(Sfx.LEVEL_UP)
            GameEvent.TOP_OUT -> if (duel) app.sfx(Sfx.GAME_OVER)
            GameEvent.COUNTDOWN -> app.sfx(Sfx.COUNTDOWN)
            GameEvent.GO -> app.sfx(Sfx.GO)
        }
    }

    // ------------------------------------------------------------------ Darstellung

    override fun draw(c: Canvas, r: Renderer) {
        if (app.settings.gameBackdrop) app.gameBackdrop.draw(c, r) else r.background(c)
        val t = r.theme
        val s = r.safe
        val bombs = session.rules.bombsEnabled
        val players = session.players

        if (!duel) {
            leftArea.set(s)
            val p = players[0]
            r.playfield(c, p, leftArea, app.playerName(soloSlot), ControllerScreen.PLAYER_COLORS[soloSlot],
                app.controllers.isSlotConnected(soloSlot), 0, false, bombs,
                if (p.isGameOver) "GAME OVER" else null)
        } else {
            leftArea.set(s.left, s.top, s.centerX(), s.bottom)
            rightArea.set(s.centerX(), s.top, s.right, s.bottom)
            // Trennlinie
            r.fill.color = Renderer.withAlpha(t.frameColor, 80)
            c.drawRect(s.centerX() - r.u * 0.15f, s.top + r.u * 8f, s.centerX() + r.u * 0.15f, s.bottom, r.fill)
            for (i in 0..1) {
                val area = if (i == 0) leftArea else rightArea
                val ko = when {
                    players[i].isGameOver -> "K.O."
                    isEnded && session.roundWinner == i -> "SIEG!"
                    else -> null
                }
                r.playfield(c, players[i], area, app.playerName(i), ControllerScreen.PLAYER_COLORS[i],
                    app.controllers.isSlotConnected(i), session.roundWins[i], session.rules.bestOfThree, bombs, ko)
            }
            drawDuelHud(c, r)
        }

        // Countdown / "LOS!"
        if (session.phase == Phase.COUNTDOWN && !paused) {
            val n = (session.countdownFrames + 59) / 60
            r.text(c, n.toString(), r.w / 2, r.h / 2 + r.u * 6f, r.u * 20f, t.accent)
        } else if (session.phase == Phase.PLAYING && session.elapsedFrames < 45) {
            r.text(c, "LOS!", r.w / 2, r.h / 2 + r.u * 5f, r.u * 16f, t.accent, alpha = 255 - session.elapsedFrames * 5)
        }

        if (paused) drawPause(c, r)
        else if (isEnded && endFrames > 40) drawEnd(c, r)
    }

    private fun drawDuelHud(c: Canvas, r: Renderer) {
        val t = r.theme
        val top = r.safe.top + r.u * 3.5f
        val ru = session.rules
        val score = if (ru.bestOfThree) "Best of 3  ·  ${session.roundWins[0]} : ${session.roundWins[1]}"
        else "Freies Duell  ·  ${session.roundWins[0]} : ${session.roundWins[1]}"
        r.text(c, "RUNDE ${session.round}", r.w / 2, top, r.u * 3f, t.textDim)
        r.text(c, score, r.w / 2, top + r.u * 4f, r.u * 2.6f, t.text)
        val frames = if (ru.timeLimitFrames > 0) session.remainingFrames else session.elapsedFrames
        val sec = frames / 60
        val time = "%d:%02d".format(sec / 60, sec % 60)
        val timeColor = if (ru.timeLimitFrames > 0 && sec < 15) t.danger else t.text
        r.text(c, time, r.w / 2, top + r.u * 8.5f, r.u * 3.4f, timeColor)
        if (ru.targetLines > 0) r.text(c, "Ziel: ${ru.targetLines} Linien", r.w / 2, top + r.u * 12f, r.u * 2.2f, t.textDim)
    }

    private fun drawPause(c: Canvas, r: Renderer) {
        r.dim(c, 170)
        val t = r.theme
        val pw = r.u * 60f
        val top = r.h / 2 - r.u * 22f
        r.panel(c, r.w / 2 - pw / 2, top, r.w / 2 + pw / 2, top + r.u * 44f)
        r.text(c, "PAUSE", r.w / 2, top + r.u * 9f, r.u * 7f, t.accent)
        pauseReason?.let { r.text(c, it, r.w / 2, top + r.u * 14f, r.u * 2.6f, t.danger) }
        r.menu(c, pauseMenu, r.w / 2, top + r.u * 17f, pw - r.u * 8f, r.u * 7.5f)
        r.text(c, "Start: Weiter", r.w / 2, top + r.u * 42f, r.u * 2.4f, t.textDim)
    }

    private fun drawEnd(c: Canvas, r: Renderer) {
        r.dim(c, 150)
        val t = r.theme
        val pw = r.u * 76f
        val top = r.h / 2 - r.u * 26f
        r.panel(c, r.w / 2 - pw / 2, top, r.w / 2 + pw / 2, top + r.u * 52f)
        if (!duel) {
            val p = session.players[0]
            r.text(c, "GAME OVER", r.w / 2, top + r.u * 9f, r.u * 7f, t.danger)
            r.text(c, "Punkte ${p.score}   ·   Linien ${p.lines}   ·   Level ${p.level}", r.w / 2, top + r.u * 16f, r.u * 3.2f, t.text)
            val rankText = when {
                soloRank == 1 -> "NEUER REKORD!"
                soloRank > 0 -> "Platz $soloRank in der Bestenliste"
                else -> "Kein Eintrag in der Bestenliste"
            }
            r.text(c, rankText, r.w / 2, top + r.u * 22f, r.u * 3.4f, if (soloRank == 1) t.accent else t.textDim)
        } else {
            val matchOver = session.phase == Phase.MATCH_OVER
            val w = if (matchOver) session.matchWinner else session.roundWinner
            val title = when {
                w == GameSession.DRAW -> "UNENTSCHIEDEN"
                matchOver -> "${app.playerName(w)} gewinnt das Match!"
                else -> "${app.playerName(w)} gewinnt Runde ${session.round}"
            }
            val color = if (w in 0..1) ControllerScreen.PLAYER_COLORS[w] else t.text
            r.text(c, title, r.w / 2, top + r.u * 9f, r.u * 4.8f, color)
            r.text(c, "Stand ${session.roundWins[0]} : ${session.roundWins[1]}", r.w / 2, top + r.u * 15f, r.u * 3.4f, t.text)
            val p = session.players
            r.text(c, "Gesendete Reihen  ${p[0].linesSent} : ${p[1].linesSent}     ·     Bomben  ${p[0].bombsThrown} : ${p[1].bombsThrown}",
                r.w / 2, top + r.u * 21f, r.u * 2.6f, t.textDim)
        }
        r.menu(c, endMenu, r.w / 2, top + r.u * 28f, pw - r.u * 12f, r.u * 7.5f)
        r.text(c, "A: Bestätigen   ·   B: Hauptmenü", r.w / 2, top + r.u * 50f, r.u * 2.4f, t.textDim)
    }
}
