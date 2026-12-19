package com.vaanidub.app.ai.translation

data class TranslationValidationResult(
    val isValid: Boolean,
    val failureReason: String? = null
)

/**
 * Validates translated Hindi output so empty strings, replacement glyphs, leftover tokenizer
 * markers, or untranslated English echoes are caught immediately rather than saved silently.
 */
object TranslationValidator {

    private val SPECIAL_TOKEN_ARTIFACT = Regex("<\\s*(?:pad|unk|/?s)\\s*>", RegexOption.IGNORE_CASE)
    private val MULTI_SPACE = Regex("\\s+")

    fun sanitizeOutput(text: String): String =
        text.replace(SPECIAL_TOKEN_ARTIFACT, " ")
            .replace("\uFFFD", "")
            .replace(MULTI_SPACE, " ")
            .trim()

    fun containsDevanagari(text: String): Boolean =
        text.any { it in '\u0900'..'\u097F' }

    fun validate(sourceEnglish: String, translatedHindi: String): TranslationValidationResult {
        val src = sourceEnglish.trim()
        if (src.isEmpty()) return TranslationValidationResult(true)

        if (translatedHindi.contains('\uFFFD')) {
            return TranslationValidationResult(
                false,
                "Translated output contains invalid Unicode characters"
            )
        }

        val cleaned = sanitizeOutput(translatedHindi)
        if (cleaned.isBlank()) {
            return TranslationValidationResult(
                false,
                "Translation produced empty or whitespace-only Hindi text"
            )
        }

        val hasSpeakable = src.any { it.isLetterOrDigit() }
        if (hasSpeakable && cleaned.none { it.isLetterOrDigit() }) {
            return TranslationValidationResult(
                false,
                "Translation contains only punctuation/symbols: \"${cleaned.take(30)}\""
            )
        }

        val srcLatinLetters = src.count { it in 'A'..'Z' || it in 'a'..'z' }
        if (srcLatinLetters >= 6 && !containsDevanagari(cleaned)) {
            return TranslationValidationResult(
                false,
                "Translation returned non-Devanagari/English text (\"${cleaned.take(40)}\")"
            )
        }

        return TranslationValidationResult(true)
    }
}
