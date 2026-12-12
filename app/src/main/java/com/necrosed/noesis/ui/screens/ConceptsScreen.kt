package com.necrosed.noesis.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.necrosed.noesis.data.model.*
import com.necrosed.noesis.ui.MainViewModel
import com.necrosed.noesis.ui.components.*
import com.necrosed.noesis.ui.theme.*

// ═══════════════════════════════════════════════════════════════
// CONCEPTS SCREEN — NOETIC ANALYSIS
//
// The machine's interpretation layer. Ranked by observation count
// within the selected analysis window. Tap a concept to open
// its full dossier with source entries and related concepts.
// ═══════════════════════════════════════════════════════════════

@Composable
fun ConceptsScreen(viewModel: MainViewModel) {
    val concepts        by viewModel.visibleConcepts.collectAsStateWithLifecycle()
    val allConcepts     by viewModel.concepts.collectAsStateWithLifecycle()
    val conceptQuery    by viewModel.conceptQuery.collectAsStateWithLifecycle()
    val conceptSort     by viewModel.conceptSort.collectAsStateWithLifecycle()
    val conceptMessage  by viewModel.conceptMessage.collectAsStateWithLifecycle()
    var creating        by remember { mutableStateOf(false) }
    var newName         by remember { mutableStateOf("") }
    var newDesc         by remember { mutableStateOf("") }
    val persistentIdeas by viewModel.persistentDashboardConcepts.collectAsStateWithLifecycle()
    val selectedConcept by viewModel.selectedConcept.collectAsStateWithLifecycle()
    val window          by viewModel.window.collectAsStateWithLifecycle()
    val stats           by viewModel.stats.collectAsStateWithLifecycle()

    if (selectedConcept != null) {
        androidx.activity.compose.BackHandler {
            viewModel.clearSelectedConcept()
        }
        val n = selectedConcept!!.conceptNumber
        ConceptDetailScreen(
            concept        = selectedConcept!!,
            sourceEntries  = viewModel.selectedConceptEntries.collectAsStateWithLifecycle().value,
            frequency      = viewModel.selectedConceptFrequency.collectAsStateWithLifecycle().value,
            allConcepts    = allConcepts,
            linkResults    = viewModel.linkResults.collectAsStateWithLifecycle().value,
            message        = conceptMessage,
            onClose        = viewModel::clearSelectedConcept,
            onOpenConcept  = viewModel::openConcept,
            onDescription  = { viewModel.setConceptDescription(n, it) },
            onAddAlias     = { viewModel.addConceptAlias(n, it) },
            onRemoveAlias  = { viewModel.removeConceptAlias(n, it) },
            onRename       = { viewModel.renameConcept(n, it) },
            onMerge        = { viewModel.mergeConcept(n, it) },
            onDelete       = { viewModel.deleteConcept(n) },
            onSearchLink   = viewModel::searchLinkCandidates,
            onLink         = { viewModel.linkEntryToConcept(n, it) },
            onUnlink       = { viewModel.unlinkEntryFromConcept(n, it) },
            onDismissMessage = viewModel::clearConceptMessage
        )
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().noesisScanlines(),
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        // ── HEADER ──────────────────────────────────────────────
        item {
            NoesisSectionHeader(
                title    = "NOETIC ANALYSIS",
                subtitle = "${concepts.size} CONCEPTS IDENTIFIED"
            )
        }

        // ── SEARCH · SORT · NEW ─────────────────────────────────
        item {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.fillMaxWidth().border(Dp(0.5f), NoesisGhostText).padding(12.dp)) {
                    androidx.compose.foundation.text.BasicTextField(
                        value = conceptQuery, onValueChange = viewModel::setConceptQuery, singleLine = true,
                        textStyle = NoesisInput, cursorBrush = androidx.compose.ui.graphics.SolidColor(NoesisViolet),
                        modifier = Modifier.fillMaxWidth(),
                        decorationBox = { inner -> if (conceptQuery.isEmpty()) Text("search concepts, aliases, descriptions", style = NoesisInput.copy(color = NoesisGhostText)); inner() }
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("SORT: ${conceptSort.label}", style = NoesisMicro.copy(color = NoesisVioletDim), modifier = Modifier.clickable { viewModel.cycleConceptSort() }.padding(vertical = 4.dp))
                    Text(if (creating) "✕ CANCEL" else "+ NEW CONCEPT", style = NoesisMicro.copy(color = NoesisViolet), modifier = Modifier.clickable { creating = !creating }.padding(vertical = 4.dp))
                }
                conceptMessage?.let { Text(it, style = NoesisMicro.copy(color = NoesisWarning), modifier = Modifier.clickable { viewModel.clearConceptMessage() }) }
                if (creating) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.fillMaxWidth().border(Dp(0.5f), NoesisGhostText).padding(12.dp)) {
                            androidx.compose.foundation.text.BasicTextField(value = newName, onValueChange = { newName = it }, singleLine = true,
                                textStyle = NoesisInput, cursorBrush = androidx.compose.ui.graphics.SolidColor(NoesisViolet), modifier = Modifier.fillMaxWidth(),
                                decorationBox = { inner -> if (newName.isEmpty()) Text("concept name", style = NoesisInput.copy(color = NoesisGhostText)); inner() })
                        }
                        Box(Modifier.fillMaxWidth().border(Dp(0.5f), NoesisGhostText).padding(12.dp)) {
                            androidx.compose.foundation.text.BasicTextField(value = newDesc, onValueChange = { newDesc = it },
                                textStyle = NoesisInput, cursorBrush = androidx.compose.ui.graphics.SolidColor(NoesisViolet), modifier = Modifier.fillMaxWidth(),
                                decorationBox = { inner -> if (newDesc.isEmpty()) Text("what it means to you (optional)", style = NoesisInput.copy(color = NoesisGhostText)); inner() })
                        }
                        Text("CREATE · links existing entries that mention it", style = NoesisMicro.copy(color = NoesisViolet),
                            modifier = Modifier.border(Dp(0.5f), NoesisViolet).clickable {
                                if (newName.isNotBlank()) { viewModel.createConcept(newName, newDesc); newName = ""; newDesc = ""; creating = false }
                            }.padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                }
            }
        }

        // ── WINDOW SELECTOR ─────────────────────────────────────
        item {
            WindowSelector(
                current   = window,
                onSelect  = viewModel::setWindow,
                modifier  = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }

        // ── STATS SUMMARY ───────────────────────────────────────
        stats?.let { s ->
            item {
                Box(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                    AnalysisSummaryCard(stats = s, window = window)
                }
            }
        }

        // ── PERSISTENT IDEAS DASHBOARD ──────────────────────────
        if (persistentIdeas.isNotEmpty()) {
            item {
                NoesisSectionHeader(
                    title = "PERSISTENT IDEAS",
                    subtitle = "3+ MENTIONS · 5D+ HISTORY · ACTIVE IN LAST 7D"
                )
            }
            item {
                PersistentIdeasDashboard(
                    concepts = persistentIdeas,
                    onClick = { viewModel.openConcept(it.conceptNumber) }
                )
            }
        }

        // ── PERSISTENCE FILTER TABS ──────────────────────────────
        item {
            Spacer(Modifier.height(4.dp))
            NoesisSectionHeader(
                title    = "RECURRING SUBJECTS",
                subtitle = "SORTED BY ${conceptSort.label}"
            )
        }

        // ── CONCEPT LIST ────────────────────────────────────────
        if (concepts.isEmpty()) {
            item {
                NoesisEmptyState(
                    title    = "NO CONCEPTS DETECTED",
                    subtitle = "Archive more thoughts.\nPatterns emerge from accumulated material."
                )
            }
        } else {
            itemsIndexed(concepts, key = { _, c -> c.conceptNumber }) { index, concept ->
                Box(Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
                    ConceptCard(
                        concept = concept,
                        rank    = index + 1,
                        onClick = { viewModel.openConcept(concept.conceptNumber) }
                    )
                }
            }
        }

        item { Spacer(Modifier.height(80.dp)) }
    }
}

