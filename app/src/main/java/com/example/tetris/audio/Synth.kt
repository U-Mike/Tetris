package com.example.tetris.audio

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Minimaler Software-Synthesizer: erzeugt PCM-Daten für Soundeffekte und Musik,
 * damit das Projekt ohne Audio-Assets auskommt.
 */
enum class Wave { SQUARE, TRIANGLE, SINE, NOISE }

class SynthBuffer(seconds: Float) {
    companion object {
        const val SAMPLE_RATE = 22050
        fun midi(note: Int): Float = (440.0 * 2.0.pow((note - 69) / 12.0)).toFloat()
    }

    val data = FloatArray((seconds * SAMPLE_RATE).toInt() + 1)
    private val random = Random(1234)

    /**
     * Fügt einen Ton hinzu (additiv).
     * @param decay exponentieller Abfall über die Tondauer (0 = keiner)
     */
    fun note(
        start: Float, duration: Float, freq: Float, volume: Float,
        wave: Wave = Wave.SQUARE, freqEnd: Float = freq, decay: Float = 0f, duty: Float = 0.5f,
    ) {
        val s0 = (start * SAMPLE_RATE).toInt()
        val n = (duration * SAMPLE_RATE).toInt()
        if (n <= 0) return
        var phase = 0.0
        var noiseVal = 0f
        var lastCycle = -1L
        val attack = 0.004f * SAMPLE_RATE
        val release = 0.012f * SAMPLE_RATE
        for (i in 0 until n) {
            val idx = s0 + i
            if (idx >= data.size) break
            val t = i.toFloat() / n
            val f = freq + (freqEnd - freq) * t
            phase += f / SAMPLE_RATE
            val p = (phase - floor(phase)).toFloat()
            val v = when (wave) {
                Wave.SQUARE -> if (p < duty) 1f else -1f
                Wave.TRIANGLE -> 4f * abs(p - 0.5f) - 1f
                Wave.SINE -> sin(2.0 * PI * p).toFloat()
                Wave.NOISE -> {
                    val cycle = floor(phase).toLong()
                    if (cycle != lastCycle) { lastCycle = cycle; noiseVal = random.nextFloat() * 2f - 1f }
                    noiseVal
                }
            }
            var env = min(1f, i / attack) * min(1f, (n - i) / release)
            if (decay > 0f) env *= exp(-decay * t)
            data[idx] += v * volume * env
        }
    }

    /** Mehrere Töne hintereinander (Arpeggio). */
    fun arpeggio(start: Float, step: Float, freqs: FloatArray, volume: Float, wave: Wave = Wave.SQUARE) {
        freqs.forEachIndexed { i, f -> note(start + i * step, step * 1.1f, f, volume, wave, decay = 1.5f, duty = 0.25f) }
    }

    fun toPcm(): ShortArray {
        var peak = 0f
        for (v in data) peak = maxOf(peak, abs(v))
        val gain = if (peak > 0.95f) 0.95f / peak else 1f
        return ShortArray(data.size) { (data[it] * gain * Short.MAX_VALUE).toInt().toShort() }
    }

    fun writeWav(file: File) {
        val pcm = toPcm()
        val dataLen = pcm.size * 2
        val bb = ByteBuffer.allocate(44 + dataLen).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()); bb.putInt(36 + dataLen); bb.put("WAVE".toByteArray())
        bb.put("fmt ".toByteArray()); bb.putInt(16); bb.putShort(1); bb.putShort(1)
        bb.putInt(SAMPLE_RATE); bb.putInt(SAMPLE_RATE * 2); bb.putShort(2); bb.putShort(16)
        bb.put("data".toByteArray()); bb.putInt(dataLen)
        for (s in pcm) bb.putShort(s)
        file.writeBytes(bb.array())
    }
}

/** Definitionen aller Soundeffekte und der Hintergrundmusik. */
object SoundLibrary {

    private fun notes(vararg midi: Int): FloatArray = FloatArray(midi.size) { SynthBuffer.midi(midi[it]) }

