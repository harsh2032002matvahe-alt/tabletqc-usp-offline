package com.tabletqc.usp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UspCalculatorTest {

    @Test
    fun uspWeightLimitsMatchOfficialTiers() {
        assertEquals(10.0, UspCalculator.uspWeightLimitPercent(80.0), 1e-6)
        assertEquals(10.0, UspCalculator.uspWeightLimitPercent(130.0), 1e-6)
        assertEquals(7.5, UspCalculator.uspWeightLimitPercent(130.1), 1e-6)
        assertEquals(7.5, UspCalculator.uspWeightLimitPercent(250.0), 1e-6)
        assertEquals(7.5, UspCalculator.uspWeightLimitPercent(324.0), 1e-6)
        assertEquals(5.0, UspCalculator.uspWeightLimitPercent(324.1), 1e-6)
        assertEquals(5.0, UspCalculator.uspWeightLimitPercent(500.0), 1e-6)
    }

    @Test
    fun weightVariationPassWhenAllWithinLimit() {
        val weights = List(20) { 500.0 }
        val res = UspCalculator.calculateWeightVariation(weights)!!
        assertEquals(20, res.count)
        assertEquals(500.0, res.avgWeightMg, 1e-6)
        assertEquals(0.0, res.stdDevMg, 1e-6)
        assertEquals(0.0, res.rsdPercent, 1e-6)
        assertEquals(5.0, res.uspLimitPercent, 1e-6)
        assertEquals(0, res.exceeding1xCount)
        assertEquals(0, res.exceeding2xCount)
        assertEquals(QcStatus.PASS, res.status)
        assertNull(res.sampleNote)
    }

    @Test
    fun weightVariationPassWithExactlyTwoExceeding1x() {
        // 18 tabs at 500, 1 tab at 530 (+6% > 5%, < 10%), 1 tab at 470 (-6% < -5%, > -10%)
        val weights = MutableList(18) { 500.0 }.apply {
            add(530.0)
            add(470.0)
        }
        val res = UspCalculator.calculateWeightVariation(weights)!!
        assertEquals(500.0, res.avgWeightMg, 1e-6)
        assertEquals(2, res.exceeding1xCount)
        assertEquals(0, res.exceeding2xCount)
        assertEquals(6.0, res.maxPosDevPercent, 1e-4)
        assertEquals(-6.0, res.maxNegDevPercent, 1e-4)
        assertEquals(QcStatus.PASS, res.status)
    }

    @Test
    fun weightVariationFailWithThreeExceeding1x() {
        // Keep mean = 500: 15x 500, 2x 530, 1x 530, 2x 455 -> Wait, 455 is -9% (also >1x)
        // Use 16x 500, 2x 530 (+6%), 1x 530 (+6%) -> offset with 90mg across 17? Simpler: 17x 500, 3x 530 -> avg = 504.5
        val weights = MutableList(17) { 500.0 }.apply {
            add(535.0)
            add(535.0)
            add(535.0)
        }
        val res = UspCalculator.calculateWeightVariation(weights)!!
        assertTrue(res.exceeding1xCount >= 3)
        assertEquals(QcStatus.FAIL, res.status)
    }

    @Test
    fun weightVariationFailWithOneExceeding2x() {
        val weights = MutableList(19) { 500.0 }.apply {
            add(570.0) // avg=503.5, dev=+13.21% > 10% (2x limit)
        }
        val res = UspCalculator.calculateWeightVariation(weights)!!
        assertEquals(1, res.exceeding2xCount)
        assertEquals(QcStatus.FAIL, res.status)
    }

    @Test
    fun friabilityCalculationsAndCriteria() {
        val pass = UspCalculator.calculateFriability(6.5000, 6.4500, "g", true)!!
        assertEquals((0.05 / 6.5) * 100.0, pass.friabilityPercent, 1e-6)
        assertEquals(QcStatus.PASS, pass.status)

        val failLoss = UspCalculator.calculateFriability(6.5000, 6.4000, "g", true)!!
        assertTrue(failLoss.friabilityPercent > 1.0)
        assertEquals(QcStatus.FAIL, failLoss.status)

        val failBroken = UspCalculator.calculateFriability(6.5000, 6.4900, "g", false)!!
        assertEquals(QcStatus.FAIL, failBroken.status)

        val inverted = UspCalculator.calculateFriability(6.5000, 6.5200, "g", true)!!
        assertEquals(QcStatus.FAIL, inverted.status)
        assertNotNull(inverted.note)
    }

    @Test
    fun friabilityRecommendationMatchesUsp1216() {
        val small = UspCalculator.recommendedFriabilitySampleNote(500.0)!!
        assertTrue(small.contains("6.5 g"))
        assertTrue(small.contains("13 tabs"))

        val large = UspCalculator.recommendedFriabilitySampleNote(700.0)!!
        assertTrue(large.contains("10 whole tablets"))
    }

    @Test
    fun computesTotalWeightAndCombinedBatchChecksSummary() {
        val c1 = UspCalculator.calculateWeightVariation(List(20) { 500.0 })!!
        assertEquals(10000.0, c1.totalWeightMg, 1e-6)
        assertEquals("10000.00 mg (10.0000 g)", UspCalculator.formatTotalWeight(c1.totalWeightMg))

        // Second check fails (1 tablet >2x limit)
        val c2Weights = MutableList(19) { 500.0 }.apply { add(570.0) }
        val c2 = UspCalculator.calculateWeightVariation(c2Weights)!!
        assertEquals(10070.0, c2.totalWeightMg, 1e-6)
        assertEquals(QcStatus.FAIL, c2.status)

        val combined = UspCalculator.summarizeBatchChecks(listOf(c1, c2))!!
        assertEquals(2, combined.checkCount)
        assertEquals(40, combined.totalTablets)
        assertEquals(20070.0, combined.combinedTotalWeightMg, 1e-6)
        assertEquals(501.75, combined.combinedAvgWeightMg, 1e-6)
        assertEquals(QcStatus.FAIL, combined.overallStatus)
    }

    @Test
    fun computesTargetDiffAgainstBmrAvgWeight() {
        assertEquals(0.24, UspCalculator.targetDiffPercent(501.2, 500.0)!!, 1e-4)
        assertEquals(-1.0, UspCalculator.targetDiffPercent(495.0, 500.0)!!, 1e-4)
        assertNull(UspCalculator.targetDiffPercent(500.0, null))
    }
}
