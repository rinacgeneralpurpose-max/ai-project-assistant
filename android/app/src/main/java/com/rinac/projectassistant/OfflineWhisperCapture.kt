package com.rinac.projectassistant

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import com.rinac.projectassistant.core.OfflineWhisperModels
import com.rinac.projectassistant.core.VoiceTranscriptAccumulator
import com.rinac.projectassistant.core.VoiceTranscriptHelpers
import com.rinac.projectassistant.core.WhisperAudioMath
import com.rinac.projectassistant.core.WhisperModelTier
import com.rinac.projectassistant.voice.OfflineWhisperModelManager
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 100% offline, continuous speech-to-text powered by sherpa-onnx Whisper (int8) + Silero VAD.
 *
 * Key advantages over Android's SpeechRecognizer:
 * - Zero silence-restart gaps over the full 3-minute recording window.
 * - Hardware NoiseSuppressor & AcousticEchoCanceler when supported by the device.
 * - Direct Hindi/Hinglish -> English decoding in a single pass (no ML Kit step needed).
 * - Audio stays strictly in RAM and is never saved to disk or sent over any network.
 */
class OfflineWhisperCapture(context: Context) : VoiceCaptureController {
    companion object {
        const val MAX_DURATION_MS = 180_000L
        private val POISON_PILL = FloatArray(0)
    }

    private val appContext = context.applicationContext
    private val modelManager = OfflineWhisperModelManager(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val accumulator = VoiceTranscriptAccumulator()
    private val engineLock = Any()
    private val recording = AtomicBoolean(false)
    private val stopping = AtomicBoolean(false)
    private val destroyed = AtomicBoolean(false)
    private val segmentQueue = LinkedBlockingQueue<FloatArray>()

    @Volatile private var startedAt: Long = 0L
    @Volatile private var loadedKey: String? = null
    @Volatile private var recognizer: OfflineRecognizer? = null
    @Volatile private var vad: Vad? = null
    @Volatile private var projectNames: List<String> = emptyList()

    private var recordThread: Thread? = null
    private var decodeThread: Thread? = null
    private var maxTimeRunnable: Runnable? = null

    override var ui by mutableStateOf(VoiceCaptureUiState())
        private set

    override var onComplete: (String) -> Unit = {}
    override var onFailure: (String) -> Unit = {}

    override fun currentTranscript(): String = accumulator.text

    override fun elapsedSeconds(): Int =
        if (startedAt == 0L) 0 else ((SystemClock.elapsedRealtime() - startedAt) / 1000L).toInt().coerceIn(0, 180)

    private fun postUi(update: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) update()
        else mainHandler.post(update)
    }

    /** Preloads Whisper + Silero VAD in the background so recording starts instantly. */
    fun prewarm(tier: WhisperModelTier, speechLanguage: String) {
        if (destroyed.get()) return
        val paths = modelManager.modelPaths(tier) ?: return
        val taskConfig = OfflineWhisperModels.taskConfigFor(speechLanguage)
        val key = "${tier.id}:${taskConfig.language}:${taskConfig.task}"
        if (loadedKey == key && recognizer != null && vad != null) return
        Thread({
            try {
                if (!destroyed.get()) ensureEngines(key, paths, taskConfig.language, taskConfig.task)
            } catch (_: Exception) {
                // Prewarm is best-effort; explicit errors surface when starting recording.
            }
        }, "r-assist-whisper-prewarm").start()
    }

    @SuppressLint("MissingPermission")
    fun begin(
        tier: WhisperModelTier,
        speechLanguage: String,
        knownProjectNames: List<String> = emptyList()
    ): Boolean {
        if (destroyed.get() || recording.get() || stopping.get()) return false
        val paths = modelManager.modelPaths(tier)
        if (paths == null) {
            onFailure("${tier.displayName} is not downloaded yet. Download it in More → Voice preferences.")
            return false
        }
        val taskConfig = OfflineWhisperModels.taskConfigFor(speechLanguage)
        val key = "${tier.id}:${taskConfig.language}:${taskConfig.task}"
        projectNames = knownProjectNames

        accumulator.clear()
        segmentQueue.clear()
        startedAt = SystemClock.elapsedRealtime()
        recording.set(true)
        stopping.set(false)
        postUi {
            ui = VoiceCaptureUiState(
                recording = true,
                processing = loadedKey != key,
                message = if (loadedKey == key) "Listening offline • Tap Finish when done"
                else "Loading ${tier.displayName} offline…"
            )
        }

        val timeout = Runnable { if (recording.get()) finish() }
        maxTimeRunnable = timeout
        mainHandler.postDelayed(timeout, MAX_DURATION_MS)

        decodeThread = Thread({
            runDecoderLoop(key, paths, taskConfig.language, taskConfig.task)
        }, "r-assist-whisper-decode").also { it.start() }

        recordThread = Thread({
            runAudioLoop()
        }, "r-assist-whisper-audio").also { it.start() }

        return true
    }

