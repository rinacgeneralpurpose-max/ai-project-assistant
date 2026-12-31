package com.rinac.projectassistant

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.rinac.projectassistant.core.VoiceTranscriptAccumulator
import com.rinac.projectassistant.core.VoiceTranscriptHelpers

data class VoiceCaptureUiState(
    val recording: Boolean = false,
    val processing: Boolean = false,
    val transcript: String = "",
    val partial: String = "",
    val message: String = "Ready to record",
    val elapsedSeconds: Int = 0,
    val audioLevel: Float = 0f
)

/**
 * User-controlled extended dictation: up to three minutes, with an explicit Finish
 * action. SpeechRecognizer itself can end sessions on silence, so final segments are
 * appended and a fresh recognition session is started automatically while recording.
 * Android speech providers may ignore silence/partial/language hints.
 *
 * Audio is never recorded to local files or sent to the app's own backend.
 */
class ExtendedVoiceCapture(private val activity: Activity) : RecognitionListener, VoiceCaptureController {
    companion object {
        const val MAX_DURATION_MS = 180_000L
        fun isOnDeviceAvailable(activity: Activity): Boolean =
            Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(activity)
    }
    private val handler = Handler(Looper.getMainLooper())
    private val accumulator = VoiceTranscriptAccumulator()
    private var speechRecognizer: SpeechRecognizer? = null
    private var startedAt: Long = 0L
    private var enabled = false
    private var stopping = false
    private var destroyed = false
    private var restarts = 0
    private var language = "hi-IN"
    private var vocabulary = emptyList<String>()
    private var maxTimeRunnable: Runnable? = null
    private var restartRunnable: Runnable? = null
    private var stopFallback: Runnable? = null

    override var ui by mutableStateOf(VoiceCaptureUiState())
        private set
    override fun elapsedSeconds(): Int = if (startedAt == 0L) 0 else
        ((SystemClock.elapsedRealtime() - startedAt) / 1000L).toInt().coerceIn(0, 180)

    override var onComplete: (String) -> Unit = {}
    override var onFailure: (String) -> Unit = {}

    override fun currentTranscript(): String =
        listOf(accumulator.text, ui.partial).filter { it.isNotBlank() }.joinToString(" ").trim()

    private fun createRecognizer() {
        releaseRecognizer()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(activity).apply {
            setRecognitionListener(this@ExtendedVoiceCapture)
        }
    }

    fun begin(locale: String, hints: List<String>): Boolean {
        if (destroyed || enabled || stopping) return false
        if (!SpeechRecognizer.isRecognitionAvailable(activity)) {
            onFailure("No Android speech recognition service is available. Use typed input.")
            return false
        }
        return try {
            accumulator.clear()
            language = locale
            vocabulary = VoiceTranscriptHelpers.cleanBiasingVocabulary(hints)
            startedAt = SystemClock.elapsedRealtime()
            enabled = true
            stopping = false
            restarts = 0
            createRecognizer()
            ui = VoiceCaptureUiState(recording = true, message = "Listening • Speak naturally")
            val timeout = Runnable { if (enabled) finish() }
            maxTimeRunnable = timeout
            handler.postDelayed(timeout, MAX_DURATION_MS)
            startSegment()
            true
        } catch (_: Exception) {
            enabled = false
            releaseRecognizer()
            onFailure("Speech service could not start. Check microphone permission and Google speech services.")
            false
        }
    }

