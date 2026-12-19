package com.vaanidub.app.domain.model

import kotlinx.serialization.Serializable

enum class PipelineStage(val order: Int, val label: String) {
    IDLE(0, "Ready"),
    EXTRACTING_AUDIO(1, "Extracting Audio"),
    VAD_SEGMENTATION(2, "Detecting Speech"),
    SPEAKER_DIARIZATION(3, "Identifying Speakers"),
    TRANSCRIBING(4, "Transcribing English"),
    TRANSLATING(5, "Translating to Hindi"),
    SYNTHESIZING_TTS(6, "Generating Hindi Voice"),
    MIXING_AND_RENDERING(7, "Synchronizing & Rendering"),
    COMPLETED(8, "Completed"),
    PAUSED(9, "Paused"),
    FAILED(10, "Failed")
}

enum class BackgroundPreservationMode(val label: String, val description: String) {
    OFF("Replace Audio", "Mute original audio completely and output clean Hindi dialogue."),
    ADAPTIVE_DUCKING("Smart Ducking", "Attenuate original English dialogue during speech while preserving music & SFX."),
    GTCRN_RESIDUAL_DUCKING("Neural Separation + Ducking", "Use GTCRN speech separator to isolate background music/SFX and heavily suppress English voice.")
}

enum class ModelCategory(val title: String) {
    ASR("Speech Recognition (Whisper.cpp)"),
    TRANSLATION("Translation (EN → HI ONNX)"),
    TTS("Hindi Voices (Piper Neural)"),
    AUDIO_AI("VAD, Separation & Diarization")
}

enum class ArchiveType {
    RAW_FILE,
    TAR_BZ2
}

@Serializable
data class ModelFileSpec(
    val relativePath: String,
    val downloadUrl: String,
    val approxBytes: Long
)

@Serializable
data class AiModelSpec(
    val id: String,
    val name: String,
    val category: ModelCategory,
    val description: String,
    val totalSizeMb: Int,
    val ramRequiredMb: Int,
    val qualityLabel: String,
    val languageLabel: String,
    val licenseName: String,
    val attribution: String,
    val archiveType: ArchiveType = ArchiveType.RAW_FILE,
    val files: List<ModelFileSpec>,
    val primaryRelativePath: String,
    val recommendedFor6Gb: Boolean = true,
    val defaultVoiceGender: String? = null
)

enum class ModelInstallState(val label: String) {
    NOT_DOWNLOADED("Not Downloaded"),
    DOWNLOADING("Downloading"),
    VERIFYING("Verifying"),
    READY("Ready"),
    CORRUPTED("Corrupted"),
    INIT_FAILED("Initialization Failed")
}

data class InstalledModelStatus(
    val spec: AiModelSpec,
    val isInstalled: Boolean,
    val diskBytes: Long,
    val isCustomImported: Boolean = false,
    val installState: ModelInstallState = if (isInstalled) ModelInstallState.READY else ModelInstallState.NOT_DOWNLOADED,
    val statusDetail: String? = null
)

@Serializable
data class MediaProbeInfo(
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val fps: Double,
    val hasVideo: Boolean,
    val hasAudio: Boolean,
    val audioSampleRate: Int,
    val audioChannels: Int,
    val videoCodec: String,
    val audioCodec: String,
    val containerFormat: String
)

data class DubbingProject(
    val id: String,
    val title: String,
    val sourceUri: String,
    val sourcePath: String,
    val sourceExtension: String,
    val isAudioOnly: Boolean,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val fps: Double,
    val videoCodec: String,
    val detectedSourceLanguage: String,
    val autoDetectLanguage: Boolean,
    val enableDiarization: Boolean,
    val bgPreservationMode: BackgroundPreservationMode,
    val voiceVolume: Float,
    val backgroundVolume: Float,
    val baseSpeed: Float,
    val autoMatchDuration: Boolean,
    val stage: PipelineStage,
    val stageProgress: Float,
    val overallProgress: Float,
    val statusMessage: String,
    val outputMediaPath: String?,
    val outputSrtHindiPath: String?,
    val outputSrtBilingualPath: String?,
    val errorMessage: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

data class DialogueSegment(
    val id: Long = 0,
    val projectId: String,
    val segmentIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val speakerId: Int,
    val englishText: String,
    val hindiText: String,
    val assignedVoiceId: String,
    val ttsAudioPath: String? = null,
    val ttsDurationMs: Long = 0L,
    val appliedSpeed: Float = 1.0f,
    val isTranslated: Boolean = false,
    val isSynthesized: Boolean = false
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(1L)
}

data class SpeakerVoiceMapping(
    val projectId: String,
    val speakerId: Int,
    val speakerLabel: String,
    val voiceModelId: String
)

data class BatchDubJob(
    val id: String,
    val projectId: String,
    val title: String,
    val status: PipelineStage,
    val progress: Float,
    val queueOrder: Int
)

data class PipelineRuntimeSnapshot(
    val activeProjectId: String? = null,
    val stage: PipelineStage = PipelineStage.IDLE,
    val stageProgress: Float = 0f,
    val overallProgress: Float = 0f,
    val statusDetail: String = "",
    val ramUsedMb: Int = 0,
    val ramTotalMb: Int = 0,
    val thermalStatusLabel: String = "Normal",
    val batteryPercent: Int = 100,
    val isRunning: Boolean = false,
    val canResume: Boolean = false,
    val errorMessage: String? = null
)

data class UserSettings(
    val darkMode: Boolean = true,
    val lowRamMode: Boolean = false,
    val useNnapi: Boolean = true,
    val thermalGuardEnabled: Boolean = true,
    val selectedAsrModelId: String = "whisper-tiny-en-q8",
    val selectedTranslatorModelId: String = "opus-mt-en-hi-onnx",
    val defaultVoiceModelId: String = "piper-hi-rohan-int8",
    val defaultVoiceSpeed: Float = 1.0f,
    val defaultAutoMatchDuration: Boolean = true,
    val defaultVoiceVolume: Float = 1.0f,
    val defaultBackgroundVolume: Float = 0.35f,
    val defaultBgMode: BackgroundPreservationMode = BackgroundPreservationMode.ADAPTIVE_DUCKING,
    val defaultEnableDiarization: Boolean = false
)