    override fun finish() {
        if (!recording.get() || stopping.getAndSet(true)) return
        recording.set(false)
        maxTimeRunnable?.let(mainHandler::removeCallbacks)
        maxTimeRunnable = null
        postUi {
            ui = ui.copy(
                recording = false,
                processing = true,
                audioLevel = 0f,
                message = "Finishing offline transcription…"
            )
        }
    }

    override fun cancel() {
        val wasActive = recording.get() || stopping.get()
        recording.set(false)
        stopping.set(false)
        maxTimeRunnable?.let(mainHandler::removeCallbacks)
        maxTimeRunnable = null
        segmentQueue.clear()
        segmentQueue.offer(POISON_PILL)
        accumulator.clear()
        startedAt = 0L
        if (wasActive || !destroyed.get()) {
            postUi { ui = VoiceCaptureUiState() }
        }
    }

    override fun destroy() {
        destroyed.set(true)
        cancel()
        Thread({
            try {
                recordThread?.join(500L)
                decodeThread?.join(1500L)
            } catch (_: InterruptedException) {
            }
            releaseEngines()
        }, "r-assist-whisper-release").start()
    }

    private fun releaseEngines() = synchronized(engineLock) {
        try { vad?.release() } catch (_: Exception) {}
        try { recognizer?.release() } catch (_: Exception) {}
        vad = null
        recognizer = null
        loadedKey = null
    }

