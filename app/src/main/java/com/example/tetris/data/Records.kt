package com.example.tetris.data

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** Solo-Ergebnis. Der Name ist ein Schnappschuss – Einträge bleiben, auch wenn der Spieler gelöscht wird. */
data class HighscoreEntry(
    val score: Long,
    val lines: Int,
    val level: Int,
    val date: Long,
    val name: String = "",
    val profileId: Int = 0,
)

/** Duell-Statistik eines Spielers (bleibt erhalten, auch wenn der Spieler gelöscht wird). */
class PlayerDuelStats(var name: String) {
    var wins = 0
    var losses = 0
    var draws = 0
    var bombsThrown = 0
    var linesSent = 0
    val duels get() = wins + losses + draws
}

/**
 * Solo-Bestenliste und Duell-Statistiken pro Spieler. Lokal als JSON-Datei (AtomicFile)
 * gespeichert; Schreiben erfolgt auf einem Hintergrund-Thread.
 */
class RecordsRepository(context: Context) {

    companion object {
        const val MAX_HIGHSCORES = 10
    }

    private val file = AtomicFile(File(context.filesDir, "records.json"))
    private val io = Executors.newSingleThreadExecutor()

    val highscores = ArrayList<HighscoreEntry>()
    var soloGames = 0
        private set
    var soloLinesTotal = 0L
        private set
    var duelsPlayed = 0
        private set
    /** Duell-Statistik je Spieler-ID. */
    val duel = LinkedHashMap<Int, PlayerDuelStats>()
    /** Persönlicher Solo-Rekord je Spieler-ID – bleibt dauerhaft, auch außerhalb der Top 10. */
    val personalBest = LinkedHashMap<Int, HighscoreEntry>()

    /** Alte Statistik (Version <= 2: nach Platz 1/2 statt nach Spieler) – wird einmalig übernommen. */
    private var legacyDuel: List<PlayerDuelStats>? = null

    init {
        load()
    }

    fun statsFor(id: Int, name: String): PlayerDuelStats =
        duel.getOrPut(id) { PlayerDuelStats(name) }.also { it.name = name }

    /** Bester Solo-Wert eines Spielers (oder null). */
    fun bestScoreOf(profileId: Int): Long? = personalBest[profileId]?.score

    /** Trägt ein Solo-Ergebnis ein. @return Platz (1-basiert) oder -1, wenn nicht in den Top 10. */
    fun addSoloResult(entry: HighscoreEntry): Int {
        soloGames++
        soloLinesTotal += entry.lines
        if (entry.profileId != 0 && entry.score > (personalBest[entry.profileId]?.score ?: -1L)) {
            personalBest[entry.profileId] = entry
        }
        var rank = -1
        if (entry.score > 0) {
            highscores.add(entry)
            highscores.sortByDescending { it.score }
            while (highscores.size > MAX_HIGHSCORES) highscores.removeAt(highscores.size - 1)
            val i = highscores.indexOf(entry)
            rank = if (i >= 0) i + 1 else -1
        }
        save()
        return rank
    }

    /** Pro beendeter Runde: geworfene Bomben und gesendete Reihen je Spieler. */
    fun addDuelRoundStats(ids: IntArray, names: Array<String>, bombs: IntArray, linesSent: IntArray) {
        for (i in 0..1) {
            val s = statsFor(ids[i], names[i])
            s.bombsThrown += bombs[i]
            s.linesSent += linesSent[i]
        }
        save()
    }

    /** Ergebnis eines Duells. winner: 0/1 (Platz) oder <0 = Unentschieden. */
    fun addDuelResult(ids: IntArray, names: Array<String>, winner: Int) {
        duelsPlayed++
        if (winner in 0..1) {
            statsFor(ids[winner], names[winner]).wins++
            statsFor(ids[1 - winner], names[1 - winner]).losses++
        } else {
            for (i in 0..1) statsFor(ids[i], names[i]).draws++
        }
        save()
    }

    /** Spieler wurde umbenannt → Bestenliste und Statistik zeigen den neuen Namen. */
    fun renameProfile(id: Int, name: String) {
        var changed = false
        for (i in highscores.indices) {
            if (highscores[i].profileId == id && highscores[i].name != name) {
                highscores[i] = highscores[i].copy(name = name); changed = true
            }
        }
        duel[id]?.let { if (it.name != name) { it.name = name; changed = true } }
        personalBest[id]?.let { if (it.name != name) { personalBest[id] = it.copy(name = name); changed = true } }
        if (changed) save()
    }

