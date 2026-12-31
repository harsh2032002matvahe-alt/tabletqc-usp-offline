package com.tabletqc.usp

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CsvExporter {

    private fun csvEscape(value: String): String {
        val cleaned = value.replace("\r\n", " ").replace("\n", " ")
        return if (cleaned.contains(",") || cleaned.contains("\"") || cleaned.contains(";")) {
            "\"" + cleaned.replace("\"", "\"\"") + "\""
        } else {
            cleaned
        }
    }

    fun exportRecordsCsv(context: Context, records: List<BatchRecord>, filePrefix: String = "TabletQC_USP_IP"): File {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(exportDir, "${filePrefix}_$stamp.csv")

        val sb = StringBuilder()
        // UTF-8 BOM for clean display of ±, ², etc. in Excel
        sb.append('\uFEFF')
        sb.appendLine(
            listOf(
                "Record ID",
                "Date/Time",
                "Product Name",
                "Batch No.",
                "Batch Size",
                "MFG Date",
                "EXP Date",
                "DT",
                "Hardness (H)",
                "Thickness (T)",
                "Tablet Count (n)",
                "Avg Weight (mg)",
                "Min Weight (mg)",
                "Max Weight (mg)",
                "SD (mg)",
                "%RSD",
                "Max -Dev (%)",
                "Max +Dev (%)",
                "Max |Var| (%)",
                "USP/IP Limit (%)",
                ">1x Limit Count",
                ">2x Limit Count",
                "Weight Variation Status",
                "Friability W1",
                "Friability W2",
                "Friability Unit",
                "Friability (%)",
                "No Broken Tablets",
                "Friability Status",
                "Overall Status",
                "Individual Weights (mg)",
                "Remarks"
            ).joinToString(",") { csvEscape(it) }
        )

        records.forEach { r ->
            val dtDisplay = if (r.disintegrationTime.isBlank()) "" else "${r.disintegrationTime} ${r.dtUnit}"
            val hDisplay = if (r.hardness.isBlank()) "" else "${r.hardness} ${r.hardnessUnit}"
            val tDisplay = if (r.thickness.isBlank()) "" else "${r.thickness} ${r.thicknessUnit}"
            val weightsJoined = r.weightsMg.joinToString("; ") { UspCalculator.formatDecimal(it, 2) }

            sb.appendLine(
                listOf(
                    r.id.toString(),
                    UspCalculator.formatTimestamp(r.createdAt),
                    r.productName,
                    r.batchNo,
                    r.batchSize,
                    r.mfgDate,
                    r.expDate,
                    dtDisplay,
                    hDisplay,
                    tDisplay,
                    r.weightsMg.size.toString(),
                    r.avgWeightMg?.let { UspCalculator.formatDecimal(it, 2) } ?: "",
                    r.minWeightMg?.let { UspCalculator.formatDecimal(it, 2) } ?: "",
                    r.maxWeightMg?.let { UspCalculator.formatDecimal(it, 2) } ?: "",
                    r.stdDevMg?.let { UspCalculator.formatDecimal(it, 2) } ?: "",
                    r.rsdPercent?.let { UspCalculator.formatDecimal(it, 2) } ?: "",
                    r.maxNegDevPercent?.let { UspCalculator.formatSignedPercent(it, 2) } ?: "",
                    r.maxPosDevPercent?.let { UspCalculator.formatSignedPercent(it, 2) } ?: "",
                    r.maxAbsDevPercent?.let { UspCalculator.formatDecimal(it, 2) + "%" } ?: "",
                    r.uspLimitPercent?.let { UspCalculator.formatLimit(it) } ?: "",
                    r.exceeding1xCount.toString(),
                    r.exceeding2xCount.toString(),
                    r.weightVarStatus.label,
                    r.friabilityInitial?.let { UspCalculator.formatDecimal(it, 4) } ?: "",
                    r.friabilityFinal?.let { UspCalculator.formatDecimal(it, 4) } ?: "",
                    r.friabilityUnit,
                    r.friabilityPercent?.let { UspCalculator.formatDecimal(it, 2) } ?: "",
                    if (r.friabilityVisualOk) "Yes" else "No",
                    r.friabilityStatus.label,
                    r.overallStatus.label,
                    weightsJoined,
                    r.remarks
                ).joinToString(",") { csvEscape(it) }
            )
        }

        file.writeText(sb.toString(), Charsets.UTF_8)
        return file
    }

    fun buildTextReport(record: BatchRecord): String {
        val sb = StringBuilder()
        sb.appendLine("TABLET QC REPORT (USP/IP 2026)")
        sb.appendLine("====================================")
        sb.appendLine("Product Name : ${record.productName}")
        sb.appendLine("Batch No.    : ${record.batchNo}")
        if (record.batchSize.isNotBlank()) sb.appendLine("Batch Size   : ${record.batchSize}")
        if (record.mfgDate.isNotBlank()) sb.appendLine("MFG Date     : ${record.mfgDate}")
        if (record.expDate.isNotBlank()) sb.appendLine("EXP Date     : ${record.expDate}")
        sb.appendLine("Tested On    : ${UspCalculator.formatTimestamp(record.createdAt)}")
        sb.appendLine("Overall      : ${record.overallStatus.label}")
        sb.appendLine()
        sb.appendLine("--- Physical Parameters ---")
        sb.appendLine("DT (Disintegration) : ${if (record.disintegrationTime.isBlank()) "—" else "${record.disintegrationTime} ${record.dtUnit}"}")
        sb.appendLine("H  (Hardness)       : ${if (record.hardness.isBlank()) "—" else "${record.hardness} ${record.hardnessUnit}"}")
        sb.appendLine("T  (Thickness)      : ${if (record.thickness.isBlank()) "—" else "${record.thickness} ${record.thicknessUnit}"}")
        sb.appendLine()
        sb.appendLine("--- Weight Variation (USP <2091> / IP 2026) ---")
        val wv = UspCalculator.calculateWeightVariation(record.weightsMg)
        if (wv != null) {
            sb.appendLine("Status       : ${wv.status.label} (Limit: ${UspCalculator.formatLimit(wv.uspLimitPercent)})")
            sb.appendLine("Sample (n)   : ${wv.count}")
            sb.appendLine("Avg Weight   : ${UspCalculator.formatDecimal(wv.avgWeightMg, 2)} mg")
            sb.appendLine("Min / Max    : ${UspCalculator.formatDecimal(wv.minWeightMg, 2)} / ${UspCalculator.formatDecimal(wv.maxWeightMg, 2)} mg")
            sb.appendLine("SD / %RSD    : ${UspCalculator.formatDecimal(wv.stdDevMg, 2)} mg / ${UspCalculator.formatDecimal(wv.rsdPercent, 2)}%")
            sb.appendLine("Variation %  : ${UspCalculator.formatSignedPercent(wv.maxNegDevPercent, 2)} to ${UspCalculator.formatSignedPercent(wv.maxPosDevPercent, 2)} (Max |Dev|: ${UspCalculator.formatDecimal(wv.maxAbsDevPercent, 2)}%)")
            sb.appendLine(">±1x / >±2x  : ${wv.exceeding1xCount} / ${wv.exceeding2xCount} tablet(s)")
            sb.appendLine("Individual Weights (mg):")
            wv.items.forEach { item ->
                val flag = when (item.level) {
                    DeviationLevel.OK -> ""
                    DeviationLevel.WARN_1X -> "  [! >1x]"
                    DeviationLevel.FAIL_2X -> "  [X >2x]"
                }
                sb.appendLine(
                    String.format(
                        Locale.US,
                        "  #%02d  %8.2f mg  (%s)%s",
                        item.index,
                        item.weightMg,
                        UspCalculator.formatSignedPercent(item.deviationPercent, 2),
                        flag
                    )
                )
            }
        } else {
            sb.appendLine("No tablet weights recorded.")
        }
        sb.appendLine()
        sb.appendLine("--- Friability (USP <1216> / IP 2026) ---")
        if (record.friabilityPercent != null) {
            sb.appendLine("Status       : ${record.friabilityStatus.label} (Limit: NMT 1.0%)")
            sb.appendLine("W1 (Initial) : ${UspCalculator.formatDecimal(record.friabilityInitial, 4)} ${record.friabilityUnit}")
            sb.appendLine("W2 (Final)   : ${UspCalculator.formatDecimal(record.friabilityFinal, 4)} ${record.friabilityUnit}")
            sb.appendLine("Friability % : ${UspCalculator.formatDecimal(record.friabilityPercent, 2)}%")
            sb.appendLine("Visual Check : ${if (record.friabilityVisualOk) "Pass (no cracked/broken tablets)" else "Fail (cracked/broken observed)"}")
            sb.appendLine("Condition    : ${record.friabilityRevolutions}")
        } else {
            sb.appendLine("Not recorded.")
        }
        if (record.remarks.isNotBlank()) {
            sb.appendLine()
            sb.appendLine("Remarks: ${record.remarks}")
        }
        return sb.toString()
    }

    fun shareFile(context: Context, file: File, mimeType: String, chooserTitle: String) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.nameWithoutExtension)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, chooserTitle))
    }

    fun shareText(context: Context, text: String, subject: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, "Share QC Report"))
    }
}
