package com.vaanidub.app.data.models

import com.vaanidub.app.domain.model.AiModelSpec
import com.vaanidub.app.domain.model.ArchiveType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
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
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val _activeDownloads = MutableStateFlow<Map<String, ModelDownloadState>>(emptyMap())
    val activeDownloads: StateFlow<Map<String, ModelDownloadState>> = _activeDownloads.asStateFlow()

    private val cancelFlags = ConcurrentHashMap<String, AtomicBoolean>()

    fun cancelDownload(modelId: String) {
        cancelFlags[modelId]?.set(true)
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

                if (spec.archiveType == ArchiveType.RAW_FILE && targetFile.exists() && targetFile.length() > 0L) {
                    cumulativeDone += targetFile.length()
                    continue
                }

                val partFile = File(targetFile.parentFile, "${targetFile.name}.part")
                val existingPartBytes = if (partFile.exists()) partFile.length() else 0L

                val requestBuilder = Request.Builder().url(fileSpec.downloadUrl)
                if (existingPartBytes > 0L) {
                    requestBuilder.addHeader("Range", "bytes=$existingPartBytes-")
                }

                client.newCall(requestBuilder.build()).execute().use { response ->
                    val isResume = response.code == 206 && existingPartBytes > 0L
                    if (!response.isSuccessful && response.code != 206) {
                        throw IOException("HTTP ${response.code} downloading ${fileSpec.relativePath}")
                    }
                    val body = response.body ?: throw IOException("Empty response body")
                    val contentLength = body.contentLength()
                    val fileTotal = if (contentLength > 0) {
                        if (isResume) existingPartBytes + contentLength else contentLength
                    } else {
                        fileSpec.approxBytes
                    }

                    if (!isResume && partFile.exists()) {
                        partFile.delete()
                    }

                    var fileBytes = if (isResume) existingPartBytes else 0L
                    val buf = ByteArray(64 * 1024)
                    val outStream = java.io.FileOutputStream(partFile, isResume)

                    outStream.use { out ->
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
                                            statusText = "File ${index + 1}/${spec.files.size}: ${formatMb(totalSoFar)} / ${formatMb(totalExpectedBytes)}"
                                        )
                                    )
                                }
                            }
                        }
                    }

                    if (targetFile.exists()) targetFile.delete()
                    if (!partFile.renameTo(targetFile)) {
                        partFile.copyTo(targetFile, overwrite = true)
                        partFile.delete()
                    }
                    cumulativeDone += maxOf(fileBytes, fileTotal)
                }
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
                extractTarBz2(archiveFile, destDir, cancelFlag)
                archiveFile.delete()
            }

            if (!storageManager.isInstalled(spec)) {
                throw IOException("Downloaded files did not match expected model structure")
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
                        statusText = "Failed",
                        error = t.message ?: "Download error"
                    )
                )
            }
            Result.failure(t)
        } finally {
            cancelFlags.remove(spec.id)
        }
    }

    private fun extractTarBz2(archiveFile: File, destDir: File, cancelFlag: AtomicBoolean) {
        val canonicalDest = destDir.canonicalFile
        BufferedInputStream(archiveFile.inputStream(), 64 * 1024).use { bis ->
            BZip2CompressorInputStream(bis).use { bzis ->
                TarArchiveInputStream(bzis).use { tis ->
                    var entry = tis.nextEntry
                    val buffer = ByteArray(64 * 1024)
                    while (entry != null) {
                        if (cancelFlag.get()) throw IOException("Extraction cancelled")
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

    private fun updateState(modelId: String, state: ModelDownloadState) {
        _activeDownloads.update { it + (modelId to state) }
    }

    private fun clearState(modelId: String) {
        _activeDownloads.update { it - modelId }
    }

    private fun formatMb(bytes: Long): String = String.format("%.1f MB", bytes / (1024.0 * 1024.0))
}
