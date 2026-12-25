package com.jarvis.wakeword

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import com.jarvis.core.JarvisLogger
import java.io.Closeable
import java.nio.FloatBuffer
import kotlin.math.min

/**
 * Pure Kotlin + ONNX Runtime implementation of the openWakeWord v0.5.1 streaming pipeline
 * using bundled offline assets:
 *  - melspectrogram.onnx (`input` [1, samples] -> `output` [time, 1, frames, 32])
 *  - embedding_model.onnx (`input_1` [1, 76, 32, 1] -> `conv2d_19` [1, 1, 1, 96])
 *  - hey_jarvis_v0.1.onnx (`x.1` [1, 16, 96] -> `53` [1, 1])
 *
 * Completely free, offline, and requires zero external services or API keys.
 */
class OpenWakeWordDetector(context: Context) : Closeable {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val melspecSession: OrtSession
    private val embeddingSession: OrtSession
    private val wakewordSession: OrtSession

    private val rawTail = FloatArray(OVERLAP_SAMPLES) // previous 480 samples (3 * 160)
    private val melBuffer = ArrayDeque<FloatArray>(MAX_MEL_FRAMES + 16)
    private val featureBuffer = ArrayDeque<FloatArray>(MAX_FEATURES + 8)

    init {
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(1)
            setInterOpNumThreads(1)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        val melBytes = context.assets.open(ASSET_MELSPEC).use { it.readBytes() }
        val embBytes = context.assets.open(ASSET_EMBEDDING).use { it.readBytes() }
        val wwBytes = context.assets.open(ASSET_HEY_JARVIS).use { it.readBytes() }

        melspecSession = env.createSession(melBytes, options)
        embeddingSession = env.createSession(embBytes, options)
        wakewordSession = env.createSession(wwBytes, options)

        resetBuffers()
        JarvisLogger.i(TAG, "openWakeWord ONNX sessions loaded successfully (offline Hey Jarvis)")
    }

    fun resetBuffers() {
        rawTail.fill(0f)
        melBuffer.clear()
        repeat(EMBEDDING_WINDOW_FRAMES) {
            melBuffer.addLast(FloatArray(MEL_BINS) { 1.0f })
        }
        featureBuffer.clear()
        repeat(CLASSIFIER_FRAMES) {
            featureBuffer.addLast(FloatArray(EMBEDDING_DIM) { 0f })
        }
    }

    /**
     * Processes exactly one 80 ms frame (1280 samples @ 16 kHz mono 16-bit PCM).
     * Returns wake-word confidence score in `[0f, 1f]`.
     */
    fun processChunk(pcm16: ShortArray): Float {
        if (pcm16.size != CHUNK_SAMPLES) {
            throw IllegalArgumentException("Expected $CHUNK_SAMPLES samples (80ms @ 16kHz), got ${pcm16.size}")
        }

        // openWakeWord expects float32 values in int16 scale [-32768f..32767f]
        val melInput = FloatArray(OVERLAP_SAMPLES + CHUNK_SAMPLES)
        System.arraycopy(rawTail, 0, melInput, 0, OVERLAP_SAMPLES)
        for (i in 0 until CHUNK_SAMPLES) {
            melInput[OVERLAP_SAMPLES + i] = pcm16[i].toFloat()
        }
        // Save last 480 samples as next chunk overlap
        System.arraycopy(melInput, CHUNK_SAMPLES, rawTail, 0, OVERLAP_SAMPLES)

        val newMelFrames = runMelspectrogram(melInput)
        for (frame in newMelFrames) {
            melBuffer.addLast(frame)
            if (melBuffer.size > MAX_MEL_FRAMES) {
                melBuffer.removeFirst()
            }
        }

        if (melBuffer.size < EMBEDDING_WINDOW_FRAMES) return 0f

        val embedding = runEmbedding()
        featureBuffer.addLast(embedding)
        if (featureBuffer.size > MAX_FEATURES) {
            featureBuffer.removeFirst()
        }

        if (featureBuffer.size < CLASSIFIER_FRAMES) return 0f
        return runClassifier()
    }

