package com.necrosed.noesis.ui.theme

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

// ═══════════════════════════════════════════════════════════════
// NOESIS — COLOUR SYSTEM
//
// Light and dark palettes plus a user-chosen accent. Every colour below is a getter that reads
// NoesisPalette (Compose state), so changing the theme or accent recolours the whole app
// instantly without touching any screen code.
//
// The accent is the colour that means "cognitively significant". It stays restrained.
// ═══════════════════════════════════════════════════════════════

enum class ThemeMode(val label: String) { LIGHT("LIGHT"), DARK("DARK"), SYSTEM("SYSTEM") }

enum class NoesisAccent(
    val label: String,
    val main: Long, val mainDark: Long,           // main accent (light / dark theme)
    val hi: Long, val dim: Long,
    val veilLight: Long, val veilDark: Long
) {
    BLUE  ("BLUE",   0xFF2563EB, 0xFF6EA8FF, 0xFF3B82F6, 0xFF60A5FA, 0xFFDBEAFE, 0xFF14233F),
    VIOLET("VIOLET", 0xFF7C3AED, 0xFFB197FC, 0xFF8B5CF6, 0xFFA78BFA, 0xFFEDE9FE, 0xFF241A3F),
    TEAL  ("TEAL",   0xFF0D9488, 0xFF3DDBC8, 0xFF14B8A6, 0xFF5EEAD4, 0xFFCCFBF1, 0xFF0F2E2B),
    ROSE  ("ROSE",   0xFFE11D48, 0xFFFF7A93, 0xFFF43F5E, 0xFFFB7185, 0xFFFFE4E6, 0xFF3A141C),
    AMBER ("AMBER",  0xFFD97706, 0xFFFFC04D, 0xFFF59E0B, 0xFFFBBF24, 0xFFFEF3C7, 0xFF3A2A0E),
    GREEN ("GREEN",  0xFF16A34A, 0xFF5EE08A, 0xFF22C55E, 0xFF86EFAC, 0xFFDCFCE7, 0xFF12301D)
}

object NoesisPalette {
    var mode by mutableStateOf(ThemeMode.SYSTEM)
    var accent by mutableStateOf(NoesisAccent.BLUE)
    var systemDark by mutableStateOf(false)

    val dark: Boolean get() = mode == ThemeMode.DARK || (mode == ThemeMode.SYSTEM && systemDark)

    private var loaded = false
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("noesis_appearance", Context.MODE_PRIVATE)

    fun init(context: Context) {
        if (loaded) return
        loaded = true
        val p = prefs(context)
        mode = runCatching { ThemeMode.valueOf(p.getString("mode", "") ?: "") }.getOrDefault(ThemeMode.SYSTEM)
        accent = runCatching { NoesisAccent.valueOf(p.getString("accent", "") ?: "") }.getOrDefault(NoesisAccent.BLUE)
    }

    fun update(context: Context, newMode: ThemeMode = mode, newAccent: NoesisAccent = accent) {
        mode = newMode; accent = newAccent
        prefs(context).edit().putString("mode", newMode.name).putString("accent", newAccent.name).apply()
    }
}

private fun c(light: Long, dark: Long) = Color(if (NoesisPalette.dark) dark else light)

// ─── FOUNDATION ─────────────────────────────────────────────────
val NoesisVoid: Color        get() = c(0xFFF8FAFC, 0xFF0B0E14)   // app background
val NoesisPanel: Color       get() = c(0xFFFFFFFF, 0xFF141922)   // card surface
val NoesisPanelMid: Color    get() = c(0xFFF1F5F9, 0xFF1B2230)
val NoesisPanelHigh: Color   get() = c(0xFFE2E8F0, 0xFF263042)

// ─── TEXT ───────────────────────────────────────────────────────
val NoesisBone: Color        get() = c(0xFF0F172A, 0xFFE8ECF4)   // primary text
val NoesisIvory: Color       get() = c(0xFF334155, 0xFFB9C2D3)   // secondary text
val NoesisGray: Color        get() = c(0xFF64748B, 0xFF8B95AA)   // tertiary text
val NoesisGrayDim: Color     get() = c(0xFF94A3B8, 0xFF667188)   // dim text
val NoesisGhostText: Color   get() = c(0xFFCBD5E1, 0xFF3B4559)   // placeholders, hairlines

// ─── ACCENT (named "violet" for historical reasons; follows the chosen accent) ───
val NoesisViolet: Color      get() = NoesisPalette.accent.let { Color(if (NoesisPalette.dark) it.mainDark else it.main) }
val NoesisVioletHi: Color    get() = NoesisPalette.accent.let { Color(it.hi) }
val NoesisVioletDim: Color   get() = NoesisPalette.accent.let { Color(it.dim) }
val NoesisVioletVeil: Color  get() = NoesisPalette.accent.let { Color(if (NoesisPalette.dark) it.veilDark else it.veilLight) }

// ─── WARNING / ALERT ────────────────────────────────────────────
val NoesisWarning: Color     get() = c(0xFFB56B63, 0xFFE58C82)
val NoesisWarningDim: Color  get() = c(0xFF6B3830, 0xFFB5645B)
val NoesisWarningVeil: Color get() = c(0xFFFDECEA, 0xFF2A1513)

// ─── RESOLUTION / ARCHIVE ───────────────────────────────────────
val NoesisResolved: Color    get() = c(0xFF6A8A7A, 0xFF86B79A)
val NoesisArchivedDim: Color get() = c(0xFFE3EEE8, 0xFF1C2A24)

// ─── BORDERS ────────────────────────────────────────────────────
val BorderFaint: Color       get() = c(0xFFEEF2F7, 0xFF1B2230)
val BorderLight: Color       get() = c(0xFFE2E8F0, 0xFF283144)
val BorderMid: Color         get() = c(0xFFCBD5E1, 0xFF38445A)
val BorderActive: Color      get() = c(0xFF94A3B8, 0xFF53617D)

// ─── PERSISTENCE LEVEL COLOURS ──────────────────────────────────
val ColorRecurring: Color        get() = NoesisIvory
val ColorPersistent: Color       get() = NoesisViolet
val ColorDeeplyPersistent: Color get() = NoesisVioletHi
val ColorUnresolved: Color       get() = NoesisWarning
val ColorDormant: Color          get() = NoesisGrayDim
