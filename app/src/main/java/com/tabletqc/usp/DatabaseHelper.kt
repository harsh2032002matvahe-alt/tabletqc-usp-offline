package com.tabletqc.usp

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class DatabaseHelper(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_RECORDS (
                $COL_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COL_PRODUCT_NAME TEXT NOT NULL,
                $COL_BATCH_NO TEXT NOT NULL,
                $COL_BATCH_SIZE TEXT,
                $COL_MFG_DATE TEXT,
                $COL_EXP_DATE TEXT,
                $COL_TARGET_AVG_WT REAL,
                $COL_DT TEXT,
                $COL_DT_UNIT TEXT,
                $COL_HARDNESS TEXT,
                $COL_HARDNESS_UNIT TEXT,
                $COL_THICKNESS TEXT,
                $COL_THICKNESS_UNIT TEXT,
                $COL_WEIGHTS_JSON TEXT,
                $COL_WEIGHT_UNIT TEXT,
                $COL_WV_SESSIONS_JSON TEXT,
                $COL_TOTAL_WEIGHT REAL,
                $COL_AVG_WEIGHT REAL,
                $COL_MIN_WEIGHT REAL,
                $COL_MAX_WEIGHT REAL,
                $COL_STD_DEV REAL,
                $COL_RSD REAL,
                $COL_MAX_POS_DEV REAL,
                $COL_MAX_NEG_DEV REAL,
                $COL_MAX_ABS_DEV REAL,
                $COL_USP_LIMIT REAL,
                $COL_EXCEED_1X INTEGER DEFAULT 0,
                $COL_EXCEED_2X INTEGER DEFAULT 0,
                $COL_WV_STATUS TEXT,
                $COL_FRI_INITIAL REAL,
                $COL_FRI_FINAL REAL,
                $COL_FRI_UNIT TEXT,
                $COL_FRI_PERCENT REAL,
                $COL_FRI_VISUAL_OK INTEGER DEFAULT 1,
                $COL_FRI_REV TEXT,
                $COL_FRI_STATUS TEXT,
                $COL_OVERALL_STATUS TEXT,
                $COL_PHOTO_PATH TEXT,
                $COL_REMARKS TEXT,
                $COL_CREATED_AT INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_records_created ON $TABLE_RECORDS ($COL_CREATED_AT DESC)")
        db.execSQL("CREATE INDEX idx_records_batch ON $TABLE_RECORDS ($COL_BATCH_NO)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            runCatching { db.execSQL("ALTER TABLE $TABLE_RECORDS ADD COLUMN $COL_TARGET_AVG_WT REAL") }
            runCatching { db.execSQL("ALTER TABLE $TABLE_RECORDS ADD COLUMN $COL_TOTAL_WEIGHT REAL") }
            runCatching { db.execSQL("ALTER TABLE $TABLE_RECORDS ADD COLUMN $COL_WV_SESSIONS_JSON TEXT") }
        }
    }

    fun insertRecord(record: BatchRecord): Long {
        val db = writableDatabase
        return db.insert(TABLE_RECORDS, null, record.toContentValues())
    }

    fun updateRecord(record: BatchRecord): Int {
        val db = writableDatabase
        return db.update(
            TABLE_RECORDS,
            record.toContentValues(),
            "$COL_ID = ?",
            arrayOf(record.id.toString())
        )
    }

    fun deleteRecord(id: Long): Boolean {
        val existing = getRecordById(id)
        val db = writableDatabase
        val rows = db.delete(TABLE_RECORDS, "$COL_ID = ?", arrayOf(id.toString()))
        if (rows > 0) {
            val paths = mutableSetOf<String>()
            existing?.photoPath?.takeIf { it.isNotBlank() }?.let { paths.add(it) }
            existing?.weightChecks?.forEach { c ->
                c.photoPath?.takeIf { it.isNotBlank() }?.let { paths.add(it) }
            }
            paths.forEach { p -> runCatching { File(p).delete() } }
        }
        return rows > 0
    }

    fun getRecordById(id: Long): BatchRecord? {
        val db = readableDatabase
        db.query(
            TABLE_RECORDS,
            null,
            "$COL_ID = ?",
            arrayOf(id.toString()),
            null,
            null,
            null
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.toBatchRecord() else null
        }
    }

    fun getAllRecords(searchQuery: String = "", statusFilter: QcStatus? = null): List<BatchRecord> {
        val db = readableDatabase
        val selections = mutableListOf<String>()
        val args = mutableListOf<String>()

        if (searchQuery.isNotBlank()) {
            val like = "%${searchQuery.trim()}%"
            selections.add("($COL_PRODUCT_NAME LIKE ? OR $COL_BATCH_NO LIKE ? OR $COL_REMARKS LIKE ?)")
            args.add(like)
            args.add(like)
            args.add(like)
        }
        if (statusFilter != null) {
            selections.add("$COL_OVERALL_STATUS = ?")
            args.add(statusFilter.name)
        }

        val whereClause = if (selections.isEmpty()) null else selections.joinToString(" AND ")
        val whereArgs = if (args.isEmpty()) null else args.toTypedArray()

        val list = mutableListOf<BatchRecord>()
        db.query(
            TABLE_RECORDS,
            null,
            whereClause,
            whereArgs,
            null,
            null,
            "$COL_CREATED_AT DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(cursor.toBatchRecord())
            }
        }
        return list
    }

    private fun BatchRecord.toContentValues(): ContentValues {
        val jsonWeights = JSONArray().apply {
            weightsMg.forEach { put(it) }
        }.toString()

        val jsonSessions = JSONArray().apply {
            weightChecks.forEach { session ->
                put(
                    JSONObject().apply {
                        put("id", session.id)
                        put("label", session.label)
                        put("weightUnit", session.weightUnit)
                        put("weightsMg", JSONArray().apply { session.weightsMg.forEach { put(it) } })
                        if (!session.photoPath.isNullOrBlank()) put("photoPath", session.photoPath)
                        put("recordedAt", session.recordedAt)
                    }
                )
            }
        }.toString()

        return ContentValues().apply {
            put(COL_PRODUCT_NAME, productName.trim())
            put(COL_BATCH_NO, batchNo.trim())
            put(COL_BATCH_SIZE, batchSize.trim())
            put(COL_MFG_DATE, mfgDate.trim())
            put(COL_EXP_DATE, expDate.trim())
            putNullableDouble(COL_TARGET_AVG_WT, targetAvgWeightMg)
            put(COL_DT, disintegrationTime.trim())
            put(COL_DT_UNIT, dtUnit)
            put(COL_HARDNESS, hardness.trim())
            put(COL_HARDNESS_UNIT, hardnessUnit)
            put(COL_THICKNESS, thickness.trim())
            put(COL_THICKNESS_UNIT, thicknessUnit)
            put(COL_WEIGHTS_JSON, jsonWeights)
            put(COL_WEIGHT_UNIT, weightUnit)
            put(COL_WV_SESSIONS_JSON, jsonSessions)
            putNullableDouble(COL_TOTAL_WEIGHT, totalWeightMg)
            putNullableDouble(COL_AVG_WEIGHT, avgWeightMg)
            putNullableDouble(COL_MIN_WEIGHT, minWeightMg)
            putNullableDouble(COL_MAX_WEIGHT, maxWeightMg)
            putNullableDouble(COL_STD_DEV, stdDevMg)
            putNullableDouble(COL_RSD, rsdPercent)
            putNullableDouble(COL_MAX_POS_DEV, maxPosDevPercent)
            putNullableDouble(COL_MAX_NEG_DEV, maxNegDevPercent)
            putNullableDouble(COL_MAX_ABS_DEV, maxAbsDevPercent)
            putNullableDouble(COL_USP_LIMIT, uspLimitPercent)
            put(COL_EXCEED_1X, exceeding1xCount)
            put(COL_EXCEED_2X, exceeding2xCount)
            put(COL_WV_STATUS, weightVarStatus.name)
            putNullableDouble(COL_FRI_INITIAL, friabilityInitial)
            putNullableDouble(COL_FRI_FINAL, friabilityFinal)
            put(COL_FRI_UNIT, friabilityUnit)
            putNullableDouble(COL_FRI_PERCENT, friabilityPercent)
            put(COL_FRI_VISUAL_OK, if (friabilityVisualOk) 1 else 0)
            put(COL_FRI_REV, friabilityRevolutions)
            put(COL_FRI_STATUS, friabilityStatus.name)
            put(COL_OVERALL_STATUS, overallStatus.name)
            put(COL_PHOTO_PATH, photoPath)
            put(COL_REMARKS, remarks.trim())
            put(COL_CREATED_AT, createdAt)
        }
    }

    private fun ContentValues.putNullableDouble(key: String, value: Double?) {
        if (value == null || !value.isFinite()) putNull(key) else put(key, value)
    }

    private fun Cursor.getNullableDoubleSafe(column: String): Double? {
        val idx = getColumnIndex(column)
        if (idx < 0 || isNull(idx)) return null
        return getDouble(idx)
    }

    private fun Cursor.getStringSafe(column: String): String {
        val idx = getColumnIndex(column)
        if (idx < 0 || isNull(idx)) return ""
        return getString(idx)
    }

    private fun Cursor.toBatchRecord(): BatchRecord {
        val weightsJson = getStringSafe(COL_WEIGHTS_JSON)
        val flatWeights = mutableListOf<Double>()
        if (weightsJson.isNotBlank()) {
            runCatching {
                val arr = JSONArray(weightsJson)
                for (i in 0 until arr.length()) {
                    val v = arr.optDouble(i)
                    if (v.isFinite() && v > 0.0) flatWeights.add(v)
                }
            }
        }

        val weightUnit = getStringSafe(COL_WEIGHT_UNIT).ifBlank { "mg" }
        val photoPath = getStringSafe(COL_PHOTO_PATH).takeIf { it.isNotBlank() }
        val createdAt = getLong(getColumnIndexOrThrow(COL_CREATED_AT))

        val sessionsJson = getStringSafe(COL_WV_SESSIONS_JSON)
        val sessions = mutableListOf<WeightCheckSession>()
        if (sessionsJson.isNotBlank()) {
            runCatching {
                val arr = JSONArray(sessionsJson)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val wArr = obj.optJSONArray("weightsMg") ?: JSONArray()
                    val ws = mutableListOf<Double>()
                    for (j in 0 until wArr.length()) {
                        val v = wArr.optDouble(j)
                        if (v.isFinite() && v > 0.0) ws.add(v)
                    }
                    sessions.add(
                        WeightCheckSession(
                            id = obj.optString("id").ifBlank { "check_${i + 1}" },
                            label = obj.optString("label").ifBlank { "Check ${i + 1}" },
                            weightUnit = obj.optString("weightUnit").ifBlank { "mg" },
                            weightsMg = ws,
                            photoPath = obj.optString("photoPath").takeIf { it.isNotBlank() },
                            recordedAt = obj.optLong("recordedAt", createdAt)
                        )
                    )
                }
            }
        }

        // Backward compatibility for v1 records saved before multi-check support
        val resolvedSessions = if (sessions.isNotEmpty()) {
            sessions
        } else if (flatWeights.isNotEmpty()) {
            listOf(
                WeightCheckSession(
                    label = "Check 1",
                    weightUnit = weightUnit,
                    weightsMg = flatWeights,
                    photoPath = photoPath,
                    recordedAt = createdAt
                )
            )
        } else {
            emptyList()
        }

        val totalWt = getNullableDoubleSafe(COL_TOTAL_WEIGHT)
            ?: if (flatWeights.isNotEmpty()) flatWeights.sum() else null

        return BatchRecord(
            id = getLong(getColumnIndexOrThrow(COL_ID)),
            productName = getStringSafe(COL_PRODUCT_NAME),
            batchNo = getStringSafe(COL_BATCH_NO),
            batchSize = getStringSafe(COL_BATCH_SIZE),
            mfgDate = getStringSafe(COL_MFG_DATE),
            expDate = getStringSafe(COL_EXP_DATE),
            targetAvgWeightMg = getNullableDoubleSafe(COL_TARGET_AVG_WT),
            disintegrationTime = getStringSafe(COL_DT),
            dtUnit = getStringSafe(COL_DT_UNIT).ifBlank { "min" },
            hardness = getStringSafe(COL_HARDNESS),
            hardnessUnit = getStringSafe(COL_HARDNESS_UNIT).ifBlank { "N" },
            thickness = getStringSafe(COL_THICKNESS),
            thicknessUnit = getStringSafe(COL_THICKNESS_UNIT).ifBlank { "mm" },
            weightsMg = flatWeights,
            weightUnit = weightUnit,
            weightChecks = resolvedSessions,
            totalWeightMg = totalWt,
            avgWeightMg = getNullableDoubleSafe(COL_AVG_WEIGHT),
            minWeightMg = getNullableDoubleSafe(COL_MIN_WEIGHT),
            maxWeightMg = getNullableDoubleSafe(COL_MAX_WEIGHT),
            stdDevMg = getNullableDoubleSafe(COL_STD_DEV),
            rsdPercent = getNullableDoubleSafe(COL_RSD),
            maxPosDevPercent = getNullableDoubleSafe(COL_MAX_POS_DEV),
            maxNegDevPercent = getNullableDoubleSafe(COL_MAX_NEG_DEV),
            maxAbsDevPercent = getNullableDoubleSafe(COL_MAX_ABS_DEV),
            uspLimitPercent = getNullableDoubleSafe(COL_USP_LIMIT),
            exceeding1xCount = getInt(getColumnIndexOrThrow(COL_EXCEED_1X)),
            exceeding2xCount = getInt(getColumnIndexOrThrow(COL_EXCEED_2X)),
            weightVarStatus = QcStatus.fromString(getStringSafe(COL_WV_STATUS)),
            friabilityInitial = getNullableDoubleSafe(COL_FRI_INITIAL),
            friabilityFinal = getNullableDoubleSafe(COL_FRI_FINAL),
            friabilityUnit = getStringSafe(COL_FRI_UNIT).ifBlank { "g" },
            friabilityPercent = getNullableDoubleSafe(COL_FRI_PERCENT),
            friabilityVisualOk = getInt(getColumnIndexOrThrow(COL_FRI_VISUAL_OK)) == 1,
            friabilityRevolutions = getStringSafe(COL_FRI_REV).ifBlank { "100 rev @ 25 rpm" },
            friabilityStatus = QcStatus.fromString(getStringSafe(COL_FRI_STATUS)),
            overallStatus = QcStatus.fromString(getStringSafe(COL_OVERALL_STATUS)),
            photoPath = photoPath,
            remarks = getStringSafe(COL_REMARKS),
            createdAt = createdAt
        )
    }

    companion object {
        private const val DB_NAME = "tablet_qc.db"
        private const val DB_VERSION = 2
        private const val TABLE_RECORDS = "batch_records"

        private const val COL_ID = "id"
        private const val COL_PRODUCT_NAME = "product_name"
        private const val COL_BATCH_NO = "batch_no"
        private const val COL_BATCH_SIZE = "batch_size"
        private const val COL_MFG_DATE = "mfg_date"
        private const val COL_EXP_DATE = "exp_date"
        private const val COL_TARGET_AVG_WT = "target_avg_weight_mg"
        private const val COL_DT = "disintegration_time"
        private const val COL_DT_UNIT = "dt_unit"
        private const val COL_HARDNESS = "hardness"
        private const val COL_HARDNESS_UNIT = "hardness_unit"
        private const val COL_THICKNESS = "thickness"
        private const val COL_THICKNESS_UNIT = "thickness_unit"
        private const val COL_WEIGHTS_JSON = "weights_json"
        private const val COL_WEIGHT_UNIT = "weight_unit"
        private const val COL_WV_SESSIONS_JSON = "wv_sessions_json"
        private const val COL_TOTAL_WEIGHT = "total_weight_mg"
        private const val COL_AVG_WEIGHT = "avg_weight_mg"
        private const val COL_MIN_WEIGHT = "min_weight_mg"
        private const val COL_MAX_WEIGHT = "max_weight_mg"
        private const val COL_STD_DEV = "std_dev_mg"
        private const val COL_RSD = "rsd_percent"
        private const val COL_MAX_POS_DEV = "max_pos_dev_percent"
        private const val COL_MAX_NEG_DEV = "max_neg_dev_percent"
        private const val COL_MAX_ABS_DEV = "max_abs_dev_percent"
        private const val COL_USP_LIMIT = "usp_limit_percent"
        private const val COL_EXCEED_1X = "exceed_1x_count"
        private const val COL_EXCEED_2X = "exceed_2x_count"
        private const val COL_WV_STATUS = "wv_status"
        private const val COL_FRI_INITIAL = "fri_initial"
        private const val COL_FRI_FINAL = "fri_final"
        private const val COL_FRI_UNIT = "fri_unit"
        private const val COL_FRI_PERCENT = "fri_percent"
        private const val COL_FRI_VISUAL_OK = "fri_visual_ok"
        private const val COL_FRI_REV = "fri_rev"
        private const val COL_FRI_STATUS = "fri_status"
        private const val COL_OVERALL_STATUS = "overall_status"
        private const val COL_PHOTO_PATH = "photo_path"
        private const val COL_REMARKS = "remarks"
        private const val COL_CREATED_AT = "created_at"
    }
}
