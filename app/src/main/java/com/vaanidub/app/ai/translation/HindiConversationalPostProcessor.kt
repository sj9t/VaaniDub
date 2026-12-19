package com.vaanidub.app.ai.translation

import java.text.Normalizer

/**
 * Normalizes machine-translated Hindi output into natural, conversational spoken Hindi
 * suitable for neural TTS pronunciation and natural subtitle formatting.
 */
object HindiConversationalPostProcessor {

    private val conversationalReplacements = listOf(
        // Remove awkward literal artifacts & stiff bureaucratic constructions
        Regex("\\s+([,।?!:;])") to "$1",
        Regex("([।?!])([^\\s\"'\\)])") to "$1 $2",
        Regex("\\bकृपया करके\\b") to "कृपया",
        Regex("\\bइस बात को ध्यान में रखते हुए कि\\b") to "क्योंकि",
        Regex("\\bइस तथ्य के बावजूद कि\\b") to "भले ही",
        Regex("\\bअतः\\b") to "इसलिए",
        Regex("\\bपरंतु\\b") to "लेकिन",
        Regex("\\bकिंतु\\b") to "मगर",
        Regex("\\bतथा\\b") to "और",
        Regex("\\bएवं\\b") to "और",
        Regex("\\bयद्यपि\\b") to "हालांकि",
        Regex("\\bतथापि\\b") to "फिर भी",
        Regex("\\bअत्यंत\\b") to "बहुत",
        Regex("\\bशीघ्र ही\\b") to "जल्दी ही",
        Regex("\\bअवश्य\\b") to "ज़रूर",
        Regex("\\bनिश्चित रूप से\\b") to "बिल्कुल",
        Regex("\\bक्षमा करें\\b") to "माफ़ कीजिए",
        Regex("\\bधन्यवाद देता हूँ\\b") to "शुक्रिया",
        Regex("\\bक्या आप मुझे बता सकते हैं\\b") to "क्या आप बता सकते हैं"
    )

    private val multiSpace = Regex("\\s+")
    private val trailingAsciiPeriodOnDevanagari = Regex("([\\u0900-\\u097F])\\.$")
    private val midAsciiPeriodAfterDevanagari = Regex("([\\u0900-\\u097F])\\.(\\s+)")

    fun refine(rawHindi: String, originalEnglish: String = ""): String {
        if (rawHindi.isBlank()) return ""
        var text = Normalizer.normalize(rawHindi, Normalizer.Form.NFKC)
            .replace("\u2581", " ")
            .trim()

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
