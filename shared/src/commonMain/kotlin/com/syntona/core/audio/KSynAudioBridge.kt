/*
 * Copyright (C) 2025-2026 Phil Burk
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.syntona.core.audio

import com.softsynth.audiobridge.AudioInputBridge
import com.softsynth.audiobridge.AudioPermissionState
import com.softsynth.audiobridge.AudioResult
import com.softsynth.audiobridge.writeSuspending
import com.softsynth.ksyn.Synthesizer
import com.softsynth.ksyn.io.AudioFifo
import kotlin.concurrent.Volatile
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive

enum class DuplexMode {
    IDLE,
    PREPARING,
    STABLE
}

class KSynAudioBridge(val synth: Synthesizer): AudioStreamManager() {
    val STEREO_CHANNELS = 2

    @Volatile
    internal var recordingSink: RecordingSink? = null

    val recordingFifo: AudioFifo?
        get() = recordingSink?.fifo

    internal fun clearRecordingSinkIfMatches(sink: RecordingSink) {
        if (recordingSink === sink) {
            recordingSink = null
        }
    }

    @Volatile
    var duplexMode: DuplexMode = DuplexMode.IDLE
        private set

    /**
     * When set, the latency analyzer takes over the signal path: it receives the microphone input
     * and its output replaces the synth's, so it can emit its test pulse and hear it come back.
     * Cleared again when the measurement finishes.
     */
    @Volatile
    var latencyAnalyzer: com.syntona.util.LatencyAnalyzer? = null

    /**
     * Replaces the rendered audio with the analyzer's output, one input frame per output frame.
     *
     * Frame alignment matters here: the measurement is the offset between a sample going out and
     * coming back, so the analyzer must see exactly one input sample for every sample it emits.
     */
    private fun applyLatencyAnalyzer(
        analyzer: com.syntona.util.LatencyAnalyzer,
        input: FloatArray,
        stereoOutput: FloatArray,
        inputChannels: Int
    ) {
        val outputFrames = stereoOutput.size / STEREO_CHANNELS
        val inputFrames = input.size / inputChannels
        val frames = min(outputFrames, inputFrames)
        for (i in 0 until frames) {
            val sample = analyzer.processFrame(input[i * inputChannels])
            stereoOutput[i * STEREO_CHANNELS] = sample
            stereoOutput[i * STEREO_CHANNELS + 1] = sample
        }
        // Should not happen while the render block and the input block are the same size, but
        // silence anything left rather than letting stale synth audio through.
        for (i in frames until outputFrames) {
            stereoOutput[i * STEREO_CHANNELS] = 0f
            stereoOutput[i * STEREO_CHANNELS + 1] = 0f
        }
    }

    override suspend fun onAudioTask(scope: CoroutineScope) {
        println("KSynAudioBridge onAudioTask started.")

        val activeOutputBridge = audioBridge ?: return
        val activeInputBridge = inputBridge
        val isInputActive = (activeInputBridge != null)

        duplexMode = if (isInputActive) DuplexMode.PREPARING else DuplexMode.IDLE
        val numInputChannels = if (isInputActive) activeInputBridge.getChannelCount() else 0

        // Use 64 frames per render iteration to match KSyn synth's fixed buffer size (FRAMES_PER_BUFFER = 64)
        // so that input audio samples are never truncated or dropped on platforms like WASM where audioBridge burst size is 128.
        val bufferSizeFrames = 64
        val inputChannels = if (numInputChannels > 0) numInputChannels else 1
        val inputBufferSizeSamples = bufferSizeFrames * inputChannels
        val tempInputBuffer = FloatArray(inputBufferSizeSamples * 4)
        val inputAudioBuffer = FloatArray(inputBufferSizeSamples)
        val silenceInputBuffer = FloatArray(inputBufferSizeSamples)
        val STABLE_LOOPS_REQUIRED = 8
        var stableLoopsConsecutive = 0
        var synthStarted = false

        try {
            synth.start(activeOutputBridge.getSampleRate(), numInputChannels, STEREO_CHANNELS)
            synthStarted = true

            while (scope.isActive) { // Check this coroutine's own scope for cooperative cancellation
                val stereoBuffer = if (isInputActive) {
                    if (duplexMode == DuplexMode.PREPARING) {
                        var totalReadFramesThisLoop = 0
                        val maxTempFrames = tempInputBuffer.size / inputChannels
                        while (scope.isActive) {
                            val remainingFrames = maxTempFrames - totalReadFramesThisLoop
                            if (remainingFrames <= 0) break
                            val read = activeInputBridge.read(
                                tempInputBuffer,
                                totalReadFramesThisLoop,
                                min(bufferSizeFrames, remainingFrames)
                            )
                            if (read <= 0) break
                            totalReadFramesThisLoop += read
                        }

                        val limit = bufferSizeFrames * 5 / 4
                        if (totalReadFramesThisLoop <= limit) {
                            stableLoopsConsecutive++
                            if (stableLoopsConsecutive >= STABLE_LOOPS_REQUIRED) {
                                duplexMode = DuplexMode.STABLE
                            }
                        } else {
                            stableLoopsConsecutive = 0
                        }

                        synth.renderBuffer(silenceInputBuffer)
                    } else {
                        val readFrames = activeInputBridge.read(inputAudioBuffer, 0, bufferSizeFrames)
                        if (readFrames in 0 until bufferSizeFrames) {
                            inputAudioBuffer.fill(0.0f, readFrames * inputChannels, inputBufferSizeSamples)
                        }
                        synth.renderBuffer(inputAudioBuffer)
                    }
                } else {
                    synth.renderBuffer()
                }

                // A latency measurement, if one is running, replaces the synth output entirely.
                latencyAnalyzer?.let { analyzer ->
                    if (isInputActive && duplexMode == DuplexMode.STABLE) {
                        applyLatencyAnalyzer(analyzer, inputAudioBuffer, stereoBuffer, inputChannels)
                    }
                }

                recordingSink?.writeFromAudioThread(stereoBuffer)

                val framesToWrite = stereoBuffer.size / STEREO_CHANNELS

                val framesWritten = activeOutputBridge.writeSuspending(
                    stereoBuffer,
                    0,
                    framesToWrite,
                    timeoutMillis = 1000L
                )
                if (framesWritten < 0) {
                    // Handle error from audioBridge.write, e.g., stream closed
                    println("AudioBridge write error: $framesWritten")
                    scope.cancel("AudioBridge write error") // Cancel the coroutine
                    break
                } else if (framesWritten < framesToWrite) {
                    println("AudioBridge write timeout")
                    scope.cancel("AudioBridge write timeout") // Cancel the coroutine
                    break
                }
            }
        } catch (e: CancellationException) {
            println("KSynAudioBridge task cancelled.")
            // Perform any cleanup specific to this coroutine if needed
        } finally {
            println("KSynAudioBridge task exiting.")
            duplexMode = DuplexMode.IDLE
            if (synthStarted) {
                synth.stop()
            }
        }
    }
}
