package com.bigmoe.onedge.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** DSpark in the app layer: the source code, which loads pass a draft file, the fallbacks and the file naming. */
@OptIn(ExperimentalCoroutinesApi::class)
class DsparkWiringTest {

    private val cfg = testLoadConfig()
    private fun modelFile(): File = File.createTempFile("model", ".gguf").apply { deleteOnExit() }

    @Test
    fun dsparkHasItsOwnCodeAndIsNeverTheDefault() {
        assertEquals(3, SpecSource.DSPARK.code)
        assertEquals(setOf(0, 1, 2, 3), SpecSource.entries.map { it.code }.toSet())
        assertEquals("guess-ahead stays off unless chosen", SpecSource.OFF, com.bigmoe.onedge.data.local.datastore.EngineSettings().spec)
    }

    @Test
    fun onlyDsparkAndSwitchedOnMtpPassADraftFile() {
        assertTrue(SpecSource.DSPARK.usesDraftFile(separateMtpDraftEnabled = false))
        assertTrue(SpecSource.DSPARK.usesDraftFile(separateMtpDraftEnabled = true))
        assertTrue(SpecSource.MTP.usesDraftFile(true))
        assertFalse("MTP keeps its own switch", SpecSource.MTP.usesDraftFile(false))
        assertFalse(SpecSource.OFF.usesDraftFile(true))
        assertFalse(SpecSource.NGRAM.usesDraftFile(true))
    }

    @Test
    fun dsparkWithoutAnAttachedDrafterTurnsGuessAheadOffAndSaysWhy() = runTest {
        val fake = FakeEngineBackend()
        val c = EngineController({ fake }, UnconfinedTestDispatcher(testScheduler))
        assertNull(c.loadModel(modelFile().path, cfg.copy(spec = SpecSource.DSPARK), draftPath = null))
        val ready = c.state.value as EngineState.Ready
        assertEquals(SpecSource.OFF, ready.info.config.spec)
        assertTrue(ready.info.loadWarning.orEmpty().contains("DSpark needs its drafter"))
        assertEquals(1, fake.loadAttempts.size)
        assertEquals(SpecSource.OFF, fake.loadAttempts[0].first.spec)
        assertNull(fake.loadAttempts[0].second)
    }

    @Test
    fun dsparkWithADrafterHandsItToTheEngine() = runTest {
        val fake = FakeEngineBackend()
        val c = EngineController({ fake }, UnconfinedTestDispatcher(testScheduler))
        assertNull(c.loadModel(modelFile().path, cfg.copy(spec = SpecSource.DSPARK), draftPath = "/models/dspark-drafter.gguf"))
        val ready = c.state.value as EngineState.Ready
        assertEquals(SpecSource.DSPARK, ready.info.config.spec)
        assertEquals("/models/dspark-drafter.gguf", ready.info.draftModelPath)
        assertEquals(SpecSource.DSPARK, fake.loadAttempts.single().first.spec)
        assertEquals("/models/dspark-drafter.gguf", fake.loadAttempts.single().second)
        assertNull(ready.info.loadWarning)
    }

    @Test
    fun aDrafterThatFailsToLoadFallsBackToPlainDecodingAndNamesDspark() = runTest {
        val fake = FakeEngineBackend().apply { draftLoadError = "vocabulary differs" }
        val c = EngineController({ fake }, UnconfinedTestDispatcher(testScheduler))
        assertNull(c.loadModel(modelFile().path, cfg.copy(spec = SpecSource.DSPARK), draftPath = "/models/dspark-drafter.gguf"))
        val ready = c.state.value as EngineState.Ready
        assertEquals(SpecSource.OFF, ready.info.config.spec)
        assertNull(ready.info.draftModelPath)
        val warning = ready.info.loadWarning.orEmpty()
        assertTrue(warning, warning.contains("The DSpark drafter failed to load") && warning.contains("vocabulary differs"))
        assertEquals(2, fake.loadAttempts.size)
    }

    @Test
    fun mtpBehaviourIsUnchanged() = runTest {
        val fake = FakeEngineBackend().apply { draftLoadError = "MTP architecture mismatch" }
        val c = EngineController({ fake }, UnconfinedTestDispatcher(testScheduler))
        assertNull(c.loadModel(modelFile().path, cfg.copy(spec = SpecSource.MTP), draftPath = "/draft/mtp-model.gguf"))
        val warning = (c.state.value as EngineState.Ready).info.loadWarning.orEmpty()
        assertTrue(warning.contains("Separate MTP draft failed to load"))
        assertFalse(warning.contains("DSpark"))
    }

    @Test
    fun aDsparkDrafterNameCountsAsADraftFileNotAModel() {
        assertTrue(ModelManager.isDraftName("dspark-Inkling-2-Mini-drafter-Q8_0.gguf"))
        assertTrue(ModelManager.isDraftName("Inkling-2-Mini-DSpark.gguf"))
        assertTrue(ModelManager.isDraftName("mtp-Qwen3.8-Flash-Next-shared-Q8_0.gguf"))
        assertFalse(ModelManager.isDraftName("Inkling-2-Mini-Q4_K_M.gguf"))
    }
}
