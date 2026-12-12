package com.necrosed.noesis.ai

import android.content.Context

/** User-controlled behaviour of the on-device model. Everything is local; nothing here touches the network. */
object AiSettings {
    private fun p(c: Context) = c.applicationContext.getSharedPreferences("noesis_ai", Context.MODE_PRIVATE)

    /** Compose automatically after each capture (when the model is installed). */
    fun autoCompose(c: Context) = p(c).getBoolean("auto_compose", true)
    fun setAutoCompose(c: Context, v: Boolean) = p(c).edit().putBoolean("auto_compose", v).apply()

    /** Free the model after this many idle minutes. 0 = keep it loaded until the system needs the memory. */
    fun idleMinutes(c: Context) = p(c).getInt("idle_min", 2)
    fun setIdleMinutes(c: Context, v: Int) = p(c).edit().putInt("idle_min", v).apply()

    /** Skip the GPU backend (slower, but uses less memory and avoids GPU driver problems). */
    fun cpuOnly(c: Context) = p(c).getBoolean("cpu_only", false)
    fun setCpuOnly(c: Context, v: Boolean) = p(c).edit().putBoolean("cpu_only", v).apply()
}
