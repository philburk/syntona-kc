package com.syntona.core.audio

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WavFileWriterJvmTest {

    @Test
    fun writesValid24BitWavHeaderAndIsIdempotentOnClose() {
        val tempDir = Files.createTempDirectory("syntona-wav-test").toFile()
        try {
            val wavFile = File(tempDir, "out.wav")
            val writer = WavFileWriter(wavFile.absolutePath, sampleRate = 48000, numChannels = 2)
            // Write 3 samples (odd byte count: 3 * 3 = 9 bytes -> RIFF pads by 1 byte)
            writer.writeSamples(floatArrayOf(0.5f, -0.5f, 0.25f), 3)
            writer.close()

            val lengthAfterFirstClose = wavFile.length()
            // 44 header + 9 data bytes + 1 pad byte = 54 bytes
            assertEquals(54L, lengthAfterFirstClose)

            // Writes after close and duplicate close() must be no-ops.
            writer.writeSamples(floatArrayOf(0.1f, 0.2f), 2)
            writer.close()
            assertEquals(lengthAfterFirstClose, wavFile.length())

            val bytes = wavFile.readBytes()
            assertEquals("RIFF", bytes.copyOfRange(0, 4).decodeToString())
            assertEquals("WAVE", bytes.copyOfRange(8, 12).decodeToString())
            assertEquals("fmt ", bytes.copyOfRange(12, 16).decodeToString())
            assertEquals("data", bytes.copyOfRange(36, 40).decodeToString())

            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(10 + 36, buf.getInt(4)) // paddedSize (10) + 36
            assertEquals(24, buf.getShort(34).toInt())
            assertEquals(9, buf.getInt(40)) // unpadded data byte count
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun openingDirectoryThrowsWithoutHanging() {
        val tempDir = Files.createTempDirectory("syntona-wav-dir").toFile()
        try {
            assertFailsWith<Exception> {
                WavFileWriter(tempDir.absolutePath, sampleRate = 48000, numChannels = 2)
            }
            assertTrue(tempDir.isDirectory)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
