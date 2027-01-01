package com.tabletqc.usp

import org.junit.Assert.assertEquals
import org.junit.Test

class BatchDocOcrParserTest {

    @Test
    fun parsesIndianPharmaBmrHeader() {
        val lines = listOf(
            "BATCH MANUFACTURING RECORD",
            "Name of Product: Paracetamol Tablets IP 500 mg",
            "B. No.: PCM-26014   Std. Batch Size: 1,00,000 Tablets",
            "Mfg. Dt.: DEC 2026   Exp. Dt.: NOV 2028"
        )
        val h = BatchDocOcrParser.parseFromLines(lines)
        assertEquals("Paracetamol Tablets IP 500 mg", h.productName)
        assertEquals("PCM-26014", h.batchNo)
        assertEquals("1,00,000 Tablets", h.batchSize)
        assertEquals("12/2026", h.mfgDate)
        assertEquals("11/2028", h.expDate)
        assertEquals(5, BatchDocOcrParser.countBatchFields(h))
    }

    @Test
    fun parsesStackedIndentTableCells() {
        val lines = listOf(
            "PRODUCTION INDENT",
            "Product Name:",
            "Metformin HCl Tablets IP 500 mg",
            "Batch No.",
            "MTF26A09",
            "Indent Qty:",
            "2,50,000 Tabs",
            "Date of Manufacturing:",
            "15/12/2026",
            "Date of Expiry:",
            "14/12/2028"
        )
        val h = BatchDocOcrParser.parseFromLines(lines)
        assertEquals("Metformin HCl Tablets IP 500 mg", h.productName)
        assertEquals("MTF26A09", h.batchNo)
        assertEquals("2,50,000 Tabs", h.batchSize)
        assertEquals("12/2026", h.mfgDate)
        assertEquals("12/2028", h.expDate)
    }

    @Test
    fun parsesProductLabelWithoutProductPrefixAndCompactStripDates() {
        val lines = listOf(
            "Sample Pharma Pvt. Ltd.",
            "Azithromycin Tablets IP 500 mg",
            "Lot No.: AZT-2608",
            "Batch Qty: 50,000 Nos.",
            "MFD 12/26  EXP 11/28"
        )
        val h = BatchDocOcrParser.parseFromLines(lines)
        assertEquals("Azithromycin Tablets IP 500 mg", h.productName)
        assertEquals("AZT-2608", h.batchNo)
        assertEquals("50,000 Nos", h.batchSize)
        assertEquals("12/2026", h.mfgDate)
        assertEquals("11/2028", h.expDate)
    }

    @Test
    fun doesNotConfuseBatchSizeWithBatchNoOnSameLine() {
        val lines = listOf(
            "Batch Size: 100,000 Tabs   Batch No.: B2604",
            "Product: Cefixime Tablets 200 mg",
            "Mfg Date: 2026-12-01   Use Before: 2028-11-30"
        )
        val h = BatchDocOcrParser.parseFromLines(lines)
        assertEquals("Cefixime Tablets 200 mg", h.productName)
        assertEquals("B2604", h.batchNo)
        assertEquals("100,000 Tabs", h.batchSize)
        assertEquals("12/2026", h.mfgDate)
        assertEquals("11/2028", h.expDate)
    }

    @Test
    fun normalizesAllPharmaDateFormatsToMonthYear() {
        assertEquals("12/2026", BatchDocOcrParser.normalizeDate("15/12/2026"))
        assertEquals("12/2026", BatchDocOcrParser.normalizeDate("2026-12-01"))
        assertEquals("12/2026", BatchDocOcrParser.normalizeDate("DEC 2026"))
        assertEquals("12/2026", BatchDocOcrParser.normalizeDate("12/26"))
        assertEquals("11/2028", BatchDocOcrParser.normalizeDate("14-Nov-28"))
        assertEquals("03/2027", BatchDocOcrParser.normalizeDate("03/2027"))
    }

    @Test
    fun parsesAvgWeightFromBmrAndLabelInMgAndG() {
        val bmrLines = listOf(
            "Product Name: Amoxicillin Tablets IP 500 mg",
            "Theoretical Avg. Weight: 650.5 mg",
            "Batch No.: AMX-2701"
        )
        val bmr = BatchDocOcrParser.parseFromLines(bmrLines)
        assertEquals(650.5, bmr.targetAvgWeightMg!!, 1e-6)

        val labelLines = listOf(
            "Product: Paracetamol Tablets 500 mg",
            "Avg. Wt.:",
            "0.500 g"
        )
        val label = BatchDocOcrParser.parseFromLines(labelLines)
        assertEquals(500.0, label.targetAvgWeightMg!!, 1e-6)
    }
}
