@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.syntona.core.audio

import kotlin.js.JsAny
import org.khronos.webgl.Int32Array
import org.khronos.webgl.Int8Array
import org.khronos.webgl.get
import org.khronos.webgl.set

@JsFun("() => []")
private external fun jsCreateBlobParts(): JsAny

@JsFun("(parts, part) => { parts.push(part); }")
private external fun jsAppendBlobPart(parts: JsAny, part: Int8Array)

@JsFun("""(parts, filename) => {
    var blob = new Blob(parts, {type: 'audio/wav'});

    function fallbackDownload() {
        var url = URL.createObjectURL(blob);
        var a = document.createElement('a');
        a.href = url;
        a.download = filename;
        document.body.appendChild(a);
        a.click();
        document.body.removeChild(a);
        setTimeout(function() { URL.revokeObjectURL(url); }, 60000);
    }

    async function writeWithHandle(handle) {
        if (!handle) return false;
        try {
            var perm = await handle.queryPermission({ mode: 'readwrite' });
            if (perm !== 'granted') {
                perm = await handle.requestPermission({ mode: 'readwrite' });
            }
            if (perm === 'granted') {
                var writable = await handle.createWritable();
                try {
                    await writable.write(blob);
                    await writable.close();
                } catch (writeErr) {
                    try { await writable.abort(); } catch (_) {}
                    throw writeErr;
                }
                return true;
            }
        } catch (err) {
            console.warn("Direct write to wav file handle failed, downloading instead:", err);
        }
        return false;
    }

    var key = filename.split('/').pop().split('\\').pop();
    var handle = (typeof window !== 'undefined' && window._syntona_file_handles && window._syntona_file_handles[key]) || null;
    if (handle) {
        writeWithHandle(handle).then(function(ok) {
            if (!ok) fallbackDownload();
        });
        return;
    }

    try {
        var req = indexedDB.open("syntona_fs", 1);
        req.onupgradeneeded = function(e) {
            var db = e.target.result;
            if (!db.objectStoreNames.contains("file_handles")) {
                db.createObjectStore("file_handles");
            }
        };
        req.onsuccess = function(e) {
            var db = e.target.result;
            if (!db.objectStoreNames.contains("file_handles")) {
                db.close();
                fallbackDownload();
                return;
            }
            try {
                var tx = db.transaction("file_handles", "readonly");
                var getReq = tx.objectStore("file_handles").get(key);
                var idbHandle = null;
                getReq.onsuccess = function() {
                    idbHandle = getReq.result || null;
                };
                tx.oncomplete = async function() {
                    db.close();
                    if (idbHandle && await writeWithHandle(idbHandle)) return;
                    fallbackDownload();
                };
                tx.onerror = function() { db.close(); fallbackDownload(); };
                tx.onabort = function() { db.close(); fallbackDownload(); };
            } catch (txErr) {
                db.close();
                fallbackDownload();
            }
        };
        req.onerror = function() { fallbackDownload(); };
    } catch (e) {
        fallbackDownload();
    }
}""")
private external fun jsSaveOrDownloadWavBlob(parts: JsAny, filename: String)

private val isHostLittleEndian: Boolean by lazy {
    val probe = Int8Array(4)
    val words = Int32Array(probe.buffer, probe.byteOffset, 1)
    words[0] = 0x01020304
    probe[0] == 4.toByte()
}

private fun ByteArray.toJsInt8Array(): Int8Array {
    val len = size
    val jsArray = Int8Array(len)
    var i = 0
    if (isHostLittleEndian && len >= 4) {
        val wordCount = len / 4
        val words = Int32Array(jsArray.buffer, jsArray.byteOffset, wordCount)
        for (w in 0 until wordCount) {
            val b0 = this[i++].toInt() and 0xFF
            val b1 = this[i++].toInt() and 0xFF
            val b2 = this[i++].toInt() and 0xFF
            val b3 = this[i++].toInt() and 0xFF
            words[w] = b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
        }
    }
    while (i < len) {
        jsArray[i] = this[i]
        i++
    }
    return jsArray
}

