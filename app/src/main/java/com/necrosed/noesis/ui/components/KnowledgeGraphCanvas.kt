package com.necrosed.noesis.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.necrosed.noesis.pkm.graph.ForceDirectedLayout
import com.necrosed.noesis.ui.theme.NoesisViolet

data class GraphNode(val id: Long, val label: String, val position: Offset = Offset.Zero)
data class GraphEdge(val fromId: Long, val toId: Long)

/**
 * Knowledge graph canvas.
 *  - Layout is computed once, off the main thread, and only when the data changes.
 *  - Only nodes/edges inside the viewport are drawn.
 *  - Labels are drawn only when zoomed in enough to read them (the costly part).
 *  - Tapping a node reports its id; the selected node and its neighbours are highlighted.
 */
@Composable
fun KnowledgeGraphCanvas(
    nodes: List<GraphNode>,
    edges: List<GraphEdge>,
    onNodeSelected: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var selectedId by remember { mutableStateOf<Long?>(null) }
    val textMeasurer = rememberTextMeasurer()

    // Layout off the main thread; re-run only when the graph's structure changes.
    var laidOut by remember { mutableStateOf<List<GraphNode>>(emptyList()) }
    LaunchedEffect(nodes, edges) { laidOut = ForceDirectedLayout().computeLayoutAsync(nodes, edges) }

    val nodeMap = remember(laidOut) { laidOut.associateBy { it.id } }
    val neighbours = remember(edges, selectedId) {
        val s = selectedId ?: return@remember emptySet<Long>()
        buildSet { edges.forEach { if (it.fromId == s) add(it.toId) else if (it.toId == s) add(it.fromId) } }
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val newScale = (scale * zoom).coerceIn(0.2f, 4f)
                    // zoom around the fingers, not the origin
                    offset = (offset - centroid) * (newScale / scale) + centroid + pan
                    scale = newScale
                }
            }
            .pointerInput(laidOut) {
                detectTapGestures { tap ->
                    val hitR = 24.dp.toPx()
                    val hit = laidOut.minByOrNull { ((it.position * scale + offset) - tap).getDistanceSquared() }
                    if (hit != null && ((hit.position * scale + offset) - tap).getDistance() <= hitR) {
                        selectedId = hit.id; onNodeSelected(hit.id)
                    } else selectedId = null
                }
            }
    ) {
        val w = size.width; val h = size.height
        val pad = 40.dp.toPx()
        fun visible(p: Offset) = p.x in -pad..(w + pad) && p.y in -pad..(h + pad)

        // Edges (skipped when both ends are off-screen)
        for (e in edges) {
            val a = nodeMap[e.fromId] ?: continue
            val b = nodeMap[e.toId] ?: continue
            val pa = a.position * scale + offset; val pb = b.position * scale + offset
            if (!visible(pa) && !visible(pb)) continue
            val hot = selectedId != null && (e.fromId == selectedId || e.toId == selectedId)
            drawLine(
                color = if (hot) NoesisViolet else Color.Gray.copy(alpha = if (selectedId == null) 0.4f else 0.12f),
                start = pa, end = pb, strokeWidth = (if (hot) 2.5f else 1.5f).dp.toPx() * scale.coerceAtMost(1.5f)
            )
        }

        val radius = 14.dp.toPx() * scale.coerceIn(0.5f, 1.6f)
        val showLabels = scale >= 0.7f
        for (node in laidOut) {
            val p = node.position * scale + offset
            if (!visible(p)) continue
            val dim = selectedId != null && node.id != selectedId && node.id !in neighbours
            drawCircle(color = NoesisViolet.copy(alpha = if (dim) 0.25f else 1f), radius = radius, center = p)
            if (showLabels && !dim) {
                val layout = textMeasurer.measure(node.label, TextStyle(color = Color.White, fontSize = 11.sp), maxLines = 1)
                drawText(layout, topLeft = Offset(p.x - layout.size.width / 2f, p.y + radius + 4.dp.toPx()))
            }
        }
    }
}
