package com.syntona.core.audio

import com.softsynth.audiobridge.AudioResult
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking

class AudioStreamManagerTest {

    private class TestAudioStreamManager : AudioStreamManager() {
        var openCalls = 0
        var closeCalls = 0

        override suspend fun onAudioTask(scope: CoroutineScope) {}

        override suspend fun openAudioStreams(context: Any?): AudioResult {
            openCalls++
            return AudioResult.OK
        }

        override fun closeAudioStreams() {
            closeCalls++
            super.closeAudioStreams()
        }
    }

    @Test
    fun testAudioBridgeStartsNullAndStopIsSafe() = runBlocking {
        val manager = TestAudioStreamManager()
        assertNull(manager.audioBridge)
        assertNull(manager.inputBridge)
        assertFalse(manager.isActive())

        // Stopping before starting must be a safe no-op
        manager.stop()
        assertNull(manager.audioBridge)

        // Starting and stopping cleans up without leaking
        val result = manager.start()
        assertTrue(result == AudioResult.OK)
        assertNull(manager.audioBridge)

        manager.stop()
        assertNull(manager.audioBridge)
        assertFalse(manager.isActive())
        assertTrue(manager.openCalls == 1)
        assertTrue(manager.closeCalls == 1)
    }
}
