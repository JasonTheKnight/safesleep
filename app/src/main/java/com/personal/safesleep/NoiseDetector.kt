package com.personal.safesleep

enum class PlaybackPhase { NORMAL, FADING_OUT, MUTED, FADING_IN }

internal class NoiseDetector(private val sampleRate: Int) {
    private var sustainedSamples = 0L
    private var quietSamples = 0L
    private val fadeSamples = 2L * sampleRate
    private var level = fadeSamples
    var phase = PlaybackPhase.NORMAL
        private set

    // A squared gain curve softens the final steps near silence.
    val volume: Float get() {
        val fraction = level.toFloat() / fadeSamples
        return fraction * fraction
    }

    // Return true only on the first trigger of each episode.
    fun update(db: Float, samples: Int, threshold: Float, durationSec: Float): Boolean {
        val loud = db >= threshold
        val window = durationSec * sampleRate
        if (phase == PlaybackPhase.NORMAL) {
            sustainedSamples = if (loud) sustainedSamples + samples
                else (sustainedSamples - 2L * samples).coerceAtLeast(0L)
            if (sustainedSamples < window) return false
            sustainedSamples = 0
            quietSamples = 0
            phase = PlaybackPhase.FADING_OUT
            return true
        }

        quietSamples = if (loud) 0L else quietSamples + samples
        if (phase == PlaybackPhase.FADING_IN && loud) phase = PlaybackPhase.FADING_OUT
        when (phase) {
            PlaybackPhase.FADING_OUT -> {
                level = (level - samples).coerceAtLeast(0L)
                if (level == 0L) phase = PlaybackPhase.MUTED
            }
            PlaybackPhase.FADING_IN -> {
                level = (level + samples).coerceAtMost(fadeSamples)
                if (level == fadeSamples) phase = PlaybackPhase.NORMAL
            }
            else -> Unit
        }
        // Always reach zero, even when the quiet window is shorter than the fade.
        if (phase == PlaybackPhase.MUTED && quietSamples >= 2 * window) {
            phase = PlaybackPhase.FADING_IN
        }
        return false
    }
}
