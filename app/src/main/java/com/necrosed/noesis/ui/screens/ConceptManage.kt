package com.necrosed.noesis.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import com.necrosed.noesis.data.model.Concept
import com.necrosed.noesis.data.model.Entry
import com.necrosed.noesis.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

@Composable
private fun Field(value: String, onValue: (String) -> Unit, hint: String, modifier: Modifier = Modifier, singleLine: Boolean = true) {
    Box(modifier.fillMaxWidth().border(0.5.dp, NoesisGhostText).padding(10.dp)) {
        BasicTextField(
            value = value, onValueChange = onValue, singleLine = singleLine,
            textStyle = NoesisInput, cursorBrush = SolidColor(NoesisViolet), modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner -> if (value.isEmpty()) Text(hint, style = NoesisInput.copy(color = NoesisGhostText)); inner() }
        )
    }
}

@Composable
private fun Action(text: String, color: androidx.compose.ui.graphics.Color = NoesisViolet, onClick: () -> Unit) {
    Text(text, style = NoesisMicro.copy(color = color),
        modifier = Modifier.border(0.5.dp, color.copy(alpha = 0.6f)).clickable { onClick() }.padding(horizontal = 10.dp, vertical = 6.dp))
}

@Composable
private fun Panel(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(NoesisPanel).border(0.5.dp, BorderLight).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(title, style = NoesisMicro.copy(color = NoesisVioletDim))
        content()
    }
}

