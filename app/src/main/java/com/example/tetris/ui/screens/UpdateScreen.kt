package com.example.tetris.ui.screens

import android.app.Application
import android.content.Context
import android.content.pm.PackageInstaller
import android.graphics.Canvas
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import com.example.tetris.AppViewModel
import com.example.tetris.audio.Sfx
import com.example.tetris.input.MenuInput
import com.example.tetris.ui.MenuList
import com.example.tetris.ui.Renderer
import com.example.tetris.ui.action
import com.example.tetris.update.AppUpdate

/**
 * Update von GitHub: suchen, anbieten, laden (mit Fortschritt), installieren.
 * Mit [offer] (automatische Prüfung im Hauptmenü) startet der Bildschirm direkt beim Angebot,
 * sonst (Einstellungen → Update) sucht er zuerst. B/Zurück schließt ihn jederzeit und bricht Laufendes ab.
 *
 * Netz und Installation laufen in eigenen Threads; sie schreiben nur die @Volatile-Felder, Menü und Texte
 * baut der Spiel-Thread in [update] neu, sobald sich der Zustand geändert hat.
 */
class UpdateScreen(app: AppViewModel, offer: AppUpdate.Info? = null) : Screen(app) {

    private enum class State {
        CHECKING, CURRENT, OFFLINE, AVAILABLE, PERMISSION, WAIT_PERMISSION, DOWNLOADING, INSTALLING, FAILED
    }

    private class Line(val text: String, val kind: Int)

    private companion object {
        const val HEAD = 0
        const val BODY = 1
        const val DIM = 2
        const val NOTE = 3
        const val GAP = 4
        const val MAX_NOTE_LINES = 4
    }

    private val ctx: Context = app.getApplication<Application>()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var state = if (offer != null) State.AVAILABLE else State.CHECKING
    @Volatile private var info: AppUpdate.Info? = offer
    @Volatile private var percent = 0
    @Volatile private var error: String? = null
    @Volatile private var cancelled = false
    /** jede neue Suche/jeder neue Download erhöht sie – ältere Hintergrund-Threads verwerfen ihr Ergebnis */
    @Volatile private var generation = 0
    @Volatile private var permissionMissing = false

    private var shownState = state
    private var menu = buildMenu(state)
    /** Zusatzzeile (z. B. „Download abgebrochen“) – nur der Spiel-Thread setzt sie */
    private var note: String? = null
    private var lines: List<Line>? = null
    private var linesWidth = 0f
    private var shownPercent = -1
    private var percentText = ""
    private var waitFrames = 0
    private var resumeAtOpen = 0
    private val bar = RectF()

    override fun onEnter() {
        if (state == State.CHECKING) check()
    }

    override fun onExit() {
        generation++
        cancelled = true
    }

    // ------------------------------------------------------------------ Abläufe

    private fun check() {
        val gen = ++generation
        note = null
        state = State.CHECKING
        Thread({
            val found = AppUpdate.fetch(ctx)
            if (gen != generation) return@Thread
            info = found
            state = when {
                found == null -> State.OFFLINE
                found.code <= AppUpdate.installedCode(ctx) -> State.CURRENT
                else -> State.AVAILABLE
            }
        }, "UpdateCheck").apply { isDaemon = true }.start()
    }

    private fun startInstall() {
        val target = info ?: run { check(); return }
        if (!AppUpdate.canInstall(ctx)) {
            note = null
            state = State.PERMISSION
            return
        }
        val gen = ++generation
        cancelled = false
        percent = 0
        note = null
        state = State.DOWNLOADING
        Thread({
            try {
                val apk = AppUpdate.download(ctx, target, { cancelled || gen != generation }) { percent = it }
                if (gen != generation) return@Thread
                AppUpdate.lastResult = null
                state = State.INSTALLING
                AppUpdate.install(ctx, apk)
            } catch (e: Exception) {
                if (cancelled || gen != generation) return@Thread
                error = e.message ?: e.javaClass.simpleName
                state = State.FAILED
            }
        }, "UpdateDownload").apply { isDaemon = true }.start()
    }

    private fun cancelDownload() {
        generation++
        cancelled = true
        note = "Download abgebrochen"
        state = State.AVAILABLE
    }

