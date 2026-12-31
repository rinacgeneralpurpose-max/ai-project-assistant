package com.rinac.projectassistant.core

/**
 * Verified catalog of multilingual quantized Whisper models + Silero VAD
 * packaged for sherpa-onnx (v1.13.8). All files download directly as plain
 * ONNX / text files over HTTPS — no tar/bz2 decompression library required.
 */
enum class WhisperModelTier(
    val id: String,
    val displayName: String,
    val summary: String,
    val approxSizeLabel: String,
    val baseUrl: String,
    val filePrefix: String,
    val encoderBytes: Long,
    val decoderBytes: Long,
    val tokensBytes: Long
) {
    TINY(
        id = "tiny",
        displayName = "Whisper Tiny",
        summary = "Faster on mid-range phones · multilingual Hindi/Hinglish → English",
        approxSizeLabel = "~99 MB",
        baseUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-tiny/resolve/main",
        filePrefix = "tiny",
        encoderBytes = 12_937_772L,
        decoderBytes = 89_855_401L,
        tokensBytes = 816_730L
    ),
    BASE(
        id = "base",
        displayName = "Whisper Base",
        summary = "Higher Hindi/Hinglish accuracy · needs more RAM & CPU",
        approxSizeLabel = "~154 MB",
        baseUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-base/resolve/main",
        filePrefix = "base",
        encoderBytes = 29_120_534L,
        decoderBytes = 130_672_026L,
        tokensBytes = 816_730L
    ),
    SMALL(
        id = "small",
        displayName = "Whisper Small",
        summary = "Best offline Hindi/Hinglish accuracy · recommended for 6 GB+ RAM",
        approxSizeLabel = "~358 MB",
        baseUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-small/resolve/main",
        filePrefix = "small",
        encoderBytes = 112_442_483L,
        decoderBytes = 262_226_114L,
        tokensBytes = 816_730L
    );

    val files: List<ModelAsset>
        get() = listOf(
            ModelAsset("$filePrefix-encoder.int8.onnx", "$baseUrl/$filePrefix-encoder.int8.onnx", encoderBytes),
            ModelAsset("$filePrefix-decoder.int8.onnx", "$baseUrl/$filePrefix-decoder.int8.onnx", decoderBytes),
            ModelAsset("$filePrefix-tokens.txt", "$baseUrl/$filePrefix-tokens.txt", tokensBytes)
        )

    val encoderFileName: String get() = "$filePrefix-encoder.int8.onnx"
    val decoderFileName: String get() = "$filePrefix-decoder.int8.onnx"
    val tokensFileName: String get() = "$filePrefix-tokens.txt"
    val totalBytes: Long get() = encoderBytes + decoderBytes + tokensBytes

    companion object {
        fun fromId(id: String?): WhisperModelTier =
            entries.firstOrNull { it.id == id } ?: TINY
    }
}

data class ModelAsset(
    val fileName: String,
    val url: String,
    val expectedBytes: Long
)

data class WhisperTaskConfig(
    val language: String,
    val task: String
)

object OfflineWhisperModels {
    const val VAD_FILE_NAME = "silero_vad.onnx"
    const val VAD_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx"
    const val VAD_EXPECTED_BYTES = 643_854L

    val vadAsset = ModelAsset(VAD_FILE_NAME, VAD_URL, VAD_EXPECTED_BYTES)

    /**
     * Maps the app's voice language selector to Whisper decoder settings:
     * - "hi-IN" (Hindi / Hinglish): auto-detect code-switching and translate directly to English.
     * - "en-IN" (English): force English transcription.
     */
    fun taskConfigFor(speechLanguage: String): WhisperTaskConfig =
        if (speechLanguage.startsWith("en", ignoreCase = true)) {
            WhisperTaskConfig(language = "en", task = "transcribe")
        } else {
            // Empty language enables Whisper auto-detection for mixed Hindi/English speech.
            WhisperTaskConfig(language = "", task = "translate")
        }
}
