package com.tabletqc.usp

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

data class BatchDocParseResult(
    val hints: ParsedMetadataHints,
    val rawText: String,
    val detectedCount: Int
)

/**
 * Offline OCR parser tailored for pharmaceutical Indents, BMR headers, and Product/Drum/Carton Labels.
 * Reuses bundled ML Kit Text Recognition (Latin) — 100% on-device.
 */
object BatchDocOcrParser {

    private val MONTH_NAMES = "(?:JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|SEPT|OCT|NOV|DEC|JANUARY|FEBRUARY|MARCH|APRIL|JUNE|JULY|AUGUST|SEPTEMBER|OCTOBER|NOVEMBER|DECEMBER)"

    // Matches DD/MM/YYYY, DD-MM-YYYY, DD.MM.YYYY, YYYY-MM-DD, MM/YYYY, MM/YY, DEC 2026, 15-Dec-2026, DEC/26, etc.
    private val PHARMA_DATE_PATTERN =
        "(?:\\d{4}[/\\-.]\\d{1,2}[/\\-.]\\d{1,2}" +
            "|\\d{1,2}[/\\-.]\\d{1,2}[/\\-.]\\d{2,4}" +
            "|\\d{1,2}[\\s/\\-.]+$MONTH_NAMES[\\s/\\-.]+\\d{2,4}" +
            "|$MONTH_NAMES[\\s/\\-.,]+\\d{2,4}" +
            "|\\d{1,2}[/\\-.]\\d{4}" +
            "|\\d{1,2}[/\\-.]\\d{2})"

    private val PHARMA_DATE_REGEX = Regex("(?i)\\b($PHARMA_DATE_PATTERN)\\b")

    private val PRODUCT_LABEL_REGEX = Regex(
        """(?i)(?:product\s*name|name\s*of\s*(?:the\s*)?product|name\s*of\s*drug|drug\s*name|material\s*name|item\s*name|generic\s*name|brand\s*name|description|product)\s*[:=\-]\s*(.+)"""
    )
    private val PRODUCT_HEADER_ONLY_REGEX = Regex(
        """(?i)^(?:product\s*name|name\s*of\s*(?:the\s*)?product|drug\s*name|material\s*name|item\s*name|generic\s*name|product)\s*[:=\-]?$"""
    )

    private val BATCH_NO_REGEX = Regex(
        """(?i)(?:\b(?:m\.?\s*)?batch\s*(?:no\.?|number|#|id)?|\bb\.?\s*n[o0]\.?|\b8\.?\s*n[o0]\.?|\bb/no\.?|\blot\s*(?:no\.?|number|#)?)\s*[:=\-.]?\s*([A-Za-z0-9][A-Za-z0-9/\-_.]*)"""
    )
    private val BATCH_NO_HEADER_ONLY_REGEX = Regex(
        """(?i)^(?:batch\s*(?:no\.?|number|#)?|b\.?\s*n[o0]\.?|lot\s*(?:no\.?|#)?)\s*[:=\-]?$"""
    )

    private val BATCH_SIZE_REGEX = Regex(
        """(?i)(?:\b(?:std\.?\s*|standard\s*|planned\s*|total\s*|mfg\.?\s*)?batch\s*(?:size|qty\.?|quantity)|\bb\.?\s*size|\bindent\s*(?:qty\.?|quantity)|\boutput\s*(?:qty\.?|quantity))\s*(?:\([^)]{1,16}\))?\s*[:=\-]?\s*([0-9][0-9,.\s]*(?:(?:lakhs?|lacs?|millions?|tablets?|tabs?\.?|capsules?|caps?\.?|nos\.?|units?|strips?|boxes?|blisters?|packs?|kgs?|gms?|g|k|m)\b)?)"""
    )
    private val BATCH_SIZE_HEADER_ONLY_REGEX = Regex(
        """(?i)^(?:(?:std\.?\s*)?batch\s*(?:size|qty\.?|quantity)|b\.?\s*size|indent\s*(?:qty\.?|quantity))\s*(?:\([^)]{1,16}\))?\s*[:=\-]?$"""
    )

