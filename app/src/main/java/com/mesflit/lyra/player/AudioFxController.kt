package com.mesflit.lyra.player

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer

/**
 * Zero-dependency native Android AudioFX Equalizer & BassBoost controller.
 * Attaches directly to MediaPlayer's audioSessionId with safe OEM fallback handling.
 */
object AudioFxController {

    const val PRESET_FLAT = "flat"
    const val PRESET_BASS = "bass"
    const val PRESET_POP = "pop"
    const val PRESET_ROCK = "rock"
    const val PRESET_VOCAL = "vocal"
    const val PRESET_NIGHT = "night"

    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var attachedSessionId: Int = 0

    fun applyToSession(audioSessionId: Int, preset: String) {
        if (audioSessionId <= 0) return
        if (preset == PRESET_FLAT) {
            release()
            return
        }
        try {
            if (attachedSessionId != audioSessionId || equalizer == null) {
                release()
                equalizer = Equalizer(0, audioSessionId)
                bassBoost = runCatching { BassBoost(0, audioSessionId) }.getOrNull()
                attachedSessionId = audioSessionId
            }
            val eq = equalizer ?: return
            val bands = eq.numberOfBands.toInt().coerceAtLeast(1)
            val range = eq.bandLevelRange
            val minMb = range[0].toInt()
            val maxMb = range[1].toInt()

            // Target curve across normalized band positions [0..1] in millibels
            val curve: IntArray = when (preset) {
                PRESET_BASS -> intArrayOf(600, 420, 120, 60, 120)
                PRESET_POP -> intArrayOf(180, 320, 220, 320, 240)
                PRESET_ROCK -> intArrayOf(420, 220, -80, 260, 440)
                PRESET_VOCAL -> intArrayOf(-240, 160, 440, 320, -100)
                PRESET_NIGHT -> intArrayOf(-180, 80, 180, 120, -240)
                else -> intArrayOf(0, 0, 0, 0, 0)
            }

            eq.enabled = true
            for (b in 0 until bands) {
                val frac = if (bands == 1) 0f else b.toFloat() / (bands - 1).toFloat()
                val idx = (frac * (curve.size - 1)).toInt().coerceIn(0, curve.lastIndex)
                val level = curve[idx].coerceIn(minMb, maxMb).toShort()
                eq.setBandLevel(b.toShort(), level)
            }

            bassBoost?.let { bb ->
                if (bb.strengthSupported) {
                    val strength: Short = when (preset) {
                        PRESET_BASS -> 650
                        PRESET_ROCK -> 320
                        PRESET_POP -> 200
                        else -> 0
                    }
                    bb.enabled = strength > 0
                    if (strength > 0) bb.setStrength(strength)
                }
            }
        } catch (_: Throwable) {
            release()
        }
    }

    fun release() {
        try {
            equalizer?.release()
        } catch (_: Throwable) {
        }
        try {
            bassBoost?.release()
        } catch (_: Throwable) {
        }
        equalizer = null
        bassBoost = null
        attachedSessionId = 0
    }
}
