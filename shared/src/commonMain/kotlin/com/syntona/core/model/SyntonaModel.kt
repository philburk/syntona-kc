package com.syntona.core.model

import com.syntona.core.audio.SynthKSyn
import com.syntona.dataflow.engine.DataFlowEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive

class SyntonaModel {
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    val engine = DataFlowEngine(scope)

    val isActive: Boolean
        get() = scope.isActive

    suspend fun start(context: Any? = null) {
        SynthKSyn.start(context)
    }

    fun dispose() {
        scope.cancel()
    }
}