    private fun startSegment(recreateEngine: Boolean = false) {
        if (!enabled || stopping || destroyed) return
        if (SystemClock.elapsedRealtime() - startedAt >= MAX_DURATION_MS) {
            finish()
            return
        }
        if (recreateEngine || speechRecognizer == null) {
            try {
                createRecognizer()
            } catch (_: Exception) {
                finishWithError("Unable to restart speech service on this device.")
                return
            }
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
            // Hints only: recognizers are allowed to ignore these values.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 15000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 7500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
            if (Build.VERSION.SDK_INT >= 33) {
                putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS,
                    ArrayList(vocabulary))
            }
            if (Build.VERSION.SDK_INT >= 34) {
                putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH,
                    RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
                putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES,
                    arrayListOf("hi-IN", "en-IN"))
            }
        }
        try {
            ui = ui.copy(processing = false, partial = "",
                message = "Listening • Tap Finish when done", recording = true,
                elapsedSeconds = elapsedSeconds())
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
            finishWithError("Unable to continue recognition on this device.")
        }
    }

    private fun requestRestart(delayMs: Long = 120L, recreateEngine: Boolean = false) {
        if (!enabled || stopping || destroyed) return
        restartRunnable?.let(handler::removeCallbacks)
        restartRunnable = Runnable { startSegment(recreateEngine) }.also {
            handler.postDelayed(it, delayMs)
        }
    }

    override fun finish() {
        if (!enabled || stopping) return
        enabled = false
        stopping = true
        cancelTimeouts()
        ui = ui.copy(recording = false, processing = true, audioLevel = 0f,
            message = "Finishing transcript…")
        try { speechRecognizer?.stopListening() }
        catch (_: Exception) { deliver() }
        stopFallback = Runnable { if (stopping) deliver() }.also {
            handler.postDelayed(it, 2400L)
        }
    }

    override fun cancel() {
        enabled = false
        stopping = false
        cancelTimeouts()
        try { speechRecognizer?.cancel() } catch (_: Exception) { }
        releaseRecognizer()
        accumulator.clear()
        ui = VoiceCaptureUiState()
    }

    private fun cancelTimeouts() {
        maxTimeRunnable?.let(handler::removeCallbacks)
        restartRunnable?.let(handler::removeCallbacks)
        stopFallback?.let(handler::removeCallbacks)
        maxTimeRunnable = null
        restartRunnable = null
        stopFallback = null
    }

    private fun consume(results: Bundle?) {
        val candidates = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
        val final = VoiceTranscriptHelpers.selectBestCandidate(candidates, vocabulary)
        if (!final.isNullOrBlank()) accumulator.addFinal(final)
        else if (stopping && ui.partial.isNotBlank()) accumulator.addFinal(ui.partial)
        ui = ui.copy(transcript = accumulator.text, partial = "", elapsedSeconds = elapsedSeconds())
    }

    private fun deliver() {
        if (!stopping) return
        val result = accumulator.text
        stopping = false
        enabled = false
        cancelTimeouts()
        releaseRecognizer()
        ui = VoiceCaptureUiState(transcript = result)
        if (result.isBlank()) onFailure("No speech captured. Try again or type the update.")
        else onComplete(result)
    }

    private fun finishWithError(message: String) {
        enabled = false
        stopping = true
        ui = ui.copy(message = message, recording = false, audioLevel = 0f)
        // Always preserve any in-flight partial speech, even when earlier segments exist.
        if (ui.partial.isNotBlank()) accumulator.addFinal(ui.partial)
        if (accumulator.isEmpty) {
            stopping = false
            cancelTimeouts()
            releaseRecognizer()
            ui = VoiceCaptureUiState(message = message)
            onFailure(message)
        } else deliver()
    }

    override fun destroy() {
        destroyed = true
        enabled = false
        stopping = false
        cancelTimeouts()
        releaseRecognizer()
    }

    private fun releaseRecognizer() {
        try { speechRecognizer?.destroy() } catch (_: Exception) { }
        speechRecognizer = null
    }

    override fun onReadyForSpeech(params: Bundle?) {
        ui = ui.copy(message = "Listening • Tap Finish when done", elapsedSeconds = elapsedSeconds())
    }
    override fun onBeginningOfSpeech() {
        ui = ui.copy(message = "Speech detected • Keep talking", elapsedSeconds = elapsedSeconds())
    }
    override fun onRmsChanged(rmsdB: Float) {
        if (!enabled) return
        // Normalize typical SpeechRecognizer RMS range (-2..10 dB) into 0..1.
        val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
        ui = ui.copy(audioLevel = normalized)
    }
    override fun onBufferReceived(buffer: ByteArray?) = Unit
    override fun onEndOfSpeech() {
        ui = ui.copy(message = "Processing phrase • Mic will resume", audioLevel = 0f)
    }

    override fun onError(error: Int) {
        if (stopping) {
            if (ui.partial.isNotBlank()) accumulator.addFinal(ui.partial)
            deliver()
            return
        }
        if (!enabled) return
        if (ui.partial.isNotBlank()) {
            accumulator.addFinal(ui.partial)
            ui = ui.copy(transcript = accumulator.text, partial = "")
        } else {
            ui = ui.copy(partial = "")
        }
        when (error) {
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> requestRestart(120L)
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            SpeechRecognizer.ERROR_CLIENT -> {
                restarts++
                if (restarts <= 3) requestRestart(650L, recreateEngine = true)
                else finishWithError("Speech engine is busy. Partial speech was retained.")
            }
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_SERVER -> finishWithError(
                "Speech service or network unavailable. Partial speech was retained.")
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                finishWithError("Microphone permission was denied.")
            else -> finishWithError("Speech recognition error $error. Partial speech was retained.")
        }
    }

    override fun onResults(results: Bundle?) {
        consume(results)
        if (stopping) deliver()
        else if (enabled) {
            restarts = 0
            ui = ui.copy(message = "Phrase saved • Continuing to listen")
            requestRestart(120L)
        }
    }

    override fun onPartialResults(partialResults: Bundle?) {
        if (!enabled && !stopping) return
        val partial = partialResults
            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull(String::isNotBlank).orEmpty()
        ui = ui.copy(partial = partial)
    }

    override fun onEvent(eventType: Int, params: Bundle?) = Unit
}
