package com.necrosed.noesis.ui.capture

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.necrosed.noesis.data.db.entity.EntryType
import com.necrosed.noesis.ui.components.NoesisButton
import com.necrosed.noesis.ui.theme.*
import kotlinx.coroutines.launch

/**
 * A small floating capture box opened from the widget: type a thought, tap save, done.
 * It never loads the full app, so it opens instantly.
 */
class QuickCaptureActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NoesisTheme {
                var text by remember { mutableStateOf("") }
                var type by remember { mutableStateOf<String?>(null) }
                var saving by remember { mutableStateOf(false) }
                val focus = remember { FocusRequester() }

                val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
                    val spoken = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
                    if (!spoken.isNullOrBlank()) text = if (text.isBlank()) spoken else text.trimEnd() + " " + spoken
                }

                LaunchedEffect(Unit) { focus.requestFocus() }

                fun save() {
                    val t = text.trim()
                    if (t.length < 3 || saving) return
                    saving = true
                    lifecycleScope.launch {
                        try {
                            val n = QuickCapture.save(this@QuickCaptureActivity, t, type)
                            Toast.makeText(this@QuickCaptureActivity, "Saved N-${n.toString().padStart(4, '0')}", Toast.LENGTH_SHORT).show()
                            finish()
                        } catch (_: Exception) {
                            saving = false
                            Toast.makeText(this@QuickCaptureActivity, "Couldn't save — your text is still here", Toast.LENGTH_SHORT).show()
                        }
                    }
                }

                Box(
                    modifier = Modifier.fillMaxSize().background(Color(0x99000000)).clickable { finish() },
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(NoesisPanel)
                            .clickable(enabled = false) {}
                            .navigationBarsPadding()
                            .imePadding()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("QUICK CAPTURE", style = NoesisMicro.copy(color = NoesisVioletDim))
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            (listOf<String?>(null) + EntryType.all).forEach { t ->
                                val on = t == type
                                Text(
                                    t ?: "AUTO",
                                    style = NoesisMicro.copy(color = if (on) NoesisViolet else NoesisGrayDim),
                                    modifier = Modifier.border(0.5.dp, if (on) NoesisViolet else NoesisGhostText)
                                        .clickable { type = t }.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                        Box(Modifier.fillMaxWidth().border(0.5.dp, NoesisVioletDim.copy(alpha = 0.5f)).padding(12.dp)) {
                            BasicTextField(
                                value = text, onValueChange = { text = it },
                                modifier = Modifier.fillMaxWidth().focusRequester(focus),
                                textStyle = NoesisInput, cursorBrush = SolidColor(NoesisViolet),
                                minLines = 3, maxLines = 8,
                                decorationBox = { inner -> if (text.isEmpty()) Text("What is on your mind?", style = NoesisInput.copy(color = NoesisGhostText)); inner() }
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("${text.trim().split(Regex("\\s+")).count { it.isNotBlank() }} WORDS", style = NoesisMicro.copy(color = NoesisGhostText))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                NoesisButton(label = "MIC", onClick = {
                                    try {
                                        speech.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM))
                                    } catch (_: ActivityNotFoundException) {
                                        Toast.makeText(this@QuickCaptureActivity, "Voice input isn't available on this device", Toast.LENGTH_SHORT).show()
                                    }
                                }, color = NoesisVioletDim)
                                NoesisButton(label = "SAVE", onClick = { save() }, enabled = text.trim().length >= 3 && !saving, color = NoesisViolet)
                            }
                        }
                    }
                }
            }
        }
    }
}
