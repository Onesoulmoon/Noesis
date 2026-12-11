package com.necrosed.noesis.ui.capture

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/** Receives text from the Share sheet (ACTION_SEND) and from the text-selection menu (PROCESS_TEXT). */
class ShareTargetActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val text: String?
        val subject: String?
        when (intent?.action) {
            Intent.ACTION_SEND -> {
                text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
            }
            Intent.ACTION_PROCESS_TEXT -> {
                text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
                subject = null
            }
            else -> { finish(); return }
        }

        if (text.isNullOrBlank()) { finish(); return }
        val content = if (!subject.isNullOrBlank() && subject != text) "$subject\n\n$text" else text

        lifecycleScope.launch {
            try {
                val n = QuickCapture.save(this@ShareTargetActivity, content)
                Toast.makeText(this@ShareTargetActivity, "Saved N-${n.toString().padStart(4, '0')} to Noesis", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                Toast.makeText(this@ShareTargetActivity, "Failed to save capture", Toast.LENGTH_SHORT).show()
            }
            finish()
        }
    }
}
