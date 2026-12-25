package com.jarvis.animations

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.jarvis.core.JarvisLogger
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Pure-Kotlin procedural sci-fi earcon synthesizer using Android AudioTrack.
 * Produces subtle, sleek futuristic tones without bundling copyrighted audio assets.
 */
object ActivationSoundPlayer {

    private const val SAMPLE_RATE = 44_100

    fun playWakeChime() {
        playToneSequence(
            notes = listOf(
                ToneNote(freqStart = 440.0, freqEnd = 660.0, durationMs = 95, gain = 0.16),
                ToneNote(freqStart = 660.0, freqEnd = 880.0, durationMs = 135, gain = 0.14),
                ToneNote(freqStart = 880.0, freqEnd = 1320.0, durationMs = 180, gain = 0.10)
            )
        )
    }

    fun playListenTick() {
        playToneSequence(
            notes = listOf(
                ToneNote(freqStart = 780.0, freqEnd = 960.0, durationMs = 70, gain = 0.09)
            )
        )
    }

    fun playErrorTone() {
        playToneSequence(
            notes = listOf(
                ToneNote(freqStart = 320.0, freqEnd = 240.0, durationMs = 120, gain = 0.12),
                ToneNote(freqStart = 240.0, freqEnd = 190.0, durationMs = 140, gain = 0.10)
            )
        )
    }

    private data class ToneNote(
        val freqStart: Double,
        val freqEnd: Double,
        val durationMs: Int,
        val gain: Double
    )

    private fun playToneSequence(notes: List<ToneNote>) {
        thread(name = "jarvis-sfx", isDaemon = true) {
            try {
                val totalSamples = notes.sumOf { (SAMPLE_RATE * it.durationMs) / 1000 }
                val pcm = ShortArray(totalSamples)
                var offset = 0
                for (note in notes) {
                    val count = (SAMPLE_RATE * note.durationMs) / 1000
                    var phase = 0.0
                    for (i in 0 until count) {
                        val t = i.toDouble() / count.toDouble()
                        val freq = note.freqStart + (note.freqEnd - note.freqStart) * t
                        phase += 2.0 * PI * freq / SAMPLE_RATE
                        // Smooth attack + exponential tail for holographic chime feel
                        val attack = (t / 0.08).coerceAtMost(1.0)
                        val decay = exp(-t * 3.8)
                        val sample = (sin(phase) + 0.25 * sin(phase * 2.0)) * note.gain * attack * decay
                        pcm[offset + i] = (sample * Short.MAX_VALUE).toInt()
                            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                            .toShort()
                    }
                    offset += count
                }

                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(pcm.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()

                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep((totalSamples * 1000L / SAMPLE_RATE) + 80L)
                track.stop()
                track.release()
            } catch (e: Exception) {
                JarvisLogger.w("SoundFX", "Unable to play activation chime: ${e.message}")
            }
        }
    }
}