    fun build(sfx: Sfx): SynthBuffer = when (sfx) {
        Sfx.MOVE -> SynthBuffer(0.03f).apply { note(0f, 0.025f, 900f, 0.25f, duty = 0.25f) }
        Sfx.ROTATE -> SynthBuffer(0.05f).apply { note(0f, 0.045f, 1300f, 0.25f, freqEnd = 1750f, duty = 0.25f) }
        Sfx.LOCK -> SynthBuffer(0.08f).apply {
            note(0f, 0.07f, 180f, 0.5f, Wave.TRIANGLE, freqEnd = 90f, decay = 3f)
            note(0f, 0.03f, 4000f, 0.08f, Wave.NOISE, decay = 4f)
        }
        Sfx.HARD_DROP -> SynthBuffer(0.12f).apply {
            note(0f, 0.11f, 140f, 0.6f, Wave.TRIANGLE, freqEnd = 45f, decay = 2f)
            note(0f, 0.08f, 3000f, 0.18f, Wave.NOISE, decay = 5f)
        }
        Sfx.HOLD -> SynthBuffer(0.08f).apply { note(0f, 0.07f, 660f, 0.25f, freqEnd = 990f, duty = 0.25f) }
        Sfx.CLEAR -> SynthBuffer(0.2f).apply {
            arpeggio(0f, 0.05f, notes(72, 76, 79), 0.3f)
        }
        Sfx.QUAD -> SynthBuffer(0.45f).apply {
            arpeggio(0f, 0.065f, notes(72, 76, 79, 84, 88), 0.3f)
            arpeggio(0f, 0.065f, notes(60, 64, 67, 72, 76), 0.25f, Wave.TRIANGLE)
        }
        Sfx.ATTACK -> SynthBuffer(0.18f).apply { note(0f, 0.17f, 1200f, 0.25f, freqEnd = 300f, duty = 0.25f) }
        Sfx.GARBAGE -> SynthBuffer(0.25f).apply {
            note(0f, 0.22f, 120f, 0.5f, Wave.TRIANGLE, freqEnd = 60f)
            note(0f, 0.15f, 800f, 0.12f, Wave.NOISE, decay = 3f)
        }
        Sfx.BOMB_THROW -> SynthBuffer(0.25f).apply { note(0f, 0.24f, 400f, 0.2f, Wave.SQUARE, freqEnd = 1400f, duty = 0.125f) }
        Sfx.BOMB -> SynthBuffer(0.7f).apply {
            note(0f, 0.65f, 6000f, 0.6f, Wave.NOISE, freqEnd = 600f, decay = 5f)
            note(0f, 0.5f, 90f, 0.7f, Wave.TRIANGLE, freqEnd = 30f, decay = 3f)
        }
        Sfx.LEVEL_UP -> SynthBuffer(0.3f).apply {
            arpeggio(0f, 0.06f, notes(79, 83, 86, 91), 0.25f)
        }
        Sfx.GAME_OVER -> SynthBuffer(0.8f).apply {
            intArrayOf(72, 70, 68, 65).forEachIndexed { i, m ->
                note(i * 0.17f, 0.2f, SynthBuffer.midi(m), 0.25f, duty = 0.5f)
                note(i * 0.17f, 0.2f, SynthBuffer.midi(m - 12), 0.3f, Wave.TRIANGLE)
            }
        }
        Sfx.WIN -> SynthBuffer(0.9f).apply {
            arpeggio(0f, 0.1f, notes(72, 76, 79), 0.25f)
            note(0.3f, 0.5f, SynthBuffer.midi(84), 0.25f, duty = 0.25f, decay = 1f)
            note(0.3f, 0.5f, SynthBuffer.midi(60), 0.35f, Wave.TRIANGLE, decay = 1f)
        }
        Sfx.MENU_MOVE -> SynthBuffer(0.03f).apply { note(0f, 0.022f, 1000f, 0.18f, duty = 0.25f) }
        Sfx.MENU_SELECT -> SynthBuffer(0.1f).apply {
            note(0f, 0.04f, 784f, 0.22f, duty = 0.25f)
            note(0.04f, 0.05f, 1175f, 0.22f, duty = 0.25f)
        }
        Sfx.MENU_BACK -> SynthBuffer(0.08f).apply { note(0f, 0.07f, 600f, 0.2f, freqEnd = 380f, duty = 0.25f) }
        Sfx.COUNTDOWN -> SynthBuffer(0.12f).apply { note(0f, 0.1f, 660f, 0.25f, duty = 0.5f) }
        Sfx.GO -> SynthBuffer(0.3f).apply { note(0f, 0.28f, 1320f, 0.25f, duty = 0.5f, decay = 1f) }
    }

    /**
     * Eigene Chiptune-Komposition in a-Moll (16 Takte, 140 BPM), nahtlos loopbar.
     * 0 = Pause. Jede Zahl ist eine Achtelnote (MIDI-Notennummer).
     */
    private val MELODY = intArrayOf(
        // A-Teil
        69, 72, 76, 72, 74, 76, 79, 76,
        77, 76, 74, 72, 74, 0, 71, 0,
        69, 72, 76, 81, 79, 76, 74, 72,
        74, 76, 72, 71, 69, 0, 0, 0,
        65, 69, 72, 77, 76, 72, 69, 72,
        67, 71, 74, 79, 77, 74, 71, 74,
        76, 74, 72, 71, 72, 74, 76, 79,
        81, 0, 76, 0, 69, 0, 0, 0,
        // B-Teil
        72, 0, 76, 79, 84, 0, 83, 79,
        81, 79, 76, 72, 74, 76, 77, 0,
        71, 0, 74, 79, 83, 0, 81, 79,
        77, 76, 74, 71, 72, 74, 76, 0,
        69, 72, 76, 81, 0, 81, 79, 76,
        77, 0, 74, 77, 81, 0, 79, 77,
        76, 0, 72, 76, 80, 0, 83, 80,
        81, 0, 0, 0, 76, 0, 72, 71,
    )
    private val BASS_ROOTS = intArrayOf(45, 50, 45, 40, 41, 43, 48, 45, 48, 45, 43, 50, 45, 50, 40, 45)

    fun buildMusic(): SynthBuffer {
        val step = 60f / 140f / 2f // Achtel
        val bars = BASS_ROOTS.size
        val total = bars * 8 * step
        val b = SynthBuffer(total)
        for (i in MELODY.indices) {
            val m = MELODY[i]
            if (m > 0) b.note(i * step, step * 0.9f, SynthBuffer.midi(m), 0.16f, Wave.SQUARE, decay = 0.8f, duty = 0.25f)
        }
        for (bar in 0 until bars) {
            val root = BASS_ROOTS[bar]
            for (e in 0 until 8) {
                val t = (bar * 8 + e) * step
                val n = if (e % 2 == 0) root else root + 12
                b.note(t, step * 0.85f, SynthBuffer.midi(n), 0.32f, Wave.TRIANGLE)
                // Schlagzeug: Kick auf 1 & 3, Snare auf 2 & 4, Hi-Hat auf Offbeats
                when (e) {
                    0, 4 -> b.note(t, 0.12f, 130f, 0.45f, Wave.SINE, freqEnd = 40f, decay = 4f)
                    2, 6 -> b.note(t, 0.1f, 3500f, 0.12f, Wave.NOISE, decay = 5f)
                }
                if (e % 2 == 1) b.note(t, 0.03f, 9000f, 0.05f, Wave.NOISE, decay = 6f)
            }
        }
        return b
    }
}
