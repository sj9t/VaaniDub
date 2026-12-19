package com.vaanidub.app.data.models

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.vaanidub.app.domain.model.AiModelSpec
import com.vaanidub.app.domain.model.ArchiveType
import com.vaanidub.app.domain.model.InstalledModelStatus
import java.io.File

class ModelStorageManager(private val context: Context) {

    val modelsRootDir: File
        get() = File(context.filesDir, "ai_models").apply { mkdirs() }

    fun modelDir(modelId: String): File = File(modelsRootDir, modelId).apply { mkdirs() }

    fun primaryModelFile(spec: AiModelSpec): File =
        File(modelDir(spec.id), spec.primaryRelativePath)

    fun resolveInstalledDirOrFile(modelId: String): File? {
        val spec = ModelCatalog.findById(modelId) ?: return null
        val primary = primaryModelFile(spec)
        if (!primary.exists() || primary.length() <= 0L) return null
        return if (spec.archiveType == ArchiveType.TAR_BZ2) primary.parentFile else modelDir(modelId)
    }

    fun isInstalled(spec: AiModelSpec): Boolean {
        return when (spec.archiveType) {
            ArchiveType.RAW_FILE -> spec.files.all { fileSpec ->
                val f = File(modelDir(spec.id), fileSpec.relativePath)
                f.exists() && f.length() > 0L
            }
            ArchiveType.TAR_BZ2 -> {
                val primary = primaryModelFile(spec)
                primary.exists() && primary.length() > 0L
            }
        }
    }

    fun diskSizeBytes(spec: AiModelSpec): Long {
        val dir = File(modelsRootDir, spec.id)
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun getStatus(spec: AiModelSpec): InstalledModelStatus {
        val installed = isInstalled(spec)
        return InstalledModelStatus(
            spec = spec,
            isInstalled = installed,
            diskBytes = if (installed) diskSizeBytes(spec) else 0L
        )
    }

    fun getAllStatuses(): List<InstalledModelStatus> =
        ModelCatalog.allModels.map { getStatus(it) }

    fun isCorePipelineReady(asrModelId: String, translatorModelId: String, voiceModelId: String): Boolean {
        val asr = ModelCatalog.findById(asrModelId)?.let { isInstalled(it) } == true
        val tr = ModelCatalog.findById(translatorModelId)?.let { isInstalled(it) } == true
        val tts = ModelCatalog.findById(voiceModelId)?.let { isInstalled(it) } == true
        return asr && tr && tts
    }

    fun deleteModel(modelId: String) {
        val dir = File(modelsRootDir, modelId)
        if (dir.exists()) {
            dir.deleteRecursively()
        }
    }

    fun importLocalFileForModel(modelId: String, uri: Uri): Boolean {
        val spec = ModelCatalog.findById(modelId) ?: return false
        val target = primaryModelFile(spec)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.import.tmp")
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { output -> input.copyTo(output, bufferSize = 64 * 1024) }
            } ?: return false
            if (tmp.length() <= 0L) {
                tmp.delete()
                return false
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            true
        } catch (_: Exception) {
            tmp.delete()
            false
        }
    }

    fun queryDisplayName(uri: Uri): String? {
        return context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }
}
