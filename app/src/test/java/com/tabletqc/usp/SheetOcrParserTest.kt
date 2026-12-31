package com.tabletqc.usp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetOcrParserTest {

    @Test
    fun parsesTwoColumnMgTableIgnoringSerialsAndSummary() {
        val lines = listOf(
            "Product Name: Paracetamol 500mg",
            "Batch No.: B2604",
            "Batch Size: 100,000 tabs",
            "MFG Date: 12/2026",
            "EXP Date: 11/2028",
            "Sr. No.   Weight (mg)   Sr. No.   Weight (mg)",
            "1         501.4         6         498.2",
            "2         503.6         7         496.9",
            "3         5O0.5         8         502,1",
            "4         497.8         9         50l.7",
            "5         499.1         10        504.3",
            "Average: 500.56 mg",
            "Total: 5005.6 mg",
            "Friability W1: 6.5120",
            "Friability W2: 6.4985",
            "DT: 04:15",
            "Hardness: 88.5 N",
            "Thickness: 4.32 mm"
        )

        val result = SheetOcrParser.parseFromLines(lines)
        assertEquals("mg", result.detectedUnit)
        val selected = result.candidates.filter { it.selected }.map { it.rawValue }
        assertEquals(10, selected.size)
        assertTrue(selected.contains(500.5)) // 5O0.5 normalized
        assertTrue(selected.contains(502.1)) // 502,1 normalized
        assertTrue(selected.contains(501.7)) // 50l.7 normalized

        assertEquals("Paracetamol 500mg", result.metadataHints.productName)
        assertEquals("B2604", result.metadataHints.batchNo)
        assertEquals("100,000 tabs", result.metadataHints.batchSize)
        assertEquals("12/2026", result.metadataHints.mfgDate)
        assertEquals("11/2028", result.metadataHints.expDate)
        assertEquals(6.5120, result.metadataHints.friabilityW1!!, 1e-6)
        assertEquals(6.4985, result.metadataHints.friabilityW2!!, 1e-6)
        assertEquals("04:15", result.metadataHints.dt)
        assertEquals("88.5", result.metadataHints.hardness)
        assertEquals("4.32", result.metadataHints.thickness)
    }

    @Test
    fun detectsGramsAndUnchecksOutlierSum() {
        val lines = listOf(
            "Tablet Weight Log (g)",
            "1. 0.5024",
            "2. 0.4987",
            "3. 0.5012",
            "4. 0.4995",
            "5. 0.5030",
            "6. 3.0048" // Unlabeled sum/outlier row
        )
        val result = SheetOcrParser.parseFromLines(lines)
        assertEquals("g", result.detectedUnit)
        val selected = result.candidates.filter { it.selected }
        val skipped = result.candidates.filter { !it.selected }
        assertEquals(5, selected.size)
        assertEquals(1, skipped.size)
        assertEquals(3.0048, skipped.first().rawValue, 1e-6)
    }
}
