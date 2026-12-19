package com.vaanidub.app.ui.state

import android.app.Application
import android.content.ContentValues
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vaanidub.app.VaaniDubApp
import com.vaanidub.app.ai.pipeline.PipelineRunMode
import com.vaanidub.app.ai.translation.OpusMtTranslator
import com.vaanidub.app.ai.tts.PiperHindiTtsEngine
import com.vaanidub.app.data.models.ModelCatalog
import com.vaanidub.app.data.models.ModelDownloadState
import com.vaanidub.app.domain.model.AiModelSpec
import com.vaanidub.app.domain.model.BackgroundPreservationMode
import com.vaanidub.app.domain.model.BatchDubJob
import com.vaanidub.app.domain.model.DialogueSegment
import com.vaanidub.app.domain.model.DubbingProject
import com.vaanidub.app.domain.model.InstalledModelStatus
import com.vaanidub.app.domain.model.PipelineRuntimeSnapshot
import com.vaanidub.app.domain.model.PipelineStage
import com.vaanidub.app.domain.model.SpeakerVoiceMapping
import com.vaanidub.app.domain.model.UserSettings
import com.vaanidub.app.media.FfmpegMediaProcessor
import com.vaanidub.app.media.SrtSubtitleExporter
import com.vaanidub.app.service.DubbingForegroundService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class DubbingViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as VaaniDubApp
    private val repository = app.repository
    private val preferences = app.preferences
    private val storage = app.modelStorage
    private val downloader = app.modelDownloader
    private val orchestrator = app.orchestrator

    val settings: StateFlow<UserSettings> = preferences.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, UserSettings())

    val projects: StateFlow<List<DubbingProject>> = repository.observeProjects()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val batchQueue: StateFlow<List<BatchDubJob>> = repository.observeBatchQueue()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val runtimeSnapshot: StateFlow<PipelineRuntimeSnapshot> = orchestrator.runtime

    val activeDownloads: StateFlow<Map<String, ModelDownloadState>> = downloader.activeDownloads

    private val _modelStatuses = MutableStateFlow(storage.getAllStatuses())
    val modelStatuses: StateFlow<List<InstalledModelStatus>> = _modelStatuses.asStateFlow()

    private val _isBusyImporting = MutableStateFlow(false)
    val isBusyImporting: StateFlow<Boolean> = _isBusyImporting.asStateFlow()

    private val _isVoiceTesting = MutableStateFlow(false)
    val isVoiceTesting: StateFlow<Boolean> = _isVoiceTesting.asStateFlow()

    private val _isTestingTranslation = MutableStateFlow(false)
    val isTestingTranslation: StateFlow<Boolean> = _isTestingTranslation.asStateFlow()

    private val _translationSelfTestResult = MutableStateFlow<String?>(null)
    val translationSelfTestResult: StateFlow<String?> = _translationSelfTestResult.asStateFlow()

    private val _isStarterPackDownloading = MutableStateFlow(false)
    val isStarterPackDownloading: StateFlow<Boolean> = _isStarterPackDownloading.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    private var previewAudioPlayer: MediaPlayer? = null

    fun observeProject(projectId: String): Flow<DubbingProject?> = repository.observeProject(projectId)
    fun observeSegments(projectId: String): Flow<List<DialogueSegment>> = repository.observeSegments(projectId)
    fun observeSpeakerMappings(projectId: String): Flow<List<SpeakerVoiceMapping>> =
        repository.observeSpeakerMappings(projectId)

    fun refreshModelStatuses() {
        _modelStatuses.value = storage.getAllStatuses()
    }

    fun isCorePipelineReady(): Boolean {
        val s = settings.value
        return storage.isCorePipelineReady(
            s.selectedAsrModelId,
            s.selectedTranslatorModelId,
            s.defaultVoiceModelId
        )
    }

    fun importMediaUri(uri: Uri, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            _isBusyImporting.value = true
            val result = withContext(Dispatchers.IO) { createProjectFromUri(uri) }
            _isBusyImporting.value = false
            result.onSuccess { project ->
                onCreated(project.id)
            }.onFailure { err ->
                _events.tryEmit(err.message ?: "Failed to import media")
            }
        }
    }

    fun enqueueBatchMedia(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _isBusyImporting.value = true
            var added = 0
            val existingQueue = repository.getBatchQueue()
            var nextOrder = (existingQueue.maxOfOrNull { it.queueOrder } ?: 0) + 1
            for (uri in uris) {
                val res = withContext(Dispatchers.IO) { createProjectFromUri(uri) }
                res.onSuccess { project ->
                    repository.upsertBatchJob(
                        BatchDubJob(
                            id = UUID.randomUUID().toString(),
                            projectId = project.id,
                            title = project.title,
                            status = PipelineStage.IDLE,
                            progress = 0f,
                            queueOrder = nextOrder++
                        )
                    )
                    added++
                }
            }
            _isBusyImporting.value = false
            if (added > 0) {
                _events.tryEmit("Added $added file(s) to Batch Dubbing Queue")
            } else {
                _events.tryEmit("Could not import selected media files")
            }
        }
    }

    fun startBatchQueue() {
        if (!isCorePipelineReady()) {
            _events.tryEmit("Download Starter AI Models first in the Models tab")
            return
        }
        DubbingForegroundService.startBatch(app)
    }

    fun removeBatchJob(jobId: String) {
        viewModelScope.launch { repository.deleteBatchJob(jobId) }
    }

    fun clearBatchQueue() {
        viewModelScope.launch { repository.clearBatchQueue() }
    }

    private suspend fun createProjectFromUri(uri: Uri): Result<DubbingProject> {
        val projectId = UUID.randomUUID().toString()
        val projectDir = File(app.filesDir, "projects/$projectId")
        return runCatching {
            val displayName = storage.queryDisplayName(uri) ?: "media_${System.currentTimeMillis()}.mp4"
            val ext = displayName.substringAfterLast('.', "mp4").lowercase()
            require(ext in SUPPORTED_EXTENSIONS) {
                "Unsupported format '.$ext'. Supported: MP4, MKV, MOV, AVI, MP3, WAV, M4A"
            }

            projectDir.mkdirs()
            val destFile = File(projectDir, "source.$ext")

            app.contentResolver.openInputStream(uri)?.use { input ->
                destFile.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 128 * 1024)
                }
            } ?: error("Cannot read selected file URI")

            require(destFile.exists() && destFile.length() > 128L) {
                "Selected file is empty or unreadable."
            }

            val probe = FfmpegMediaProcessor.probeMedia(destFile)
            require(probe.hasAudio) { "Selected file contains no audio stream or is corrupted." }
            require(probe.durationMs > 0L) { "Could not read media duration — file may be corrupted." }

            val curSettings = preferences.settingsFlow.first()
            val now = System.currentTimeMillis()
            val project = DubbingProject(
                id = projectId,
                title = displayName.substringBeforeLast('.').ifBlank { "Untitled Dub" },
                sourceUri = uri.toString(),
                sourcePath = destFile.absolutePath,
                sourceExtension = ext,
                isAudioOnly = !probe.hasVideo,
                durationMs = probe.durationMs,
                width = probe.width,
                height = probe.height,
                fps = probe.fps,
                videoCodec = probe.videoCodec,
                detectedSourceLanguage = "en",
                autoDetectLanguage = true,
                enableDiarization = curSettings.defaultEnableDiarization,
                bgPreservationMode = curSettings.defaultBgMode,
                voiceVolume = curSettings.defaultVoiceVolume,
                backgroundVolume = curSettings.defaultBackgroundVolume,
                baseSpeed = curSettings.defaultVoiceSpeed,
                autoMatchDuration = curSettings.defaultAutoMatchDuration,
                stage = PipelineStage.IDLE,
                stageProgress = 0f,
                overallProgress = 0f,
                statusMessage = "Ready to dub",
                outputMediaPath = null,
                outputSrtHindiPath = null,
                outputSrtBilingualPath = null,
                errorMessage = null,
                createdAtMs = now,
                updatedAtMs = now
            )
            repository.saveProject(project)
            project
        }.onFailure {
            projectDir.deleteRecursively()
        }
    }

    fun updateProjectConfig(projectId: String, transform: (DubbingProject) -> DubbingProject) {
        viewModelScope.launch {
            val current = repository.getProject(projectId) ?: return@launch
            val updated = transform(current).copy(updatedAtMs = System.currentTimeMillis())
            repository.saveProject(updated)

            if (kotlin.math.abs(updated.baseSpeed - current.baseSpeed) >= 0.01f ||
                updated.autoMatchDuration != current.autoMatchDuration
            ) {
                val segs = repository.getSegments(projectId)
                for (seg in segs) {
                    if (seg.isSynthesized) {
                        repository.saveSegment(seg.copy(isSynthesized = false))
                    }
                }
            }
        }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            repository.deleteProject(projectId)
            withContext(Dispatchers.IO) {
                File(app.filesDir, "projects/$projectId").deleteRecursively()
            }
        }
    }

    fun updateEnglishSegment(segment: DialogueSegment, newEnglish: String) {
        viewModelScope.launch {
            repository.saveSegment(
                segment.copy(
                    englishText = newEnglish,
                    isTranslated = false,
                    isSynthesized = false
                )
            )
        }
    }

    fun updateHindiSegment(segment: DialogueSegment, newHindi: String) {
        viewModelScope.launch {
            repository.saveSegment(
                segment.copy(
                    hindiText = newHindi,
                    isTranslated = true,
                    isSynthesized = false
                )
            )
        }
    }

    fun retranslateSingleSegment(segment: DialogueSegment) {
        viewModelScope.launch {
            if (orchestrator.runtime.value.isRunning) {
                _events.tryEmit("Pause or wait for the active dubbing job before re-translating")
                return@launch
            }
            val s = settings.value
            val trDir = storage.resolveInstalledDirOrFile(s.selectedTranslatorModelId)
            if (trDir == null) {
                _events.tryEmit("OPUS-MT EN→HI model not downloaded")
                return@launch
            }
            val translated = withContext(Dispatchers.IO) {
                runCatching {
                    OpusMtTranslator(trDir, false, s.lowRamMode).use { tr ->
                        tr.translateToNaturalHindi(segment.englishText, numBeams = 2)
                    }
                }
            }.getOrElse { err ->
                _events.tryEmit("Re-translation failed: ${err.message}")
                return@launch
            }
            if (translated.isNotBlank()) {
                repository.saveSegment(
                    segment.copy(
                        hindiText = translated,
                        isTranslated = true,
                        isSynthesized = false
                    )
                )
                _events.tryEmit("Segment #${segment.segmentIndex + 1} re-translated offline")
            } else {
                _events.tryEmit("Re-translation produced empty Hindi text")
            }
        }
    }

    fun updateSpeakerVoiceMapping(projectId: String, speakerId: Int, voiceId: String) {
        viewModelScope.launch {
            val current = repository.getSpeakerMappings(projectId).toMutableList()
            val idx = current.indexOfFirst { it.speakerId == speakerId }
            if (idx >= 0) {
                current[idx] = current[idx].copy(voiceModelId = voiceId)
            } else {
                current.add(SpeakerVoiceMapping(projectId, speakerId, "Speaker ${speakerId + 1}", voiceId))
            }
            repository.saveSpeakerMappings(current)

            // Mark segments for this speaker for re-synthesis
            val segs = repository.getSegments(projectId)
            for (seg in segs) {
                if (seg.speakerId == speakerId && seg.assignedVoiceId != voiceId) {
                    repository.saveSegment(seg.copy(assignedVoiceId = voiceId, isSynthesized = false))
                }
            }
        }
    }

    fun testHindiVoiceSample(voiceId: String, speed: Float) {
        viewModelScope.launch {
            if (_isVoiceTesting.value) return@launch
            val spec = ModelCatalog.findById(voiceId) ?: return@launch
            val voiceDir = storage.resolveInstalledDirOrFile(spec.id)
            if (voiceDir == null) {
                _events.tryEmit("Download ${spec.name} first in Models tab")
                return@launch
            }
            _isVoiceTesting.value = true
            val sampleOut = File(app.cacheDir, "voice_preview_${spec.id}.wav")
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    PiperHindiTtsEngine(
                        context = app,
                        modelDir = voiceDir,
                        onnxModelFile = storage.primaryModelFile(spec),
                        tokensFile = File(voiceDir, "tokens.txt"),
                        lowRamMode = settings.value.lowRamMode
                    ).use { engine ->
                        engine.synthesizeMatched(
                            hindiText = "नमस्ते! वाणीडब में आपका स्वागत है। यह आवाज़ ऑफ़लाइन चल रही है।",
                            outputWavFile = sampleOut,
                            targetSlotDurationMs = 4500L,
                            baseSpeed = speed,
                            autoMatchDuration = false
                        )
                    }
                }
            }
            _isVoiceTesting.value = false
            res.onSuccess {
                playLocalAudioFile(sampleOut)
            }.onFailure { err ->
                _events.tryEmit("Voice test failed: ${err.message}")
            }
        }
    }

    fun runTranslationSelfTest(modelId: String) {
        viewModelScope.launch {
            if (_isTestingTranslation.value) return@launch
            val trDir = storage.resolveInstalledDirOrFile(modelId)
            if (trDir == null) {
                _translationSelfTestResult.value = "Model files incomplete or corrupted — tap Delete then Download."
                refreshModelStatuses()
                return@launch
            }
            _isTestingTranslation.value = true
            _translationSelfTestResult.value = null
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    OpusMtTranslator(
                        modelDir = trDir,
                        useNnapi = false,
                        lowRamMode = settings.value.lowRamMode
                    ).use { translator ->
                        translator.translateToNaturalHindi("Hello, how are you today?", numBeams = 1)
                    }
                }
            }
            _isTestingTranslation.value = false
            res.onSuccess { hindi ->
                val msg = if (hindi.isNotBlank()) {
                    "✓ Offline test: \"Hello, how are you today?\" → \"$hindi\""
                } else {
                    "✗ Model loaded cleanly but returned empty Hindi output."
                }
                _translationSelfTestResult.value = msg
                _events.tryEmit(msg)
            }.onFailure { err ->
                val msg = "✗ EN→HI test failed: ${err.message ?: err::class.java.simpleName}"
                _translationSelfTestResult.value = msg
                _events.tryEmit(msg)
            }
        }
    }

    fun playLocalAudioFile(file: File) {
        if (!file.exists()) return
        runCatching {
            previewAudioPlayer?.release()
            previewAudioPlayer = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                prepare()
                start()
            }
        }
    }

    fun startOrResumePipeline(projectId: String, mode: PipelineRunMode = PipelineRunMode.FULL_AUTO): Boolean {
        if (!isCorePipelineReady()) {
            _events.tryEmit("Please download Whisper, OPUS-MT, and a Hindi Voice in Models tab first")
            return false
        }
        DubbingForegroundService.startProject(app, projectId, mode)
        return true
    }

    fun cancelOrPausePipeline() {
        DubbingForegroundService.cancelActive(app)
    }

    fun downloadModel(spec: AiModelSpec) {
        viewModelScope.launch {
            downloader.clearError(spec.id)
            val res = downloader.downloadModel(spec)
            refreshModelStatuses()
            res.onSuccess {
                _events.tryEmit("${spec.name} ready offline")
            }.onFailure { err ->
                if (err.message != "Download cancelled") {
                    _events.tryEmit("Download failed: ${err.message}")
                }
            }
        }
    }

    fun downloadStarterBundle() {
        if (_isStarterPackDownloading.value) return
        viewModelScope.launch {
            _isStarterPackDownloading.value = true
            try {
                for (id in ModelCatalog.starterBundleIds()) {
                    val spec = ModelCatalog.findById(id) ?: continue
                    if (!storage.isInstalled(spec)) {
                        downloader.clearError(spec.id)
                        val res = downloader.downloadModel(spec)
                        refreshModelStatuses()
                        if (res.isFailure) {
                            _events.tryEmit("Stopped starter pack on ${spec.name}: ${res.exceptionOrNull()?.message}")
                            return@launch
                        }
                    }
                }
                _events.tryEmit("All Starter AI Models installed — 100% offline ready!")
            } finally {
                _isStarterPackDownloading.value = false
            }
        }
    }

    fun cancelModelDownload(modelId: String) {
        downloader.cancelDownload(modelId)
    }

    fun deleteModel(modelId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            storage.deleteModel(modelId)
            refreshModelStatuses()
        }
    }

    fun importLocalModel(modelId: String, uri: Uri) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { storage.importLocalFileForModel(modelId, uri) }
            refreshModelStatuses()
            _events.tryEmit(if (ok) "Model file imported offline" else "Import failed")
        }
    }

    fun exportMediaToDeviceGallery(project: DubbingProject) {
        viewModelScope.launch {
            val outPath = project.outputMediaPath
            if (outPath.isNullOrBlank() || !File(outPath).exists()) {
                _events.tryEmit("Render dubbed output first")
                return@launch
            }
            val src = File(outPath)
            val saved = withContext(Dispatchers.IO) {
                saveMediaToPublicStore(src, project.isAudioOnly)
            }
            _events.tryEmit(
                if (saved != null) "Saved to device ${if (project.isAudioOnly) "Music/VaaniDub" else "Movies/VaaniDub"}"
                else "Failed to save to MediaStore"
            )
        }
    }

    fun writeFileToUri(sourceFile: File, targetUri: Uri, label: String) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    app.contentResolver.openOutputStream(targetUri)?.use { out ->
                        sourceFile.inputStream().use { inp -> inp.copyTo(out, 64 * 1024) }
                    } ?: error("Cannot open output stream")
                }.isSuccess
            }
            _events.tryEmit(if (ok) "Exported $label successfully" else "Failed to export $label")
        }
    }

    fun exportSrtToUri(segments: List<DialogueSegment>, bilingual: Boolean, targetUri: Uri) {
        viewModelScope.launch {
            val content = if (bilingual) {
                SrtSubtitleExporter.formatBilingualSrt(segments)
            } else {
                SrtSubtitleExporter.formatHindiSrt(segments)
            }
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    app.contentResolver.openOutputStream(targetUri)?.use { out ->
                        out.write(content.toByteArray(Charsets.UTF_8))
                    } ?: error("Cannot open SRT output")
                }.isSuccess
            }
            _events.tryEmit(if (ok) "Saved SRT subtitles" else "Failed to save SRT")
        }
    }

    fun buildShareIntent(file: File, mimeType: String): Intent? {
        if (!file.exists()) return null
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun updateSettings(transform: (UserSettings) -> UserSettings) {
        viewModelScope.launch { preferences.update(transform) }
    }

    private fun saveMediaToPublicStore(src: File, isAudioOnly: Boolean): Uri? {
        val resolver = app.contentResolver
        val collection = if (isAudioOnly) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            }
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }
        }

        val mime = if (isAudioOnly) "audio/mp4" else "video/mp4"
        val relPath = if (isAudioOnly) "${Environment.DIRECTORY_MUSIC}/VaaniDub" else "${Environment.DIRECTORY_MOVIES}/VaaniDub"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, src.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }

        val uri = resolver.insert(collection, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { out ->
                src.inputStream().use { inp -> inp.copyTo(out, 128 * 1024) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            uri
        } catch (_: Exception) {
            resolver.delete(uri, null, null)
            null
        }
    }

    override fun onCleared() {
        previewAudioPlayer?.release()
        super.onCleared()
    }

    companion object {
        val SUPPORTED_EXTENSIONS = setOf("mp4", "mkv", "mov", "avi", "mp3", "wav", "m4a")
    }
}
