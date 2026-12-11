package com.necrosed.noesis.ui.capture

import android.content.Context
import androidx.glance.appwidget.updateAll
import com.necrosed.noesis.data.AppScope
import com.necrosed.noesis.data.db.NoesisDatabase
import com.necrosed.noesis.data.model.CaptureInput
import com.necrosed.noesis.data.repository.EntryRepository
import com.necrosed.noesis.widget.NoesisWidget
import kotlinx.coroutines.launch

/** Capture from outside the main app (share sheet, text-selection menu, widget). Fast path: save first, analyse after. */
object QuickCapture {
    suspend fun save(context: Context, text: String, type: String? = null): Int {
        val app = context.applicationContext
        val db = NoesisDatabase.getInstance(app)
        val repo = EntryRepository(db.entryDao(), db.conceptDao(), db.compositionDao(), db)
        val number = repo.captureEntry(CaptureInput(content = text, entryType = type))
        // Keep going after the screen closes: concept analysis + widget refresh
        AppScope.io.launch {
            try { repo.analyzeCapturedEntry(number) } catch (_: Exception) { /* best-effort */ }
            try { NoesisWidget().updateAll(app) } catch (_: Exception) {}
        }
        return number
    }
}