    private val MFG_DATE_REGEX = Regex(
        """(?i)(?:\bdate\s*of\s*(?:mfg\.?|manufactur\w*)|\bmfg\.?\s*(?:date|dt\.?)?|\bmfd\.?\s*(?:date|dt\.?)?|\bmanufactur(?:e|ing)\s*(?:date|dt\.?)?|\bmanuf\.?\s*(?:date|dt\.?)?|\bdom|\bm\.?\s*d\.)\s*[:=\-.]?\s*($PHARMA_DATE_PATTERN)"""
    )
    private val MFG_HEADER_ONLY_REGEX = Regex(
        """(?i)^(?:date\s*of\s*(?:mfg\.?|manufactur\w*)|mfg\.?\s*(?:date|dt\.?)?|mfd\.?\s*(?:date|dt\.?)?|manufactur\w*\s*date|dom)\s*[:=\-]?$"""
    )

    private val EXP_DATE_REGEX = Regex(
        """(?i)(?:\bdate\s*of\s*expir\w*|\bexp\.?\s*(?:date|dt\.?)?|\bexpiry\s*(?:date|dt\.?)?|\buse\s*before|\bbest\s*before|\bdoe|\be\.?\s*d\.)\s*[:=\-.]?\s*($PHARMA_DATE_PATTERN)"""
    )
    private val EXP_HEADER_ONLY_REGEX = Regex(
        """(?i)^(?:date\s*of\s*expir\w*|exp\.?\s*(?:date|dt\.?)?|expiry\s*(?:date|dt\.?)?|use\s*before|best\s*before|doe)\s*[:=\-]?$"""
    )

    // Stop trimming product names if another field starts on the same horizontal BMR line
    private val SAME_LINE_BOUNDARY_REGEX = Regex(
        """(?i)\s{2,}(?:batch|b\.?\s*n[o0]|lot|mfg|mfd|exp|expiry|date|dom|doe|size|qty|strength|ar\s*no|sop|doc|page|bmr|indent)\b|\s+(?:b\.?\s*n[o0]\.?|batch\s*(?:no|size)|mfg\.?\s*(?:date|dt)|exp\.?\s*(?:date|dt))\s*[:=\-]""",
    )

    private val INVALID_BATCH_TOKENS = setOf(
        "size", "qty", "quantity", "record", "manufacturing", "sheet", "number",
        "no", "date", "dt", "mfg", "mfd", "exp", "expiry", "name", "product",
        "tablets", "tablet", "tab", "tabs", "kg", "details", "report", "id",
        "log", "format", "status", "summary", "code", "type", "release"
    )

    private val DOSAGE_FALLBACK_REGEX = Regex(
        """(?i)\b(?:tablets?|tabs?\.?|capsules?|caps?\.?)\b.*\b(?:\d+(?:\.\d+)?\s*(?:mg|mcg|g|iu|ml))\b|\b(?:\d+(?:\.\d+)?\s*(?:mg|mcg|g|iu))\b.*\b(?:tablets?|tabs?\.?|capsules?|caps?\.?)\b|\b(?:IP|USP|BP)\b.*\b(?:\d+(?:\.\d+)?\s*(?:mg|mcg|g))\b"""
    )

    private val STOP_PRODUCT_LINE_KEYWORDS = listOf(
        "batch no", "b.no", "b. no", "batch size", "mfg", "mfd", "exp", "expiry",
        "date of", "ar no", "sop no", "doc no", "format no", "page", "bmr no",
        "indent no", "checked by", "verified by", "reviewed by", "approved by",
        "company", "pvt", "ltd", "pharma", "pharmaceutical", "store", "warehouse",
        "keep out", "storage", "schedule", "dosage:", "directions", "manufactured by"
    )

