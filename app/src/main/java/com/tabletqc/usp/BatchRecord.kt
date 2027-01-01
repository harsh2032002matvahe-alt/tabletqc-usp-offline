package com.tabletqc.usp

import java.util.UUID

enum class QcStatus(val label: String) {
    PASS("PASS"),
    FAIL("FAIL"),
    NA("N/A");

    companion object {
        fun fromString(value: String?): QcStatus {
            return entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: NA
        }
    }
}

enum class DeviationLevel {
    OK,
    WARN_1X,
    FAIL_2X
}

data class TabletDeviation(
    val index: Int,
    val weightMg: Double,
    val deviationPercent: Double,
    val level: DeviationLevel
)

data class WeightVariationResult(
    val count: Int,
    val totalWeightMg: Double,
    val avgWeightMg: Double,
    val minWeightMg: Double,
    val maxWeightMg: Double,
    val stdDevMg: Double,
    val rsdPercent: Double,
    val maxPosDevPercent: Double,
    val maxNegDevPercent: Double,
    val maxAbsDevPercent: Double,
    val uspLimitPercent: Double,
    val exceeding1xCount: Int,
    val exceeding2xCount: Int,
    val status: QcStatus,
    val items: List<TabletDeviation>,
    val sampleNote: String?
)

data class WeightCheckSession(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val weightUnit: String = "mg",
    val weightsMg: List<Double>,
    val photoPath: String? = null,
    val recordedAt: Long = System.currentTimeMillis()
)

data class BatchWeightChecksSummary(
    val checkCount: Int,
    val totalTablets: Int,
    val combinedTotalWeightMg: Double,
    val combinedAvgWeightMg: Double,
    val worstMaxAbsDevPercent: Double,
    val totalExceeding1x: Int,
    val totalExceeding2x: Int,
    val overallStatus: QcStatus
)

data class FriabilityResult(
    val initialWeight: Double,
    val finalWeight: Double,
    val unit: String,
    val friabilityPercent: Double,
    val weightLoss: Double,
    val visualOk: Boolean,
    val status: QcStatus,
    val note: String?
)

data class BatchRecord(
    val id: Long = 0L,
    val productName: String,
    val batchNo: String,
    val batchSize: String,
    val mfgDate: String,
    val expDate: String,
    val targetAvgWeightMg: Double? = null,
    val disintegrationTime: String,
    val dtUnit: String = "min",
    val hardness: String,
    val hardnessUnit: String = "N",
    val thickness: String,
    val thicknessUnit: String = "mm",
    val weightsMg: List<Double>,
    val weightUnit: String = "mg",
    val weightChecks: List<WeightCheckSession> = emptyList(),
    val totalWeightMg: Double? = null,
    val avgWeightMg: Double?,
    val minWeightMg: Double?,
    val maxWeightMg: Double?,
    val stdDevMg: Double?,
    val rsdPercent: Double?,
    val maxPosDevPercent: Double?,
    val maxNegDevPercent: Double?,
    val maxAbsDevPercent: Double?,
    val uspLimitPercent: Double?,
    val exceeding1xCount: Int,
    val exceeding2xCount: Int,
    val weightVarStatus: QcStatus,
    val friabilityInitial: Double?,
    val friabilityFinal: Double?,
    val friabilityUnit: String = "g",
    val friabilityPercent: Double?,
    val friabilityVisualOk: Boolean = true,
    val friabilityRevolutions: String = "100 rev @ 25 rpm",
    val friabilityStatus: QcStatus,
    val overallStatus: QcStatus,
    val photoPath: String? = null,
    val remarks: String = "",
    val createdAt: Long = System.currentTimeMillis()
)
