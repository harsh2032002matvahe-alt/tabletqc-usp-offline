package com.tabletqc.usp

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.tabletqc.usp.databinding.ItemRecordBinding

class RecordsAdapter(
    private val onClick: (BatchRecord) -> Unit
) : RecyclerView.Adapter<RecordsAdapter.ViewHolder>() {

    private var items: List<BatchRecord> = emptyList()

    fun submitList(newItems: List<BatchRecord>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemRecordBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class ViewHolder(private val b: ItemRecordBinding) :
        RecyclerView.ViewHolder(b.root) {

        fun bind(r: BatchRecord) {
            b.tvRecProduct.text = r.productName.ifBlank { "Unnamed Product" }
            UiHelpers.applyStatusPill(b.tvRecStatus, r.overallStatus)

            val metaParts = mutableListOf<String>()
            if (r.batchNo.isNotBlank()) metaParts.add("Batch: ${r.batchNo}")
            if (r.batchSize.isNotBlank()) metaParts.add("Size: ${r.batchSize}")
            if (r.weightChecks.size > 1) metaParts.add("${r.weightChecks.size} checks")
            b.tvRecBatchMeta.text = metaParts.joinToString("  •  ").ifBlank { "No batch info" }

            val dateParts = mutableListOf<String>()
            if (r.mfgDate.isNotBlank()) dateParts.add("MFG: ${r.mfgDate}")
            if (r.expDate.isNotBlank()) dateParts.add("EXP: ${r.expDate}")
            if (r.targetAvgWeightMg != null) {
                dateParts.add("BMR Avg: ${UspCalculator.formatDecimal(r.targetAvgWeightMg, 1)} mg")
            }
            b.tvRecDates.text = dateParts.joinToString("  •  ").ifBlank { "MFG/EXP not set" }

            b.tvRecAvg.text = r.avgWeightMg?.let { "${UspCalculator.formatDecimal(it, 2)} mg" } ?: "—"
            b.tvRecVar.text = r.maxAbsDevPercent?.let { "${UspCalculator.formatDecimal(it, 2)}%" } ?: "—"
            b.tvRecFri.text = r.friabilityPercent?.let { "${UspCalculator.formatDecimal(it, 2)}%" } ?: "—"

            val totalStr = r.totalWeightMg?.let { "Total: ${UspCalculator.formatDecimal(it, 1)} mg  •  " } ?: ""
            val dtStr = if (r.disintegrationTime.isBlank()) "—" else "${r.disintegrationTime} ${r.dtUnit}"
            val hStr = if (r.hardness.isBlank()) "—" else "${r.hardness} ${r.hardnessUnit}"
            val tStr = if (r.thickness.isBlank()) "—" else "${r.thickness} ${r.thicknessUnit}"
            b.tvRecParams.text = "${totalStr}DT: $dtStr  •  H: $hStr  •  T: $tStr"

            b.tvRecTimestamp.text = UspCalculator.formatCompactDate(r.createdAt)
            b.root.setOnClickListener { onClick(r) }
        }
    }
}
