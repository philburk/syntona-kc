package com.syntona.dataflow.editor

import com.syntona.dataflow.modules.PatchModule
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class PatchFileReferenceJvmTest {

    @Test
    fun testDeserializationFallbackAndDirectLoad() {
        // Create a temporary file on the local file system for JVM test
        val childContent = """
            {"modules":[{"id":0,"type":"counter","name":"myCounter","x":0.0,"y":0.0}],"connections":[]}
        """.trimIndent()
        val tempFile = File.createTempFile("child_patch_test", com.syntona.SYNTONA_FILE_SUFFIX)
        tempFile.writeText(childContent)
        tempFile.deleteOnExit()

        val rootJson = """
            {
              "modules": [
                {
                  "id": 0,
                  "type": "patch",
                  "name": "mySubPatch",
                  "x": 10.0,
                  "y": 20.0,
                  "filePath": "${tempFile.absolutePath.replace("\\", "\\\\")}"
                }
              ],
              "connections": []
            }
        """.trimIndent()

        val rootGraph = GraphState()
        val deserialized = GraphSerializer.deserialize(rootGraph, rootJson)
        assertEquals(1, deserialized.size)

        val subPatch = deserialized[0] as PatchModule
        assertEquals(tempFile.absolutePath, subPatch.filePath)
        assertFalse(subPatch.isModified)

        // Verify that the child patch's contents were loaded successfully from the file
        assertEquals(1, subPatch.graphState.modules.size)
        assertEquals("myCounter", subPatch.graphState.modules[0].name)
    }
}