    private fun ensureEngines(
        key: String,
        paths: OfflineWhisperModelManager.ModelPaths,
        language: String,
        task: String
    ): Pair<OfflineRecognizer, Vad> = synchronized(engineLock) {
        val existingRec = recognizer
        val existingVad = vad
        if (existingRec != null && existingVad != null && loadedKey == key) {
            existingVad.reset()
            return existingRec to existingVad
        }
        releaseEngines()
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        val rec = OfflineRecognizer(
            config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = WhisperAudioMath.SAMPLE_RATE, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    whisper = OfflineWhisperModelConfig(
                        encoder = paths.encoder,
                        decoder = paths.decoder,
                        language = language,
                        task = task
                    ),
                    tokens = paths.tokens,
                    numThreads = threads,
                    provider = "cpu",
                    debug = false
                ),
                decodingMethod = "greedy_search"
            )
        )
        val voiceDetector = Vad(
            config = VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = paths.vad,
                    threshold = 0.5f,
                    // Allow short thinking pauses when recalling PO numbers or client names.
                    minSilenceDuration = 0.9f,
                    minSpeechDuration = 0.25f,
                    windowSize = WhisperAudioMath.VAD_WINDOW_SIZE,
                    maxSpeechDuration = 22.0f
                ),
                sampleRate = WhisperAudioMath.SAMPLE_RATE,
                numThreads = 1,
                provider = "cpu",
                debug = false
            )
        )
        recognizer = rec
        vad = voiceDetector
        loadedKey = key
        return rec to voiceDetector
    }

    @SuppressLint("MissingPermission")
    private fun runAudioLoop() {
        val sampleRate = WhisperAudioMath.SAMPLE_RATE
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            failSession("Audio recorder is unavailable on this device.")
            return
        }
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                (minBuf * 4).coerceAtLeast(sampleRate * 2)
            )
        } catch (_: Exception) {
            failSession("Could not open microphone for offline Whisper.")
            return
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            failSession("Microphone initialization failed.")
            return
        }

        val noiseSuppressor = if (NoiseSuppressor.isAvailable()) {
            try { NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true } }
            catch (_: Exception) { null }
        } else null
        val echoCanceler = if (AcousticEchoCanceler.isAvailable()) {
            try { AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true } }
            catch (_: Exception) { null }
        } else null

        val pcmBuffer = ShortArray(WhisperAudioMath.VAD_WINDOW_SIZE)
        var lastLevelUpdate = 0L

        try {
            recorder.startRecording()
            postUi {
                if (recording.get()) {
                    ui = ui.copy(
                        recording = true,
                        processing = false,
                        message = "Listening offline • Continuous recording"
                    )
                }
            }
            while (recording.get() && !destroyed.get()) {
                val read = recorder.read(pcmBuffer, 0, pcmBuffer.size)
                if (read <= 0) continue
                val floats = WhisperAudioMath.pcm16ToFloat(pcmBuffer, read)
                val now = SystemClock.elapsedRealtime()
                if (now - lastLevelUpdate >= 80L) {
                    val level = WhisperAudioMath.rmsLevel(floats)
                    lastLevelUpdate = now
                    postUi {
                        if (recording.get()) {
                            ui = ui.copy(audioLevel = level, elapsedSeconds = elapsedSeconds())
                        }
                    }
                }
                // Wait briefly until decoder has initialized the VAD instance.
                val detector = vad
                if (detector != null) {
                    detector.acceptWaveform(floats)
                    while (!detector.empty()) {
                        val segment = detector.front()
                        detector.pop()
                        if (segment.samples.isNotEmpty()) {
                            segmentQueue.offer(segment.samples)
                        }
                    }
                } else {
                    // Fallback buffer if VAD isn't ready yet: enqueue small speech chunk directly.
                    segmentQueue.offer(floats)
                }
            }
            // Flush any trailing speech segment when stopping cleanly.
            if (stopping.get()) {
                val detector = vad
                if (detector != null) {
                    detector.flush()
                    while (!detector.empty()) {
                        val segment = detector.front()
                        detector.pop()
                        if (segment.samples.isNotEmpty()) {
                            segmentQueue.offer(segment.samples)
                        }
                    }
                }
            }
        } catch (_: Exception) {
            if (recording.get()) failSession("Offline audio capture interrupted.")
        } finally {
            try { recorder.stop() } catch (_: Exception) {}
            try { noiseSuppressor?.release() } catch (_: Exception) {}
            try { echoCanceler?.release() } catch (_: Exception) {}
            try { recorder.release() } catch (_: Exception) {}
            segmentQueue.offer(POISON_PILL)
        }
    }

    private fun runDecoderLoop(
        key: String,
        paths: OfflineWhisperModelManager.ModelPaths,
        language: String,
        task: String
    ) {
        val (rec, _) = try {
            ensureEngines(key, paths, language, task)
        } catch (err: Exception) {
            failSession("Failed to load offline Whisper model: ${err.message ?: "check storage"}")
            return
        }
        postUi {
            if (recording.get()) {
                ui = ui.copy(processing = false, message = "Listening offline • Tap Finish when done")
            }
        }

        val pendingPreVad = mutableListOf<FloatArray>()
        try {
            while (!destroyed.get()) {
                val chunk = segmentQueue.poll(250L, TimeUnit.MILLISECONDS)
                if (chunk == null) {
                    if (!recording.get() && !stopping.get()) break
                    continue
                }
                if (chunk === POISON_PILL) break
                // Pre-VAD 32ms micro-chunks get buffered and decoded together if any appeared.
                if (chunk.size <= WhisperAudioMath.VAD_WINDOW_SIZE) {
                    pendingPreVad += chunk
                    continue
                }
                if (pendingPreVad.isNotEmpty()) {
                    decodeCombined(rec, pendingPreVad)
                    pendingPreVad.clear()
                }
                decodeSamples(rec, chunk)
            }
            if (pendingPreVad.isNotEmpty() && !destroyed.get()) {
                decodeCombined(rec, pendingPreVad)
                pendingPreVad.clear()
            }
        } catch (err: Exception) {
            if (stopping.get() || recording.get()) {
                failSession("Offline transcription error: ${err.message ?: "unknown"}")
                return
            }
        }

        if (stopping.getAndSet(false) && !destroyed.get()) {
            val result = accumulator.text
            startedAt = 0L
            postUi {
                ui = VoiceCaptureUiState(transcript = result)
                if (result.isBlank()) onFailure("No speech captured. Try again or type the update.")
                else onComplete(result)
            }
        }
    }

    private fun decodeCombined(rec: OfflineRecognizer, pieces: List<FloatArray>) {
        val total = pieces.sumOf { it.size }
        if (total < WhisperAudioMath.SAMPLE_RATE / 4) return
        val merged = FloatArray(total)
        var offset = 0
        for (piece in pieces) {
            piece.copyInto(merged, offset)
            offset += piece.size
        }
        WhisperAudioMath.chunkWithOverlap(merged).forEach { decodeSamples(rec, it) }
    }

    private fun decodeSamples(rec: OfflineRecognizer, samples: FloatArray) {
        if (samples.size < WhisperAudioMath.SAMPLE_RATE / 4 || destroyed.get()) return
        WhisperAudioMath.chunkWithOverlap(samples).forEach { window ->
            val stream = rec.createStream()
            val text = try {
                stream.acceptWaveform(window, WhisperAudioMath.SAMPLE_RATE)
                rec.decode(stream)
                val cleaned = WhisperAudioMath.cleanTranscript(rec.getResult(stream).text)
                VoiceTranscriptHelpers.correctDomainTerms(cleaned, projectNames)
            } finally {
                stream.release()
            }
            if (text.isNotBlank()) {
                val updated = accumulator.addFinal(text)
                postUi {
                    ui = ui.copy(
                        transcript = updated,
                        partial = "",
                        message = if (recording.get()) "Phrase transcribed offline • Keep speaking"
                        else "Finishing offline transcription…"
                    )
                }
            }
        }
    }

    private fun failSession(message: String) {
        recording.set(false)
        stopping.set(false)
        maxTimeRunnable?.let(mainHandler::removeCallbacks)
        maxTimeRunnable = null
        segmentQueue.clear()
        segmentQueue.offer(POISON_PILL)
        startedAt = 0L
        val partial = accumulator.text
        postUi {
            ui = VoiceCaptureUiState(transcript = partial, message = message)
            if (partial.isNotBlank()) onComplete(partial)
            else onFailure(message)
        }
    }
}