/** Importance, description, aliases and monthly mentions. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConceptProfilePanels(
    concept: Concept, frequency: List<Int>,
    onDescription: (String) -> Unit, onAddAlias: (String) -> Unit, onRemoveAlias: (String) -> Unit
) {
    var editDesc by remember(concept.conceptNumber) { mutableStateOf(false) }
    var desc by remember(concept.conceptNumber, concept.description) { mutableStateOf(concept.description) }
    var alias by remember(concept.conceptNumber) { mutableStateOf("") }

    Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Panel("IMPORTANCE") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${concept.importance}/100", style = NoesisData.copy(color = NoesisViolet))
                Box(Modifier.weight(1f).height(6.dp).background(NoesisVoid)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(concept.importance / 100f).background(NoesisViolet))
                }
            }
            Text("Based on how often, how recently and how long you've returned to this idea. A guide for sorting, not a measurement.",
                style = NoesisMicro.copy(color = NoesisGhostText))
        }

        Panel("MEANING") {
            if (editDesc) {
                Field(desc, { desc = it }, "What does this concept mean to you?", singleLine = false)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Action("SAVE") { onDescription(desc); editDesc = false }
                    Action("CANCEL", NoesisGrayDim) { desc = concept.description; editDesc = false }
                }
            } else {
                Text(concept.description.ifBlank { "No description yet." }, style = NoesisEntryBody.copy(color = if (concept.description.isBlank()) NoesisGhostText else NoesisIvory))
                Action(if (concept.description.isBlank()) "ADD DESCRIPTION" else "EDIT") { editDesc = true }
            }
        }

        Panel("ALIASES & SYNONYMS") {
            if (concept.aliases.isEmpty()) Text("None. Aliases link other words to this concept — in new and existing entries.", style = NoesisMicro.copy(color = NoesisGhostText))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                concept.aliases.forEach { a ->
                    Text("$a  ✕", style = NoesisMicro.copy(color = NoesisIvory),
                        modifier = Modifier.border(0.5.dp, NoesisGhostText).clickable { onRemoveAlias(a) }.padding(horizontal = 8.dp, vertical = 5.dp))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Field(alias, { alias = it }, "add alias", Modifier.weight(1f))
                Action("ADD") { if (alias.isNotBlank()) { onAddAlias(alias); alias = "" } }
            }
        }

        Panel("MENTIONS PER MONTH (12 MONTHS)") { FrequencyBars(frequency) }
    }
}

@Composable
private fun FrequencyBars(counts: List<Int>) {
    if (counts.isEmpty() || counts.all { it == 0 }) {
        Text("No mentions in the last 12 months.", style = NoesisMicro.copy(color = NoesisGhostText)); return
    }
    val max = (counts.maxOrNull() ?: 1).coerceAtLeast(1)
    val cal = Calendar.getInstance()
    val fmt = SimpleDateFormat("MMM", Locale.getDefault())
    val labels = counts.indices.map { i -> Calendar.getInstance().apply { add(Calendar.MONTH, -(counts.size - 1 - i)) }.let { fmt.format(it.time).take(1).uppercase() } }
    Row(Modifier.fillMaxWidth().height(70.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
        counts.forEach { n ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                if (n > 0) Text("$n", style = NoesisMicro.copy(color = NoesisVioletDim))
                Box(Modifier.fillMaxWidth().height((50f * n / max).coerceAtLeast(if (n > 0) 3f else 1f).dp).background(if (n > 0) NoesisViolet else BorderFaint))
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        labels.forEach { Text(it, style = NoesisMicro.copy(color = NoesisGhostText), modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
    }
}

/** Rename, merge, link entries, delete. */
@Composable
fun ConceptManagePanel(
    concept: Concept, allConcepts: List<Concept>, linkedEntries: List<Entry>, linkResults: List<Entry>, message: String?,
    onRename: (String) -> Unit, onMerge: (Int) -> Unit, onDelete: () -> Unit,
    onSearchLink: (String) -> Unit, onLink: (Int) -> Unit, onDismissMessage: () -> Unit
) {
    var section by remember(concept.conceptNumber) { mutableStateOf<String?>(null) }
    var newName by remember(concept.conceptNumber) { mutableStateOf(concept.label) }
    var mergeQuery by remember(concept.conceptNumber) { mutableStateOf("") }
    var linkQuery by remember(concept.conceptNumber) { mutableStateOf("") }
    var confirmDelete by remember(concept.conceptNumber) { mutableStateOf(false) }

    Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
        Panel("MANAGE") {
            message?.let { Text(it, style = NoesisMicro.copy(color = NoesisWarning), modifier = Modifier.clickable { onDismissMessage() }) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("RENAME") { section = if (section == "rename") null else "rename" }
                Action("MERGE INTO…") { section = if (section == "merge") null else "merge" }
                Action("LINK ENTRY") { section = if (section == "link") null else "link" }
            }

            when (section) {
                "rename" -> {
                    Field(newName, { newName = it }, "concept name")
                    Action("SAVE NAME") { onRename(newName); section = null }
                }
                "merge" -> {
                    Text("Moves every link and alias of ${concept.label} into the concept you pick, then removes ${concept.label}.", style = NoesisMicro.copy(color = NoesisGhostText))
                    Field(mergeQuery, { mergeQuery = it }, "find the concept to keep")
                    allConcepts.filter { it.conceptNumber != concept.conceptNumber && (mergeQuery.isBlank() || it.label.contains(mergeQuery, true)) }
                        .take(6).forEach { c ->
                            Text("${c.displayId}  ${c.label}  ·  ${c.observationCount}", style = NoesisEntryBody.copy(color = NoesisIvory),
                                modifier = Modifier.fillMaxWidth().border(0.5.dp, BorderLight).clickable { onMerge(c.conceptNumber) }.padding(10.dp))
                        }
                }
                "link" -> {
                    Text("Attach an entry even if it never uses the word.", style = NoesisMicro.copy(color = NoesisGhostText))
                    Field(linkQuery, { linkQuery = it; onSearchLink(it) }, "search your entries")
                    val linked = linkedEntries.map { it.entryNumber }.toSet()
                    linkResults.filter { it.entryNumber !in linked }.take(6).forEach { e ->
                        Text(e.displayId + "  " + e.content.lineSequence().first().take(60), style = NoesisEntryBody.copy(color = NoesisIvory), maxLines = 2,
                            modifier = Modifier.fillMaxWidth().border(0.5.dp, BorderLight).clickable { onLink(e.entryNumber) }.padding(10.dp))
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            Action(if (confirmDelete) "TAP AGAIN TO DELETE CONCEPT" else "DELETE CONCEPT", NoesisWarning) {
                if (confirmDelete) onDelete() else confirmDelete = true
            }
            Text("Your entries are never touched. An automatically detected concept can reappear if its word shows up in future entries.",
                style = NoesisMicro.copy(color = NoesisGhostText))
        }
    }
}
