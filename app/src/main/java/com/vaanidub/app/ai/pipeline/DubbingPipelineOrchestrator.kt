package com.vaanidub.app.ai.pipeline

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import com.vaanidub.app.ai.asr.WhisperAsrEngine
import com.vaanidub.app.ai.audio.AudioDspUtils
import com.vaanidub.app.ai.audio.SpeechSeparationEngine
import com.vaanidub.app.ai.audio.SpeechWindow
import com.vaanidub.app.ai.audio.VadAndDiarizationEngine
import com.vaanidub.app.ai.translation.OpusMtTranslator
import com.vaanidub.app.ai.tts.PiperHindiTtsEngine
import com.vaanidub.app.data.local.DubbingRepository
import com.vaanidub.app.data.local.UserPreferencesRepository
import com.vaanidub.app.data.models.ModelCatalog
import com.vaanidub.app.data.models.ModelStorageManager
import com.vaanidub.app.domain.model.BackgroundPreservationMode
import com.vaanidub.app.domain.model.DialogueSegment
import com.vaanidub.app.domain.model.DubbingProject
import com.vaanidub.app.domain.model.MediaProbeInfo
import com.vaanidub.app.domain.model.PipelineRuntimeSnapshot
import com.vaanidub.app.domain.model.PipelineStage
import com.vaanidub.app.domain.model.SpeakerVoiceMapping
import com.vaanidub.app.domain.model.UserSettings
import com.vaanidub.app.media.FfmpegMediaProcessor
import com.vaanidub.app.media.SrtSubtitleExporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

enum class PipelineRunMode {
    FULL_AUTO,
    TRANSCRIBE_ONLY,
    TRANSLATE_AND_DUB_FROM_SEGMENTS,
    RENDER_ONLY
}

