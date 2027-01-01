package com.tabletqc.usp

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure USP <2091> / IP 2026 (Ch. 2.5.3) Weight Variation and USP <1216> / IP 2026 Tablet Friability calculator.
 */
object UspCalculator {

    private const val EPS = 1e-9

    /**
     * USP <2091> / IP 2026 Weight Variation percentage limits for uncoated / film-coated tablets:
     * - 130 mg or less: ±10%
     * - More than 130 mg through 324 mg: ±7.5%
     * - More than 324 mg: ±5%
     */
    fun uspWeightLimitPercent(avgWeightMg: Double): Double {
        return when {
            avgWeightMg <= 130.0 -> 10.0
            avgWeightMg <= 324.0 -> 7.5
            else -> 5.0
        }
    }

    fun calculateWeightVariation(weightsMg: List<Double>): WeightVariationResult? {
        val valid = weightsMg.filter { it.isFinite() && it > 0.0 }
        if (valid.isEmpty()) return null

        val count = valid.size
        val sum = valid.sum()
        val avg = sum / count
        val minW = valid.minOrNull() ?: avg
        val maxW = valid.maxOrNull() ?: avg

        val stdDev = if (count > 1) {
            val variance = valid.sumOf { (it - avg) * (it - avg) } / (count - 1)
            sqrt(variance)
        } else {
            0.0
        }
        val rsd = if (avg > 0.0) (stdDev / avg) * 100.0 else 0.0

        val limit = uspWeightLimitPercent(avg)
        val doubleLimit = limit * 2.0

        var maxPos = Double.NEGATIVE_INFINITY
        var maxNeg = Double.POSITIVE_INFINITY
        var maxAbs = 0.0
        var exceed1x = 0
        var exceed2x = 0

        val items = valid.mapIndexed { idx, w ->
            val dev = ((w - avg) / avg) * 100.0
            maxPos = max(maxPos, dev)
            maxNeg = min(maxNeg, dev)
            maxAbs = max(maxAbs, abs(dev))
            val absDev = abs(dev)
            val level = when {
                absDev > doubleLimit + EPS -> {
                    exceed1x++
                    exceed2x++
                    DeviationLevel.FAIL_2X
                }
                absDev > limit + EPS -> {
                    exceed1x++
                    DeviationLevel.WARN_1X
                }
                else -> DeviationLevel.OK
            }
            TabletDeviation(
                index = idx + 1,
                weightMg = w,
                deviationPercent = dev,
                level = level
            )
        }

        // USP/IP (2026) criteria: NMT 2 tablets deviate by more than ±limit%, and NONE by more than ±2×limit%
        val status = if (exceed1x <= 2 && exceed2x == 0) QcStatus.PASS else QcStatus.FAIL

        val sampleNote = when {
            count < 20 -> "Note: $count tablet(s) entered. Official USP/IP test uses 20 tablets."
            count > 20 -> "Note: $count tablets entered (standard USP/IP sample size is 20)."
            else -> null
        }

        return WeightVariationResult(
            count = count,
            totalWeightMg = sum,
            avgWeightMg = avg,
            minWeightMg = minW,
            maxWeightMg = maxW,
            stdDevMg = stdDev,
            rsdPercent = rsd,
            maxPosDevPercent = maxPos,
            maxNegDevPercent = maxNeg,
            maxAbsDevPercent = maxAbs,
            uspLimitPercent = limit,
            exceeding1xCount = exceed1x,
            exceeding2xCount = exceed2x,
            status = status,
            items = items,
            sampleNote = sampleNote
        )
    }

    /**
     * Combines multiple Weight Variation checks conducted within the same batch (e.g., Start / Middle / End).
     * Overall WV status is FAIL if ANY check fails; PASS only if all populated checks pass.
     */
    fun summarizeBatchChecks(results: List<WeightVariationResult>): BatchWeightChecksSummary? {
        if (results.isEmpty()) return null
        val totalTabs = results.sumOf { it.count }
        val combinedTotalMg = results.sumOf { it.totalWeightMg }
        val combinedAvgMg = if (totalTabs > 0) combinedTotalMg / totalTabs else 0.0
        val worstAbsDev = results.maxOf { it.maxAbsDevPercent }
        val totalExceed1x = results.sumOf { it.exceeding1xCount }
        val totalExceed2x = results.sumOf { it.exceeding2xCount }
        val overallStatus = if (results.any { it.status == QcStatus.FAIL }) {
            QcStatus.FAIL
        } else {
            QcStatus.PASS
        }
        return BatchWeightChecksSummary(
            checkCount = results.size,
            totalTablets = totalTabs,
            combinedTotalWeightMg = combinedTotalMg,
            combinedAvgWeightMg = combinedAvgMg,
            worstMaxAbsDevPercent = worstAbsDev,
            totalExceeding1x = totalExceed1x,
            totalExceeding2x = totalExceed2x,
            overallStatus = overallStatus
        )
    }