    private fun runMelspectrogram(samples: FloatArray): List<FloatArray> {
        val tensorShape = longArrayOf(1, samples.size.toLong())
        val inputName = melspecSession.inputNames.first()
        OnnxTensor.createTensor(env, FloatBuffer.wrap(samples), tensorShape).use { inputTensor ->
            melspecSession.run(mapOf(inputName to inputTensor)).use { results ->
                val outTensor = results[0] as OnnxTensor
                val flat = outTensor.floatBuffer
                val total = flat.remaining()
                val frameCount = total / MEL_BINS
                val frames = ArrayList<FloatArray>(frameCount)
                for (f in 0 until frameCount) {
                    val row = FloatArray(MEL_BINS)
                    for (m in 0 until MEL_BINS) {
                        // Upstream openWakeWord mel transform: spec / 10 + 2
                        row[m] = flat.get() / 10.0f + 2.0f
                    }
                    frames.add(row)
                }
                return frames
            }
        }
    }

    private fun runEmbedding(): FloatArray {
        val start = melBuffer.size - EMBEDDING_WINDOW_FRAMES
        val windowData = FloatArray(EMBEDDING_WINDOW_FRAMES * MEL_BINS)
        var offset = 0
        var idx = 0
        for (row in melBuffer) {
            if (idx >= start) {
                System.arraycopy(row, 0, windowData, offset, MEL_BINS)
                offset += MEL_BINS
            }
            idx++
        }

        val inputName = embeddingSession.inputNames.first()
        val shape = longArrayOf(1, EMBEDDING_WINDOW_FRAMES.toLong(), MEL_BINS.toLong(), 1)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(windowData), shape).use { inputTensor ->
            embeddingSession.run(mapOf(inputName to inputTensor)).use { results ->
                val outTensor = results[0] as OnnxTensor
                val flat = outTensor.floatBuffer
                val emb = FloatArray(EMBEDDING_DIM)
                val count = min(EMBEDDING_DIM, flat.remaining())
                flat.get(emb, 0, count)
                return emb
            }
        }
    }

    private fun runClassifier(): Float {
        val start = featureBuffer.size - CLASSIFIER_FRAMES
        val inputData = FloatArray(CLASSIFIER_FRAMES * EMBEDDING_DIM)
        var offset = 0
        var idx = 0
        for (emb in featureBuffer) {
            if (idx >= start) {
                System.arraycopy(emb, 0, inputData, offset, EMBEDDING_DIM)
                offset += EMBEDDING_DIM
            }
            idx++
        }

        val inputName = wakewordSession.inputNames.first()
        val shape = longArrayOf(1, CLASSIFIER_FRAMES.toLong(), EMBEDDING_DIM.toLong())
        OnnxTensor.createTensor(env, FloatBuffer.wrap(inputData), shape).use { inputTensor ->
            wakewordSession.run(mapOf(inputName to inputTensor)).use { results ->
                val outTensor = results[0] as OnnxTensor
                return outTensor.floatBuffer.get(0).coerceIn(0f, 1f)
            }
        }
    }

    override fun close() {
        runCatching { wakewordSession.close() }
        runCatching { embeddingSession.close() }
        runCatching { melspecSession.close() }
    }

    companion object {
        private const val TAG = "OpenWakeWord"
        const val SAMPLE_RATE = 16_000
        const val CHUNK_SAMPLES = 1280 // 80 ms
        private const val OVERLAP_SAMPLES = 480 // 3 * 160
        private const val MEL_BINS = 32
        private const val EMBEDDING_WINDOW_FRAMES = 76
        private const val EMBEDDING_DIM = 96
        private const val CLASSIFIER_FRAMES = 16
        private const val MAX_MEL_FRAMES = 970
        private const val MAX_FEATURES = 120

        private const val ASSET_MELSPEC = "openwakeword/melspectrogram.onnx"
        private const val ASSET_EMBEDDING = "openwakeword/embedding_model.onnx"
        private const val ASSET_HEY_JARVIS = "openwakeword/hey_jarvis_v0.1.onnx"
    }
}