class DubbingPipelineOrchestrator(
    private val appContext: Context,
    private val repository: DubbingRepository,
    private val preferences: UserPreferencesRepository,
    private val storageManager: ModelStorageManager
) {
    private val _runtime = MutableStateFlow(PipelineRuntimeSnapshot())
    val runtime: StateFlow<PipelineRuntimeSnapshot> = _runtime.asStateFlow()

    private val pipelineMutex = Mutex()
    private val cancelRequested = AtomicBoolean(false)

    @Volatile
    private var activeWhisper: WhisperAsrEngine? = null

    fun requestCancelOrPause() {
        cancelRequested.set(true)
        activeWhisper?.abort()
    }

    @Suppress("DEPRECATION")
    fun onTrimMemory(level: Int) {
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            System.gc()
        }
    }

    suspend fun runProject(
        projectId: String,
        mode: PipelineRunMode = PipelineRunMode.FULL_AUTO
    ): Result<DubbingProject> = withContext(Dispatchers.IO) {
        if (pipelineMutex.isLocked) {
            cancelRequested.set(true)
            activeWhisper?.abort()
        }
        pipelineMutex.withLock {
            runProjectLocked(projectId, mode)
        }
    }

    private suspend fun runProjectLocked(
        projectId: String,
        mode: PipelineRunMode
    ): Result<DubbingProject> {
        cancelRequested.set(false)
        val initialProject = repository.getProject(projectId)
            ?: return Result.failure(IllegalArgumentException("Project not found: $projectId"))
        val settings = preferences.settingsFlow.first()

        val projectDir = File(appContext.filesDir, "projects/$projectId").apply { mkdirs() }
        val sourceFile = File(initialProject.sourcePath)
        if (!sourceFile.exists()) {
            val msg = "Source media file missing: ${sourceFile.name}"
            repository.updateProgress(projectId, PipelineStage.FAILED, 0f, 0f, msg, msg)
            emitSnapshot(projectId, PipelineStage.FAILED, 0f, 0f, msg, isRunning = false, error = msg)
            return Result.failure(IOException(msg))
        }

        return try {
            val probe = FfmpegMediaProcessor.probeMedia(sourceFile)
            if (!probe.hasAudio) {
                throw IOException("Selected media has no audio track to dub.")
            }

            var project = initialProject.copy(
                durationMs = if (probe.durationMs > 0L) probe.durationMs else initialProject.durationMs,
                width = probe.width,
                height = probe.height,
                fps = probe.fps,
                isAudioOnly = !probe.hasVideo,
                videoCodec = probe.videoCodec,
                errorMessage = null,
                updatedAtMs = System.currentTimeMillis()
            )
            repository.saveProject(project)
            emitSnapshot(
                projectId,
                project.stage,
                project.stageProgress,
                project.overallProgress,
                "Preparing offline dubbing pipeline...",
                isRunning = true
            )

            val wav16k = File(projectDir, "audio_16k_mono.wav")
            val wav44k = File(projectDir, "audio_44k_orig.wav")
            var existingSegments = repository.getSegments(projectId)

            // --- STAGE 1: EXTRACT AUDIO ---
            val wav16kValid = wav16k.exists() && wav16k.length() > 44L &&
                runCatching { AudioDspUtils.readWavMetadata(wav16k).totalSamplesPerChannel > 0L }.getOrDefault(false)
            val wav44kValid = project.bgPreservationMode == BackgroundPreservationMode.OFF ||
                (wav44k.exists() && wav44k.length() > 44L &&
                    runCatching { AudioDspUtils.readWavMetadata(wav44k).totalSamplesPerChannel > 0L }.getOrDefault(false))
            if (!wav16kValid || !wav44kValid) {
                checkCancelled()
                updateBoth(projectId, PipelineStage.EXTRACTING_AUDIO, 0.2f, 0.04f, "Extracting 16 kHz speech & original audio tracks...")
                if (!FfmpegMediaProcessor.extract16kMonoWav(sourceFile, wav16k)) {
                    throw IOException("FFmpeg failed to extract 16 kHz audio track.")
                }
                if (project.bgPreservationMode != BackgroundPreservationMode.OFF) {
                    FfmpegMediaProcessor.extract44kStereoWav(sourceFile, wav44k)
                }
                updateBoth(projectId, PipelineStage.EXTRACTING_AUDIO, 1f, 0.10f, "Audio extraction complete")
            }

            if (mode != PipelineRunMode.RENDER_ONLY &&
                (mode == PipelineRunMode.TRANSCRIBE_ONLY || existingSegments.none { it.englishText.isNotBlank() })
            ) {
                // --- STAGE 2: VAD SEGMENTATION ---
                checkCancelled()
                updateBoth(projectId, PipelineStage.VAD_SEGMENTATION, 0.05f, 0.12f, "Detecting English speech segments...")
                val vadSpec = ModelCatalog.findById(ModelCatalog.MODEL_SILERO_VAD)
                val sileroFile = vadSpec?.let { storageManager.primaryModelFile(it) }?.takeIf { it.exists() }

                var speechWindows = VadAndDiarizationEngine.detectSpeechSegments(
                    wav16kMonoFile = wav16k,
                    sileroVadModelFile = sileroFile,
                    lowRamMode = settings.lowRamMode,
                    isCancelled = { cancelRequested.get() },
                    onProgress = { p ->
                        emitSnapshot(projectId, PipelineStage.VAD_SEGMENTATION, p, 0.12f + p * 0.08f, "Scanning speech activity...", isRunning = true)
                    }
                )
                checkCancelled()

                // --- STAGE 3: OPTIONAL SPEAKER DIARIZATION ---
                if (project.enableDiarization) {
                    updateBoth(projectId, PipelineStage.SPEAKER_DIARIZATION, 0.05f, 0.21f, "Clustering speakers for multi-voice dubbing...")
                    val pyannoteSpec = ModelCatalog.findById(ModelCatalog.MODEL_DIARIZATION_PYANNOTE)
                    val embSpec = ModelCatalog.findById(ModelCatalog.MODEL_DIARIZATION_EMBEDDING)
                    val pyannoteFile = pyannoteSpec?.let { storageManager.primaryModelFile(it) }?.takeIf { it.exists() }
                    val embFile = embSpec?.let { storageManager.primaryModelFile(it) }?.takeIf { it.exists() }

                    speechWindows = VadAndDiarizationEngine.assignSpeakers(
                        wav16kMonoFile = wav16k,
                        windows = speechWindows,
                        pyannoteModelFile = pyannoteFile,
                        embeddingModelFile = embFile,
                        lowRamMode = settings.lowRamMode,
                        isCancelled = { cancelRequested.get() },
                        onProgress = { p ->
                            emitSnapshot(projectId, PipelineStage.SPEAKER_DIARIZATION, p, 0.21f + p * 0.07f, "Identifying speakers...", isRunning = true)
                        }
                    )
                    checkCancelled()
                }

                // --- STAGE 4: WHISPER.CPP ASR ---
                val asrSpec = ModelCatalog.findById(settings.selectedAsrModelId)
                    ?: throw IOException("No Whisper ASR model selected.")
                val asrFile = storageManager.primaryModelFile(asrSpec)
                if (!asrFile.exists()) {
                    throw IOException("Whisper model '${asrSpec.name}' is not downloaded. Open Models tab to download.")
                }

                checkThermalAndWait(projectId, settings)
                updateBoth(projectId, PipelineStage.TRANSCRIBING, 0.05f, 0.29f, "Loading ${asrSpec.name} & transcribing English speech...")

                var (detectedLang, transcripts) = WhisperAsrEngine(asrFile, settings.lowRamMode).use { engine ->
                    activeWhisper = engine
                    try {
                        val firstPass = engine.transcribeWindows(
                            wav16kMonoFile = wav16k,
                            windows = speechWindows,
                            autoDetectLanguage = project.autoDetectLanguage,
                            isCancelled = { cancelRequested.get() },
                            onWindowProgress = { done, total, msg ->
                                val frac = if (total > 0) done.toFloat() / total.toFloat() else 0f
                                emitSnapshot(projectId, PipelineStage.TRANSCRIBING, frac, 0.29f + frac * 0.19f, msg, isRunning = true)
                            }
                        )
                        // If VAD windows yielded 0 speakable transcripts, retry directly across full audio in 28s chunks
                        if (firstPass.second.none { ch -> ch.text.any { it.isLetterOrDigit() } } &&
                            !cancelRequested.get() &&
                            project.durationMs > 300L
                        ) {
                            val fullWindows = buildSequentialFullWindows(project.durationMs, chunkMs = 28_000L)
                            engine.transcribeWindows(
                                wav16kMonoFile = wav16k,
                                windows = fullWindows,
                                autoDetectLanguage = project.autoDetectLanguage,
                                isCancelled = { cancelRequested.get() },
                                onWindowProgress = { done, total, msg ->
                                    val frac = if (total > 0) done.toFloat() / total.toFloat() else 0f
                                    emitSnapshot(projectId, PipelineStage.TRANSCRIBING, frac, 0.35f + frac * 0.13f, "Fallback scan: $msg", isRunning = true)
                                }
                            )
                        } else {
                            firstPass
                        }
                    } finally {
                        activeWhisper = null
                    }
                }
                checkCancelled()

                val safeTranscripts = transcripts.filter { ch -> ch.text.any { it.isLetterOrDigit() } }
                if (safeTranscripts.isEmpty()) {
                    throw IOException(
                        "Whisper detected 0 spoken English words in this media. Verify the video has English speech or try Whisper Base in Models."
                    )
                }

                val defaultVoice = settings.defaultVoiceModelId
                val distinctSpeakers = safeTranscripts.map { it.speakerId }.distinct().sorted()
                val availableVoices = ModelCatalog.voiceModels().filter { storageManager.isInstalled(it) }.map { it.id }
                val speakerMappings = distinctSpeakers.mapIndexed { idx, spkId ->
                    val chosenVoice = availableVoices.getOrNull(idx % maxOf(1, availableVoices.size)) ?: defaultVoice
                    SpeakerVoiceMapping(
                        projectId = projectId,
                        speakerId = spkId,
                        speakerLabel = "Speaker ${spkId + 1}",
                        voiceModelId = if (idx == 0) defaultVoice else chosenVoice
                    )
                }
                repository.saveSpeakerMappings(speakerMappings)
                val voiceBySpeaker = speakerMappings.associate { it.speakerId to it.voiceModelId }

                val newSegments = safeTranscripts.mapIndexed { idx, chunk ->
                    DialogueSegment(
                        projectId = projectId,
                        segmentIndex = idx,
                        startMs = chunk.startMs,
                        endMs = chunk.endMs,
                        speakerId = chunk.speakerId,
                        englishText = chunk.text,
                        hindiText = "",
                        assignedVoiceId = voiceBySpeaker[chunk.speakerId] ?: defaultVoice,
                        isTranslated = false,
                        isSynthesized = false
                    )
                }
                repository.replaceSegments(projectId, newSegments)
                project = project.copy(detectedSourceLanguage = detectedLang)
                repository.saveProject(project)
                existingSegments = repository.getSegments(projectId)
            }

            if (mode == PipelineRunMode.TRANSCRIBE_ONLY) {
                val paused = project.copy(
                    stage = PipelineStage.PAUSED,
                    stageProgress = 1f,
                    overallProgress = 0.48f,
                    statusMessage = "Transcription ready for review"
                )
                repository.saveProject(paused)
                emitSnapshot(projectId, PipelineStage.PAUSED, 1f, 0.48f, "Transcription complete", isRunning = false, canResume = true)
                return Result.success(paused)
            }

            // --- STAGE 5: OFFLINE ENGLISH -> HINDI TRANSLATION ---
            if (mode != PipelineRunMode.RENDER_ONLY) {
                val needTranslation = segmentsRequiringTranslation(existingSegments)
                if (needTranslation.isNotEmpty()) {
                    checkCancelled()
                    val trSpec = ModelCatalog.findById(settings.selectedTranslatorModelId)
                        ?: throw IOException("Translator model not configured.")
                    val trDir = storageManager.resolveInstalledDirOrFile(trSpec.id)
                        ?: throw IOException("OPUS-MT EN→HI model is not downloaded. Open Models tab to download.")

                    checkThermalAndWait(projectId, settings)
                    updateBoth(projectId, PipelineStage.TRANSLATING, 0.02f, 0.50f, "Loading OPUS-MT EN→HI translator...")

                    OpusMtTranslator(
                        modelDir = trDir,
                        useNnapi = false,
                        lowRamMode = settings.lowRamMode
                    ).use { translator ->
                        val totalCount = needTranslation.size
                        for ((doneIdx, seg) in needTranslation.withIndex()) {
                            checkCancelled()
                            val hasSpeakableText = seg.englishText.any { it.isLetterOrDigit() }
                            val hindi = translator.translateToNaturalHindi(
                                englishText = seg.englishText,
                                numBeams = if (settings.lowRamMode) 1 else 2,
                                isCancelled = { cancelRequested.get() }
                            )
                            if (hasSpeakableText && hindi.isBlank() && !cancelRequested.get()) {
                                throw IOException(
                                    "OPUS-MT EN→HI returned blank Hindi for \"${seg.englishText.take(40)}\". Verify OPUS-MT EN→HI in Models tab."
                                )
                            }
                            val updated = seg.copy(
                                hindiText = hindi,
                                isTranslated = hindi.isNotBlank(),
                                isSynthesized = false
                            )
                            repository.saveSegment(updated)
                            val frac = (doneIdx + 1).toFloat() / totalCount.toFloat()
                            updateBoth(
                                projectId,
                                PipelineStage.TRANSLATING,
                                frac,
                                0.50f + frac * 0.18f,
                                "Translated segment ${doneIdx + 1}/$totalCount"
                            )
                        }
                    }
                    existingSegments = repository.getSegments(projectId)
                }
            }

            if (existingSegments.none { it.hindiText.isNotBlank() }) {
                throw IOException(
                    "English → Hindi translation produced no Hindi text. Please verify OPUS-MT EN→HI in the Models tab."
                )
            }

            // --- STAGE 6: PIPER HINDI NEURAL TTS (ONE VOICE AT A TIME FOR LOW RAM) ---
            val speakerMappings = repository.getSpeakerMappings(projectId)
                .associate { it.speakerId to it.voiceModelId }

            val syncedSegments = existingSegments.map { seg ->
                val mappedVoice = speakerMappings[seg.speakerId] ?: seg.assignedVoiceId.ifBlank { settings.defaultVoiceModelId }
                if (mappedVoice != seg.assignedVoiceId) {
                    seg.copy(assignedVoiceId = mappedVoice, isSynthesized = false)
                } else {
                    seg
                }
            }

            val needTts = syncedSegments.filter {
                it.hindiText.isNotBlank() &&
                    (!it.isSynthesized || it.ttsAudioPath.isNullOrBlank() || !File(it.ttsAudioPath).exists())
            }

            if (needTts.isNotEmpty()) {
                checkCancelled()
                val ttsWorkDir = File(projectDir, "tts_segments").apply { mkdirs() }
                val groupedByVoice = needTts.groupBy { it.assignedVoiceId }
                var synthesizedCount = 0
                val totalToSynth = needTts.size

                for ((voiceId, voiceSegments) in groupedByVoice) {
                    checkCancelled()
                    val voiceSpec = ModelCatalog.findById(voiceId)
                        ?: ModelCatalog.findById(settings.defaultVoiceModelId)
                        ?: throw IOException("Hindi TTS voice '$voiceId' not found in catalog.")

                    val voiceDir = storageManager.resolveInstalledDirOrFile(voiceSpec.id)
                        ?: throw IOException("Hindi voice '${voiceSpec.name}' is not downloaded. Open Models tab to download.")
                    val onnxFile = storageManager.primaryModelFile(voiceSpec)
                    val tokensFile = File(voiceDir, "tokens.txt")

                    checkThermalAndWait(projectId, settings)
                    updateBoth(projectId, PipelineStage.SYNTHESIZING_TTS, 0.05f, 0.70f, "Loading voice: ${voiceSpec.name}...")

                    PiperHindiTtsEngine(
                        context = appContext,
                        modelDir = voiceDir,
                        onnxModelFile = onnxFile,
                        tokensFile = tokensFile,
                        lowRamMode = settings.lowRamMode
                    ).use { ttsEngine ->
                        for (seg in voiceSegments) {
                            checkCancelled()
                            val segWav = File(ttsWorkDir, "seg_${seg.segmentIndex}_${voiceSpec.id}.wav")
                            val result = ttsEngine.synthesizeMatched(
                                hindiText = seg.hindiText,
                                outputWavFile = segWav,
                                targetSlotDurationMs = seg.durationMs,
                                baseSpeed = project.baseSpeed,
                                autoMatchDuration = project.autoMatchDuration
                            )
                            val updated = seg.copy(
                                assignedVoiceId = voiceSpec.id,
                                ttsAudioPath = result.wavFile.absolutePath,
                                ttsDurationMs = result.durationMs,
                                appliedSpeed = result.appliedSpeed,
                                isSynthesized = true
                            )
                            repository.saveSegment(updated)
                            synthesizedCount++
                            val frac = synthesizedCount.toFloat() / totalToSynth.toFloat()
                            updateBoth(
                                projectId,
                                PipelineStage.SYNTHESIZING_TTS,
                                frac,
                                0.70f + frac * 0.16f,
                                "Synthesized Hindi voice $synthesizedCount/$totalToSynth"
                            )
                        }
                    }
                }
                existingSegments = repository.getSegments(projectId)
            }

            val synthesizedCount = existingSegments.count {
                it.isSynthesized && !it.ttsAudioPath.isNullOrBlank() && File(it.ttsAudioPath).exists()
            }
            if (synthesizedCount == 0) {
                throw IOException("Hindi TTS failed to synthesize any audio clips.")
            }

            // --- STAGE 7: BACKGROUND SEPARATION, TIMELINE ASSEMBLY & FFMPEG RENDER ---
            checkCancelled()
            updateBoth(projectId, PipelineStage.MIXING_AND_RENDERING, 0.1f, 0.87f, "Assembling synchronized Hindi timeline ($synthesizedCount clips)...")

            val mixWorkDir = File(projectDir, "mix_tmp").apply { mkdirs() }
            val dialogueWav = File(projectDir, "dubbed_dialogue.wav")
            FfmpegMediaProcessor.assembleDialogueTimelineWav(
                segments = existingSegments,
                totalDurationMs = project.durationMs,
                workDir = mixWorkDir,
                outputTimelineWav = dialogueWav
            )
            checkCancelled()

            var backgroundTrackFile: File? = null
            if (project.bgPreservationMode == BackgroundPreservationMode.GTCRN_RESIDUAL_DUCKING) {
                val gtcrnSpec = ModelCatalog.findById(ModelCatalog.MODEL_GTCRN_DENOISER)
                val gtcrnFile = gtcrnSpec?.let { storageManager.primaryModelFile(it) }?.takeIf { it.exists() }
                val separatedWav = File(projectDir, "background_residual.wav")
                if (separatedWav.exists() && separatedWav.length() > 44L) {
                    backgroundTrackFile = separatedWav
                } else if (gtcrnFile != null) {
                    updateBoth(projectId, PipelineStage.MIXING_AND_RENDERING, 0.40f, 0.90f, "Separating background music & SFX (GTCRN)...")
                    val sepOk = SpeechSeparationEngine.extractBackgroundResidualWav(
                        input16kMonoWav = wav16k,
                        outputBackgroundWav = separatedWav,
                        gtcrnModelFile = gtcrnFile,
                        lowRamMode = settings.lowRamMode,
                        isCancelled = { cancelRequested.get() },
                        onProgress = { p ->
                            emitSnapshot(projectId, PipelineStage.MIXING_AND_RENDERING, 0.40f + p * 0.25f, 0.90f + p * 0.03f, "Isolating background music...", isRunning = true)
                        }
                    )
                    if (sepOk && separatedWav.exists() && separatedWav.length() > 44L) {
                        backgroundTrackFile = separatedWav
                    } else {
                        separatedWav.delete()
                    }
                }
            }
            if (backgroundTrackFile == null && project.bgPreservationMode != BackgroundPreservationMode.OFF) {
                backgroundTrackFile = wav44k.takeIf { it.exists() && it.length() > 44L }
            }

            checkCancelled()
            updateBoth(projectId, PipelineStage.MIXING_AND_RENDERING, 0.70f, 0.94f, "Mixing Hindi voice with ducked background...")
            val finalMixWav = File(projectDir, "final_mix_stereo.wav")
            FfmpegMediaProcessor.mixDialogueAndBackgroundWav(
                dialogue44kMonoWav = dialogueWav,
                backgroundWav = backgroundTrackFile,
                segments = existingSegments,
                bgMode = project.bgPreservationMode,
                voiceVolume = project.voiceVolume,
                backgroundVolume = project.backgroundVolume,
                outputStereo44kWav = finalMixWav
            )

            checkCancelled()
            updateBoth(projectId, PipelineStage.MIXING_AND_RENDERING, 0.85f, 0.96f, "Rendering final dubbed output & SRT subtitles...")

            val outExt = if (probe.hasVideo) "mp4" else "m4a"
            val outputMedia = File(projectDir, "${sanitizeFileName(project.title)}_hindi_dubbed.$outExt")
            val (renderOk, ffmpegLog) = FfmpegMediaProcessor.renderFinalDubbedMedia(
                sourceMediaFile = sourceFile,
                probeInfo = probe,
                finalMixStereoWav = finalMixWav,
                outputFile = outputMedia
            )
            if (!renderOk) {
                outputMedia.delete()
                throw IOException("FFmpeg export failed: ${ffmpegLog.takeLast(400)}")
            }

            val hindiSrt = File(projectDir, "${sanitizeFileName(project.title)}_hindi.srt")
            val bilingualSrt = File(projectDir, "${sanitizeFileName(project.title)}_bilingual.srt")
            SrtSubtitleExporter.writeSrtFiles(existingSegments, hindiSrt, bilingualSrt)

            mixWorkDir.deleteRecursively()

            val completed = repository.getProject(projectId)?.copy(
                stage = PipelineStage.COMPLETED,
                stageProgress = 1f,
                overallProgress = 1f,
                statusMessage = "Dubbed $synthesizedCount Hindi segment(s)",
                outputMediaPath = outputMedia.absolutePath,
                outputSrtHindiPath = hindiSrt.absolutePath,
                outputSrtBilingualPath = bilingualSrt.absolutePath,
                errorMessage = null,
                updatedAtMs = System.currentTimeMillis()
            ) ?: project
            repository.saveProject(completed)
            emitSnapshot(projectId, PipelineStage.COMPLETED, 1f, 1f, "Dubbed $synthesizedCount Hindi segment(s)!", isRunning = false, canResume = false)
            Result.success(completed)
        } catch (ce: CancellationException) {
            repository.updateProgress(projectId, PipelineStage.PAUSED, 0f, _runtime.value.overallProgress, "Paused by user")
            emitSnapshot(projectId, PipelineStage.PAUSED, 0f, _runtime.value.overallProgress, "Paused — tap Resume to continue", isRunning = false, canResume = true)
            Result.failure(ce)
        } catch (t: Throwable) {
            val msg = t.message ?: "Pipeline failed"
            repository.updateProgress(projectId, PipelineStage.FAILED, 0f, _runtime.value.overallProgress, msg, msg)
            emitSnapshot(projectId, PipelineStage.FAILED, 0f, _runtime.value.overallProgress, msg, isRunning = false, canResume = true, error = msg)
            Result.failure(t)
        }
    }

    private fun checkCancelled() {
        if (cancelRequested.get()) {
            throw CancellationException("Pipeline cancelled by user")
        }
    }

    private suspend fun checkThermalAndWait(projectId: String, settings: UserSettings) {
        if (!settings.thermalGuardEnabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        var status = pm.currentThermalStatus
        var waited = 0
        while (status >= PowerManager.THERMAL_STATUS_SEVERE && waited < 6 && !cancelRequested.get()) {
            emitSnapshot(
                projectId,
                _runtime.value.stage,
                _runtime.value.stageProgress,
                _runtime.value.overallProgress,
                "Device warm — cooling briefly before next AI stage...",
                isRunning = true
            )
            delay(5000L)
            status = pm.currentThermalStatus
            waited++
        }
    }

    private suspend fun updateBoth(
        projectId: String,
        stage: PipelineStage,
        stageProgress: Float,
        overallProgress: Float,
        message: String
    ) {
        repository.updateProgress(projectId, stage, stageProgress, overallProgress, message)
        emitSnapshot(projectId, stage, stageProgress, overallProgress, message, isRunning = true)
    }

    private fun emitSnapshot(
        projectId: String,
        stage: PipelineStage,
        stageProgress: Float,
        overallProgress: Float,
        detail: String,
        isRunning: Boolean,
        canResume: Boolean = false,
        error: String? = null
    ) {
        val (usedMb, totalMb) = readMemoryMb()
        val thermal = readThermalLabel()
        val battery = readBatteryPercent()
        _runtime.value = PipelineRuntimeSnapshot(
            activeProjectId = projectId,
            stage = stage,
            stageProgress = stageProgress.coerceIn(0f, 1f),
            overallProgress = overallProgress.coerceIn(0f, 1f),
            statusDetail = detail,
            ramUsedMb = usedMb,
            ramTotalMb = totalMb,
            thermalStatusLabel = thermal,
            batteryPercent = battery,
            isRunning = isRunning,
            canResume = canResume,
            errorMessage = error
        )
    }

    private fun readMemoryMb(): Pair<Int, Int> {
        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return 0 to 0
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        val totalMb = (info.totalMem / (1024L * 1024L)).toInt()
        val availMb = (info.availMem / (1024L * 1024L)).toInt()
        return (totalMb - availMb).coerceAtLeast(0) to totalMb
    }

    private fun readThermalLabel(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "Normal"
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return "Normal"
        return when (pm.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE, PowerManager.THERMAL_STATUS_LIGHT -> "Normal"
            PowerManager.THERMAL_STATUS_MODERATE -> "Warm"
            PowerManager.THERMAL_STATUS_SEVERE -> "Hot"
            else -> "Critical"
        }
    }

    private fun readBatteryPercent(): Int {
        val intent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return 100
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        return if (level >= 0 && scale > 0) ((level * 100) / scale) else 100
    }

    private fun buildSequentialFullWindows(durationMs: Long, chunkMs: Long): List<SpeechWindow> {
        val list = ArrayList<SpeechWindow>()
        var cursor = 0L
        while (cursor < durationMs) {
            val end = minOf(durationMs, cursor + chunkMs)
            if (end - cursor >= 300L) {
                list.add(SpeechWindow(cursor, end, speakerId = 0))
            }
            cursor = end
        }
        return list
    }

    private fun sanitizeFileName(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(40).ifBlank { "vaanidub_output" }

    companion object {
        internal fun segmentsRequiringTranslation(segments: List<DialogueSegment>): List<DialogueSegment> =
            segments.filter { (!it.isTranslated || it.hindiText.isBlank()) && it.englishText.isNotBlank() }
    }
}
