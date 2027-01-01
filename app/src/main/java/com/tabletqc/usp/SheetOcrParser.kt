package com.tabletqc.usp

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.abs

data class OcrToken(
    val text: String,
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0
) {
    val centerY: Float get() = (top + bottom) / 2f
    val height: Int get() = (bottom - top).coerceAtLeast(1)
}

data class ParsedWeightCandidate(
    val rawValue: Double,
    val selected: Boolean,
    val note: String? = null
)

data class ParsedMetadataHints(
    val productName: String? = null,
    val batchNo: String? = null,
    val batchSize: String? = null,
    val mfgDate: String? = null,
    val expDate: String? = null,
    val targetAvgWeightMg: Double? = null,
    val friabilityW1: Double? = null,
    val friabilityW2: Double? = null,
    val dt: String? = null,
    val hardness: String? = null,
    val thickness: String? = null
)

data class SheetParseResult(
    val candidates: List<ParsedWeightCandidate>,
    val detectedUnit: String, // "mg" or "g"
    val rawText: String,
    val metadataHints: ParsedMetadataHints
)

/**
 * Offline OCR parser tailored for pharmaceutical tablet weight log sheets / tables.
 * Uses OcrEngine (bundled ML Kit Text Recognition with multi-pass contrast/rotation fallback).
 */
object SheetOcrParser {

    private val DATE_REGEX = Regex("""\b\d{1,4}[/-]\d{1,2}([/-]\d{2,4})?\b""")
    private val TIME_REGEX = Regex("""\b\d{1,2}:\d{2}(:\d{2})?\b""")
    private val PERCENT_REGEX = Regex("""[+-]?\d+(?:\.\d+)?\s*%""")
    private val NUMBER_TOKEN_REGEX = Regex("""(?<![A-Za-z0-9./-])(\d+(?:\.\d{1,5})?)(?:\s*(?:mg|gm|g))?(?![A-Za-z0-9./:-])""", RegexOption.IGNORE_CASE)

    private val IGNORE_LINE_KEYWORDS = listOf(
        "average", "avg", "mean", "total", "sum", "std", "rsd", "limit", "target", "theoretical",
        "min:", "max:", "minimum", "maximum", "batch", "mfg", "exp", "expiry",
        "manufacture", "product", "page", "date", "time", "sign", "checked",
        "verified", "reviewed", "sop", "form no", "ar no", "spec", "doc no",
        "hardness", "thickness", "disintegration", "friability", "w1", "w2",
        "initial", "final", "before", "after", "rpm", "rev", "tablet count", "sample size"
    )

    fun recognizeFromUri(
        context: Context,
        uri: Uri,
        onBitmapReady: (Bitmap?) -> Unit = {},
        onSuccess: (SheetParseResult, Bitmap?) -> Unit,
        onError: (Throwable) -> Unit
    ) {
        OcrEngine.decodeAndRecognize(
            context = context,
            uri = uri,
            scoreResult = { text ->
                val res = parseVisionText(text)
                res.candidates.count { it.selected } * 2 + BatchDocOcrParser.countBatchFields(res.metadataHints)
            },
            onBitmapReady = onBitmapReady,
            onSuccess = { visionText, bmp ->
                onSuccess(parseVisionText(visionText), bmp)
            },
            onError = onError
        )
    }

    fun recognizeFromBitmap(
        bitmap: Bitmap,
        onSuccess: (SheetParseResult) -> Unit,
        onError: (Throwable) -> Unit
    ) {
        OcrEngine.runMultiPassOnBitmap(
            bitmap = bitmap,
            scoreResult = { text ->
                val res = parseVisionText(text)
                res.candidates.count { it.selected } * 2 + BatchDocOcrParser.countBatchFields(res.metadataHints)
            },
            onSuccess = { visionText ->
                onSuccess(parseVisionText(visionText))
            },
            onError = onError
        )
    }

