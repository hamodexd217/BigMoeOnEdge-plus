package com.bigmoe.onedge.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelFamiliesTest {
    @Test
    fun recognisesLiquidAndFlintArchitectures() {
        assertEquals(ModelFamilies.LIQUID_LFM2, ModelFamilies.familyOf("lfm2"))
        assertEquals(ModelFamilies.LIQUID_LFM2, ModelFamilies.familyOf("LFM2MoE"))
        assertEquals(ModelFamilies.LIQUID_LFM3, ModelFamilies.familyOf("lfm3"))
        assertEquals(ModelFamilies.FLINT, ModelFamilies.familyOf("flint"))
        assertNull(ModelFamilies.familyOf("llama"))
    }

    @Test
    fun extractsTheArchitectureFromTheNativeError() {
        assertEquals("lfm4", ModelFamilies.unknownArchitectureIn("llama_model_load: unknown model architecture: 'lfm4'"))
        assertNull(ModelFamilies.unknownArchitectureIn("failed to load model: /x.gguf"))
    }

    @Test
    fun explainsUnknownArchitecturesAndLeavesOtherErrorsAlone() {
        val msg = ModelFamilies.explainLoadError("unknown model architecture: 'lfm4'")
        assertTrue(msg.contains("'lfm4'"))
        assertTrue(msg.contains("LFM2"))
        assertTrue(msg.contains("flint"))
        assertEquals("out of memory", ModelFamilies.explainLoadError("out of memory"))
        assertNotNull(ModelFamilies.explainLoadError("unknown model architecture: 'something'"))
    }

    @Test
    fun npuMappingFailuresGetAnActionableHint() {
        val msg = ModelFamilies.explainLoadError("prefill device HTP0: the device-placed reservation decode failed (ggml-hex: fastrpc_mmap failed (see log for details))")
        assertTrue(msg.contains("fastrpc_mmap failed"))
        assertTrue(msg.contains("Turn off NPU prefill"))
        assertEquals("out of memory", ModelFamilies.explainLoadError("out of memory"))
    }

    // ── Inkling 2 Mini ──────────────────────────────────────────────────────────────────────────────────────

    private val miniSummary = GgufSummary(
        architecture = "inkling2_loop",
        expertCount = 128,
        kind = ModelKind.MOE,
        blockCount = 24,
        loop = LoopInfo(start = 6, end = 18, passes = 3, gateRank = 64)
    )

    @Test
    fun inklingMiniIsRecognisedAndMarkedUnverified() {
        assertEquals(ModelFamilies.INKLING_2_MINI, ModelFamilies.familyOf("inkling2_loop"))
        assertEquals(ModelFamilies.INKLING_2_MINI, ModelFamilies.familyOf("Inkling2_Loop"))
        // The native graph is compiled in, but nobody has run it on a device yet.
        assertTrue(ModelFamilies.INKLING_2_MINI.builtIn)
        assertFalse(ModelFamilies.INKLING_2_MINI.verified)
        assertTrue(ModelFamilies.LIQUID_LFM2.verified)
        assertTrue(ModelFamilies.INKLING_2_MINI in ModelFamilies.BUILT_IN)
        assertTrue(ModelFamilies.isInklingArchitecture("inkling2_loop"))
        assertTrue(ModelFamilies.isInklingArchitecture("INKLING2"))
        assertFalse(ModelFamilies.isInklingArchitecture("llama"))
    }

    @Test
    fun unknownArchitectureMessageListsInklingWithTheBuiltInFamilies() {
        val msg = ModelFamilies.explainLoadError("unknown model architecture: 'lfm4'")
        assertTrue(msg.contains("Inkling"))
    }

    @Test
    fun inklingLoadErrorsExplainWhatIsMissing() {
        val mini = ModelFamilies.explainLoadError("llama_model_load: unknown model architecture: 'inkling2_loop'", miniSummary)
        assertTrue(mini.contains("Inkling 2 Mini"))
        assertTrue(mini.contains("INKLING_2_MINI.md"))
        assertFalse(mini.contains("Built in for the families"))

        val unsloth = GgufSummary(
            architecture = "inkling2", expertCount = 128, kind = ModelKind.MOE, blockCount = 48,
            loop = LoopInfo(6, 18, 3, layout = LoopLayout.PER_VISIT)
        )
        val root = ModelFamilies.explainLoadError("unknown model architecture: 'inkling2'", unsloth)
        assertTrue(root.contains("Mainline_Support"))
        assertTrue(root.contains(".gguf_file"))

        // The Unsloth layout is explained even when the engine fails some other way than "unknown architecture".
        val otherFailure = ModelFamilies.explainLoadError("failed to load model: missing tensor", unsloth)
        assertTrue(otherFailure.contains("Mainline_Support"))
        // and the engine's own message is kept, so a naming difference in the file can be read off it
        assertTrue(otherFailure.contains("Engine message: failed to load model: missing tensor"))

        val plain = ModelFamilies.explainLoadError("unknown model architecture: 'inkling2'")
        assertFalse(plain.contains("Mainline_Support"))
        assertTrue(plain.contains("inkling2_loop"))

        assertTrue(ModelFamilies.explainLoadError("unknown model architecture: 'inkling'").contains("original Inkling"))
    }

    @Test
    fun inklingMiniKvLayoutMatchesTheOfficialConfig() {
        val kv = ModelFamilies.kvLayoutFor(miniSummary)
        assertNotNull(kv)
        // Global layers 5, 11, 17, 23: 5 and 23 sit outside the loop (1 visit), 11 and 17 inside it (3 visits each).
        assertEquals(8, kv!!.globalVisits)
        assertEquals(40, kv.localVisits)
        assertEquals(8, kv.kvHeads)
        assertEquals(128, kv.headDim)
        assertEquals(1024, kv.windowTokens)
        assertEquals(5.4 / 3.4, ModelFamilies.loopWorkFactorFor(miniSummary), 1e-9)
    }

    @Test
    fun kvLayoutIsOnlyUsedWhenTheHeaderMatchesMiniExactly() {
        assertNull(ModelFamilies.kvLayoutFor(miniSummary.copy(loop = LoopInfo(6, 18, 2))))
        assertNull(ModelFamilies.kvLayoutFor(miniSummary.copy(blockCount = 26)))
        assertNull(ModelFamilies.kvLayoutFor(miniSummary.copy(expertCount = 64)))
        assertNull(ModelFamilies.kvLayoutFor(miniSummary.copy(architecture = "inkling2")))
        assertNull(ModelFamilies.kvLayoutFor(miniSummary.copy(loop = null)))
        // the earlier layout counts 48 visits in block_count; with 24 stored layers it is the same model
        val unslothMini = miniSummary.copy(architecture = "inkling2", blockCount = 48, loop = LoopInfo(6, 18, 3, layout = LoopLayout.PER_VISIT))
        assertNotNull(ModelFamilies.kvLayoutFor(unslothMini))
        assertEquals(8, ModelFamilies.kvLayoutFor(unslothMini)!!.globalVisits)
        assertNull(ModelFamilies.kvLayoutFor(unslothMini.copy(blockCount = 50)))
        assertNull(ModelFamilies.kvLayoutFor(unslothMini.copy(architecture = "inkling2_loop")))
        assertNull(ModelFamilies.kvLayoutFor(miniSummary.copy(architecture = "inkling2")))
        assertEquals(0.0, ModelFamilies.loopWorkFactorFor(miniSummary.copy(loop = null)), 0.0)
    }

    // ── MTP compatibility ───────────────────────────────────────────────────────────────────────────────────

    @Test
    fun mtpIsRefusedForInklingFamiliesWithAReason() {
        val mini = ModelFamilies.mtpIncompatibleReason("inkling2_loop")
        assertNotNull(mini)
        assertTrue(mini!!.contains("DSpark"))
        assertNotNull(ModelFamilies.mtpIncompatibleReason("inkling2"))
        assertNotNull(ModelFamilies.mtpIncompatibleReason(" Inkling "))
        assertTrue(ModelFamilies.mtpIncompatibleReason("inkling")!!.contains("original Inkling"))
    }

    @Test
    fun mtpIsLeftAloneForOtherArchitectures() {
        for (arch in listOf("qwen4exp", "qwen3moe", "llama", "lfm2", "lfm3", "flint", "")) {
            assertNull(arch, ModelFamilies.mtpIncompatibleReason(arch))
        }
    }
}
