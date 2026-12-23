package com.syntona.dataflow.registry

import com.syntona.dataflow.editor.JsonValue
import com.syntona.dataflow.modules.MonoPatchModule
import com.syntona.dataflow.modules.PatchModule
import com.syntona.dataflow.modules.PolyPatchModule

/**
 * Creates the kind of patch named by the "type" in a saved patch file.
 * The modules in the file still need to be loaded into it.
 *
 * @param root top level object of the file, or null if it could not be parsed
 */
fun createPatchForFile(name: String, root: JsonValue.Obj?): PatchModule {
    val fileType = (root?.map?.get("type") as? JsonValue.Str)?.value ?: "patch"
    return when (fileType.removePrefix("core.")) {
        "polyPatch" -> PolyPatchModule(name).apply {
            val maxVoices = (root?.map?.get("maxVoices") as? JsonValue.Num)?.value?.toInt() ?: DEFAULT_FILE_MAX_VOICES
            val isStereo = (root?.map?.get("isStereo") as? JsonValue.Bool)?.value ?: false
            initializeVoices(maxVoices, isStereo = isStereo)
        }
        "monoPatch" -> MonoPatchModule(name)
        else -> PatchModule(name)
    }
}

private const val DEFAULT_FILE_MAX_VOICES = 4