actual class WavFileWriter actual constructor(
    private val filePath: String,
    private val sampleRate: Int,
    private val numChannels: Int
) {
    private val chunks = mutableListOf<ByteArray>()
    private var totalBytesWritten = 0L
    private var isClosed = false

    actual fun writeSamples(samples: FloatArray, count: Int) {
        if (isClosed || count <= 0) return
        val bytes = ByteArray(count * 3)
        var byteIdx = 0
        for (i in 0 until count) {
            val sample = samples[i]
            val intVal = (sample * 8388607.0).toInt().coerceIn(-8388608, 8388607)
            bytes[byteIdx++] = (intVal and 0xFF).toByte()
            bytes[byteIdx++] = ((intVal shr 8) and 0xFF).toByte()
            bytes[byteIdx++] = ((intVal shr 16) and 0xFF).toByte()
        }
        chunks.add(bytes)
        totalBytesWritten += bytes.size.toLong()
    }

    actual fun close() {
        if (isClosed) return
        isClosed = true
        try {
            // Build the WAV header
            val header = ByteArray(44)

            // Helper to write ASCII
            fun writeAscii(offset: Int, str: String) {
                for (i in 0..3) {
                    header[offset + i] = str[i].code.toByte()
                }
            }

            // Helper to write Int (Little-Endian)
            fun writeInt(offset: Int, value: Int) {
                header[offset] = (value and 0xFF).toByte()
                header[offset + 1] = ((value shr 8) and 0xFF).toByte()
                header[offset + 2] = ((value shr 16) and 0xFF).toByte()
                header[offset + 3] = ((value shr 24) and 0xFF).toByte()
            }

            // Helper to write Short (Little-Endian)
            fun writeShort(offset: Int, value: Short) {
                header[offset] = (value.toInt() and 0xFF).toByte()
                header[offset + 1] = ((value.toInt() shr 8) and 0xFF).toByte()
            }

            val bytesPerSample = 3
            val blockAlign = numChannels * bytesPerSample
            val byteRate = sampleRate * blockAlign
            val isOdd = (totalBytesWritten and 1L) == 1L
            val paddedSize = totalBytesWritten + if (isOdd) 1L else 0L
            val chunkSize = (paddedSize + 36L).coerceAtMost(0xFFFFFFFFL).toInt()
            val subchunk2Size = totalBytesWritten.coerceAtMost(0xFFFFFFFFL).toInt()

            writeAscii(0, "RIFF")
            writeInt(4, chunkSize)
            writeAscii(8, "WAVE")
            writeAscii(12, "fmt ")
            writeInt(16, 16) // Subchunk1Size
            writeShort(20, 1.toShort()) // AudioFormat = 1 (PCM)
            writeShort(22, numChannels.toShort()) // NumChannels
            writeInt(24, sampleRate)
            writeInt(28, byteRate) // ByteRate
            writeShort(32, blockAlign.toShort()) // BlockAlign
            writeShort(34, 24.toShort()) // BitsPerSample = 24
            writeAscii(36, "data")
            writeInt(40, subchunk2Size)

            val parts = jsCreateBlobParts()
            jsAppendBlobPart(parts, header.toJsInt8Array())
            for (chunk in chunks) {
                jsAppendBlobPart(parts, chunk.toJsInt8Array())
            }
            if (isOdd) {
                jsAppendBlobPart(parts, byteArrayOf(0).toJsInt8Array())
            }

            val totalSizeLong = 44L + paddedSize
            if (totalSizeLong <= MAX_CACHEABLE_WAV_BYTES) {
                val fullWavBytes = ByteArray(totalSizeLong.toInt())
                header.copyInto(fullWavBytes, 0)
                var writeIdx = 44
                for (chunk in chunks) {
                    chunk.copyInto(fullWavBytes, writeIdx)
                    writeIdx += chunk.size
                }
                if (isOdd) {
                    fullWavBytes[writeIdx] = 0
                }
                com.syntona.dataflow.editor.cacheBinaryFile(filePath, fullWavBytes)
            }

            // Save to file handle or download the file!
            jsSaveOrDownloadWavBlob(parts, filePath)
        } finally {
            chunks.clear()
        }
    }

    companion object {
        private const val MAX_CACHEABLE_WAV_BYTES = 32L * 1024L * 1024L
    }
}