// ─── WINDOW SELECTOR ────────────────────────────────────────────

@Composable
private fun WindowSelector(
    current: AnalysisWindow,
    onSelect: (AnalysisWindow) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items(AnalysisWindow.entries) { window ->
            val isActive = window == current
            val color    = if (isActive) NoesisViolet else NoesisGrayDim
            Text(
                text     = window.label,
                style    = NoesisBadge.copy(color = color, letterSpacing = 1.sp),
                modifier = Modifier
                    .border(Dp(0.5f), color.copy(alpha = if (isActive) 0.8f else 0.3f))
                    .background(if (isActive) NoesisVioletVeil else NoesisVoid)
                    .clickable { onSelect(window) }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

// ─── ANALYSIS SUMMARY CARD ──────────────────────────────────────

@Composable
private fun AnalysisSummaryCard(stats: ArchiveStats, window: AnalysisWindow) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(NoesisPanel)
            .border(Dp(0.5f), BorderLight)
            .manuscriptCorners()
    ) {
        Column(Modifier.padding(14.dp)) {
            // Serif heading for the analysis block
            Text(
                text  = "Archive State",
                style = NoesisConceptSub.copy(color = NoesisVioletDim, fontSize = 13.sp)
            )
            Spacer(Modifier.height(10.dp))
            NoesisDottedRule()
            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                SummaryCell(
                    value = stats.totalEntries.toString(),
                    label = "ACTIVE",
                    color = NoesisBone
                )
                SummaryCell(
                    value = stats.persistentConceptCount.toString(),
                    label = "PERSIST",
                    color = NoesisViolet
                )
                SummaryCell(
                    value = stats.unresolvedCount.toString(),
                    label = "UNRESOLVED",
                    color = NoesisWarning
                )
                SummaryCell(
                    value = stats.totalConceptCount.toString(),
                    label = "CONCEPTS",
                    color = NoesisIvory
                )
            }

            stats.oldestEntryMs?.let { oldest ->
                Spacer(Modifier.height(10.dp))
                NoesisDottedRule()
                Spacer(Modifier.height(6.dp))
                Text(
                    text  = "ARCHIVE ORIGIN  ${formatFullDate(oldest)}",
                    style = NoesisMicro.copy(color = NoesisGhostText)
                )
            }
        }
    }
}

@Composable
private fun PersistentIdeasDashboard(
    concepts: List<Concept>,
    onClick: (Concept) -> Unit
) {
    Column(
        modifier = Modifier
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .background(NoesisPanel)
            .border(Dp(0.5f), NoesisVioletDim.copy(alpha = 0.3f))
            .manuscriptCorners(color = NoesisViolet.copy(alpha = 0.5f))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        concepts.forEach { concept ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onClick(concept) },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = concept.label,
                    style = NoesisConceptTitle.copy(color = NoesisBone, fontSize = 14.sp),
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${concept.observationCount} MENTIONS",
                    style = NoesisMicro.copy(color = NoesisVioletDim, letterSpacing = 1.sp)
                )
            }
        }
    }
}

@Composable
private fun SummaryCell(value: String, label: String, color: androidx.compose.ui.graphics.Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = NoesisData.copy(color = color, fontSize = 20.sp))
        Text(label, style = NoesisMicro.copy(color = NoesisGrayDim))
    }
}
