package com.rinac.projectassistant.core

import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions

/**
 * All language detection and translation inference runs on the phone.
 * Hindi/English model packages may need a one-time download before offline use.
 * A translation failure is reported explicitly; original speech is never silently
 * presented as a reliable English translation.
 */
object EnglishTranscriptConverter {
    fun convert(input: String, callback: (translated: String?, error: String?) -> Unit) {
        val raw = input.trim()
        if (raw.isEmpty()) {
            callback(null, "No speech was recognized.")
            return
        }
        val detector = LanguageIdentification.getClient()
        detector.identifyLanguage(raw)
            .addOnSuccessListener { detected ->
                detector.close()
                val hasDevanagari = raw.any { it in '\u0900'..'\u097F' }
                val source = when {
                    hasDevanagari -> TranslateLanguage.HINDI
                    detected == "hi" -> TranslateLanguage.HINDI
                    detected == "en" -> TranslateLanguage.ENGLISH
                    detected == "und" -> {
                        callback(null, "Could not identify language. Please check the recognized words.")
                        return@addOnSuccessListener
                    }
                    else -> TranslateLanguage.fromLanguageTag(detected)
                }
                if (source == null) {
                    callback(null, "This spoken language has no installed translation support.")
                    return@addOnSuccessListener
                }
                if (source == TranslateLanguage.ENGLISH) {
                    callback(raw, null)
                    return@addOnSuccessListener
                }
                val translator = Translation.getClient(TranslatorOptions.Builder()
                    .setSourceLanguage(source)
                    .setTargetLanguage(TranslateLanguage.ENGLISH)
                    .build())
                translator.downloadModelIfNeeded()
                    .addOnSuccessListener {
                        translator.translate(raw)
                            .addOnSuccessListener { result ->
                                callback(result.trim().takeIf(String::isNotBlank),
                                    if (result.isBlank()) "Empty English translation." else null)
                                translator.close()
                            }
                            .addOnFailureListener {
                                callback(null, "English translation failed. Review original speech.")
                                translator.close()
                            }
                    }
                    .addOnFailureListener {
                        callback(null,
                            "Offline English model is unavailable. A one-time model download may be needed.")
                        translator.close()
                    }
            }
            .addOnFailureListener {
                detector.close()
                callback(null, "Language identification failed on this device.")
            }
    }
}
