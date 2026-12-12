package com.necrosed.noesis.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.necrosed.noesis.ai.AiSettings
import com.necrosed.noesis.data.db.NoesisDatabase
import com.necrosed.noesis.data.repository.EntryRepository
import com.necrosed.noesis.data.tools.*
import com.necrosed.noesis.ui.MainViewModel
import com.necrosed.noesis.ui.theme.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
private fun Panel(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).background(NoesisPanel).border(0.5.dp, BorderLight).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) { Text(title, style = NoesisMicro.copy(color = NoesisVioletDim)); content() }
}

@Composable
private fun Btn(text: String, color: androidx.compose.ui.graphics.Color = NoesisViolet, enabled: Boolean = true, onClick: () -> Unit) =
    Text(text, style = NoesisMicro.copy(color = if (enabled) color else NoesisGhostText),
        modifier = Modifier.border(0.5.dp, if (enabled) color else NoesisGhostText).clickable(enabled = enabled) { onClick() }.padding(horizontal = 10.dp, vertical = 6.dp))

@Composable
private fun Chip(text: String, on: Boolean, onClick: () -> Unit) =
    Text(text, style = NoesisMicro.copy(color = if (on) NoesisViolet else NoesisGrayDim),
        modifier = Modifier.border(0.5.dp, if (on) NoesisViolet else NoesisGhostText).clickable { onClick() }.padding(horizontal = 8.dp, vertical = 5.dp))

@Composable
private fun Pass(value: String, onValue: (String) -> Unit, hint: String) {
    Box(Modifier.fillMaxWidth().border(0.5.dp, NoesisGhostText).padding(10.dp)) {
        BasicTextField(value, onValue, singleLine = true, textStyle = NoesisInput, cursorBrush = SolidColor(NoesisViolet),
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner -> if (value.isEmpty()) Text(hint, style = NoesisInput.copy(color = NoesisGhostText)); inner() })
    }
}

