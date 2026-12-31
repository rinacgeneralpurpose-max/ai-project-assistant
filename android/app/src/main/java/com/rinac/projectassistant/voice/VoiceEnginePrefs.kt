package com.rinac.projectassistant.voice

import android.content.Context
import com.rinac.projectassistant.core.WhisperModelTier

enum class VoiceEngine(val id: String, val label: String) {
    ANDROID("android", "Android Speech"),
    WHISPER("whisper", "Offline Whisper");

    companion object {
        fun fromId(id: String?): VoiceEngine =
            entries.firstOrNull { it.id == id } ?: ANDROID
    }
}

object VoiceEnginePrefs {
    private const val PREF = "rinac-local-settings"
    private const val KEY_ENGINE = "voice-engine"
    private const val KEY_TIER = "whisper-model-tier"

    fun engine(context: Context): VoiceEngine =
        VoiceEngine.fromId(
            context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_ENGINE, null)
        )

    fun setEngine(context: Context, engine: VoiceEngine) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putString(KEY_ENGINE, engine.id).apply()
    }

    fun whisperTier(context: Context): WhisperModelTier =
        WhisperModelTier.fromId(
            context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_TIER, null)
        )

    fun setWhisperTier(context: Context, tier: WhisperModelTier) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putString(KEY_TIER, tier.id).apply()
    }
}
