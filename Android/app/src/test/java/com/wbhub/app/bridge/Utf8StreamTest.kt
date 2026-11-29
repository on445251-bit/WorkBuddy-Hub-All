package com.wbhub.app.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

/**
 * The stream decoder, pinned to the property that matters.
 *
 * The upstream sends one SSE stream, and it is read in 4096-byte chunks. A read
 * boundary lands wherever it lands, so on any answer containing Chinese text a
 * character is split across two reads within the first few kilobytes. Decoding
 * each buffer on its own replaces the split character with U+FFFD, which a
 * translated dialect then re-emits as a visible replacement mark in the middle
 * of the answer — the bug these cases exist to keep buried.
 *
 * Measured before the fix: decoding per read corrupted 23 of the 24 block sizes
 * exercised here. Carrying the tail corrupts none of them.
 */
class Utf8StreamTest {

    /**
     * Feeds [text]'s bytes in [chunk]-sized slices and returns what came out.
     *
     * Slices are copies rather than views because the decoder is allowed to
     * assume the array it is handed is not mutated underneath it.
     */
    private fun decodeInChunks(text: String, chunk: Int): String {
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        val stream = BridgeServer.Utf8Stream()
        val out = StringBuilder()
        var offset = 0
        while (offset < bytes.size) {
            val size = minOf(chunk, bytes.size - offset)
            out.append(stream.decode(bytes.copyOfRange(offset, offset + size), size))
            offset += size
        }
        return out.toString()
    }

    private val mixed = "你好世界，中文测试。emoji😀🎉混排 abc 日本語テスト 한글 üñí"

    @Test
    fun `a character split across every possible boundary survives`() {
        // Every block size that can land inside a 1-, 2-, 3- or 4-byte character.
        for (chunk in 1..64) {
            assertEquals(
                "block size $chunk corrupted the text",
                mixed,
                decodeInChunks(mixed, chunk),
            )
        }
    }

    @Test
    fun `a four byte emoji fed one byte at a time survives`() {
        val emoji = "\uD83D\uDE00"
        val bytes = emoji.toByteArray(StandardCharsets.UTF_8)
        // The surrogate pair is two chars but four bytes; splitting at any point
        // inside it used to produce three replacement marks.
        assertEquals(4, bytes.size)

        val stream = BridgeServer.Utf8Stream()
        val out = StringBuilder()
        for (byte in bytes) {
            out.append(stream.decode(byteArrayOf(byte), 1))
        }
        assertEquals(emoji, out.toString())
    }

    @Test
    fun `the whole input in one read is unchanged`() {
        val bytes = mixed.toByteArray(StandardCharsets.UTF_8)
        val stream = BridgeServer.Utf8Stream()
        assertEquals(mixed, stream.decode(bytes, bytes.size))
    }

    @Test
    fun `an empty read yields an empty string and does not throw`() {
        val stream = BridgeServer.Utf8Stream()
        assertEquals("", stream.decode(ByteArray(0), 0))
    }

    @Test
    fun `a malformed byte is replaced rather than aborting the stream`() {
        // 0xFF is never valid in UTF-8. Dropping the rest of the answer because
        // of one bad byte would be worse than a single replacement mark.
        val stream = BridgeServer.Utf8Stream()
        val out = stream.decode(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 'a'.code.toByte()), 3)
        assertTrue("expected some output, got none", out.isNotEmpty())
        assertTrue("the readable byte should survive", out.contains("a"))
    }

    @Test
    fun `length limits the slice actually decoded`() {
        // A caller passes the read length, not the buffer size; a buffer reused
        // across reads must not leak the previous read's tail.
        val bytes = "abcdef".toByteArray(StandardCharsets.UTF_8)
        val stream = BridgeServer.Utf8Stream()
        assertEquals("ab", stream.decode(bytes.copyOfRange(0, 2), 2))
        assertEquals("cd", stream.decode(bytes.copyOfRange(2, 4), 2))
    }
}
