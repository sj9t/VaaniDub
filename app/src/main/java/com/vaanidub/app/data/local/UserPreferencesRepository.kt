package com.vaanidub.app.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.vaanidub.app.data.models.ModelCatalog
import com.vaanidub.app.domain.model.BackgroundPreservationMode
import com.vaanidub.app.domain.model.UserSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "vaanidub_settings")

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val DARK_MODE = booleanPreferencesKey("dark_mode")
        val LOW_RAM_MODE = booleanPreferencesKey("low_ram_mode")
        val USE_NNAPI = booleanPreferencesKey("use_nnapi")
        val THERMAL_GUARD = booleanPreferencesKey("thermal_guard")
        val ASR_MODEL = stringPreferencesKey("asr_model")
        val TRANSLATOR_MODEL = stringPreferencesKey("translator_model")
        val VOICE_MODEL = stringPreferencesKey("voice_model")
        val VOICE_SPEED = floatPreferencesKey("voice_speed")
        val AUTO_MATCH_DURATION = booleanPreferencesKey("auto_match_duration")
        val VOICE_VOLUME = floatPreferencesKey("voice_volume")
        val BG_VOLUME = floatPreferencesKey("bg_volume")
        val BG_MODE = stringPreferencesKey("bg_mode")
        val ENABLE_DIARIZATION = booleanPreferencesKey("enable_diarization")
    }

    val settingsFlow: Flow<UserSettings> = context.dataStore.data.map { p ->
        UserSettings(
            darkMode = p[Keys.DARK_MODE] ?: true,
            lowRamMode = p[Keys.LOW_RAM_MODE] ?: false,
            useNnapi = p[Keys.USE_NNAPI] ?: true,
            thermalGuardEnabled = p[Keys.THERMAL_GUARD] ?: true,
            selectedAsrModelId = p[Keys.ASR_MODEL] ?: ModelCatalog.MODEL_WHISPER_TINY_EN_Q8,
            selectedTranslatorModelId = p[Keys.TRANSLATOR_MODEL] ?: ModelCatalog.MODEL_OPUS_MT_EN_HI,
            defaultVoiceModelId = p[Keys.VOICE_MODEL] ?: ModelCatalog.MODEL_PIPER_ROHAN_INT8,
            defaultVoiceSpeed = p[Keys.VOICE_SPEED] ?: 1.0f,
            defaultAutoMatchDuration = p[Keys.AUTO_MATCH_DURATION] ?: true,
            defaultVoiceVolume = p[Keys.VOICE_VOLUME] ?: 1.15f,
            defaultBackgroundVolume = p[Keys.BG_VOLUME] ?: 0.25f,
            defaultBgMode = runCatching {
                BackgroundPreservationMode.valueOf(
                    p[Keys.BG_MODE] ?: BackgroundPreservationMode.GTCRN_RESIDUAL_DUCKING.name
                )
            }.getOrDefault(BackgroundPreservationMode.GTCRN_RESIDUAL_DUCKING),
            defaultEnableDiarization = p[Keys.ENABLE_DIARIZATION] ?: false
        )
    }

    suspend fun update(transform: (UserSettings) -> UserSettings) {
        context.dataStore.edit { p ->
            val current = UserSettings(
                darkMode = p[Keys.DARK_MODE] ?: true,
                lowRamMode = p[Keys.LOW_RAM_MODE] ?: false,
                useNnapi = p[Keys.USE_NNAPI] ?: true,
                thermalGuardEnabled = p[Keys.THERMAL_GUARD] ?: true,
                selectedAsrModelId = p[Keys.ASR_MODEL] ?: ModelCatalog.MODEL_WHISPER_TINY_EN_Q8,
                selectedTranslatorModelId = p[Keys.TRANSLATOR_MODEL] ?: ModelCatalog.MODEL_OPUS_MT_EN_HI,
                defaultVoiceModelId = p[Keys.VOICE_MODEL] ?: ModelCatalog.MODEL_PIPER_ROHAN_INT8,
                defaultVoiceSpeed = p[Keys.VOICE_SPEED] ?: 1.0f,
                defaultAutoMatchDuration = p[Keys.AUTO_MATCH_DURATION] ?: true,
                defaultVoiceVolume = p[Keys.VOICE_VOLUME] ?: 1.15f,
                defaultBackgroundVolume = p[Keys.BG_VOLUME] ?: 0.25f,
                defaultBgMode = runCatching {
                    BackgroundPreservationMode.valueOf(
                        p[Keys.BG_MODE] ?: BackgroundPreservationMode.GTCRN_RESIDUAL_DUCKING.name
                    )
                }.getOrDefault(BackgroundPreservationMode.GTCRN_RESIDUAL_DUCKING),
                defaultEnableDiarization = p[Keys.ENABLE_DIARIZATION] ?: false
            )
            val next = transform(current)
            p[Keys.DARK_MODE] = next.darkMode
            p[Keys.LOW_RAM_MODE] = next.lowRamMode
            p[Keys.USE_NNAPI] = next.useNnapi
            p[Keys.THERMAL_GUARD] = next.thermalGuardEnabled
            p[Keys.ASR_MODEL] = next.selectedAsrModelId
            p[Keys.TRANSLATOR_MODEL] = next.selectedTranslatorModelId
            p[Keys.VOICE_MODEL] = next.defaultVoiceModelId
            p[Keys.VOICE_SPEED] = next.defaultVoiceSpeed
            p[Keys.AUTO_MATCH_DURATION] = next.defaultAutoMatchDuration
            p[Keys.VOICE_VOLUME] = next.defaultVoiceVolume
            p[Keys.BG_VOLUME] = next.defaultBackgroundVolume
            p[Keys.BG_MODE] = next.defaultBgMode.name
            p[Keys.ENABLE_DIARIZATION] = next.defaultEnableDiarization
        }
    }
}
