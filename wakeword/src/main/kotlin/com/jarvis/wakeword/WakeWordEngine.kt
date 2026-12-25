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
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.sqrt

/**
 * Background offline "Hey Cyrus" wake-word engine powered by sherpa-onnx.
 *
 * Uses Android AudioRecord (16 kHz mono PCM16) feeding CyrusKeywordSpotter.
 * Cleanly releases AudioRecord via pauseAndAwait() before SpeechRecognizer starts.
 */
class WakeWordEngine(
    private val context: Context,
    private val onWakeWordDetected: (Float) -> Unit,
    private val onMicLevel: (Float) -> Unit = {},
    private val onStatusError: (String) -> Unit = {}
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val spotterLock = Any()
    private var loopJob: Job? = null
    private var spotter: CyrusKeywordSpotter? = null

    @Volatile
    private var threshold: Float = 0.28f

    @Volatile
    private var appliedThreshold: Float = 0.28f

    @Volatile
    private var paused: Boolean = false

    @Volatile
    private var lastTriggerMs: Long = 0L

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _lastScore = MutableStateFlow(0f)
    val lastScore: StateFlow<Float> = _lastScore.asStateFlow()

    fun setThreshold(value: Float) {
        // Map UI wakeWordThreshold [0.22..0.80] into sherpa-onnx trigger threshold [0.10..0.55]
        threshold = (value * 0.58f).coerceIn(0.10f, 0.55f)
    }

    fun start() {
        if (!PermissionHelper.hasMicrophonePermission(context)) {
            onStatusError("Microphone permission required for 'Hey Cyrus' wake word.")
            return
        }
        paused = false
        if (loopJob?.isActive == true) return

        loopJob = scope.launch {
            try {
                runCaptureLoop()
            } catch (t: Throwable) {
                JarvisLogger.e(TAG, "Wake-word loop failed safely", t)
                _isRunning.value = false
                onStatusError("Wake word stopped safely: ${t.message ?: t::class.java.simpleName}")
            }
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
            withTimeoutOrNull(timeoutMs) {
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
        synchronized(spotterLock) {
            runCatching { spotter?.close() }
            spotter = null
        }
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
        val desiredThreshold = threshold
        val localSpotter = try {
            synchronized(spotterLock) {
                spotter?.also {
                    if (desiredThreshold != appliedThreshold) {
                        it.updateThreshold(desiredThreshold)
                        appliedThreshold = desiredThreshold
                    }
                } ?: CyrusKeywordSpotter(context, desiredThreshold).also {
                    spotter = it
                    appliedThreshold = desiredThreshold
                }
            }
        } catch (t: Throwable) {
            JarvisLogger.e(TAG, "Failed to initialize sherpa-onnx 'Hey Cyrus' spotter", t)
            onStatusError("Offline wake-word model failed to load: ${t.message ?: t::class.java.simpleName}")
            _isRunning.value = false
            return
        }

        val minBuf = AudioRecord.getMinBufferSize(
            CyrusKeywordSpotter.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            onStatusError("Microphone buffer unavailable for wake word.")
            return
        }
        val bufferSize = maxOf(minBuf, CyrusKeywordSpotter.CHUNK_SAMPLES * 4 * 2)

        val audioRecord = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                CyrusKeywordSpotter.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
        } catch (t: Throwable) {
            JarvisLogger.e(TAG, "AudioRecord creation failed", t)
            onStatusError("Microphone capture unavailable.")
            return
        }

        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { audioRecord.release() }
            onStatusError("Could not initialize microphone for wake word.")
            return
        }

        try {
            localSpotter.reset()
            audioRecord.startRecording()
            _isRunning.value = true
            JarvisLogger.i(TAG, "Offline 'Hey Cyrus' wake-word listener active (threshold=$desiredThreshold)")

            val chunk = ShortArray(CyrusKeywordSpotter.CHUNK_SAMPLES)

            while (isActive && !paused) {
                val read = audioRecord.read(chunk, 0, chunk.size)
                if (read <= 0) {
                    delay(20)
                    continue
                }

                // Lightweight RMS (only emitted if listener needs it)
                var sumSq = 0.0
                for (i in 0 until read) {
                    val v = chunk[i] / 32768.0
                    sumSq += v * v
                }
                val rms = sqrt(sumSq / read).toFloat()
                onMicLevel((rms * 4.5f).coerceIn(0f, 1f))

                // Apply threshold update only if user actually changed it
                val targetThreshold = threshold
                if (kotlin.math.abs(targetThreshold - appliedThreshold) >= 0.04f) {
                    appliedThreshold = targetThreshold
                    localSpotter.updateThreshold(targetThreshold)
                }

                val keyword = try {
                    localSpotter.processChunk(chunk, read)
                } catch (t: Throwable) {
                    JarvisLogger.w(TAG, "sherpa-onnx inference error", t)
                    null
                }

                val now = System.currentTimeMillis()
                if (!keyword.isNullOrBlank() && now - lastTriggerMs >= COOLDOWN_MS) {
                    lastTriggerMs = now
                    _lastScore.value = 1f
                    JarvisLogger.i(TAG, "Wake word '$keyword' detected!")
                    localSpotter.reset()
                    onWakeWordDetected(1f)
                    break // Caller releases mic and switches to SpeechRecognizer
                }
            }
        } catch (_: SecurityException) {
            onStatusError("Microphone permission was revoked.")
        } catch (t: Throwable) {
            JarvisLogger.w(TAG, "Wake-word capture loop stopped", t)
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
        private const val COOLDOWN_MS = 2200L
    }
}
