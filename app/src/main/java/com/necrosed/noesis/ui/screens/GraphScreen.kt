package com.necrosed.noesis.ui.screens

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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import com.necrosed.noesis.data.model.PLevel
import com.necrosed.noesis.ui.MainViewModel
import com.necrosed.noesis.ui.components.GraphEdge
import com.necrosed.noesis.ui.components.GraphNode
import com.necrosed.noesis.ui.components.KnowledgeGraphCanvas
import com.necrosed.noesis.ui.theme.*

@Composable
private fun Chip(text: String, on: Boolean, onClick: () -> Unit) {
    Text(text, style = NoesisMicro.copy(color = if (on) NoesisViolet else NoesisGrayDim),
        modifier = Modifier.border(0.5.dp, if (on) NoesisViolet else NoesisGhostText).clickable { onClick() }.padding(horizontal = 8.dp, vertical = 5.dp))
}

private fun levelIndex(l: PLevel) = when (l) { PLevel.DEEPLY_PERSISTENT -> 3; PLevel.PERSISTENT -> 2; PLevel.RECURRING -> 1; else -> 0 }

/** Concept graph: size = importance, colour = persistence, line thickness = how often two concepts share entries. */
@Composable
fun GraphScreen(viewModel: MainViewModel, active: Boolean, onOpenConcept: (Int) -> Unit) {
    val data by viewModel.graphData.collectAsStateWithLifecycle()
    LaunchedEffect(active) { if (active) viewModel.loadGraph() }

    var minLevel by remember { mutableIntStateOf(0) }
    var minImportance by remember { mutableIntStateOf(0) }
    var activeDays by remember { mutableStateOf<Int?>(null) }
    var minLinks by remember { mutableIntStateOf(1) }
    var hideIsolated by remember { mutableStateOf(true) }
    var animate by remember { mutableStateOf(true) }
    var seed by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var selectedId by remember { mutableStateOf<Long?>(null) }
    var focusId by remember { mutableStateOf<Long?>(null) }
    var focusTick by remember { mutableIntStateOf(0) }
    var showFilters by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var exportNodes by remember { mutableStateOf<List<GraphNode>>(emptyList()) }
    var exportEdges by remember { mutableStateOf<List<GraphEdge>>(emptyList()) }
    val exportLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("image/png")
    ) { uri ->
        if (uri != null) scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val ok = try {
                val bmp = com.necrosed.noesis.pkm.graph.GraphExporter.render(exportNodes, exportEdges, seed)
                context.contentResolver.openOutputStream(uri)!!.use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                bmp.recycle(); true
            } catch (_: Exception) { false }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                android.widget.Toast.makeText(context, if (ok) "Graph image saved" else "Couldn't save the image", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Apply filters → nodes + edges (recomputed only when data or a filter changes)
    val view = remember(data, minLevel, minImportance, activeDays, minLinks, hideIsolated) {
        val d = data ?: return@remember Triple(emptyList<GraphNode>(), emptyList<GraphEdge>(), emptyMap<Long, Int>())
        val now = System.currentTimeMillis()
        val keep = d.concepts.filter { c ->
            levelIndex(c.persistenceLevel) >= minLevel && c.importance >= minImportance &&
                (activeDays == null || c.lastObserved >= now - activeDays!! * 86_400_000L)
        }
        val keepIds = keep.map { it.conceptNumber }.toSet()
        val maxN = (d.edges.maxOfOrNull { it.n } ?: 1).coerceAtLeast(1)
        val edges = d.edges.filter { it.a in keepIds && it.b in keepIds && it.n >= minLinks }
            .map { GraphEdge(it.a.toLong(), it.b.toLong(), (it.n.toFloat() / maxN).coerceIn(0.05f, 1f)) }
        val degree = HashMap<Long, Int>().also { m -> edges.forEach { m[it.fromId] = (m[it.fromId] ?: 0) + 1; m[it.toId] = (m[it.toId] ?: 0) + 1 } }
        val nodes = keep.filter { !hideIsolated || (degree[it.conceptNumber.toLong()] ?: 0) > 0 }
            .map { GraphNode(it.conceptNumber.toLong(), it.label, weight = it.importance / 100f, level = levelIndex(it.persistenceLevel)) }
        Triple(nodes, edges, degree)
    }
    val (nodes, edges, degree) = view
    val matches = remember(query, nodes) {
        if (query.isBlank()) emptySet() else nodes.filter { it.label.contains(query.trim(), true) }.map { it.id }.toSet()
    }
    val selected = selectedId?.let { id -> data?.concepts?.firstOrNull { it.conceptNumber.toLong() == id } }

    Column(Modifier.fillMaxSize().background(NoesisVoid)) {
        // ── controls ──
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f).border(0.5.dp, NoesisGhostText).padding(horizontal = 10.dp, vertical = 8.dp)) {
                    BasicTextField(
                        value = query, onValueChange = { query = it; focusId = null }, singleLine = true,
                        textStyle = NoesisInput, cursorBrush = SolidColor(NoesisViolet), modifier = Modifier.fillMaxWidth(),
                        decorationBox = { inner -> if (query.isEmpty()) Text("find a concept", style = NoesisInput.copy(color = NoesisGhostText)); inner() }
                    )
                }
                if (matches.isNotEmpty()) Text("GO (${matches.size})", style = NoesisMicro.copy(color = NoesisViolet),
                    modifier = Modifier.border(0.5.dp, NoesisViolet).clickable { focusId = matches.first(); selectedId = matches.first(); focusTick++ }.padding(horizontal = 8.dp, vertical = 8.dp))
                Text(if (showFilters) "▾ FILTERS" else "▸ FILTERS", style = NoesisMicro.copy(color = NoesisGrayDim), modifier = Modifier.clickable { showFilters = !showFilters })
            }
            if (showFilters) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("LEVEL", style = NoesisMicro.copy(color = NoesisGhostText))
                    listOf(0 to "ALL", 1 to "RECURRING+", 2 to "PERSISTENT+", 3 to "DEEP").forEach { (v, l) -> Chip(l, minLevel == v) { minLevel = v } }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("IMPORTANCE", style = NoesisMicro.copy(color = NoesisGhostText))
                    listOf(0, 25, 50, 70).forEach { v -> Chip(if (v == 0) "ANY" else "≥$v", minImportance == v) { minImportance = v } }
                    Text("ACTIVE", style = NoesisMicro.copy(color = NoesisGhostText))
                    listOf<Int?>(null, 30, 90, 365).forEach { v -> Chip(if (v == null) "ALL" else "${v}D", activeDays == v) { activeDays = v } }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("LINK ≥", style = NoesisMicro.copy(color = NoesisGhostText))
                    listOf(1, 2, 3, 5).forEach { v -> Chip("$v", minLinks == v) { minLinks = v } }
                    Chip("HIDE ISOLATED", hideIsolated) { hideIsolated = !hideIsolated }
                    Chip("ANIMATE", animate) { animate = !animate }
                    Chip("RE-LAYOUT", false) { seed++ }
                    Chip("EXPORT PNG", false) { if (nodes.isNotEmpty()) { exportNodes = nodes; exportEdges = edges; exportLauncher.launch("noesis_graph.png") } }
                }
            }
            Text("${nodes.size} concepts · ${edges.size} links" + (if ((data?.concepts?.size ?: 0) >= 120) " · top 120 by importance" else ""),
                style = NoesisMicro.copy(color = NoesisGhostText))
        }

        // ── canvas ──
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (data == null) {
                Text("LOADING…", style = NoesisMicro.copy(color = NoesisGhostText), modifier = Modifier.align(Alignment.Center))
            } else if (nodes.isEmpty()) {
                Text(if (data!!.concepts.isEmpty()) "No concepts yet.\nArchive more thoughts — patterns emerge from accumulated material." else "No concepts match these filters.",
                    style = NoesisMicro.copy(color = NoesisGhostText), modifier = Modifier.align(Alignment.Center).padding(24.dp))
            } else {
                KnowledgeGraphCanvas(
                    nodes = nodes, edges = edges, selectedId = selectedId, highlightIds = matches,
                    animate = animate, layoutSeed = seed, focusId = focusId, focusTick = focusTick,
                    onNodeSelected = { selectedId = it }
                )
            }

            // legend
            Row(Modifier.align(Alignment.TopEnd).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("NONE" to NoesisGrayDim, "RECURRING" to NoesisVioletDim, "PERSISTENT" to NoesisViolet, "DEEP" to NoesisBone).forEach { (l, c) ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Box(Modifier.size(7.dp).background(c)); Text(l, style = NoesisMicro.copy(color = NoesisGhostText))
                    }
                }
            }

            // selected concept card
            selected?.let { c ->
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp).background(NoesisPanel).border(0.5.dp, NoesisViolet).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(c.label, style = NoesisConceptTitle.copy(color = NoesisBone))
                        Text("✕", style = NoesisMicro.copy(color = NoesisGrayDim), modifier = Modifier.clickable { selectedId = null })
                    }
                    Text("${c.observationCount} mentions · importance ${c.importance} · ${c.persistenceLevel.name.replace('_', ' ')} · ${degree[c.conceptNumber.toLong()] ?: 0} links",
                        style = NoesisMicro.copy(color = NoesisVioletDim))
                    Text("OPEN CONCEPT →", style = NoesisMicro.copy(color = NoesisViolet),
                        modifier = Modifier.clickable { onOpenConcept(c.conceptNumber) }.padding(vertical = 4.dp))
                }
            }
        }
    }
}