/** Appearance, local AI behaviour, export / import, encrypted backup & restore, integrity check. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DataScreen(viewModel: MainViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember { NoesisDatabase.getInstance(context) }
    val repo = remember { EntryRepository(db.entryDao(), db.conceptDao(), db.compositionDao(), db) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun run(block: suspend () -> String) {
        if (busy) return
        busy = true; message = null
        scope.launch {
            message = try { withContext(Dispatchers.IO) { block() } } catch (e: Exception) { "Failed: ${e.message ?: e.javaClass.simpleName}" }
            busy = false
        }
    }
    val stamp = { SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date()) }

    // ── appearance / AI state ──
    var autoCompose by remember { mutableStateOf(AiSettings.autoCompose(context)) }
    var idleMin by remember { mutableIntStateOf(AiSettings.idleMinutes(context)) }
    var cpuOnly by remember { mutableStateOf(AiSettings.cpuOnly(context)) }

    // ── export ──
    var format by remember { mutableStateOf(ExportFormat.MARKDOWN) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        if (uri != null) run {
            context.contentResolver.openOutputStream(uri)!!.use { DataTools.export(db, format, it) }
            "Exported as ${format.label}. This file is NOT encrypted."
        }
    }

    // ── backup ──
    var backupPass by remember { mutableStateOf("") }
    var backupPass2 by remember { mutableStateOf("") }
    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        if (uri != null) {
            val pw = backupPass.toCharArray()
            run {
                val bytes = DataTools.createBackup(db, pw)
                context.contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
                "Encrypted backup saved. Keep the password safe — it cannot be recovered."
            }
            backupPass = ""; backupPass2 = ""
        }
    }

    // ── restore ──
    var restorePass by remember { mutableStateOf("") }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) run {
            val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            val json: JSONObject? = if (bytes.firstOrNull()?.toInt()?.toChar() == '{') try { JSONObject(String(bytes)) } catch (_: Exception) { null }
                                    else DataTools.openBackup(bytes, restorePass.toCharArray())
            restorePass = ""
            if (json == null) "Could not open this file — wrong password, or it isn't a Noesis backup."
            else DataTools.restore(db, repo, json).let { "Restored: ${it.added} added, ${it.skipped} already present, ${it.failed} failed. ${it.note}" }
        }
    }

    // ── import markdown ──
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) run {
            val texts = uris.mapNotNull { u -> try { context.contentResolver.openInputStream(u)?.use { String(it.readBytes()) } } catch (_: Exception) { null } }
            DataTools.importMarkdown(repo, texts).let { "Imported ${it.added} notes, skipped ${it.skipped} (empty or already present), ${it.failed} failed." }
        }
    }

    // ── integrity ──
    var integrity by remember { mutableStateOf<IntegrityReport?>(null) }

    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
        item {
            Panel("APPEARANCE") {
                Text("THEME", style = NoesisMicro.copy(color = NoesisGhostText))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.values().forEach { m -> Chip(m.label, NoesisPalette.mode == m) { NoesisPalette.update(context, newMode = m) } }
                }
                Text("ACCENT", style = NoesisMicro.copy(color = NoesisGhostText))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NoesisAccent.values().forEach { a ->
                        val on = NoesisPalette.accent == a
                        Box(Modifier.size(30.dp).background(androidx.compose.ui.graphics.Color(if (NoesisPalette.dark) a.mainDark else a.main))
                            .border(if (on) 2.dp else 0.5.dp, if (on) NoesisBone else NoesisGhostText).clickable { NoesisPalette.update(context, newAccent = a) })
                    }
                }
                Text(NoesisPalette.accent.label, style = NoesisMicro.copy(color = NoesisGray))
            }
        }

        item {
            Panel("LOCAL AI BEHAVIOUR") {
                Text(if (autoCompose) "[x] COMPOSE AUTOMATICALLY AFTER CAPTURE" else "[ ] COMPOSE AUTOMATICALLY AFTER CAPTURE", style = NoesisMicro.copy(color = NoesisIvory),
                    modifier = Modifier.clickable { autoCompose = !autoCompose; AiSettings.setAutoCompose(context, autoCompose) }.padding(vertical = 4.dp))
                Text("RELEASE THE MODEL FROM MEMORY AFTER", style = NoesisMicro.copy(color = NoesisGhostText))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1 to "1 MIN", 2 to "2 MIN", 5 to "5 MIN", 0 to "NEVER").forEach { (v, l) -> Chip(l, idleMin == v) { idleMin = v; AiSettings.setIdleMinutes(context, v) } }
                }
                Text(if (cpuOnly) "[x] CPU ONLY (slower, avoids GPU problems)" else "[ ] CPU ONLY (slower, avoids GPU problems)", style = NoesisMicro.copy(color = NoesisIvory),
                    modifier = Modifier.clickable { cpuOnly = !cpuOnly; AiSettings.setCpuOnly(context, cpuOnly) }.padding(vertical = 4.dp))
                Btn("RELEASE MODEL NOW") { viewModel.releaseModel(); Toast.makeText(context, "Model released (if idle)", Toast.LENGTH_SHORT).show() }
                Text("Everything runs on this device. Changing the backend takes effect the next time the model loads.", style = NoesisMicro.copy(color = NoesisGhostText))
            }
        }

        item {
            Panel("EXPORT") {
                Text("Readable copies of your entries, tags and concepts for other tools.", style = NoesisMicro.copy(color = NoesisGhostText))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ExportFormat.values().forEach { f -> Chip(f.label, format == f) { format = f } }
                }
                Btn(if (busy) "WORKING…" else "EXPORT…", enabled = !busy) { exportLauncher.launch("noesis_${stamp()}.${format.ext}") }
                Text("Exports are plain text and not encrypted — store them somewhere you trust. Purged entries are never exported.", style = NoesisMicro.copy(color = NoesisWarning))
            }
        }

        item {
            Panel("ENCRYPTED BACKUP") {
                Text("Password-protected (AES-256). Works on any device — it is not tied to this phone's keystore.", style = NoesisMicro.copy(color = NoesisGhostText))
                Pass(backupPass, { backupPass = it }, "password (min 8 characters)")
                Pass(backupPass2, { backupPass2 = it }, "repeat password")
                val ok = backupPass.length >= 8 && backupPass == backupPass2
                Btn("CREATE BACKUP…", enabled = ok && !busy) { backupLauncher.launch("noesis_${stamp()}.noesisbk") }
                if (backupPass.isNotEmpty() && !ok) Text(if (backupPass.length < 8) "Use at least 8 characters." else "Passwords don't match.", style = NoesisMicro.copy(color = NoesisWarning))
            }
        }

        item {
            Panel("RESTORE & IMPORT") {
                Text("Restoring MERGES with what you have: existing entries are never changed or deleted, duplicates are skipped.", style = NoesisMicro.copy(color = NoesisGhostText))
                Pass(restorePass, { restorePass = it }, "backup password (not needed for JSON exports)")
                Btn("RESTORE FROM FILE…", enabled = !busy) { restoreLauncher.launch(arrayOf("*/*")) }
                Spacer(Modifier.height(4.dp))
                Text("Import Markdown notes (front-matter dates, types and tags are used when present).", style = NoesisMicro.copy(color = NoesisGhostText))
                Btn("IMPORT MARKDOWN FILES…", enabled = !busy) { importLauncher.launch(arrayOf("*/*")) }
            }
        }

        item {
            Panel("DATA INTEGRITY") {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Btn("CHECK", enabled = !busy) { run { integrity = IntegrityChecker.check(db); "Check complete." } }
                    integrity?.let { r -> if (r.issues.isNotEmpty()) Btn("REPAIR", NoesisWarning, enabled = !busy) {
                        run { IntegrityChecker.repair(db); integrity = IntegrityChecker.check(db); "Repaired. Entry text was not touched." } } }
                }
                integrity?.let { r ->
                    Text("Database file: ${if (r.databaseOk) "OK" else "PROBLEM — ${r.databaseMessage}"}", style = NoesisMicro.copy(color = if (r.databaseOk) NoesisResolved else NoesisWarning))
                    if (r.issues.isEmpty()) Text("No inconsistencies found.", style = NoesisMicro.copy(color = NoesisResolved))
                    r.issues.forEach { Text("• ${it.label}: ${it.count}", style = NoesisMicro.copy(color = NoesisWarning)) }
                    if (!r.databaseOk) Text("If the database file itself is damaged, restore from a backup.", style = NoesisMicro.copy(color = NoesisWarning))
                }
            }
        }

        message?.let { m -> item { Panel("STATUS") { Text(m, style = NoesisEntryBody.copy(color = NoesisIvory)); Btn("OK", NoesisGray) { message = null } } } }
        item { Spacer(Modifier.height(80.dp)) }
    }
}