    /** öffnet „Unbekannte Apps installieren“; zurück in Blockly geht es von selbst weiter */
    private fun openPermission() {
        resumeAtOpen = app.resumeCount
        waitFrames = 0
        permissionMissing = false
        note = null
        state = State.WAIT_PERMISSION
        mainHandler.post {
            if (!AppUpdate.openInstallPermission(ctx)) permissionMissing = true
        }
    }

    private fun retry() {
        if (info != null) startInstall() else check()
    }

    private fun close() = app.pop()

    private fun buildMenu(s: State) = MenuList(app, when (s) {
        State.CHECKING -> listOf(action("Abbrechen") { close() })
        State.CURRENT -> listOf(action("OK") { close() })
        State.OFFLINE -> listOf(action("Erneut versuchen") { check() }, action("Zurück") { close() })
        State.AVAILABLE -> listOf(action("Installieren") { startInstall() }, action("Später") { close() })
        State.PERMISSION -> listOf(action("Weiter") { openPermission() }, action("Abbrechen") { close() })
        State.WAIT_PERMISSION -> listOf(
            action("Einstellung erneut öffnen") { openPermission() },
            action("Abbrechen") { close() },
        )
        State.DOWNLOADING -> listOf(action("Abbrechen") { cancelDownload() })
        State.INSTALLING -> listOf(action("Schließen") { close() })
        State.FAILED -> listOf(action("Erneut versuchen") { retry() }, action("Zurück") { close() })
    })

    // ------------------------------------------------------------------ Spiel-Thread

    override fun update() {
        app.backdrop.update()
        when (state) {
            State.WAIT_PERMISSION -> {
                waitFrames++
                val back = app.resumeCount != resumeAtOpen
                if (permissionMissing) {
                    permissionMissing = false
                    note = "Einstellung nicht gefunden: " + AppUpdate.manualPermissionPath()
                    state = State.PERMISSION
                } else if (back || waitFrames % 30 == 0) {
                    if (AppUpdate.canInstall(ctx)) {
                        startInstall()
                    } else if (back) {
                        note = "Noch nicht erlaubt – in der Liste Blockly einschalten und mit Zurück hierher kommen."
                        state = State.PERMISSION
                    }
                }
            }
            State.INSTALLING -> AppUpdate.lastResult?.let { res ->
                AppUpdate.lastResult = null
                when (res.status) {
                    PackageInstaller.STATUS_SUCCESS -> Unit
                    PackageInstaller.STATUS_FAILURE_ABORTED -> {
                        note = "Installation abgebrochen"
                        state = State.AVAILABLE
                    }
                    else -> {
                        error = "Fehler ${res.status}" + (res.message?.let { ": $it" } ?: "")
                        state = State.FAILED
                    }
                }
            }
            else -> Unit
        }
        val s = state
        if (s != shownState) {
            shownState = s
            menu = buildMenu(s)
            lines = null
        }
        if (percent != shownPercent) {
            shownPercent = percent
            percentText = "$shownPercent %"
        }
    }

    override fun onMenu(input: MenuInput, slot: Int, descriptor: String) {
        if (input == MenuInput.BACK) {
            app.sfx(Sfx.MENU_BACK)
            close()
        } else {
            val before = note
            menu.handle(input)
            if (note != before) lines = null
        }
    }

    // ------------------------------------------------------------------ Zeichnen

