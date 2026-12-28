package com.rinac.projectassistant.core

import android.os.Handler
import android.os.Looper
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentifier
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import java.util.concurrent.atomic.AtomicBoolean

/**
 * All language detection and translation inference runs on the phone.
 * Hindi/English model packages may need a one-time download before offline use.
 * A translation failure is reported explicitly; original speech is never silently
 * presented as a reliable English translation.
 */
object EnglishTranscriptConverter {
    private const val TIMEOUT_MS = 15_000L
    private val mainHandler = Handler(Looper.getMainLooper())
    private var cachedDetector: LanguageIdentifier? = null
    private val cachedTranslators = mutableMapOf<String, Translator>()

    private fun detector(): LanguageIdentifier =
        cachedDetector ?: LanguageIdentification.getClient().also { cachedDetector = it }

    private fun translatorFor(source: String): Translator =
        cachedTranslators.getOrPut(source) {
            Translation.getClient(TranslatorOptions.Builder()
                .setSourceLanguage(source)
                .setTargetLanguage(TranslateLanguage.ENGLISH)
                .build())
        }

    /** Downloads the Hindi -> English ML Kit model ahead of time so dictation doesn't stall. */
    fun prewarmHindiModel(callback: (ready: Boolean, message: String) -> Unit) {
        val done = AtomicBoolean(false)
        val timeout = Runnable {
            if (done.compareAndSet(false, true)) {
                callback(false, "Offline model download timed out. Retry on a stable Wi-Fi connection.")
            }
        }
        mainHandler.postDelayed(timeout, 60_000L)
        translatorFor(TranslateLanguage.HINDI).downloadModelIfNeeded()
            .addOnSuccessListener {
                mainHandler.removeCallbacks(timeout)
                if (done.compareAndSet(false, true)) {
                    callback(true, "Offline Hindi → English translation model is ready.")
                }
            }
            .addOnFailureListener {
                mainHandler.removeCallbacks(timeout)
                if (done.compareAndSet(false, true)) {
                    callback(false, "Could not download the offline Hindi → English model. Check internet access.")
                }
            }
    }

    fun convert(input: String, callback: (translated: String?, error: String?) -> Unit) {
        val raw = input.trim()
        if (raw.isEmpty()) {
            callback(null, "No speech was recognized.")
            return
        }
        val completed = AtomicBoolean(false)
        lateinit var timeoutRunnable: Runnable
        fun finish(translated: String?, error: String?) {
            mainHandler.removeCallbacks(timeoutRunnable)
            if (completed.compareAndSet(false, true)) {
                callback(translated, error)
            }
        }
        timeoutRunnable = Runnable {
            finish(null, "Translation timed out on this device. Review original speech.")
        }
        mainHandler.postDelayed(timeoutRunnable, TIMEOUT_MS)

        // Devanagari text can skip language-ID inference completely.
        if (VoiceTranscriptHelpers.hasDevanagari(raw)) {
            translateWithProtection(raw, TranslateLanguage.HINDI, ::finish)
            return
        }
        // Romanized Hinglish should NOT be fed to ML Kit's Devanagari Hindi model.
        if (VoiceTranscriptHelpers.looksLikeRomanizedHinglish(raw)) {
            finish(null, "Romanized Hinglish detected; verify wording directly before saving.")
            return
        }

        detector().identifyLanguage(raw)
            .addOnSuccessListener { detected ->
                when (detected) {
                    "en" -> finish(raw, null)
                    "hi" -> finish(null, "Romanized Hindi detected; verify wording directly before saving.")
                    "und" -> finish(null, "Could not identify language. Please check the recognized words.")
                    else -> {
                        val source = TranslateLanguage.fromLanguageTag(detected)
                        if (source == null) {
                            finish(null, "This spoken language has no installed translation support.")
                        } else {
                            translateWithProtection(raw, source, ::finish)
                        }
                    }
                }
            }
            .addOnFailureListener {
                finish(null, "Language identification failed on this device.")
            }
    }

    private fun translateWithProtection(
        raw: String,
        source: String,
        finish: (String?, String?) -> Unit
    ) {
        val masked = VoiceTranscriptHelpers.protectDomainTokens(raw)
        val translator = translatorFor(source)
        translator.downloadModelIfNeeded()
            .addOnSuccessListener {
                translator.translate(masked.text)
                    .addOnSuccessListener { result ->
                        val restored = VoiceTranscriptHelpers.restoreDomainTokens(
                            result.trim(), masked.placeholders
                        )
                        finish(
                            restored.takeIf(String::isNotBlank),
                            if (restored.isBlank()) "Empty English translation." else null
                        )
                    }
                    .addOnFailureListener {
                        finish(null, "English translation failed. Review original speech.")
                    }
            }
            .addOnFailureListener {
                finish(null,
                    "Offline English model is unavailable. Use 'Prepare offline model' in More while on Wi-Fi.")
            }
    }
}