    /**
     * Percentage difference of measured average weight vs BMR/Label target average weight.
     */
    fun targetDiffPercent(measuredAvgMg: Double, targetAvgMg: Double?): Double? {
        if (targetAvgMg == null || !targetAvgMg.isFinite() || targetAvgMg <= 0.0) return null
        return ((measuredAvgMg - targetAvgMg) / targetAvgMg) * 100.0
    }

    /**
     * USP <1216> / IP 2026 Tablet Friability:
     * Friability % = ((W_initial - W_final) / W_initial) * 100
     * Acceptance: NMT 1.0% and no cracked, cleaved, or broken tablets.
     */
    fun calculateFriability(
        initialWeight: Double?,
        finalWeight: Double?,
        unit: String = "g",
        visualOk: Boolean = true
    ): FriabilityResult? {
        if (initialWeight == null || finalWeight == null) return null
        if (!initialWeight.isFinite() || !finalWeight.isFinite()) return null
        if (initialWeight <= 0.0 || finalWeight < 0.0) return null

        val loss = initialWeight - finalWeight
        val percent = (loss / initialWeight) * 100.0

        val note = when {
            finalWeight > initialWeight -> "Final weight exceeds initial weight — please verify W1/W2."
            !visualOk -> "Cracked, cleaved, or broken tablets observed (USP/IP fails)."
            percent > 1.0 + EPS -> "Exceeds USP/IP maximum limit of 1.0%."
            else -> null
        }

        val status = if (
            finalWeight <= initialWeight + EPS &&
            percent <= 1.0 + EPS &&
            visualOk
        ) {
            QcStatus.PASS
        } else {
            QcStatus.FAIL
        }

        return FriabilityResult(
            initialWeight = initialWeight,
            finalWeight = finalWeight,
            unit = unit,
            friabilityPercent = percent,
            weightLoss = loss,
            visualOk = visualOk,
            status = status,
            note = note
        )
    }

    fun computeOverallStatus(weightVar: QcStatus, friability: QcStatus): QcStatus {
        return when {
            weightVar == QcStatus.FAIL || friability == QcStatus.FAIL -> QcStatus.FAIL
            weightVar == QcStatus.PASS || friability == QcStatus.PASS -> QcStatus.PASS
            else -> QcStatus.NA
        }
    }

    fun recommendedFriabilitySampleNote(avgWeightMg: Double?): String? {
        if (avgWeightMg == null || avgWeightMg <= 0.0) return null
        return if (avgWeightMg <= 650.0) {
            val minTabs = kotlin.math.ceil(6500.0 / avgWeightMg).toInt()
            "USP/IP: Unit wt ≤650 mg → take whole tablets nearest 6.5 g (~$minTabs tabs)."
        } else {
            "USP/IP: Unit wt >650 mg → take 10 whole tablets."
        }
    }

    fun formatTotalWeight(totalMg: Double?): String {
        if (totalMg == null || !totalMg.isFinite()) return "—"
        return "${formatDecimal(totalMg, 2)} mg (${formatDecimal(totalMg / 1000.0, 4)} g)"
    }

    fun formatDecimal(value: Double?, decimals: Int = 2): String {
        if (value == null || !value.isFinite()) return "—"
        return String.format(Locale.US, "%.${decimals}f", value)
    }

    fun formatSignedPercent(value: Double?, decimals: Int = 2): String {
        if (value == null || !value.isFinite()) return "—"
        val prefix = if (value > 0.0) "+" else ""
        return String.format(Locale.US, "%s%.${decimals}f%%", prefix, value)
    }

    fun formatLimit(limit: Double?): String {
        if (limit == null) return "—"
        return if (limit == limit.toInt().toDouble()) {
            "±${limit.toInt()}%"
        } else {
            String.format(Locale.US, "±%.1f%%", limit)
        }
    }

    fun formatTimestamp(epochMillis: Long): String {
        val sdf = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.US)
        return sdf.format(Date(epochMillis))
    }

    fun formatCompactDate(epochMillis: Long): String {
        val sdf = SimpleDateFormat("dd MMM yyyy", Locale.US)
        return sdf.format(Date(epochMillis))
    }
}
