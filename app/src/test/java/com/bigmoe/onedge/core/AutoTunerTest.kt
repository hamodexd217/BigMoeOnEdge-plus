package com.bigmoe.onedge.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoTunerTest {

    private val phone = DeviceProfile(
        totalRamMb = 12 * 1024L, availRamMb = 6 * 1024L, cores = 8, fastCores = 5,
        soc = "Test SoC", memBandwidthGBs = 25.0, npuRuntime = true
    )
    private val moe = ModelFacts("/m/moe.gguf", "moe", 17L * 1024 * 1024 * 1024, ModelKind.MOE, expertCount = 128, expertUsed = 8)
    private val dense = ModelFacts("/m/dense.gguf", "dense", 4L * 1024 * 1024 * 1024, ModelKind.DENSE, expertCount = 0, expertUsed = 0)

    private val cacheChoices = setOf(500, 1000, 1250, 1500, 1750, 2000, 3000, 4000, 5000, 6000)
    private val ctxChoices = setOf(1024, 2048, 4096, 8192, 16384)

    @Test
    fun everyPlanUsesValuesTheManualScreenCanShow() {
        for (m in listOf(moe, dense)) for (t in AutoTier.values()) {
            val v = AutoTuner.plan(phone, m, t)
            assertTrue("ctx ${v.contextLength}", v.contextLength in ctxChoices)
            assertTrue("threads ${v.threadCount}", v.threadCount in 1..8)
            assertTrue("cache ${v.cacheMb}", v.cacheMb in cacheChoices || !m.isMoe)
            assertTrue(v.nExpertUsed in setOf(0, 2, 3, 4, 6))
            assertTrue(v.dropColdPct in setOf(0, 50, 75, 100))
            assertTrue(v.substitutePct in setOf(0, 10, 15, 20, 30))
        }
    }

    @Test
    fun accurateMoeIsLosslessAndFastestIsNot() {
        val acc = AutoTuner.plan(phone, moe, AutoTier.ACCURATE)
        assertEquals(0, acc.nExpertUsed); assertEquals(0, acc.dropColdPct); assertEquals(0, acc.substitutePct)
        assertFalse(acc.npuPrefill)
        val fast = AutoTuner.plan(phone, moe, AutoTier.FASTEST)
        assertTrue(fast.nExpertUsed in 1..7); assertTrue(fast.dropColdPct > 0)
    }

    @Test
    fun prefetchModesNeverConflict() {
        for (m in listOf(moe, dense)) for (t in AutoTier.values()) {
            val v = AutoTuner.plan(phone, m, t)
            assertFalse("both prefetchers", v.predictPrefetch && v.prefetchLayers > 0)
            assertEquals(0, v.routeAhead)
        }
    }

    @Test
    fun speedOrderingMatchesTheTiers() {
        for (m in listOf(moe, dense)) {
            val tps = AutoTier.values().map { AutoTuner.estimateTps(phone, m, it, AutoTuner.plan(phone, m, it)) }
            assertTrue("$tps", tps[0] > tps[1] && tps[1] > tps[2])
        }
    }

    @Test
    fun denseFastestUsesGuessAheadOthersDoNot() {
        assertEquals(SpecSource.NGRAM, AutoTuner.plan(phone, dense, AutoTier.FASTEST).spec)
        assertEquals(SpecSource.OFF, AutoTuner.plan(phone, dense, AutoTier.BALANCED).spec)
        assertEquals(SpecSource.OFF, AutoTuner.plan(phone, moe, AutoTier.FASTEST).spec)
    }

    @Test
    fun tinyPhoneStillGetsAValidPlan() {
        val tiny = phone.copy(totalRamMb = 3 * 1024L, availRamMb = 800L, fastCores = 2, cores = 4, npuRuntime = false)
        val v = AutoTuner.plan(tiny, moe, AutoTier.ACCURATE)
        assertTrue(v.contextLength >= 1024); assertTrue(v.cacheMb >= 500); assertFalse(v.npuPrefill)
        val tps = AutoTuner.estimateTps(tiny, moe, AutoTier.ACCURATE, v)
        assertTrue(tps in 0.1..200.0)
    }

    @Test
    fun codecRoundTripsAndRejectsGarbage() {
        val v = AutoTuner.plan(phone, moe, AutoTier.BALANCED)
        val save = AutoSave("abc-123", "My save", AutoTier.BALANCED, "MOE", "moe", 5L, v, 4.2, measuredTps = 3.9, measuredAt = 9L)
        val back = AutoSaveCodec.parse(AutoSaveCodec.toJson(save))
        assertNotNull(back)
        assertEquals(save, back)
        assertNull(AutoSaveCodec.parse("not json"))
        assertNull(AutoSaveCodec.parse("{\"format\":\"other\",\"version\":1}"))
    }

    @Test
    fun codecClampsHostileValues() {
        val v = AutoTuner.plan(phone, moe, AutoTier.BALANCED)
        val json = AutoSaveCodec.toJson(AutoSave("x1", "n", AutoTier.BALANCED, "MOE", "m", 1L, v, 1.0))
            .replace("\"threadCount\": ${v.threadCount}", "\"threadCount\": 9999")
        val parsed = AutoSaveCodec.parse(json)!!
        assertEquals(32, parsed.values.threadCount)
    }

    @Test
    fun namesAreCleaned() {
        assertEquals("a b", AutoSaveCodec.cleanName("  a   b  "))
        assertEquals(AutoSaveCodec.MAX_NAME, AutoSaveCodec.cleanName("x".repeat(500)).length)
    }

    private val big = ModelFacts("/m/big.gguf", "big", 20L * 1024 * 1024 * 1024, ModelKind.MOE, expertCount = 128, expertUsed = 8)

    @Test
    fun npuIsOffUnlessAskedAndNeverOnAccurate() {
        for (t in AutoTier.values()) assertFalse(AutoTuner.plan(phone, moe, t).npuPrefill)
        assertTrue(AutoTuner.plan(phone, moe, AutoTier.FASTEST, allowNpu = true).npuPrefill)
        assertTrue(AutoTuner.plan(phone, moe, AutoTier.BALANCED, allowNpu = true).npuPrefill)
        assertFalse(AutoTuner.plan(phone, moe, AutoTier.ACCURATE, allowNpu = true).npuPrefill)
        assertFalse(AutoTuner.plan(phone, dense, AutoTier.FASTEST, allowNpu = true).npuPrefill)
    }

    @Test
    fun noTierUsesTheSettingsThatCrashedADevice() {
        for (m in listOf(moe, big, dense)) for (t in AutoTier.values()) {
            val v = AutoTuner.plan(phone, m, t, allowNpu = true)
            assertEquals("substitute $t", 0, v.substitutePct)
            assertFalse("two-wave $t", v.ioTwoWave)
            assertTrue("spec max $t", v.predictSpecMax <= 2)
        }
        // The top-k cut is mild: 8 experts -> 6, never lower.
        assertEquals(6, AutoTuner.plan(phone, moe, AutoTier.FASTEST).nExpertUsed)
    }

    @Test
    fun sanitizeStripsOldRiskySettings() {
        val risky = AutoTuner.plan(phone, moe, AutoTier.FASTEST).copy(substitutePct = 20, ioTwoWave = true, predictSpecMax = 4)
        val clean = AutoTuner.sanitize(risky)
        assertEquals(0, clean.substitutePct); assertFalse(clean.ioTwoWave); assertEquals(2, clean.predictSpecMax)
        assertEquals(clean, AutoTuner.sanitize(clean))
    }

    @Test
    fun plansForABigModelStayInsideTheRamBudget() {
        for (t in AutoTier.values()) {
            val v = AutoTuner.plan(phone, big, t)
            assertTrue("$t footprint ${AutoTuner.footprintMb(big, v)} > ${AutoTuner.usableMb(phone)}", AutoTuner.fitsInRam(phone, big, v))
            assertEquals(256, v.batchWidth)
        }
    }

    @Test
    fun aModelThatCannotFitIsReportedAsNotFitting() {
        val small = phone.copy(totalRamMb = 6 * 1024L, availRamMb = 2 * 1024L)
        for (t in AutoTier.values()) assertFalse(AutoTuner.fitsInRam(small, big, AutoTuner.plan(small, big, t)))
    }

    @Test
    fun saferShrinksUntilTheFloorThenGivesUp() {
        var v: TunedValues? = AutoTuner.plan(phone, moe, AutoTier.FASTEST, allowNpu = true).copy(contextLength = 8192, cacheMb = 6000)
        var steps = 0
        while (true) {
            val next = AutoTuner.safer(v!!) ?: break
            assertTrue(next.cacheMb <= v.cacheMb && next.contextLength <= v.contextLength)
            assertFalse(next.npuPrefill)
            v = next
            steps++
            assertTrue("did not converge", steps < 20)
        }
        assertEquals(500, v!!.cacheMb); assertEquals(1024, v.contextLength); assertTrue(steps > 0)
    }

    // ── Looped models (Inkling 2 Mini) ──────────────────────────────────────────────────────────────────────

    private val miniSummary = GgufSummary(
        architecture = "inkling2_loop", expertCount = 128, kind = ModelKind.MOE,
        blockCount = 24, loop = LoopInfo(start = 6, end = 18, passes = 3, gateRank = 64)
    )

    private fun loopedMini(withRealKv: Boolean = true) = ModelFacts(
        path = "/m/inkling.gguf", name = "inkling", sizeBytes = 16L * 1024 * 1024 * 1024, kind = ModelKind.MOE,
        expertCount = 128, expertUsed = 8,
        loop = miniSummary.loop, blockCount = miniSummary.blockCount,
        kvLayout = if (withRealKv) ModelFamilies.kvLayoutFor(miniSummary) else null,
        loopWorkFactor = ModelFamilies.loopWorkFactorFor(miniSummary)
    )

    @Test
    fun ordinaryModelsAreNotLooped() {
        assertFalse(moe.isLooped)
        assertEquals(1.0, moe.loopVisitRatio, 0.0)
        assertEquals(1.0, moe.workFactor, 0.0)
        // A single pass is not a loop for planning purposes.
        val onePass = moe.copy(loop = LoopInfo(6, 18, 1), blockCount = 24)
        assertFalse(onePass.isLooped)
        assertEquals(1.0, onePass.workFactor, 0.0)
    }

    @Test
    fun loopedMiniCountsLayerVisits() {
        val m = loopedMini()
        assertTrue(m.isLooped)
        assertEquals(2.0, m.loopVisitRatio, 1e-9)          // 48 visits over 24 stored layers
        assertEquals(5.4 / 3.4, m.workFactor, 1e-9)        // model card: 5.4B effective vs 3.4B active
        // Without the model-card figure the planner falls back to the (larger, safer) visit ratio.
        assertEquals(2.0, m.copy(loopWorkFactor = 0.0).workFactor, 1e-9)
    }

    @Test
    fun kvLayoutMbMatchesHandCalculation() {
        val kv = ModelFamilies.kvLayoutFor(miniSummary)!!
        // 2 (K,V) * 8 heads * 128 dims * 2 bytes = 4096 bytes per cached token per layer visit.
        // 16384 tokens: 8 global visits * 16384 + 40 window visits * (1024 + 512) = 192512 slots = 752 MB.
        assertEquals(752.0, kv.mb(16384), 1e-6)
        // 1024 tokens: the window holds everything: (8 + 40) * 1024 slots = 192 MB.
        assertEquals(192.0, kv.mb(1024), 1e-6)
    }

    @Test
    fun loopedPlansStayLosslessInEveryTier() {
        val m = loopedMini()
        for (t in AutoTier.values()) {
            val v = AutoTuner.plan(phone, m, t)
            assertEquals("$t", 0, v.nExpertUsed)
            assertEquals("$t", 0, v.dropColdPct)
            assertEquals("$t", 0, v.substitutePct)
            assertEquals("$t", 0, v.prefetchLayers)
            assertFalse("$t", v.predictPrefetch)
            assertEquals("$t", 0, v.predictSpecMax)
            assertEquals("$t", 0, v.routeAhead)
            assertEquals("$t", SpecSource.OFF, v.spec)
            assertTrue("ctx ${v.contextLength}", v.contextLength in ctxChoices)
            assertTrue("cache ${v.cacheMb}", v.cacheMb in cacheChoices)
        }
    }

    @Test
    fun realKvGeometryReplacesTheOversizedSizeBasedEstimate() {
        val v = AutoTuner.plan(phone, loopedMini(), AutoTier.ACCURATE).copy(contextLength = 16384)
        val exact = AutoTuner.footprintMb(loopedMini(withRealKv = true), v)
        val guessed = AutoTuner.footprintMb(loopedMini(withRealKv = false), v)
        // The size-based guess (scaled by the visit ratio) is far larger than the real 752 MB cache.
        assertTrue("exact $exact guessed $guessed", exact + 10_000 < guessed)
    }

    @Test
    fun sizeBasedKvEstimateIsScaledByTheVisitRatioWhenGeometryIsUnknown() {
        val looped = loopedMini(withRealKv = false)
        val plain = looped.copy(loop = null, blockCount = 0, loopWorkFactor = 0.0)
        val v = AutoTuner.plan(phone, plain, AutoTier.BALANCED).copy(contextLength = 4096)
        val extra = AutoTuner.footprintMb(looped, v) - AutoTuner.footprintMb(plain, v)
        // Same weights and cache; only the KV term differs, and it doubles (48 visits over 24 layers).
        val plainKv = (4096 * 0.04 * looped.sizeGb).toLong()
        assertEquals(plainKv.toDouble(), extra.toDouble(), 2.0)
    }

    @Test
    fun loopedModelIsEstimatedSlowerThanTheSameModelWithoutTheLoop() {
        val looped = loopedMini()
        val plain = looped.copy(loop = null, blockCount = 0, kvLayout = null, loopWorkFactor = 0.0)
        for (t in AutoTier.values()) {
            val v = AutoTuner.plan(phone, looped, t)
            val a = AutoTuner.estimateTps(phone, looped, t, v)
            val b = AutoTuner.estimateTps(phone, plain, t, v)
            assertTrue("$t looped $a plain $b", a < b)
        }
    }

    @Test
    fun describeMentionsTheLoopAndNothingElseChangesForOrdinaryModels() {
        val m = loopedMini()
        val lines = AutoTuner.describe(AutoTuner.plan(phone, m, AutoTier.BALANCED), m)
        assertTrue(lines.any { it.startsWith("Looped model: layers 6-17 run 3 times") })
        val ordinary = AutoTuner.describe(AutoTuner.plan(phone, moe, AutoTier.BALANCED), moe)
        assertTrue(ordinary.none { it.startsWith("Looped model") })
    }
}
