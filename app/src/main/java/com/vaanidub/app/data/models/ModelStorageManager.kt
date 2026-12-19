package com.vaanidub.app.data.models

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.vaanidub.app.domain.model.AiModelSpec
import com.vaanidub.app.domain.model.ArchiveType
import com.vaanidub.app.domain.model.InstalledModelStatus
import com.vaanidub.app.domain.model.ModelInstallState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File

class ModelStorageManager(private val context: Context) {

    val modelsRootDir: File
        get() = File(context.filesDir, "ai_models").apply { mkdirs() }

    fun modelDir(modelId: String): File = File(modelsRootDir, modelId).apply { mkdirs() }

    fun primaryModelFile(spec: AiModelSpec): File =
        File(modelDir(spec.id), spec.primaryRelativePath)

    fun resolveInstalledDirOrFile(modelId: String): File? {
        val spec = ModelCatalog.findById(modelId) ?: return null
        if (!isInstalled(spec)) return null
        val primary = primaryModelFile(spec)
        return if (spec.archiveType == ArchiveType.TAR_BZ2) primary.parentFile else modelDir(modelId)
    }

    fun verifyModel(spec: AiModelSpec): Pair<ModelInstallState, String?> {
        val dir = File(modelsRootDir, spec.id)
        val hasAnyFile = dir.exists() && dir.walkTopDown().any { it.isFile && it.length() > 0L }

        return when (spec.archiveType) {
            ArchiveType.RAW_FILE -> {
                if (!hasAnyFile) return ModelInstallState.NOT_DOWNLOADED to null
                for (fileSpec in spec.files) {
                    val f = File(dir, fileSpec.relativePath)
                    if (!f.exists()) {
                        return ModelInstallState.CORRUPTED to "Missing ${fileSpec.relativePath}"
                    }
                    val minExpected = if (fileSpec.approxBytes > 10_000L) {
                        (fileSpec.approxBytes * 0.80).toLong()
                    } else {
                        1L
                    }
                    if (f.length() < minExpected) {
                        return ModelInstallState.CORRUPTED to "Incomplete ${fileSpec.relativePath}"
                    }
                    if (fileSpec.relativePath.endsWith(".json", ignoreCase = true) && !isValidJsonFile(f)) {
                        return ModelInstallState.CORRUPTED to "Corrupted JSON in ${fileSpec.relativePath}"
                    }
                }
                ModelInstallState.READY to null
            }
            ArchiveType.TAR_BZ2 -> {
                if (!hasAnyFile) return ModelInstallState.NOT_DOWNLOADED to null
                val primary = primaryModelFile(spec)
                if (!primary.exists() || primary.length() <= 100_000L) {
                    return ModelInstallState.CORRUPTED to "Missing or truncated ${primary.name}"
                }
                val tokensFile = File(primary.parentFile, "tokens.txt")
                if (!tokensFile.exists() || tokensFile.length() <= 20L) {
                    return ModelInstallState.CORRUPTED to "Missing tokens.txt in voice package"
                }
                val jsonConfig = File(primary.parentFile, "${primary.name}.json")
                if (jsonConfig.exists() && !isValidJsonFile(jsonConfig)) {
                    return ModelInstallState.CORRUPTED to "Corrupted ${jsonConfig.name}"
                }
                ModelInstallState.READY to null
            }
        }
    }

    fun isInstalled(spec: AiModelSpec): Boolean =
        verifyModel(spec).first == ModelInstallState.READY

    fun diskSizeBytes(spec: AiModelSpec): Long {
        val dir = File(modelsRootDir, spec.id)
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun getStatus(spec: AiModelSpec): InstalledModelStatus {
        val (state, detail) = verifyModel(spec)
        val installed = state == ModelInstallState.READY
        val disk = diskSizeBytes(spec)
        return InstalledModelStatus(
            spec = spec,
            isInstalled = installed,
            diskBytes = if (disk > 0L) disk else 0L,
            installState = state,
            statusDetail = detail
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
        val destDir = modelDir(spec.id)
        val displayName = queryDisplayName(uri)?.lowercase().orEmpty()

        if (spec.archiveType == ArchiveType.TAR_BZ2 &&
            (displayName.endsWith(".tar.bz2") || displayName.endsWith(".tbz2"))
        ) {
            val tmpArchive = File(destDir, "import_archive.tar.bz2")
            return try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    tmpArchive.outputStream().use { output -> input.copyTo(output, bufferSize = 64 * 1024) }
                } ?: return false
                extractTarBz2Safely(tmpArchive, destDir)
                tmpArchive.delete()
                isInstalled(spec)
            } catch (_: Exception) {
                tmpArchive.delete()
                false
            }
        }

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

    fun extractTarBz2Safely(archiveFile: File, destDir: File, isCancelled: () -> Boolean = { false }) {
        val canonicalDest = destDir.canonicalFile
        BufferedInputStream(archiveFile.inputStream(), 64 * 1024).use { bis ->
            BZip2CompressorInputStream(bis).use { bzis ->
                TarArchiveInputStream(bzis).use { tis ->
                    var entry = tis.nextEntry
                    val buffer = ByteArray(64 * 1024)
                    while (entry != null) {
                        if (isCancelled()) throw java.io.IOException("Extraction cancelled")
                        val outFile = File(canonicalDest, entry.name).canonicalFile
                        if (!outFile.path.startsWith(canonicalDest.path + File.separator)) {
                            throw SecurityException("Blocked unsafe tar entry: ${entry.name}")
                        }
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            outFile.outputStream().use { out ->
                                while (true) {
                                    val n = tis.read(buffer)
                                    if (n <= 0) break
                                    out.write(buffer, 0, n)
                                }
                            }
                        }
                        entry = tis.nextEntry
                    }
                }
            }
        }
    }

    fun queryDisplayName(uri: Uri): String? {
        return context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }

    companion object {
        internal fun isValidJsonFile(file: File): Boolean {
            if (!file.exists()) return false
            if (file.length() >= 5_000_000L) return true
            return runCatching {
                Json.parseToJsonElement(file.readText()).jsonObject.isNotEmpty()
            }.getOrDefault(false)
        }
    }
}