    private val AVG_WT_REGEX = Regex(
        """(?i)(?:\b(?:theoretical|target|std\.?|standard|label|nominal|avg\.?|average)\s*(?:tablet\s*|tab\.?\s*)?(?:avg\.?\s*|average\s*)?(?:wt\.?|weight)|\bwt\.?\s*/\s*tab\.?)\s*(?:\(\s*(mg|g|gm)\s*\))?\s*[:=\-]?\s*(\d+(?:\.\d{1,4})?)\s*(mg|g|gm)?"""
    )
    private val AVG_WT_HEADER_ONLY_REGEX = Regex(
        """(?i)^(?:(?:theoretical|target|std\.?|standard|label|nominal)\s*)?(?:avg\.?|average)\s*(?:tablet\s*|tab\.?\s*)?(?:wt\.?|weight)\s*(?:\(\s*(?:mg|g|gm)\s*\))?\s*[:=\-]?$"""
    )

    fun recognizeFromUri(
        context: Context,
        uri: Uri,
        onBitmapReady: (Bitmap?) -> Unit = {},
        onSuccess: (BatchDocParseResult, Bitmap?) -> Unit,
        onError: (Throwable) -> Unit
    ) {
        OcrEngine.decodeAndRecognize(
            context = context,
            uri = uri,
            scoreResult = { text ->
                val res = parseVisionText(text)
                res.detectedCount * 3 + if (res.rawText.isNotBlank()) 1 else 0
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
        onSuccess: (BatchDocParseResult) -> Unit,
        onError: (Throwable) -> Unit
    ) {
        OcrEngine.runMultiPassOnBitmap(
            bitmap = bitmap,
            scoreResult = { text ->
                val res = parseVisionText(text)
                res.detectedCount * 3 + if (res.rawText.isNotBlank()) 1 else 0
            },
            onSuccess = { visionText ->
                onSuccess(parseVisionText(visionText))
            },
            onError = onError
        )
    }

    private fun parseVisionText(visionText: Text): BatchDocParseResult {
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

        val reconstructedLines = SheetOcrParser.reconstructRows(tokens)
        val rawLines = visionText.text.lines().map { it.trim() }.filter { it.isNotBlank() }
        val fullText = if (reconstructedLines.isNotEmpty()) {
            reconstructedLines.joinToString("\n")
        } else {
            visionText.text
        }

        // First try spatially reconstructed rows (great for BMR side-by-side headers),
        // then fill any still-missing fields using raw reading order (great for boxed tables with stacked label/value).
        val firstPass = parseFromLines(reconstructedLines)
        val secondPass = if (rawLines.isNotEmpty()) parseFromLines(rawLines) else firstPass

        val merged = ParsedMetadataHints(
            productName = firstPass.productName ?: secondPass.productName,
            batchNo = firstPass.batchNo ?: secondPass.batchNo,
            batchSize = firstPass.batchSize ?: secondPass.batchSize,
            mfgDate = firstPass.mfgDate ?: secondPass.mfgDate,
            expDate = firstPass.expDate ?: secondPass.expDate,
            targetAvgWeightMg = firstPass.targetAvgWeightMg ?: secondPass.targetAvgWeightMg,
            friabilityW1 = firstPass.friabilityW1 ?: secondPass.friabilityW1,
            friabilityW2 = firstPass.friabilityW2 ?: secondPass.friabilityW2,
            dt = firstPass.dt ?: secondPass.dt,
            hardness = firstPass.hardness ?: secondPass.hardness,
            thickness = firstPass.thickness ?: secondPass.thickness
        )

        return BatchDocParseResult(
            hints = merged,
            rawText = fullText,
            detectedCount = countBatchFields(merged)
        )
    }

    fun countBatchFields(h: ParsedMetadataHints): Int {
        var c = 0
        if (!h.productName.isNullOrBlank()) c++
        if (!h.batchNo.isNullOrBlank()) c++
        if (!h.batchSize.isNullOrBlank()) c++
        if (!h.mfgDate.isNullOrBlank()) c++
        if (!h.expDate.isNullOrBlank()) c++
        if (h.targetAvgWeightMg != null) c++
        return c
    }

    /**
     * Pure-Kotlin parser for lines of an Indent, BMR header, or Product Label.
     * Easily unit-testable on JVM.
     */
    fun parseFromLines(lines: List<String>): ParsedMetadataHints {
        val cleanedLines = lines.map { it.replace('\u00A0', ' ').replace('|', ' ').trim() }
            .filter { it.isNotBlank() }

        var productName: String? = null
        var batchNo: String? = null
        var batchSize: String? = null
        var mfgDate: String? = null
        var expDate: String? = null

        for (i in cleanedLines.indices) {
            val line = cleanedLines[i]
            val nextLine = cleanedLines.getOrNull(i + 1)

            // --- Product Name ---
            if (productName == null) {
                if (PRODUCT_HEADER_ONLY_REGEX.matches(line) && nextLine != null) {
                    val cand = cleanProductValue(nextLine)
                    if (isPlausibleProductName(cand)) productName = cand
                } else {
                    PRODUCT_LABEL_REGEX.find(line)?.let { m ->
                        val cand = cleanProductValue(m.groupValues[1])
                        if (isPlausibleProductName(cand)) productName = cand
                    }
                }
            }

            // --- Batch No. ---
            if (batchNo == null) {
                if (BATCH_NO_HEADER_ONLY_REGEX.matches(line) && nextLine != null) {
                    val cand = cleanBatchNo(nextLine.split(Regex("""\s+""")).firstOrNull().orEmpty())
                    if (isPlausibleBatchNo(cand)) batchNo = cand
                } else {
                    // Use findAll so "Batch Size: 100000   Batch No.: B2604" skips "Batch" + "Size" cleanly
                    for (m in BATCH_NO_REGEX.findAll(line)) {
                        val matchedLabel = m.value.lowercase()
                        if (matchedLabel.contains("size") || matchedLabel.contains("qty")) continue
                        val cand = cleanBatchNo(m.groupValues[1])
                        if (isPlausibleBatchNo(cand)) {
                            batchNo = cand
                            break
                        }
                    }
                }
            }

            // --- Batch Size ---
            if (batchSize == null) {
                if (BATCH_SIZE_HEADER_ONLY_REGEX.matches(line) && nextLine != null) {
                    val cand = cleanBatchSize(nextLine)
                    if (isPlausibleBatchSize(cand)) batchSize = cand
                } else {
                    BATCH_SIZE_REGEX.find(line)?.let { m ->
                        val cand = cleanBatchSize(m.groupValues[1])
                        if (isPlausibleBatchSize(cand)) batchSize = cand
                    }
                }
            }

            // --- MFG Date ---
            if (mfgDate == null) {
                if (MFG_HEADER_ONLY_REGEX.matches(line) && nextLine != null) {
                    PHARMA_DATE_REGEX.find(nextLine)?.let { dm ->
                        mfgDate = normalizeDate(dm.groupValues[1])
                    }
                } else {
                    MFG_DATE_REGEX.find(line)?.let { m ->
                        mfgDate = normalizeDate(m.groupValues[1])
                    }
                }
            }

            // --- EXP Date ---
            if (expDate == null) {
                if (EXP_HEADER_ONLY_REGEX.matches(line) && nextLine != null) {
                    PHARMA_DATE_REGEX.find(nextLine)?.let { dm ->
                        expDate = normalizeDate(dm.groupValues[1])
                    }
                } else {
                    EXP_DATE_REGEX.find(line)?.let { m ->
                        expDate = normalizeDate(m.groupValues[1])
                    }
                }
            }
        }

        // Fallback for medicine labels / cartons without an explicit "Product Name:" prefix
        if (productName == null) {
            for (line in cleanedLines.take(15)) {
                val lower = line.lowercase()
                if (STOP_PRODUCT_LINE_KEYWORDS.any { lower.contains(it) }) continue
                if (DOSAGE_FALLBACK_REGEX.containsMatchIn(line)) {
                    val cand = cleanProductValue(line)
                    if (isPlausibleProductName(cand)) {
                        productName = cand
                        break
                    }
                }
            }
        }

        // --- Target / Label Avg. Weight (from BMR / Label) ---
        var targetAvgWeightMg: Double? = null
        for (i in cleanedLines.indices) {
            if (targetAvgWeightMg != null) break
            val line = cleanedLines[i]
            val nextLine = cleanedLines.getOrNull(i + 1)
            if (AVG_WT_HEADER_ONLY_REGEX.matches(line) && nextLine != null) {
                Regex("""(\d+(?:\.\d{1,4})?)\s*(mg|g|gm)?""", RegexOption.IGNORE_CASE).find(nextLine)?.let { nm ->
                    val rawVal = nm.groupValues[1].toDoubleOrNull()
                    val unit = (nm.groupValues[2].ifBlank { Regex("""\((mg|g|gm)\)""", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1).orEmpty() }).lowercase()
                    if (rawVal != null && rawVal > 0.0) {
                        targetAvgWeightMg = normalizeAvgWeightToMg(rawVal, unit)
                    }
                }
            } else {
                AVG_WT_REGEX.find(line)?.let { m ->
                    val headerUnit = m.groupValues[1].lowercase()
                    val rawVal = m.groupValues[2].toDoubleOrNull()
                    val trailingUnit = m.groupValues[3].lowercase()
                    val unit = trailingUnit.ifBlank { headerUnit }
                    if (rawVal != null && rawVal > 0.0) {
                        targetAvgWeightMg = normalizeAvgWeightToMg(rawVal, unit)
                    }
                }
            }
        }

        // Optional extra parameters if present on an Indent/BMR sheet
        val dt = extractSimpleParam(cleanedLines, Regex("""(?i)\b(?:dt|disintegration(?:\s*time)?)\s*[:=\-]\s*([0-9:.]+)"""))
        val hardness = extractSimpleParam(cleanedLines, Regex("""(?i)\bhardness\s*[:=\-]\s*(\d+(?:\.\d{1,3})?)"""))
        val thickness = extractSimpleParam(cleanedLines, Regex("""(?i)\bthickness\s*[:=\-]\s*(\d+(?:\.\d{1,3})?)"""))
        val w1 = extractSimpleParam(
            cleanedLines,
            Regex("""(?i)\b(?:w1|initial\s*(?:wt|weight)|before\s*(?:wt|weight))\s*[:=\-]?\s*(\d+(?:\.\d{1,5})?)""")
        )?.toDoubleOrNull()
        val w2 = extractSimpleParam(
            cleanedLines,
            Regex("""(?i)\b(?:w2|final\s*(?:wt|weight)|after\s*(?:wt|weight))\s*[:=\-]?\s*(\d+(?:\.\d{1,5})?)""")
        )?.toDoubleOrNull()

        return ParsedMetadataHints(
            productName = productName,
            batchNo = batchNo,
            batchSize = batchSize,
            mfgDate = mfgDate,
            expDate = expDate,
            targetAvgWeightMg = targetAvgWeightMg,
            friabilityW1 = w1,
            friabilityW2 = w2,
            dt = dt,
            hardness = hardness,
            thickness = thickness
        )
    }

    private fun normalizeAvgWeightToMg(value: Double, unit: String): Double {
        return when {
            unit == "g" || unit == "gm" -> value * 1000.0
            unit == "mg" -> value
            value < 5.0 -> value * 1000.0
            else -> value
        }
    }

    private fun extractSimpleParam(lines: List<String>, regex: Regex): String? {
        for (line in lines) {
            regex.find(line)?.let { return it.groupValues[1].trim() }
        }
        return null
    }

    private fun cleanProductValue(raw: String): String {
        val cut = SAME_LINE_BOUNDARY_REGEX.find(raw)?.let { raw.substring(0, it.range.first) } ?: raw
        return cut.trim().trim(':', '-', ',', '.', ';', '|', ' ').replace(Regex("""\s{2,}"""), " ").take(100)
    }

    private fun isPlausibleProductName(s: String): Boolean {
        if (s.length < 3) return false
        val lower = s.lowercase()
        if (INVALID_BATCH_TOKENS.contains(lower)) return false
        if (s.all { it.isDigit() || it == '/' || it == '-' || it == '.' || it == ' ' }) return false
        if (STOP_PRODUCT_LINE_KEYWORDS.any { lower.startsWith(it) }) return false
        return true
    }

    private fun cleanBatchNo(raw: String): String {
        var s = raw.trim().trim(',', ';', ':', '.', '|', ' ')
        // Guard against stray punctuation attached at end
        s = s.trimEnd(')', ']', '}')
        return s.take(32)
    }

    private fun isPlausibleBatchNo(s: String): Boolean {
        if (s.length < 2) return false
        val lower = s.lowercase()
        if (INVALID_BATCH_TOKENS.contains(lower)) return false
        if (lower.startsWith("mfg") || lower.startsWith("exp") || lower.startsWith("mfd")) return false
        // Must contain at least one digit or uppercase code look
        if (!s.any { it.isDigit() } && s.length < 4) return false
        return true
    }

    private fun cleanBatchSize(raw: String): String {
        var s = raw.trim().replace(Regex("""\s{2,}"""), " ")
        // Trim trailing labels if a next column leaked in
        s = s.replace(Regex("""(?i)\s+(?:mfg|mfd|exp|batch|b\.?\s*no|date|ar|sop|page).*$"""), "")
        return s.trim().trim(',', ';', ':', '.', ' ').take(40)
    }

    private fun isPlausibleBatchSize(s: String): Boolean {
        if (s.isBlank()) return false
        return s.any { it.isDigit() }
    }

    private val MONTH_MAP = mapOf(
        "jan" to 1, "january" to 1,
        "feb" to 2, "february" to 2,
        "mar" to 3, "march" to 3,
        "apr" to 4, "april" to 4,
        "may" to 5,
        "jun" to 6, "june" to 6,
        "jul" to 7, "july" to 7,
        "aug" to 8, "august" to 8,
        "sep" to 9, "sept" to 9, "september" to 9,
        "oct" to 10, "october" to 10,
        "nov" to 11, "november" to 11,
        "dec" to 12, "december" to 12
    )

    /**
     * Converts recognized pharma dates to canonical MM/YYYY (month and year only).
     * Examples: "15/12/2026" -> "12/2026", "DEC 2026" -> "12/2026", "12/26" -> "12/2026",
     * "2026-12-01" -> "12/2026", "14-Nov-28" -> "11/2028".
     */
    fun normalizeDate(raw: String): String {
        val cleaned = raw.trim()
            .replace(Regex("""\s{2,}"""), " ")
            .trimEnd('.', ',', ';', ':')
        if (cleaned.isBlank()) return ""

        fun formatMy(month: Int, yearRaw: Int): String? {
            if (month !in 1..12) return null
            val year = if (yearRaw < 100) 2000 + yearRaw else yearRaw
            if (year !in 1990..2099) return null
            return String.format(java.util.Locale.US, "%02d/%04d", month, year)
        }

        // 1. YYYY-MM-DD (or YYYY/MM/DD)
        Regex("""^(\d{4})[/\-.](\d{1,2})[/\-.]\d{1,2}$""").find(cleaned)?.let { m ->
            formatMy(m.groupValues[2].toInt(), m.groupValues[1].toInt())?.let { return it }
        }
        // 2. DD/MM/YYYY or DD-MM-YY
        Regex("""^\d{1,2}[/\-.](\d{1,2})[/\-.](\d{2,4})$""").find(cleaned)?.let { m ->
            formatMy(m.groupValues[1].toInt(), m.groupValues[2].toInt())?.let { return it }
        }
        // 3. DD MMM YYYY or DD-MMM-YY
        Regex("""(?i)^\d{1,2}[\s/\-.]+([A-Za-z]+)[\s/\-.]+(\d{2,4})$""").find(cleaned)?.let { m ->
            val mon = MONTH_MAP[m.groupValues[1].lowercase()]
            if (mon != null) formatMy(mon, m.groupValues[2].toInt())?.let { return it }
        }
        // 4. MMM YYYY or MMM-YY or MMM/2026
        Regex("""(?i)^([A-Za-z]+)[\s/\-.,]+(\d{2,4})$""").find(cleaned)?.let { m ->
            val mon = MONTH_MAP[m.groupValues[1].lowercase()]
            if (mon != null) formatMy(mon, m.groupValues[2].toInt())?.let { return it }
        }
        // 5. MM/YYYY or MM/YY
        Regex("""^(\d{1,2})[/\-.](\d{2,4})$""").find(cleaned)?.let { m ->
            formatMy(m.groupValues[1].toInt(), m.groupValues[2].toInt())?.let { return it }
        }

        return cleaned
    }
}
