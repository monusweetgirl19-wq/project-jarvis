package com.jarvis.wakeword

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.jarvis.core.JarvisLogger
import com.jarvis.core.PermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/**
 * Background offline "Hey Jarvis" wake-word engine.
 *
 * Uses Android AudioRecord (16 kHz mono PCM16) feeding OpenWakeWordDetector.
 * Supports clean pause/resume so Android SpeechRecognizer can acquire exclusive
 * microphone access immediately after wake-word activation.
 */
class WakeWordEngine(
    private val context: Context,
    private val onWakeWordDetected: (Float) -> Unit,
    private val onMicLevel: (Float) -> Unit = {},
    private val onStatusError: (String) -> Unit = {}
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loopJob: Job? = null
    private var detector: OpenWakeWordDetector? = null

    @Volatile
    private var threshold: Float = 0.50f

    @Volatile
    private var paused: Boolean = false

    @Volatile
    private var lastTriggerMs: Long = 0L

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _lastScore = MutableStateFlow(0f)
    val lastScore: StateFlow<Float> = _lastScore.asStateFlow()

    fun setThreshold(value: Float) {
        threshold = value.coerceIn(0.20f, 0.85f)
    }

    fun start() {
        if (!PermissionHelper.hasMicrophonePermission(context)) {
            onStatusError("Microphone permission required for 'Hey Jarvis' wake word.")
            return
        }
        paused = false
        if (loopJob?.isActive == true) return

        loopJob = scope.launch {
            runCaptureLoop()
        }
    }

    fun pause() {
        paused = true
        stopLoop()
    }

    suspend fun pauseAndAwait(timeoutMs: Long = 450L) {
        paused = true
        val job = loopJob
        loopJob = null
        _isRunning.value = false
        onMicLevel(0f)
        if (job != null && job.isActive) {
            job.cancel()
            kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
                job.join()
            }
        }
    }

    fun resume() {
        paused = false
        if (loopJob?.isActive != true && PermissionHelper.hasMicrophonePermission(context)) {
            start()
        }
    }

    fun stop() {
        paused = false
        stopLoop()
    }

    fun release() {
        stop()
        detector?.close()
        detector = null
        scope.cancel()
    }

    private fun stopLoop() {
        loopJob?.cancel()
        loopJob = null
        _isRunning.value = false
        onMicLevel(0f)
    }

    @SuppressLint("MissingPermission")
    private suspend fun CoroutineScope.runCaptureLoop() {
        val localDetector = try {
            detector ?: OpenWakeWordDetector(context).also { detector = it }
        } catch (e: Exception) {
            JarvisLogger.e(TAG, "Failed to initialize openWakeWord detector", e)
            onStatusError("Offline wake-word model failed to load: ${e.message ?: "error"}")
            _isRunning.value = false
            return
        }

        val minBuf = AudioRecord.getMinBufferSize(
            OpenWakeWordDetector.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferSize = maxOf(minBuf, OpenWakeWordDetector.CHUNK_SAMPLES * 4 * 2)

        val audioRecord = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                OpenWakeWordDetector.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
        } catch (e: Exception) {
            JarvisLogger.e(TAG, "AudioRecord creation failed", e)
            onStatusError("Microphone capture unavailable.")
            return
        }

        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            audioRecord.release()
            onStatusError("Could not initialize microphone for wake word.")
            return
        }

        try {
            localDetector.resetBuffers()
            audioRecord.startRecording()
            _isRunning.value = true
            JarvisLogger.i(TAG, "Wake-word listener active (threshold=$threshold)")

            val chunk = ShortArray(OpenWakeWordDetector.CHUNK_SAMPLES)
            var consecutiveHits = 0

            while (isActive && !paused) {
                var offset = 0
                while (offset < chunk.size && isActive && !paused) {
                    val read = audioRecord.read(chunk, offset, chunk.size - offset)
                    if (read > 0) {
                        offset += read
                    } else if (read == AudioRecord.ERROR_INVALID_OPERATION || read == AudioRecord.ERROR_BAD_VALUE) {
                        delay(50)
                        break
                    } else {
                        delay(10)
                    }
                }
                if (offset < chunk.size || !isActive || paused) continue

                // Compute subtle RMS mic level (cheap check; skip heavy inference on dead silence? Keep running for smooth accuracy)
                var sumSq = 0.0
                for (s in chunk) {
                    val v = s / 32768.0
                    sumSq += v * v
                }
                val rms = sqrt(sumSq / chunk.size).toFloat()
                onMicLevel((rms * 5.0f).coerceIn(0f, 1f))

                val score = try {
                    localDetector.processChunk(chunk)
                } catch (e: Exception) {
                    JarvisLogger.w(TAG, "ONNX wake-word inference error", e)
                    0f
                }
                _lastScore.value = score

                val now = System.currentTimeMillis()
                val inCooldown = now - lastTriggerMs < COOLDOWN_MS
                val currentThreshold = threshold

                if (!inCooldown && score >= currentThreshold) {
                    consecutiveHits++
                    // Single very strong hit or 2 consecutive threshold hits reduces false wakes
                    if (consecutiveHits >= 2 || score >= (currentThreshold + 0.18f).coerceAtMost(0.92f)) {
                        lastTriggerMs = now
                        consecutiveHits = 0
                        JarvisLogger.i(TAG, "Wake word 'Hey Jarvis' detected (score=%.3f, threshold=%.2f)".format(score, currentThreshold))
                        localDetector.resetBuffers()
                        onWakeWordDetected(score)
                        break // Caller will pause & switch to SpeechRecognizer, then resume
                    }
                } else {
                    consecutiveHits = 0
                }
            }
        } catch (e: SecurityException) {
            onStatusError("Microphone permission was revoked.")
        } catch (e: Exception) {
            JarvisLogger.w(TAG, "Wake-word capture loop stopped", e)
        } finally {
            runCatching {
                if (audioRecord.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    audioRecord.stop()
                }
            }
            runCatching { audioRecord.release() }
            _isRunning.value = false
            onMicLevel(0f)
        }
    }

    companion object {
        private const val TAG = "WakeWordEngine"
        private const val COOLDOWN_MS = 2500L
    }
}
