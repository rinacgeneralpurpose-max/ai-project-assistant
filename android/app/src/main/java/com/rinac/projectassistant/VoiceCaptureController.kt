package com.rinac.projectassistant

/** Shared contract so VoiceCapturePanel works identically for Android Speech and Offline Whisper. */
interface VoiceCaptureController {
    val ui: VoiceCaptureUiState
    var onComplete: (String) -> Unit
    var onFailure: (String) -> Unit
    fun elapsedSeconds(): Int
    fun currentTranscript(): String
    fun finish()
    fun cancel()
    fun destroy()
}