    private fun parseVisionText(visionText: Text): SheetParseResult {
        val tokens = mutableListOf<OcrToken>()
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                val box = line.boundingBox
                if (box != null) {
                    tokens.add(
                        OcrToken(
                            text = line.text,
                            left = box.left,
                            top = box.top,
                            right = box.right,
                            bottom = box.bottom
                        )
                    )
                } else {
                    tokens.add(OcrToken(text = line.text))
                }
            }
        }

        val reconstructedLines = reconstructRows(tokens)
        val fullText = if (reconstructedLines.isNotEmpty()) {
            reconstructedLines.joinToString("\n")
        } else {
            visionText.text
        }
        return parseFromLines(reconstructedLines, fullText)
    }

    /**
     * Groups ML Kit line boxes into visual horizontal rows so multi-column tables stay aligned.
     */
    fun reconstructRows(tokens: List<OcrToken>): List<String> {
        if (tokens.isEmpty()) return emptyList()
        val hasBoxes = tokens.any { it.bottom > it.top }
        if (!hasBoxes) return tokens.map { it.text.trim() }.filter { it.isNotBlank() }

        val sorted = tokens.sortedWith(compareBy<OcrToken> { it.centerY }.thenBy { it.left })
        val rows = mutableListOf<MutableList<OcrToken>>()

        for (tok in sorted) {
            val existing = rows.lastOrNull()
            if (existing == null) {
                rows.add(mutableListOf(tok))
            } else {
                val avgY = existing.map { it.centerY }.average()
                val avgH = existing.map { it.height }.average()
                val tolerance = (avgH * 0.65).coerceAtLeast(10.0)
                if (abs(tok.centerY - avgY) <= tolerance) {
                    existing.add(tok)
                } else {
                    rows.add(mutableListOf(tok))
                }
            }
        }

        return rows.map { row ->
            row.sortedBy { it.left }.joinToString("   ") { it.text.trim() }
        }.filter { it.isNotBlank() }
    }

    /**
     * Pure-Kotlin parser for lines of a weight log sheet/table. Easily unit-testable on JVM.
     */
    fun parseFromLines(lines: List<String>, rawTextOverride: String? = null): SheetParseResult {
        val rawText = rawTextOverride ?: lines.joinToString("\n")
        val metadata = extractMetadataHints(lines)
        val headerUnitHint = detectHeaderUnit(lines)

        val rawNumbers = mutableListOf<Pair<Double, Boolean>>() // value, hasDecimal

        for (rawLine in lines) {
            val line = normalizeLineForParsing(rawLine)
            val lower = line.lowercase()
            if (lower.isBlank()) continue

            // Skip header / summary / metadata lines that shouldn't contribute to individual weights
            if (IGNORE_LINE_KEYWORDS.any { kw -> lower.contains(kw) }) continue

            // Remove dates, times, percentages, and explicit "1." / "2)" serial markers at start of columns
            var cleaned = line
            cleaned = DATE_REGEX.replace(cleaned, " ")
            cleaned = TIME_REGEX.replace(cleaned, " ")
            cleaned = PERCENT_REGEX.replace(cleaned, " ")
            // Strip serial prefixes like "#1", "1)", "12.", "No. 3"
            cleaned = Regex("""(?:#|no\.?\s*)\d{1,3}\b""", RegexOption.IGNORE_CASE).replace(cleaned, " ")
            cleaned = Regex("""(^|\s{2,})(\d{1,2})\s*[.):]\s*(?=\d)""").replace(cleaned, "$1 ")

            // Split by wide column gaps or pipe/tab delimiters
            val matches = NUMBER_TOKEN_REGEX.findAll(cleaned).toList()
            if (matches.isEmpty()) continue

            val rowTokens = matches.map { m ->
                val numStr = m.groupValues[1]
                val v = numStr.toDoubleOrNull()
                Pair(v, numStr.contains('.'))
            }.filter { it.first != null && it.first!!.isFinite() && it.first!! > 0.0 }

            // Handle paired "SrNo Weight" pattern inside a single line (e.g., "1  502.4   11  498.9")
            val filteredRow = if (rowTokens.size >= 2) {
                rowTokens.filterIndexed { idx, (vObj, hasDec) ->
                    val v = vObj!!
                    val looksLikeSerial = !hasDec && v in 1.0..30.0 && v == v.toInt().toDouble()
                    if (!looksLikeSerial) {
                        true
                    } else {
                        // Drop integer 1..30 if the next token is a decimal OR significantly larger (> 40)
                        val next = rowTokens.getOrNull(idx + 1)
                        val prev = rowTokens.getOrNull(idx - 1)
                        val pairedWithWeight = next != null && (next.second || (next.first ?: 0.0) >= 40.0)
                        val rowHasWeight = rowTokens.any { it.second || (it.first ?: 0.0) >= 40.0 }
                        !(pairedWithWeight || (rowHasWeight && prev == null))
                    }
                }
            } else {
                rowTokens
            }

            for ((vObj, hasDec) in filteredRow) {
                val v = vObj!!
                // Skip obvious 4-digit years when no decimal
                if (!hasDec && v in 2015.0..2045.0) continue
                // Skip absurdly huge numbers (batch sizes like 100000, phone/doc numbers)
                if (v > 5000.0) continue
                rawNumbers.add(Pair(v, hasDec))
            }
        }

        // Remove isolated small integers (1..30) if the sheet clearly has real weights (decimals or >= 40)
        val hasClearWeights = rawNumbers.any { (v, hasDec) -> (hasDec && v > 0.01 && v < 3000.0) || v >= 40.0 }
        val afterSerialFilter = if (hasClearWeights) {
            rawNumbers.filterNot { (v, hasDec) -> !hasDec && v in 1.0..30.0 && v == v.toInt().toDouble() }
        } else {
            rawNumbers
        }

        val values = afterSerialFilter.map { it.first }
        val detectedUnit = headerUnitHint ?: inferUnitFromValues(values)

        // Outlier check around median so totals/sums don't auto-corrupt the average
        val median = if (values.size >= 4) {
            val s = values.sorted()
            val mid = s.size / 2
            if (s.size % 2 == 0) (s[mid - 1] + s[mid]) / 2.0 else s[mid]
        } else {
            null
        }

        val candidates = values.map { v ->
            val isOutlier = median != null && median > 0.0 && (v < median * 0.45 || v > median * 2.2)
            ParsedWeightCandidate(
                rawValue = v,
                selected = !isOutlier,
                note = if (isOutlier) "Outlier (unchecked)" else null
            )
        }

        return SheetParseResult(
            candidates = candidates,
            detectedUnit = detectedUnit,
            rawText = rawText,
            metadataHints = metadata
        )
    }

    private fun normalizeLineForParsing(input: String): String {
        var s = input
            .replace('\u00A0', ' ')
            .replace('·', '.')
            .replace('•', '.')
            .replace('|', ' ')
            .replace(';', ' ')
            .replace('\t', ' ')
        // Normalize spaces around decimal dot: "502 . 4" -> "502.4"
        s = Regex("""(\d)\s*\.\s*(\d)""").replace(s, "$1.$2")
        // Normalize decimal comma: "502,4" -> "502.4" (only 1-4 decimal digits)
        s = Regex("""(\d),(\d{1,4})\b""").replace(s, "$1.$2")
        // Fix common OCR / handwriting letter-for-digit mistakes strictly adjacent to digits
        s = Regex("""(?<=\d)[Oo](?=\d|\.)|(?<=\.)[Oo](?=\d)|(?<!\w)[Oo](?=\.\d)""").replace(s, "0")
        s = Regex("""(?<=\d)[lI](?=\d|\.)|(?<=\.)[lI](?=\d)|(?<!\w)[lI](?=\d{2,})""").replace(s, "1")
        s = Regex("""(?<=\d)[Ss](?=\d|\.)|(?<=\.)[Ss](?=\d)""").replace(s, "5")
        s = Regex("""(?<=\d)[Zz](?=\d|\.)|(?<=\.)[Zz](?=\d)""").replace(s, "2")
        s = Regex("""(?<=\d)B(?=\d|\.)|(?<=\.)B(?=\d)""").replace(s, "8")
        return s.trim()
    }

    private fun detectHeaderUnit(lines: List<String>): String? {
        val sample = lines.take(8).joinToString(" ").lowercase()
        val hasMg = Regex("""\bmg\b|\(\s*mg\s*\)|milligram""").containsMatchIn(sample)
        val hasGram = Regex("""\(\s*g\s*\)|\(\s*gm\s*\)|\bgm\b|\bgrams?\b|weight\s+in\s+g\b""").containsMatchIn(sample)
        return when {
            hasMg && !hasGram -> "mg"
            hasGram && !hasMg -> "g"
            else -> null
        }
    }

    private fun inferUnitFromValues(values: List<Double>): String {
        if (values.isEmpty()) return "mg"
        val sorted = values.sorted()
        val median = sorted[sorted.size / 2]
        return if (median < 5.0) "g" else "mg"
    }

    private fun extractMetadataHints(lines: List<String>): ParsedMetadataHints {
        return BatchDocOcrParser.parseFromLines(lines)
    }
}
