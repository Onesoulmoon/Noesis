package com.necrosed.noesis.pkm.graph

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import com.necrosed.noesis.ui.components.GraphEdge
import com.necrosed.noesis.ui.components.GraphNode
import com.necrosed.noesis.ui.theme.*
import kotlin.math.max
import kotlin.math.min

/** Draws the graph straight to a bitmap (not a screenshot): same data, current theme colours, fixed size. */
object GraphExporter {

    suspend fun render(nodes: List<GraphNode>, edges: List<GraphEdge>, seed: Int, size: Int = 2000): Bitmap {
        val laid = ForceDirectedLayout().computeLayoutAsync(nodes.map { it.copy(position = Offset.Zero) }, edges, iterations = 260, seed = seed)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(NoesisVoid.toArgb())
        if (laid.isEmpty()) return bmp

        val minX = laid.minOf { it.position.x }; val maxX = laid.maxOf { it.position.x }
        val minY = laid.minOf { it.position.y }; val maxY = laid.maxOf { it.position.y }
        val margin = size * 0.08f
        val s = min((size - 2 * margin) / max(maxX - minX, 1f), (size - 2 * margin) / max(maxY - minY, 1f))
        fun px(p: Offset) = Offset(size / 2f + (p.x - (minX + maxX) / 2f) * s, size / 2f + (p.y - (minY + maxY) / 2f) * s)
        val byId = laid.associateBy { it.id }

        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        for (e in edges) {
            val a = byId[e.fromId] ?: continue; val b = byId[e.toId] ?: continue
            val pa = px(a.position); val pb = px(b.position)
            line.color = NoesisGrayDim.toArgb(); line.alpha = (50 + 150 * e.strength).toInt(); line.strokeWidth = 2f + 7f * e.strength
            c.drawLine(pa.x, pa.y, pb.x, pb.y, line)
        }
        val levelColors = listOf(NoesisGrayDim, NoesisVioletDim, NoesisViolet, NoesisBone).map { it.toArgb() }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = NoesisIvory.toArgb(); textSize = size * 0.014f; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT }
        for (n in laid) {
            val p = px(n.position); val r = size * (0.006f + 0.016f * n.weight)
            dot.color = levelColors[n.level.coerceIn(0, 3)]
            c.drawCircle(p.x, p.y, r, dot)
            if (n.weight >= 0.25f || laid.size <= 40) c.drawText(n.label, p.x, p.y + r + text.textSize * 1.1f, text)
        }
        val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = NoesisGrayDim.toArgb(); textSize = size * 0.012f }
        c.drawText("NOESIS · ${nodes.size} concepts · ${edges.size} links", margin, size - margin / 2, mark)
        return bmp
    }
}
