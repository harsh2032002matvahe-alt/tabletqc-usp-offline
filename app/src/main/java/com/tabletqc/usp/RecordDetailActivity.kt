package com.tabletqc.usp

import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.tabletqc.usp.databinding.ActivityRecordDetailBinding
import java.io.File
import java.util.Locale

class RecordDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRecordDetailBinding
    private lateinit var db: DatabaseHelper
    private var record: BatchRecord? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRecordDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        db = DatabaseHelper(this)
        binding.toolbarDetail.setNavigationOnClickListener { finish() }

        val id = intent.getLongExtra(EXTRA_RECORD_ID, -1L)
        if (id <= 0L) {
            finish()
            return
        }

        val loaded = db.getRecordById(id)
        if (loaded == null) {
            Toast.makeText(this, "Record not found.", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        record = loaded
        bindRecord(loaded)

        binding.btnDetailDelete.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("Delete batch record?")
                .setMessage("Permanently delete ${loaded.productName} (${loaded.batchNo}) from offline storage?")
                .setPositiveButton("Delete") { _, _ ->
                    db.deleteRecord(loaded.id)
                    Toast.makeText(this, "Record deleted.", Toast.LENGTH_SHORT).show()
                    finish()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        binding.btnDetailEdit.setOnClickListener {
            val editIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(MainActivity.EXTRA_EDIT_RECORD_ID, loaded.id)
            }
            startActivity(editIntent)
            finish()
        }

        binding.btnDetailShare.setOnClickListener {
            val options = arrayOf("Share Formatted QC Report (Text)", "Export & Share as CSV")
            MaterialAlertDialogBuilder(this)
                .setTitle("Share / Export")
                .setItems(options) { _, which ->
                    when (which) {
                        0 -> {
                            val text = CsvExporter.buildTextReport(loaded)
                            CsvExporter.shareText(
                                this,
                                text,
                                "TabletQC USP/IP - ${loaded.productName} (${loaded.batchNo})"
                            )
                        }
                        1 -> {
                            val safeBatch = loaded.batchNo.replace(Regex("[^A-Za-z0-9_-]"), "_")
                            val file = CsvExporter.exportRecordsCsv(
                                this,
                                listOf(loaded),
                                filePrefix = "QC_${safeBatch}"
                            )
                            CsvExporter.shareFile(this, file, "text/csv", "Export Batch CSV")
                        }
                    }
                }
                .show()
        }
    }

    private fun bindRecord(r: BatchRecord) {
        binding.tvDetailProduct.text = r.productName
        UiHelpers.applyStatusPill(binding.tvDetailOverallStatus, r.overallStatus)
        binding.tvDetailTimestamp.text = "Recorded: ${UspCalculator.formatTimestamp(r.createdAt)}"

        val metaLines = buildString {
            append("Batch No.   : ${r.batchNo.ifBlank { "—" }}\n")
            append("Batch Size  : ${r.batchSize.ifBlank { "—" }}\n")
            append("MFG Date    : ${r.mfgDate.ifBlank { "—" }}\n")
            append("EXP Date    : ${r.expDate.ifBlank { "—" }}")
            if (r.targetAvgWeightMg != null) {
                append("\nBMR Avg Wt  : ${UspCalculator.formatDecimal(r.targetAvgWeightMg, 2)} mg")
            }
        }
        binding.tvDetailMetaGrid.text = metaLines

        binding.tvDetailDt.text = if (r.disintegrationTime.isBlank()) "—" else "${r.disintegrationTime} ${r.dtUnit}"
        binding.tvDetailHardness.text = if (r.hardness.isBlank()) "—" else "${r.hardness} ${r.hardnessUnit}"
        binding.tvDetailThickness.text = if (r.thickness.isBlank()) "—" else "${r.thickness} ${r.thicknessUnit}"

        // Friability
        UiHelpers.applyStatusPill(binding.tvDetailFriStatus, r.friabilityStatus)
        if (r.friabilityPercent != null) {
            binding.tvDetailFriBody.text = buildString {
                append("Friability % : ${UspCalculator.formatDecimal(r.friabilityPercent, 2)}% (Limit: NMT 1.0%)\n")
                append("W1 (Initial) : ${UspCalculator.formatDecimal(r.friabilityInitial, 4)} ${r.friabilityUnit}\n")
                append("W2 (Final)   : ${UspCalculator.formatDecimal(r.friabilityFinal, 4)} ${r.friabilityUnit}\n")
                append("Condition    : ${r.friabilityRevolutions}\n")
                append("Visual Check : ${if (r.friabilityVisualOk) "Pass (no cracked/broken)" else "Fail (defects observed)"}")
            }
        } else {
            binding.tvDetailFriBody.text = "Not recorded."
        }

        // Weight Variation (single or multiple checks per batch)
        UiHelpers.applyStatusPill(binding.tvDetailWvStatus, r.weightVarStatus)
        val sessions = r.weightChecks.ifEmpty {
            if (r.weightsMg.isNotEmpty()) {
                listOf(WeightCheckSession(label = "Check 1", weightUnit = r.weightUnit, weightsMg = r.weightsMg, photoPath = r.photoPath))
            } else {
                emptyList()
            }
        }
        val sessionResults = sessions.mapNotNull { s ->
            UspCalculator.calculateWeightVariation(s.weightsMg)?.let { s to it }
        }

        binding.containerDetailDeviations.removeAllViews()
        if (sessionResults.isNotEmpty()) {
            val combined = UspCalculator.summarizeBatchChecks(sessionResults.map { it.second })
            binding.tvDetailWvSummary.text = if (sessionResults.size > 1 && combined != null) {
                buildString {
                    append("Checks       : ${combined.checkCount} (${combined.totalTablets} total tablets)\n")
                    append("Total Weight : ${UspCalculator.formatTotalWeight(combined.combinedTotalWeightMg)}\n")
                    append("Combined Avg : ${UspCalculator.formatDecimal(combined.combinedAvgWeightMg, 2)} mg")
                    UspCalculator.targetDiffPercent(combined.combinedAvgWeightMg, r.targetAvgWeightMg)?.let {
                        append(" (vs BMR: ${UspCalculator.formatSignedPercent(it, 2)})")
                    }
                    append("\nWorst |Var|  : ${UspCalculator.formatDecimal(combined.worstMaxAbsDevPercent, 2)}%")
                }
            } else {
                val wv = sessionResults.first().second
                buildString {
                    append("Sample (n)   : ${wv.count}\n")
                    append("Total Weight : ${UspCalculator.formatTotalWeight(wv.totalWeightMg)}\n")
                    append("Avg Weight   : ${UspCalculator.formatDecimal(wv.avgWeightMg, 2)} mg")
                    UspCalculator.targetDiffPercent(wv.avgWeightMg, r.targetAvgWeightMg)?.let {
                        append(" (vs BMR: ${UspCalculator.formatSignedPercent(it, 2)})")
                    }
                    append("\nMin / Max    : ${UspCalculator.formatDecimal(wv.minWeightMg, 2)} / ${UspCalculator.formatDecimal(wv.maxWeightMg, 2)} mg\n")
                    append("SD / %RSD    : ${UspCalculator.formatDecimal(wv.stdDevMg, 2)} mg / ${UspCalculator.formatDecimal(wv.rsdPercent, 2)}%\n")
                    append("Variation %  : ${UspCalculator.formatSignedPercent(wv.maxNegDevPercent, 2)} to ${UspCalculator.formatSignedPercent(wv.maxPosDevPercent, 2)}\n")
                    append("USP/IP Limit : ${UspCalculator.formatLimit(wv.uspLimitPercent)} (>1×: ${wv.exceeding1xCount}, >2×: ${wv.exceeding2xCount})")
                }
            }

            val inflater = LayoutInflater.from(this)
            val density = resources.displayMetrics.density
            sessionResults.forEachIndexed { sIdx, (session, wv) ->
                if (sessionResults.size > 1) {
                    val headerBox = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setBackgroundResource(R.drawable.bg_metric_box)
                        val p = (10 * density).toInt()
                        setPadding(p, p, p, p)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            topMargin = if (sIdx == 0) 0 else (12 * density).toInt()
                            bottomMargin = (4 * density).toInt()
                        }
                    }
                    val tvHeader = TextView(this).apply {
                        text = "${session.label}  •  ${wv.status.label} (${UspCalculator.formatLimit(wv.uspLimitPercent)})"
                        textSize = 13f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(
                            getColor(
                                if (wv.status == QcStatus.PASS) R.color.status_pass_fg else R.color.status_fail_fg
                            )
                        )
                    }
                    val tvSub = TextView(this).apply {
                        text = buildString {
                            append("n=${wv.count}  •  Total: ${UspCalculator.formatTotalWeight(wv.totalWeightMg)}\n")
                            append("Avg: ${UspCalculator.formatDecimal(wv.avgWeightMg, 2)} mg  •  Min/Max: ${UspCalculator.formatDecimal(wv.minWeightMg, 2)}/${UspCalculator.formatDecimal(wv.maxWeightMg, 2)}\n")
                            append("Var: ${UspCalculator.formatSignedPercent(wv.maxNegDevPercent, 2)} to ${UspCalculator.formatSignedPercent(wv.maxPosDevPercent, 2)}  •  SD: ${UspCalculator.formatDecimal(wv.stdDevMg, 2)}  •  RSD: ${UspCalculator.formatDecimal(wv.rsdPercent, 2)}%")
                        }
                        textSize = 12f
                        setTextColor(getColor(R.color.text_secondary))
                        fontFeatureSettings = "tnum"
                    }
                    headerBox.addView(tvHeader)
                    headerBox.addView(tvSub)
                    binding.containerDetailDeviations.addView(headerBox)
                }

                wv.items.forEachIndexed { idx, item ->
                    val row = inflater.inflate(R.layout.item_detail_deviation, binding.containerDetailDeviations, false)
                    if (idx % 2 == 1) {
                        row.setBackgroundColor(getColor(R.color.bg_surface_alt))
                    }
                    row.findViewById<TextView>(R.id.tvDevIdx).text = String.format(Locale.US, "#%02d", item.index)
                    row.findViewById<TextView>(R.id.tvDevWeight).text = "${UspCalculator.formatDecimal(item.weightMg, 2)} mg"
                    val tvPct = row.findViewById<TextView>(R.id.tvDevPercent)
                    UiHelpers.applyDeviationPill(
                        tvPct,
                        item.level,
                        UspCalculator.formatSignedPercent(item.deviationPercent, 2)
                    )
                    binding.containerDetailDeviations.addView(row)
                }
            }
        } else {
            binding.tvDetailWvSummary.text = "No tablet weights recorded."
        }

        // Photo (show first available saved sheet photo)
        val firstPhotoPath = r.photoPath?.takeIf { File(it).exists() }
            ?: sessions.firstOrNull { !it.photoPath.isNullOrBlank() && File(it.photoPath).exists() }?.photoPath
        if (!firstPhotoPath.isNullOrBlank()) {
            val bmp = BitmapFactory.decodeFile(firstPhotoPath)
            if (bmp != null) {
                binding.cardDetailPhoto.visibility = View.VISIBLE
                binding.ivDetailPhoto.setImageBitmap(bmp)
                binding.ivDetailPhoto.setOnClickListener {
                    UiHelpers.showPhotoDialog(this, bmp)
                }
            }
        }

        // Remarks
        if (r.remarks.isNotBlank()) {
            binding.cardDetailRemarks.visibility = View.VISIBLE
            binding.tvDetailRemarks.text = r.remarks
        }
    }

    companion object {
        const val EXTRA_RECORD_ID = "extra_record_id"
    }
}
