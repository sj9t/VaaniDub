package com.vaanidub.app.media

import com.vaanidub.app.domain.model.DialogueSegment
import java.io.File
import java.util.Locale

object SrtSubtitleExporter {

    fun formatHindiSrt(segments: List<DialogueSegment>): String {
        val valid = segments.sortedBy { it.startMs }.filter { it.hindiText.isNotBlank() }
        return buildString {
            valid.forEachIndexed { idx, seg ->
                append(idx + 1).append('\n')
                append(formatTimestamp(seg.startMs))
                append(" --> ")
                append(formatTimestamp(seg.endMs.coerceAtLeast(seg.startMs + 200L)))
                append('\n')
                append(seg.hindiText.trim()).append("\n\n")
            }
        }
    }

    fun formatBilingualSrt(segments: List<DialogueSegment>): String {
        val valid = segments.sortedBy { it.startMs }
            .filter { it.hindiText.isNotBlank() || it.englishText.isNotBlank() }
        return buildString {
            valid.forEachIndexed { idx, seg ->
                append(idx + 1).append('\n')
                append(formatTimestamp(seg.startMs))
                append(" --> ")
                append(formatTimestamp(seg.endMs.coerceAtLeast(seg.startMs + 200L)))
                append('\n')
                if (seg.hindiText.isNotBlank()) {
                    append(seg.hindiText.trim()).append('\n')
                }
                if (seg.englishText.isNotBlank()) {
                    append(seg.englishText.trim()).append('\n')
                }
                append('\n')
            }
        }
    }

    fun writeSrtFiles(
        segments: List<DialogueSegment>,
        hindiOutFile: File,
        bilingualOutFile: File
    ) {
        hindiOutFile.parentFile?.mkdirs()
        hindiOutFile.writeText(formatHindiSrt(segments), Charsets.UTF_8)
        bilingualOutFile.writeText(formatBilingualSrt(segments), Charsets.UTF_8)
    }

    fun formatTimestamp(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val hours = safe / 3_600_000L
        val minutes = (safe % 3_600_000L) / 60_000L
        val seconds = (safe % 60_000L) / 1_000L
        val millis = safe % 1_000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
    }
}
