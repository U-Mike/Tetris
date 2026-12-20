package com.example.tetris.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import java.io.File
import java.util.concurrent.Executors

enum class Sfx {
    MOVE, ROTATE, LOCK, HARD_DROP, HOLD, CLEAR, QUAD, ATTACK, GARBAGE, BOMB_THROW, BOMB,
    LEVEL_UP, GAME_OVER, WIN, MENU_MOVE, MENU_SELECT, MENU_BACK, COUNTDOWN, GO
}

/**
 * Spielt Soundeffekte (SoundPool) und loopende Hintergrundmusik (MediaPlayer).
 * Die WAV-Dateien werden beim Start einmalig synthetisiert und im Cache abgelegt.
 */
class SoundManager(context: Context) {

    private val appContext = context.applicationContext
    private val worker = Executors.newSingleThreadExecutor()
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_GAME)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()
    private val pool = SoundPool.Builder().setMaxStreams(10).setAudioAttributes(attributes).build()
    private val soundIds = IntArray(Sfx.entries.size)
    private val lastPlayed = LongArray(Sfx.entries.size)

    @Volatile private var sfxVolume = 0.8f
    @Volatile private var musicVolume = 0.5f
    private var musicPlayer: MediaPlayer? = null // nur auf [worker] verwendet
    private var musicActive = false               // nur auf [worker] verwendet

    init {
        worker.execute {
            val dir = File(appContext.cacheDir, "audio").apply { mkdirs() }
            for (s in Sfx.entries) {
                val f = File(dir, "sfx_${s.name.lowercase()}.wav")
                try {
                    SoundLibrary.build(s).writeWav(f)
                    soundIds[s.ordinal] = pool.load(f.absolutePath, 1)
                } catch (e: Exception) { /* Sound fehlt → stumm */ }
            }
            try {
                val musicFile = File(dir, "music.wav")
                SoundLibrary.buildMusic().writeWav(musicFile)
                musicPlayer = MediaPlayer().apply {
                    setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    setDataSource(musicFile.absolutePath)
                    isLooping = true
                    prepare()
                }
                updateMusic()
            } catch (e: Exception) {
                musicPlayer = null
            }
        }
    }

    /** Lautstärken 0..10 (quadratische Kurve wirkt natürlicher). */
    fun setVolumes(music: Int, sfx: Int) {
        sfxVolume = (sfx / 10f) * (sfx / 10f)
        musicVolume = (music / 10f) * (music / 10f) * 0.7f
        worker.execute { updateMusic() }
    }

    fun play(sfx: Sfx, rate: Float = 1f) {
        val v = sfxVolume
        val id = soundIds[sfx.ordinal]
        if (v <= 0f || id == 0) return
        // Rate-Limit für sehr häufige Sounds (z. B. Auto-Repeat-Bewegung)
        val now = System.nanoTime()
        if (now - lastPlayed[sfx.ordinal] < 30_000_000L) return
        lastPlayed[sfx.ordinal] = now
        pool.play(id, v, v, 1, 0, rate)
    }

    /** App im Vordergrund → Musik an, sonst pausieren. */
    fun setMusicActive(active: Boolean) {
        worker.execute {
            musicActive = active
            updateMusic()
        }
    }

    private fun updateMusic() {
        val mp = musicPlayer ?: return
        try {
            val v = musicVolume
            mp.setVolume(v, v)
            if (musicActive && v > 0f) {
                if (!mp.isPlaying) mp.start()
            } else if (mp.isPlaying) {
                mp.pause()
            }
        } catch (e: IllegalStateException) { /* ignorieren */ }
    }

    fun release() {
        worker.execute {
            musicPlayer?.release()
            musicPlayer = null
            pool.release()
        }
        worker.shutdown()
    }
}
