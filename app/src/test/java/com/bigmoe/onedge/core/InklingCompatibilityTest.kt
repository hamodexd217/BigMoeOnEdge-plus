package com.bigmoe.onedge.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Inkling 2 Mini at the engine-controller level: MTP must be switched off (not fail the load) for its architecture,
 * other architectures keep the existing MTP behaviour, and a rejected architecture is explained.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class InklingCompatibilityTest {

    private val cfg = testLoadConfig()

    private fun le(size: Int, fill: (ByteBuffer) -> Unit): ByteArray =
        ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).also(fill).array()

    /** A header-only GGUF: architecture, block_count, expert_count and (optionally) the `inkling2_loop` loop keys. */
    private fun ggufFile(arch: String, loop: Boolean): File {
        val body = ByteArrayOutputStream()
        var kv = 0
        fun u32(v: Long) = body.write(le(4) { it.putInt(v.toInt()) })
        fun u64(v: Long) = body.write(le(8) { it.putLong(v) })
        fun str(s: String) { val b = s.toByteArray(); u64(b.size.toLong()); body.write(b) }
        fun string(k: String, v: String) { str(k); u32(8); str(v); kv++ }
        fun uint32(k: String, v: Long) { str(k); u32(4); u32(v); kv++ }
        string("general.architecture", arch)
        uint32("$arch.block_count", 24)
        uint32("$arch.expert_count", 128)
        uint32("$arch.expert_used_count", 8)
        if (loop) {
            uint32("$arch.loop.start", 6)
            uint32("$arch.loop.end", 18)
            uint32("$arch.loop.count", 3)
        }
        val head = ByteArrayOutputStream()
        head.write("GGUF".toByteArray())
        head.write(le(4) { it.putInt(3) })
        head.write(le(8) { it.putLong(0) })
        head.write(le(8) { it.putLong(kv.toLong()) })
        head.write(body.toByteArray())
        return File.createTempFile("inkling", ".gguf").apply { deleteOnExit(); writeBytes(head.toByteArray()) }
    }

    @Test
    fun mtpRequestIsTurnedOffForInklingMiniInsteadOfFailingTheLoad() = runTest {
        val fake = FakeEngineBackend()
        val c = EngineController({ fake }, UnconfinedTestDispatcher(testScheduler))
        val f = ggufFile("inkling2_loop", loop = true)
        assertNull(c.loadModel(f.path, cfg.copy(spec = SpecSource.MTP), draftPath = "/draft/mtp-inkling.gguf"))
        val ready = c.state.value as EngineState.Ready
        assertEquals(SpecSource.OFF, ready.info.config.spec)
        assertTrue(ready.info.loadWarning.orEmpty().contains("DSpark"))
        // One load, no sidecar offered to the engine.
        assertEquals(1, fake.loadAttempts.size)
        assertEquals(SpecSource.OFF, fake.loadAttempts[0].first.spec)
        assertNull(fake.loadAttempts[0].second)
    }

    @Test
    fun otherArchitecturesStillGetTheirMtpDraft() = runTest {
        val fake = FakeEngineBackend()
        val c = EngineController({ fake }, UnconfinedTestDispatcher(testScheduler))
        val f = ggufFile("qwen4exp", loop = false)
        assertNull(c.loadModel(f.path, cfg.copy(spec = SpecSource.MTP), draftPath = "/draft/mtp-model.gguf"))
        assertEquals("/draft/mtp-model.gguf", fake.loadAttempts[0].second)
        assertEquals(SpecSource.MTP, fake.loadAttempts[0].first.spec)
        assertNull((c.state.value as EngineState.Ready).info.loadWarning)
    }

    @Test
    fun rejectedInklingArchitectureIsExplained() = runTest {
        val fake = FakeEngineBackend().apply { loadError = "llama_model_load: unknown model architecture: 'inkling2_loop'" }
        val c = EngineController({ fake }, UnconfinedTestDispatcher(testScheduler))
        val f = ggufFile("inkling2_loop", loop = true)
        val err = c.loadModel(f.path, cfg)
        assertTrue(err.orEmpty().contains("Inkling 2 Mini"))
        assertTrue(err.orEmpty().contains("INKLING_2_MINI.md"))
        assertTrue(c.state.value is EngineState.Failed)
    }
}
