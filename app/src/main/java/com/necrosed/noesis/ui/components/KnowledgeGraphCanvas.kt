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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.necrosed.noesis.pkm.graph.ForceDirectedLayout
import com.necrosed.noesis.ui.theme.*
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlin.math.min

/**
 * @param weight   0..1 importance → node size
 * @param level    0..3 persistence → node colour
 */
data class GraphNode(
    val id: Long, val label: String, val position: Offset = Offset.Zero,
    val weight: Float = 0.5f, val level: Int = 0
)

/** @param strength 0..1 → line thickness / opacity (how often the two concepts share entries) */
data class GraphEdge(val fromId: Long, val toId: Long, val strength: Float = 1f)

/**
 * Knowledge graph.
 *  - Layout runs off the main thread, only when the graph or [layoutSeed] changes; with [animate] it settles visibly.
 *  - Only on-screen nodes/edges are drawn; labels appear when zoomed in or for important nodes.
 *  - The selected node, its neighbours and any [highlightIds] stay bright; the rest dim.
 *  - [focusId] / [focusTick] pan the view to a node (used by search).
 */
@Composable
fun KnowledgeGraphCanvas(
    nodes: List<GraphNode>,
    edges: List<GraphEdge>,
    selectedId: Long?,
    highlightIds: Set<Long>,
    animate: Boolean,
    layoutSeed: Int,
    focusId: Long?,
    focusTick: Int,
    onNodeSelected: (Long?) -> Unit,
    modifier: Modifier = Modifier
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    val textMeasurer = rememberTextMeasurer()

    var laidOut by remember { mutableStateOf<List<GraphNode>>(emptyList()) }
    var layoutDone by remember { mutableIntStateOf(0) }

    LaunchedEffect(nodes, edges, layoutSeed, animate) {
        val layout = ForceDirectedLayout()
        // new layout: forget old positions so the seed matters
        var cur = nodes.map { it.copy(position = Offset.Zero) }
        if (!animate) {
            laidOut = layout.computeLayoutAsync(cur, edges, iterations = 180, seed = layoutSeed)
        } else {
            repeat(14) { step ->
                cur = layout.computeLayoutAsync(cur, edges, iterations = 14, seed = layoutSeed)
                laidOut = cur
                delay(35)
            }
        }
        layoutDone++
    }

    // After each finished layout: fit the whole graph in view
    LaunchedEffect(layoutDone, viewSize) {
        if (laidOut.isEmpty() || viewSize == IntSize.Zero) return@LaunchedEffect
        val minX = laidOut.minOf { it.position.x }; val maxX = laidOut.maxOf { it.position.x }
        val minY = laidOut.minOf { it.position.y }; val maxY = laidOut.maxOf { it.position.y }
        val bw = max(maxX - minX, 1f); val bh = max(maxY - minY, 1f)
        val s = min((viewSize.width * 0.84f) / bw, (viewSize.height * 0.84f) / bh).coerceIn(0.15f, 2.5f)
        scale = s
        offset = Offset(viewSize.width / 2f - (minX + maxX) / 2f * s, viewSize.height / 2f - (minY + maxY) / 2f * s)
    }

    val nodeMap = remember(laidOut) { laidOut.associateBy { it.id } }

    // Pan to a searched node
    LaunchedEffect(focusTick) {
        val n = focusId?.let { nodeMap[it] } ?: return@LaunchedEffect
        if (viewSize == IntSize.Zero) return@LaunchedEffect
        val s = max(scale, 1.1f)
        scale = s
        offset = Offset(viewSize.width / 2f - n.position.x * s, viewSize.height / 2f - n.position.y * s)
    }

    val neighbours = remember(edges, selectedId) {
        val s = selectedId ?: return@remember emptySet<Long>()
        buildSet { edges.forEach { if (it.fromId == s) add(it.toId) else if (it.toId == s) add(it.fromId) } }
    }
    val levelColors = listOf(NoesisGrayDim, NoesisVioletDim, NoesisViolet, NoesisBone)

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { viewSize = it }
            .pointerInput(Unit) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val newScale = (scale * zoom).coerceIn(0.1f, 5f)
                    offset = (offset - centroid) * (newScale / scale) + centroid + pan
                    scale = newScale
                }
            }
            .pointerInput(laidOut) {
                detectTapGestures { tap ->
                    val hitR = 26.dp.toPx()
                    val hit = laidOut.minByOrNull { ((it.position * scale + offset) - tap).getDistanceSquared() }
                    if (hit != null && ((hit.position * scale + offset) - tap).getDistance() <= hitR) onNodeSelected(hit.id)
                    else onNodeSelected(null)
                }
            }
    ) {
        val w = size.width; val h = size.height
        val pad = 40.dp.toPx()
        fun visible(p: Offset) = p.x in -pad..(w + pad) && p.y in -pad..(h + pad)
        val focusMode = selectedId != null || highlightIds.isNotEmpty()

        for (e in edges) {
            val a = nodeMap[e.fromId] ?: continue
            val b = nodeMap[e.toId] ?: continue
            val pa = a.position * scale + offset; val pb = b.position * scale + offset
            if (!visible(pa) && !visible(pb)) continue
            val hot = selectedId != null && (e.fromId == selectedId || e.toId == selectedId)
            val base = 0.18f + 0.5f * e.strength
            drawLine(
                color = if (hot) NoesisViolet else Color.Gray.copy(alpha = if (focusMode) base * 0.25f else base),
                start = pa, end = pb,
                strokeWidth = ((0.8f + 3.2f * e.strength) * (if (hot) 1.6f else 1f)).dp.toPx() * scale.coerceIn(0.6f, 1.4f)
            )
        }

        val showAllLabels = scale >= 0.9f
        for (node in laidOut) {
            val p = node.position * scale + offset
            if (!visible(p)) continue
            val radius = (6f + 13f * node.weight).dp.toPx() * scale.coerceIn(0.55f, 1.5f)
            val bright = !focusMode || node.id == selectedId || node.id in neighbours || node.id in highlightIds
            val color = levelColors[node.level.coerceIn(0, 3)]
            drawCircle(color = color.copy(alpha = if (bright) 1f else 0.2f), radius = radius, center = p)
            if (node.id == selectedId) drawCircle(color = NoesisIvory, radius = radius + 4.dp.toPx(), center = p,
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5.dp.toPx()))
            if (bright && (showAllLabels || node.weight >= 0.55f || node.id == selectedId || node.id in highlightIds)) {
                val layout = textMeasurer.measure(node.label, TextStyle(color = NoesisIvory, fontSize = 11.sp), maxLines = 1)
                drawText(layout, topLeft = Offset(p.x - layout.size.width / 2f, p.y + radius + 3.dp.toPx()))
            }
        }
    }
}
