package com.jarvis.wakeword

import android.content.Context
import com.jarvis.core.JarvisLogger
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.Closeable

/**
 * Offline open-vocabulary keyword spotter powered by sherpa-onnx (Zipformer GigaSpeech 3.3M int8)
 * detecting "Hey Cyrus" (and phonetic variants) directly on-device with zero network or API key.
 *
 * Assets bundled under `assets/sherpa_kws/`:
 *  - encoder.int8.onnx (4.6 MB)
 *  - decoder.int8.onnx (272 KB)
 *  - joiner.int8.onnx (160 KB)
 *  - tokens.txt (4.9 KB)
 *  - keywords.txt (BPE token sequences for "Hey Cyrus")
 */
class CyrusKeywordSpotter(
    private val context: Context,
    initialThreshold: Float = 0.30f
) : Closeable {

    private val nativeLock = Any()
    private var spotter: KeywordSpotter? = null
    private var stream: OnlineStream? = null
    @Volatile
    private var closed: Boolean = false
    @Volatile
    private var currentThreshold: Float = initialThreshold.coerceIn(0.08f, 0.75f)

    init {
        synchronized(nativeLock) {
            val created = buildSpotter(currentThreshold)
            spotter = created
            stream = created.createStream()
        }
        JarvisLogger.i(TAG, "sherpa-onnx 'Hey Cyrus' KWS loaded (threshold=$currentThreshold)")
    }

    private fun buildSpotter(threshold: Float): KeywordSpotter {
        val config = KeywordSpotterConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = "$ASSET_DIR/encoder.int8.onnx",
                    decoder = "$ASSET_DIR/decoder.int8.onnx",
                    joiner = "$ASSET_DIR/joiner.int8.onnx"
                ),
                tokens = "$ASSET_DIR/tokens.txt",
                modelType = "",
                numThreads = 2,
                provider = "cpu",
                debug = false
            ),
            maxActivePaths = 4,
            keywordsFile = "$ASSET_DIR/keywords.txt",
            keywordsScore = 1.8f,
            keywordsThreshold = threshold.coerceIn(0.08f, 0.75f),
            numTrailingBlanks = 1
        )
        return KeywordSpotter(assetManager = context.assets, config = config)
    }

    fun updateThreshold(threshold: Float) {
        val clamped = threshold.coerceIn(0.08f, 0.75f)
        if (closed || kotlin.math.abs(clamped - currentThreshold) < 0.04f) return
        synchronized(nativeLock) {
            if (closed || kotlin.math.abs(clamped - currentThreshold) < 0.04f) return
            try {
                val newSpotter = buildSpotter(clamped)
                val newStream = newSpotter.createStream()
                val oldStream = stream
                val oldSpotter = spotter
                spotter = newSpotter
                stream = newStream
                currentThreshold = clamped
                runCatching { oldStream?.release() }
                runCatching { oldSpotter?.release() }
                JarvisLogger.i(TAG, "Updated 'Hey Cyrus' threshold to $clamped")
            } catch (t: Throwable) {
                JarvisLogger.w(TAG, "Could not update 'Hey Cyrus' threshold safely", t)
            }
        }
    }

    fun reset() {
        synchronized(nativeLock) {
            if (closed) return
            val s = spotter ?: return
            val st = stream ?: return
            runCatching { s.reset(st) }
        }
    }

    /**
     * Feeds 16 kHz mono PCM16 samples into the streaming sherpa-onnx spotter.
     * Returns the matched keyword (e.g., "HEY_CYRUS") when detected, or null otherwise.
     */
    fun processChunk(pcm16: ShortArray, count: Int = pcm16.size): String? {
        if (closed || count <= 0) return null
        val samples = FloatArray(count)
        for (i in 0 until count) {
            samples[i] = pcm16[i] / 32768.0f
        }

        synchronized(nativeLock) {
            if (closed) return null
            val s = spotter ?: return null
            val st = stream ?: return null
            return try {
                st.acceptWaveform(samples, SAMPLE_RATE)

                var detected: String? = null
                while (s.isReady(st)) {
                    s.decode(st)
                    val result = s.getResult(st)
                    if (result.keyword.isNotBlank()) {
                        detected = result.keyword
                        s.reset(st)
                        break
                    }
                }
                detected
            } catch (t: Throwable) {
                JarvisLogger.w(TAG, "sherpa-onnx decode failed safely", t)
                null
            }
        }
    }

    override fun close() {
        synchronized(nativeLock) {
            if (closed) return
            closed = true
            val oldStream = stream
            val oldSpotter = spotter
            stream = null
            spotter = null
            runCatching { oldStream?.release() }
            runCatching { oldSpotter?.release() }
        }
    }

    companion object {
        private const val TAG = "CyrusKWS"
        const val SAMPLE_RATE = 16_000
        const val CHUNK_SAMPLES = 1600 // 100 ms @ 16 kHz
        private const val ASSET_DIR = "sherpa_kws"
    }
}
