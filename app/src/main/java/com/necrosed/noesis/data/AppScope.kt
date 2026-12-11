package com.necrosed.noesis.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Process-wide scope for short background jobs that must outlive a screen (e.g. analysis after a share). */
object AppScope {
    val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}