    private fun layout(r: Renderer, maxW: Float): List<Line> {
        val out = ArrayList<Line>()
        val installed = "Installiert: Version " + app.versionName
        val i = info
        fun add(text: String, kind: Int, maxLines: Int = Int.MAX_VALUE) {
            val wrapped = wrap(r, text, r.u * 2.8f, maxW)
            wrapped.take(maxLines).forEachIndexed { n, line ->
                val cut = n == maxLines - 1 && wrapped.size > maxLines
                out += Line(if (cut) "$line …" else line, kind)
            }
        }
        when (shownState) {
            State.CHECKING -> {
                out += Line("Suche nach einer neuen Version …", HEAD)
                add(installed, DIM)
            }
            State.CURRENT -> {
                out += Line("Blockly ist aktuell", HEAD)
                add(installed, DIM)
            }
            State.OFFLINE -> {
                out += Line("Keine Verbindung zu GitHub", HEAD)
                add("Bitte später noch einmal versuchen.", BODY)
                add(installed, DIM)
            }
            State.AVAILABLE -> {
                out += Line("Version ${i?.name ?: "?"} verfügbar", HEAD)
                add(installed, DIM)
                val notes = i?.notes.orEmpty()
                if (notes.isNotEmpty()) {
                    out += Line("", GAP)
                    add(notes, BODY, MAX_NOTE_LINES)
                }
            }
            State.PERMISSION -> {
                out += Line("Installieren erlauben", HEAD)
                add(
                    "Blockly darf noch keine Updates installieren. Gleich öffnet sich die Einstellung " +
                        "„Unbekannte Apps installieren“: dort Blockly erlauben und mit Zurück hierher kommen – " +
                        "das Update startet dann von selbst.",
                    BODY,
                )
            }
            State.WAIT_PERMISSION -> {
                out += Line("Warte auf die Erlaubnis …", HEAD)
                add("In der Liste Blockly erlauben und mit Zurück hierher kommen – das Update startet dann von selbst.", BODY)
            }
            State.DOWNLOADING -> out += Line("Version ${i?.name ?: "?"} wird geladen …", HEAD)
            State.INSTALLING -> {
                out += Line("Wird installiert …", HEAD)
                add(
                    "Android fragt gleich nach – dort „Installieren“ bzw. „Aktualisieren“ wählen. " +
                        "Danach startet Blockly mit der neuen Version.",
                    BODY,
                )
            }
            State.FAILED -> {
                out += Line("Update fehlgeschlagen", HEAD)
                add(error ?: "Unbekannter Fehler", BODY, 3)
            }
        }
        note?.let {
            out += Line("", GAP)
            add(it, NOTE, 3)
        }
        return out
    }

    /** bricht einen Text an Wortgrenzen so um, dass jede Zeile höchstens [maxW] breit ist */
    private fun wrap(r: Renderer, text: String, size: Float, maxW: Float): List<String> {
        val out = ArrayList<String>()
        for (paragraph in text.split('\n')) {
            var line = ""
            for (word in paragraph.split(' ')) {
                if (word.isEmpty()) continue
                val candidate = if (line.isEmpty()) word else "$line $word"
                if (line.isNotEmpty() && r.textWidth(candidate, size) > maxW) {
                    out += line
                    line = word
                } else {
                    line = candidate
                }
            }
            out += line
        }
        return out
    }

    override fun draw(c: Canvas, r: Renderer) {
        drawTitle(c, r, "Update")
        val t = r.theme
        val u = r.u
        val left = r.w / 2 - u * 60f
        val right = r.w / 2 + u * 60f
        val top = r.safe.top + u * 16f
        val bottom = top + u * 50f
        r.panel(c, left, top, right, bottom)

        val content = lines?.takeIf { linesWidth == r.w } ?: layout(r, right - left - u * 8f).also {
            lines = it
            linesWidth = r.w
        }
        var y = top + u * 8f
        for (line in content) {
            when (line.kind) {
                HEAD -> {
                    r.text(c, line.text, r.w / 2, y, u * 4f, t.accent)
                    y += u * 7f
                }
                GAP -> y += u * 2f
                else -> {
                    val color = when (line.kind) {
                        DIM -> t.textDim
                        NOTE -> t.danger
                        else -> t.text
                    }
                    r.text(c, line.text, r.w / 2, y, u * 2.8f, color)
                    y += u * 4.2f
                }
            }
        }

        if (shownState == State.DOWNLOADING) {
            val barW = u * 80f
            val x0 = r.w / 2 - barW / 2
            val y0 = y + u * 3f
            bar.set(x0, y0, x0 + barW, y0 + u * 3f)
            r.fill.color = Renderer.withAlpha(t.textDim, 70)
            c.drawRoundRect(bar, u * 1.5f, u * 1.5f, r.fill)
            if (shownPercent > 0) {
                bar.right = x0 + barW * shownPercent.coerceAtMost(100) / 100f
                r.fill.color = t.accent
                c.drawRoundRect(bar, u * 1.5f, u * 1.5f, r.fill)
            }
            r.text(c, percentText, r.w / 2, y0 + u * 9f, u * 3.2f, t.text)
        }

        r.menu(c, menu, r.w / 2, bottom + u * 4f, u * 60f, u * 8f)
        r.hint(c, "▲▼ Auswählen   ·   A Bestätigen   ·   B Zurück")
    }
}
