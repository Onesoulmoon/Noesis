package com.necrosed.noesis.pkm.graph

import androidx.compose.ui.geometry.Offset
import com.necrosed.noesis.ui.components.GraphEdge
import com.necrosed.noesis.ui.components.GraphNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Force-directed layout on primitive arrays (no per-iteration boxing/allocation).
 *
 *  - Runs off the main thread and is cancellable between iterations.
 *  - Deterministic: nodes without a position start on a circle, so the graph
 *    looks the same every time instead of being randomly scattered.
 *  - Stops early once movement falls below a threshold.
 *  - Per-step displacement is capped, which prevents the "explosion" that
 *    raw 1/d² repulsion causes when two nodes start close together.
 */
class ForceDirectedLayout(
    private val repulsionStrength: Float = 50_000f,
    private val attractionStrength: Float = 0.02f,
    private val damping: Float = 0.85f,
    private val maxStep: Float = 40f,
    private val settleThreshold: Float = 0.05f
) {
    suspend fun computeLayoutAsync(
        nodes: List<GraphNode>,
        edges: List<GraphEdge>,
        iterations: Int = 150,
        boundsWidth: Float = 1000f,
        boundsHeight: Float = 1000f,
        seed: Int = 0
    ): List<GraphNode> = withContext(Dispatchers.Default) {
        val n = nodes.size
        if (n == 0) return@withContext emptyList()

        val index = HashMap<Long, Int>(n * 2).also { m -> nodes.forEachIndexed { i, nd -> m[nd.id] = i } }
        val x = FloatArray(n); val y = FloatArray(n)
        val vx = FloatArray(n); val vy = FloatArray(n)
        val fx = FloatArray(n); val fy = FloatArray(n)

        val cx = boundsWidth / 2f; val cy = boundsHeight / 2f
        val radius = min(boundsWidth, boundsHeight) * 0.4f
        nodes.forEachIndexed { i, nd ->
            if (nd.position == Offset.Zero) {
                val a = (2.0 * PI * i / n + seed * 0.37).toFloat()
                x[i] = cx + radius * cos(a); y[i] = cy + radius * sin(a)
            } else { x[i] = nd.position.x; y[i] = nd.position.y }
        }

        // Resolve edges to index pairs once
        val ea = IntArray(edges.size); val eb = IntArray(edges.size); val ew = FloatArray(edges.size); var ec = 0
        for (e in edges) {
            val a = index[e.fromId] ?: continue
            val b = index[e.toId] ?: continue
            if (a != b) { ea[ec] = a; eb[ec] = b; ew[ec] = 0.5f + e.strength; ec++ }   // stronger links pull closer
        }

        for (iter in 0 until iterations) {
            ensureActive()
            java.util.Arrays.fill(fx, 0f); java.util.Arrays.fill(fy, 0f)

            // Repulsion (all pairs, O(n²) but allocation-free)
            for (i in 0 until n) {
                for (j in i + 1 until n) {
                    val dx = x[i] - x[j]; val dy = y[i] - y[j]
                    val d2 = max(dx * dx + dy * dy, 1f)
                    val d = sqrt(d2)
                    val f = repulsionStrength / d2
                    val nx = dx / d * f; val ny = dy / d * f
                    fx[i] += nx; fy[i] += ny
                    fx[j] -= nx; fy[j] -= ny
                }
            }
            // Attraction along edges
            for (k in 0 until ec) {
                val a = ea[k]; val b = eb[k]
                val dx = x[a] - x[b]; val dy = y[a] - y[b]
                val pull = attractionStrength * ew[k]
                fx[a] -= dx * pull; fy[a] -= dy * pull
                fx[b] += dx * pull; fy[b] += dy * pull
            }
            // Mild pull to centre keeps disconnected components on screen
            var moved = 0f
            for (i in 0 until n) {
                fx[i] += (cx - x[i]) * 0.002f; fy[i] += (cy - y[i]) * 0.002f
                vx[i] = (vx[i] + fx[i]) * damping; vy[i] = (vy[i] + fy[i]) * damping
                val sp = sqrt(vx[i] * vx[i] + vy[i] * vy[i])
                if (sp > maxStep) { vx[i] *= maxStep / sp; vy[i] *= maxStep / sp }
                x[i] += vx[i]; y[i] += vy[i]
                moved = max(moved, sp)
            }
            if (moved < settleThreshold) break
        }

        List(n) { i -> nodes[i].copy(position = Offset(x[i], y[i])) }
    }

    /** Blocking variant for callers already on a background thread. */
    fun computeLayout(
        nodes: List<GraphNode>, edges: List<GraphEdge>, iterations: Int = 150,
        boundsWidth: Float = 1000f, boundsHeight: Float = 1000f
    ): List<GraphNode> = kotlinx.coroutines.runBlocking {
        computeLayoutAsync(nodes, edges, iterations, boundsWidth, boundsHeight)
    }
}
