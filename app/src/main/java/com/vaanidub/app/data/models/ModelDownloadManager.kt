package com.vaanidub.app.data.models

import com.vaanidub.app.domain.model.AiModelSpec
import com.vaanidub.app.domain.model.ArchiveType
import com.vaanidub.app.domain.model.ModelFileSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class ModelDownloadState(
    val modelId: String,
    val progress: Float,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val statusText: String,
    val isExtracting: Boolean = false,
    val error: String? = null
)

class ModelDownloadManager(
    private val storageManager: ModelStorageManager
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .build()

    private val _activeDownloads = MutableStateFlow<Map<String, ModelDownloadState>>(emptyMap())
    val activeDownloads: StateFlow<Map<String, ModelDownloadState>> = _activeDownloads.asStateFlow()

    private val cancelFlags = ConcurrentHashMap<String, AtomicBoolean>()

    fun cancelDownload(modelId: String) {
        cancelFlags[modelId]?.set(true)
    }

    fun clearError(modelId: String) {
        _activeDownloads.update { current ->
            val st = current[modelId]
            if (st?.error != null) current - modelId else current
        }
    }

    suspend fun downloadModel(spec: AiModelSpec): Result<Unit> = withContext(Dispatchers.IO) {
        val cancelFlag = AtomicBoolean(false)
        cancelFlags[spec.id] = cancelFlag

        val destDir = storageManager.modelDir(spec.id)
        val totalExpectedBytes = spec.files.sumOf { it.approxBytes }.coerceAtLeast(1L)
        var cumulativeDone = 0L

        try {
            updateState(
                spec.id,
                ModelDownloadState(
                    modelId = spec.id,
                    progress = 0f,
                    downloadedBytes = 0L,
                    totalBytes = totalExpectedBytes,
                    statusText = "Connecting..."
                )
            )

            for ((index, fileSpec) in spec.files.withIndex()) {
                if (cancelFlag.get()) {
                    throw IOException("Download cancelled")
                }

                val targetFile = File(destDir, fileSpec.relativePath)
                targetFile.parentFile?.mkdirs()

                val minValidBytes = if (fileSpec.approxBytes > 10_000L) {
                    (fileSpec.approxBytes * 0.80).toLong()
                } else {
                    1L
                }
                val isJson = fileSpec.relativePath.endsWith(".json", ignoreCase = true)
                val alreadyValid = spec.archiveType == ArchiveType.RAW_FILE &&
                    targetFile.exists() &&
                    targetFile.length() >= minValidBytes &&
                    (!isJson || ModelStorageManager.isValidJsonFile(targetFile))
                if (alreadyValid) {
                    cumulativeDone += targetFile.length()
                    continue
                } else if (targetFile.exists()) {
                    // Remove previously truncated or corrupt target file so we re-fetch cleanly
                    targetFile.delete()
                }

                val downloadedFileBytes = downloadSingleFileWithRetry(
                    spec = spec,
                    fileSpec = fileSpec,
                    fileIndex = index,
                    totalFiles = spec.files.size,
                    targetFile = targetFile,
                    cumulativeDone = cumulativeDone,
                    totalExpectedBytes = totalExpectedBytes,
                    cancelFlag = cancelFlag
                )
                cumulativeDone += downloadedFileBytes
            }

            if (spec.archiveType == ArchiveType.TAR_BZ2) {
                val archiveFile = File(destDir, spec.files.first().relativePath)
                updateState(
                    spec.id,
                    ModelDownloadState(
                        modelId = spec.id,
                        progress = 0.97f,
                        downloadedBytes = cumulativeDone,
                        totalBytes = cumulativeDone,
                        statusText = "Extracting neural voice archive...",
                        isExtracting = true
                    )
                )
                storageManager.extractTarBz2Safely(archiveFile, destDir) { cancelFlag.get() }
                archiveFile.delete()
            }

            if (!storageManager.isInstalled(spec)) {
                val missing = spec.files.filter { f ->
                    val lf = File(destDir, f.relativePath)
                    !lf.exists() || lf.length() == 0L
                }.joinToString { it.relativePath }
                val detail = if (missing.isNotBlank()) "missing/empty: $missing" else "verification failed"
                throw IOException("Incomplete model files ($detail). Please tap Retry.")
            }

            clearState(spec.id)
            Result.success(Unit)
        } catch (t: Throwable) {
            if (cancelFlag.get()) {
                clearState(spec.id)
            } else {
                updateState(
                    spec.id,
                    ModelDownloadState(
                        modelId = spec.id,
                        progress = 0f,
                        downloadedBytes = 0L,
                        totalBytes = totalExpectedBytes,
                        statusText = "Download failed",
                        error = t.message ?: "Download error"
                    )
                )
            }
            Result.failure(t)
        } finally {
            cancelFlags.remove(spec.id)
        }
    }

    private suspend fun downloadSingleFileWithRetry(
        spec: AiModelSpec,
        fileSpec: ModelFileSpec,
        fileIndex: Int,
        totalFiles: Int,
        targetFile: File,
        cumulativeDone: Long,
        totalExpectedBytes: Long,
        cancelFlag: AtomicBoolean
    ): Long {
        val partFile = File(targetFile.parentFile, "${targetFile.name}.part")
        var lastError: Throwable? = null

        for (attempt in 1..3) {
            if (cancelFlag.get()) throw IOException("Download cancelled")
            try {
                val existingPartBytes = if (partFile.exists()) partFile.length() else 0L
                val requestBuilder = Request.Builder().url(fileSpec.downloadUrl)
                if (existingPartBytes > 0L) {
                    requestBuilder.addHeader("Range", "bytes=$existingPartBytes-")
                }

                client.newCall(requestBuilder.build()).execute().use { response ->
                    if (response.code == 416) {
                        // Existing .part offset is >= remote size or invalid; reset and retry cleanly
                        partFile.delete()
                        throw IOException("Resetting partial range for ${fileSpec.relativePath}")
                    }
                    val isResume = response.code == 206 && existingPartBytes > 0L
                    if (!response.isSuccessful && response.code != 206) {
                        throw IOException("HTTP ${response.code} downloading ${fileSpec.relativePath}")
                    }
                    val body = response.body ?: throw IOException("Empty response body")
                    val contentLength = body.contentLength()
                    val expectedFileTotal = if (contentLength > 0L) {
                        if (isResume) existingPartBytes + contentLength else contentLength
                    } else {
                        -1L
                    }

                    if (!isResume && partFile.exists()) {
                        partFile.delete()
                    }

                    var fileBytes = if (isResume) existingPartBytes else 0L
                    val buf = ByteArray(64 * 1024)

                    FileOutputStream(partFile, isResume).use { out ->
                        body.byteStream().use { input ->
                            var lastUiEmit = 0L
                            while (true) {
                                if (cancelFlag.get()) {
                                    throw IOException("Download cancelled")
                                }
                                val read = input.read(buf)
                                if (read == -1) break
                                out.write(buf, 0, read)
                                fileBytes += read

                                val now = System.currentTimeMillis()
                                if (now - lastUiEmit >= 120L) {
                                    lastUiEmit = now
                                    val totalSoFar = cumulativeDone + fileBytes
                                    val ratio = (totalSoFar.toFloat() / totalExpectedBytes.toFloat()).coerceIn(0f, 0.96f)
                                    updateState(
                                        spec.id,
                                        ModelDownloadState(
                                            modelId = spec.id,
                                            progress = ratio,
                                            downloadedBytes = totalSoFar,
                                            totalBytes = maxOf(totalExpectedBytes, totalSoFar),
                                            statusText = "File ${fileIndex + 1}/$totalFiles: ${formatMb(totalSoFar)} / ${formatMb(totalExpectedBytes)}"
                                        )
                                    )
                                }
                            }
                            out.fd.sync()
                        }
                    }

                    if (fileBytes <= 0L) {
                        partFile.delete()
                        throw IOException("Received empty file for ${fileSpec.relativePath}")
                    }
                    if (expectedFileTotal > 0L && fileBytes < expectedFileTotal) {
                        // Keep partFile so next retry resumes via Range header
                        throw IOException(
                            "Connection dropped early on ${fileSpec.relativePath} (${formatMb(fileBytes)} / ${formatMb(expectedFileTotal)})"
                        )
                    }

                    if (targetFile.exists()) targetFile.delete()
                    if (!partFile.renameTo(targetFile)) {
                        partFile.copyTo(targetFile, overwrite = true)
                        partFile.delete()
                    }
                    return fileBytes
                }
            } catch (t: Throwable) {
                lastError = t
                if (cancelFlag.get() || attempt >= 3) break
                delay(900L * attempt)
            }
        }

        throw lastError ?: IOException("Failed to download ${fileSpec.relativePath}")
    }

    private fun updateState(modelId: String, state: ModelDownloadState) {
        _activeDownloads.update { it + (modelId to state) }
    }

    private fun clearState(modelId: String) {
        _activeDownloads.update { it - modelId }
    }

    private fun formatMb(bytes: Long): String =
        String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}