    /** Übernimmt einmalig die alte Platz-1/2-Statistik für die beiden Spieler auf den Plätzen. */
    fun migrateLegacy(ids: IntArray, names: Array<String>) {
        val legacy = legacyDuel ?: return
        legacyDuel = null
        if (duel.isNotEmpty()) return
        for (i in 0 until minOf(2, legacy.size)) {
            val s = statsFor(ids[i], names[i])
            val l = legacy[i]
            s.wins = l.wins; s.losses = l.losses; s.draws = l.draws
            s.bombsThrown = l.bombsThrown; s.linesSent = l.linesSent
        }
        // Alte Bestenlisten-Einträge über den Namen dem Spieler zuordnen
        for (i in highscores.indices) {
            val e = highscores[i]
            if (e.profileId == 0) {
                val idx = names.indexOf(e.name)
                if (idx >= 0) highscores[i] = e.copy(profileId = ids[idx])
            }
        }
        for (e in highscores) if (e.profileId != 0 && e.score > (personalBest[e.profileId]?.score ?: -1L)) {
            personalBest[e.profileId] = e
        }
        save()
    }

    fun resetHighscores() {
        highscores.clear()
        personalBest.clear()
        soloGames = 0; soloLinesTotal = 0
        save()
    }

    fun resetDuelStats() {
        duelsPlayed = 0
        duel.clear()
        save()
    }

    private fun toJson(): JSONObject = JSONObject().apply {
        put("version", 2)
        put("highscores", JSONArray().apply {
            highscores.forEach {
                put(JSONObject().put("s", it.score).put("l", it.lines).put("v", it.level).put("d", it.date)
                    .put("n", it.name).put("p", it.profileId))
            }
        })
        put("personal", JSONArray().apply {
            personalBest.values.forEach {
                put(JSONObject().put("s", it.score).put("l", it.lines).put("v", it.level).put("d", it.date)
                    .put("n", it.name).put("p", it.profileId))
            }
        })
        put("soloGames", soloGames)
        put("soloLines", soloLinesTotal)
        put("duels", duelsPlayed)
        put("duelStats", JSONArray().apply {
            duel.forEach { (id, s) ->
                put(JSONObject().put("id", id).put("n", s.name).put("w", s.wins).put("l", s.losses)
                    .put("d", s.draws).put("b", s.bombsThrown).put("s", s.linesSent))
            }
        })
    }

    private fun load() {
        try {
            if (!file.baseFile.exists()) return
            val o = JSONObject(String(file.readFully(), Charsets.UTF_8))
            o.optJSONArray("highscores")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val h = arr.getJSONObject(i)
                    highscores.add(HighscoreEntry(h.optLong("s"), h.optInt("l"), h.optInt("v"), h.optLong("d"),
                        h.optString("n"), h.optInt("p", 0)))
                }
            }
            o.optJSONArray("personal")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val h = arr.getJSONObject(i)
                    val e = HighscoreEntry(h.optLong("s"), h.optInt("l"), h.optInt("v"), h.optLong("d"),
                        h.optString("n"), h.optInt("p", 0))
                    if (e.profileId != 0) personalBest[e.profileId] = e
                }
            }
            soloGames = o.optInt("soloGames")
            soloLinesTotal = o.optLong("soloLines")
            duelsPlayed = o.optInt("duels")
            o.optJSONArray("duelStats")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val p = arr.getJSONObject(i)
                    duel[p.optInt("id")] = PlayerDuelStats(p.optString("n")).apply {
                        wins = p.optInt("w"); losses = p.optInt("l"); draws = p.optInt("d")
                        bombsThrown = p.optInt("b"); linesSent = p.optInt("s")
                    }
                }
            }
            // Altes Format: Statistik nach Platz 1/2
            o.optJSONArray("players")?.let { arr ->
                legacyDuel = List(minOf(2, arr.length())) { i ->
                    val p = arr.getJSONObject(i)
                    PlayerDuelStats("").apply {
                        wins = p.optInt("w"); losses = p.optInt("l"); draws = p.optInt("d")
                        bombsThrown = p.optInt("b"); linesSent = p.optInt("s")
                    }
                }
            }
        } catch (e: Exception) {
            // Beschädigte Datei → mit leeren Werten weitermachen
        }
    }

    private fun save() {
        val bytes = toJson().toString().toByteArray(Charsets.UTF_8) // Snapshot auf dem Spiel-Thread
        io.execute {
            val out = try { file.startWrite() } catch (e: Exception) { return@execute }
            try {
                out.write(bytes)
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
            }
        }
    }
}
