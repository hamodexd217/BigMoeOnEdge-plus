package com.bigmoe.onedge.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class GgufInspectorTest {

    private class Gguf {
        val out = ByteArrayOutputStream()
        var kv = 0

        private fun le(size: Int, fill: (ByteBuffer) -> Unit): ByteArray =
            ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).also(fill).array()

        fun u32(v: Long) = out.write(le(4) { it.putInt(v.toInt()) })
        fun u64(v: Long) = out.write(le(8) { it.putLong(v) })
        fun str(s: String) { val b = s.toByteArray(); u64(b.size.toLong()); out.write(b) }

        fun string(key: String, value: String) { str(key); u32(8); str(value); kv++ }
        fun uint32(key: String, value: Long) { str(key); u32(4); u32(value); kv++ }
        fun uint8(key: String, value: Int) { str(key); u32(0); out.write(value); kv++ }
        fun bool(key: String, value: Boolean) { str(key); u32(7); out.write(if (value) 1 else 0); kv++ }
        fun float32(key: String, value: Float) { str(key); u32(6); out.write(le(4) { it.putFloat(value) }); kv++ }
        fun stringArray(key: String, items: List<String>) {
            str(key); u32(9); u32(8); u64(items.size.toLong()); items.forEach { str(it) }; kv++
        }
        fun int32Array(key: String, items: List<Int>) {
            str(key); u32(9); u32(5); u64(items.size.toLong()); items.forEach { u32(it.toLong()) }; kv++
        }

        fun bytes(version: Long = 3): ByteArray {
            val body = out.toByteArray()
            val head = ByteArrayOutputStream()
            head.write("GGUF".toByteArray())
            head.write(le(4) { it.putInt(version.toInt()) })
            head.write(le(8) { it.putLong(0) })        // tensor count
            head.write(le(8) { it.putLong(kv.toLong()) })
            head.write(body)
            return head.toByteArray()
        }
    }

    private fun inspect(g: Gguf, version: Long = 3) = GgufInspector.inspect(g.bytes(version).inputStream())

    @Test
    fun moeModelIsDetectedFromExpertCount() {
        val g = Gguf().apply {
            string("general.architecture", "qwen3moe")
            string("general.name", "Qwen3 30B A3B")
            uint32("qwen3moe.block_count", 48)
            uint32("qwen3moe.expert_count", 128)
            uint32("qwen3moe.expert_used_count", 8)
        }
        val r = inspect(g)
        assertEquals(ModelKind.MOE, r.kind)
        assertEquals(128, r.expertCount)
        assertEquals("qwen3moe", r.architecture)
    }

    @Test
    fun denseModelHasNoExpertCount() {
        val g = Gguf().apply {
            string("general.architecture", "llama")
            uint32("llama.block_count", 32)
            float32("llama.attention.layer_norm_rms_epsilon", 1e-5f)
        }
        val r = inspect(g)
        assertEquals(ModelKind.DENSE, r.kind)
        assertEquals(0, r.expertCount)
    }

    @Test
    fun oneExpertIsNotMoe() {
        val g = Gguf().apply {
            string("general.architecture", "llama")
            uint32("llama.expert_count", 1)
        }
        assertEquals(ModelKind.DENSE, inspect(g).kind)
    }

    @Test
    fun bigArraysBeforeAndAfterTheCountAreSkipped() {
        val g = Gguf().apply {
            string("general.architecture", "gpt-oss")
            stringArray("tokenizer.ggml.tokens", List(2000) { "token$it" })
            int32Array("tokenizer.ggml.token_type", List(2000) { 1 })
            uint8("some.flag", 1)
            uint32("gpt-oss.expert_count", 32)
        }
        val r = inspect(g)
        assertEquals(ModelKind.MOE, r.kind)
        assertEquals(32, r.expertCount)
    }

    @Test
    fun expertCountOfTheOtherArchitectureIsIgnoredWhenOwnOneExists() {
        val g = Gguf().apply {
            string("general.architecture", "llama")
            uint32("other.expert_count", 64)
            uint32("llama.expert_count", 0)
        }
        assertEquals(ModelKind.DENSE, inspect(g).kind)
    }

    @Test
    fun notAGgufFileIsUnknown() {
        assertEquals(ModelKind.UNKNOWN, GgufInspector.inspect("hello world, not a model".toByteArray().inputStream()).kind)
        assertEquals(ModelKind.UNKNOWN, GgufInspector.inspect(ByteArray(0).inputStream()).kind)
    }

    @Test
    fun truncatedFileIsUnknown() {
        val g = Gguf().apply { string("general.architecture", "llama"); uint32("llama.block_count", 32) }
        val bytes = g.bytes()
        val cut = bytes.copyOf(bytes.size - 6)
        assertEquals(ModelKind.UNKNOWN, GgufInspector.inspect(cut.inputStream()).kind)
    }

    @Test
    fun unsupportedVersionIsUnknown() {
        val g = Gguf().apply { string("general.architecture", "llama") }
        assertEquals(ModelKind.UNKNOWN, inspect(g, version = 1).kind)
    }

    @Test
    fun missingFileIsUnknown() {
        assertEquals(ModelKind.UNKNOWN, GgufInspector.inspect(java.io.File("/definitely/not/here.gguf")).kind)
    }

    @Test
    fun autoModeFollowsTheModelKind() {
        val base = testLoadConfig()
        assertEquals(false, EngineController.applyAutoMode(base.copy(mmapBaseline = true), ModelKind.MOE).mmapBaseline)
        assertEquals(true, EngineController.applyAutoMode(base.copy(mmapBaseline = false), ModelKind.DENSE).mmapBaseline)
        assertEquals(false, EngineController.applyAutoMode(base, ModelKind.UNKNOWN).mmapBaseline)
    }

    // ── Looped models (Inkling 2 Mini) ──────────────────────────────────────────────────────────────────────

    /** Header keys as written by llama.cpp's converter for `inkling2_loop` (PR #32694): `<arch>.loop.start/end/count`. */
    private fun inklingMiniHeader(arch: String = "inkling2_loop") = Gguf().apply {
        string("general.architecture", arch)
        uint32("$arch.block_count", 24)
        uint32("$arch.expert_count", 128)
        uint32("$arch.expert_used_count", 8)
        uint32("$arch.loop.start", 6)
        uint32("$arch.loop.end", 18)
        uint32("$arch.loop.count", 3)
        uint32("$arch.loop.gate_rank", 64)
        bool("$arch.loop.varying", false)
    }

    @Test
    fun loopedMiniHeaderYieldsLoopAndBlockCount() {
        val r = inspect(inklingMiniHeader())
        assertEquals("inkling2_loop", r.architecture)
        assertEquals(ModelKind.MOE, r.kind)
        assertEquals(24, r.blockCount)
        val loop = r.loop
        assertNotNull(loop)
        assertEquals(6, loop!!.start)
        assertEquals(18, loop.end)
        assertEquals(3, loop.passes)
        assertEquals(64, loop.gateRank)
        assertFalse(loop.varying)
        assertEquals(LoopLayout.PHYSICAL, loop.layout)
        assertEquals(12, loop.coreLayers)
        // 24 stored layers, 12 of them run three times: 6 + 12*3 + 6 = 48 layer visits.
        assertEquals(48, loop.layerVisits(r.blockCount))
        assertEquals(24, loop.physicalLayers(r.blockCount))
    }

    @Test
    fun loopKeysUnderAnotherArchitectureAreIgnored() {
        val g = Gguf().apply {
            string("general.architecture", "llama")
            uint32("llama.block_count", 32)
            uint32("inkling2_loop.loop.start", 6)
            uint32("inkling2_loop.loop.end", 18)
            uint32("inkling2_loop.loop.count", 3)
        }
        assertNull(inspect(g).loop)
    }

    @Test
    fun ordinaryModelHasNoLoop() {
        val g = Gguf().apply {
            string("general.architecture", "qwen3moe")
            uint32("qwen3moe.block_count", 48)
            uint32("qwen3moe.expert_count", 128)
        }
        val r = inspect(g)
        assertNull(r.loop)
        assertEquals(48, r.blockCount)
    }

    @Test
    fun unslothRootLayoutIsRecognisedAsPerVisit() {
        // Earlier looped layout: one block per layer visit, loop under core_start/core_end and num_loops.
        val g = Gguf().apply {
            string("general.architecture", "inkling2")
            uint32("inkling2.block_count", 48)
            uint32("inkling2.expert_count", 128)
            uint32("inkling2.loop.core_start", 6)
            uint32("inkling2.loop.core_end", 18)
            uint32("inkling2.num_loops", 3)
            uint32("inkling2.loop.gate_rank", 64)
        }
        val r = inspect(g)
        val loop = r.loop
        assertNotNull(loop)
        assertEquals(LoopLayout.PER_VISIT, loop!!.layout)
        assertEquals(48, loop.layerVisits(r.blockCount))
        assertEquals(24, loop.physicalLayers(r.blockCount))
    }

    @Test
    fun unusableLoopRangesAreDropped() {
        fun header(start: Long, end: Long, count: Long) = Gguf().apply {
            string("general.architecture", "inkling2_loop")
            uint32("inkling2_loop.block_count", 24)
            uint32("inkling2_loop.loop.start", start)
            uint32("inkling2_loop.loop.end", end)
            uint32("inkling2_loop.loop.count", count)
        }
        assertNull(inspect(header(18, 6, 3)).loop)   // end before start
        assertNull(inspect(header(6, 6, 3)).loop)    // empty range
        assertNull(inspect(header(6, 18, 0)).loop)   // no pass at all
        assertTrue(inspect(header(6, 18, 1)).loop != null) // a single pass is a valid (degenerate) loop
    }

    @Test
    fun partialLoopKeysAreIgnored() {
        val g = Gguf().apply {
            string("general.architecture", "inkling2_loop")
            uint32("inkling2_loop.loop.start", 6)
            uint32("inkling2_loop.loop.end", 18)
        }
        assertNull(inspect(g).loop)
    }
}
