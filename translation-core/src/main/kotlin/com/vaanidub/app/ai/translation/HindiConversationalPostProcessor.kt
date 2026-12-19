package com.vaanidub.app.ai.translation

import java.text.Normalizer

/**
 * Normalizes machine-translated Hindi output into natural, conversational spoken Hindi
 * suitable for neural TTS pronunciation and natural subtitle formatting.
 */
object HindiConversationalPostProcessor {

    private fun hindiPhrase(phrase: String): Regex =
        Regex("(?<=^|\\s)${Regex.escape(phrase)}(?=$|[\\s,।.?!:;])")

    private val conversationalReplacements = listOf(
        // Remove awkward literal artifacts & stiff bureaucratic constructions
        Regex("\\s+([,।.?!:;])") to "$1",
        Regex("([।?!])([^\\s\"'\\)])") to "$1 $2",
        hindiPhrase("कृपया करके") to "कृपया",
        hindiPhrase("इस बात को ध्यान में रखते हुए कि") to "क्योंकि",
        hindiPhrase("इस तथ्य के बावजूद कि") to "भले ही",
        hindiPhrase("अतः") to "इसलिए",
        hindiPhrase("परंतु") to "लेकिन",
        hindiPhrase("किंतु") to "मगर",
        hindiPhrase("तथा") to "और",
        hindiPhrase("एवं") to "और",
        hindiPhrase("यद्यपि") to "हालांकि",
        hindiPhrase("तथापि") to "फिर भी",
        hindiPhrase("अत्यंत") to "बहुत",
        hindiPhrase("शीघ्र ही") to "जल्दी ही",
        hindiPhrase("अवश्य") to "ज़रूर",
        hindiPhrase("निश्चित रूप से") to "बिल्कुल",
        hindiPhrase("क्षमा करें") to "माफ़ कीजिए",
        hindiPhrase("धन्यवाद देता हूँ") to "शुक्रिया",
        hindiPhrase("क्या आप मुझे बता सकते हैं") to "क्या आप बता सकते हैं"
    )

    private val multiSpace = Regex("\\s+")
    private val trailingAsciiPeriodOnDevanagari = Regex("([\\u0900-\\u097F])\\.$")
    private val midAsciiPeriodAfterDevanagari = Regex("([\\u0900-\\u097F])\\.(\\s+)")

    fun refine(rawHindi: String, originalEnglish: String = ""): String {
        if (rawHindi.isBlank()) return ""
        var text = Normalizer.normalize(rawHindi, Normalizer.Form.NFKC)
            .replace("\u2581", " ")
            .replace("\uFFFD", "")
            .trim()

        text = TranslationValidator.sanitizeOutput(text)
        if (text.isBlank()) return ""

        for ((pattern, replacement) in conversationalReplacements) {
            text = text.replace(pattern, replacement)
        }

        // Use Hindi danda (।) cleanly at end of declarative sentences when Devanagari is present
        text = text
            .replace(midAsciiPeriodAfterDevanagari, "$1।$2")
            .replace(trailingAsciiPeriodOnDevanagari, "$1।")
            .replace(multiSpace, " ")
            .trim()

        // Preserve trailing question or exclamation mark if English clearly asked a question
        if (originalEnglish.trim().endsWith("?") && !text.endsWith("?") && !text.endsWith("।")) {
            text = "$text?"
        }

        return text
    }

    /**
     * Prepares Hindi text for Piper espeak-ng phonemization so danda/numbers sound natural.
     */
    fun prepareForPiperTts(hindiText: String): String {
        return hindiText
            .replace("।", ".")
            .replace("॥", ".")
            .replace(multiSpace, " ")
            .trim()
    }
}
