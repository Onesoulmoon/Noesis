package com.necrosed.noesis.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.necrosed.noesis.data.db.NoesisDatabase
import com.necrosed.noesis.data.db.dao.DayCount
import com.necrosed.noesis.data.db.dao.LabelCount
import com.necrosed.noesis.data.model.Entry
import com.necrosed.noesis.ui.components.*
import com.necrosed.noesis.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private fun dayStart(offsetDays: Int): Long = Calendar.getInstance().apply {
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    add(Calendar.DAY_OF_YEAR, offsetDays)
}.timeInMillis

@Composable
private fun Box2(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).background(NoesisPanel).border(0.5.dp, BorderLight).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) { Text(title, style = NoesisMicro.copy(color = NoesisVioletDim)); content() }
}

@Composable
private fun Action(text: String, onClick: () -> Unit) = Text(text, style = NoesisMicro.copy(color = NoesisViolet),
    modifier = Modifier.border(0.5.dp, NoesisViolet).clickable { onClick() }.padding(horizontal = 10.dp, vertical = 6.dp))

/** Daily review, random thought, resurfacing and activity statistics. Everything is computed on-device from your own entries. */
@Composable
fun ReviewScreen(onOpenEntry: (Int) -> Unit) {
    val context = LocalContext.current
    val db = remember { NoesisDatabase.getInstance(context) }
    val dao = remember { db.entryDao() }

    var offset by remember { mutableIntStateOf(0) }          // 0 = today, −1 = yesterday …
    var dayEntries by remember { mutableStateOf(listOf<Entry>()) }
    var dayConcepts by remember { mutableStateOf(listOf<LabelCount>()) }
    var random by remember { mutableStateOf<Entry?>(null) }
    var resurfaced by remember { mutableStateOf(listOf<Entry>()) }
    var resurfaceTick by remember { mutableIntStateOf(0) }
    var activity by remember { mutableStateOf(listOf<DayCount>()) }
    var types by remember { mutableStateOf(listOf<LabelCount>()) }
    var words by remember { mutableLongStateOf(0L) }
    var total by remember { mutableIntStateOf(0) }

    fun toEntry(e: com.necrosed.noesis.data.db.entity.EntryEntity) = Entry(
        entryNumber = e.entryNumber, displayId = "N-" + e.entryNumber.toString().padStart(4, '0'), content = e.content, status = e.status,
        language = e.language, isUnresolved = e.isUnresolved, createdAt = e.createdAt, lastModifiedAt = e.lastModifiedAt,
        revisionCount = 0, conceptLinks = emptyList(), entryType = e.entryType, isPinned = e.isPinned)

    LaunchedEffect(offset) {
        withContext(Dispatchers.IO) {
            val s = dayStart(offset); val e = dayStart(offset + 1)
            dayEntries = dao.getBetween(s, e).map(::toEntry)
            dayConcepts = dao.conceptsForRange(s, e)
        }
    }
    LaunchedEffect(resurfaceTick) {
        withContext(Dispatchers.IO) {
            random = dao.randomActive()?.let(::toEntry)
            resurfaced = dao.resurface(since = dayStart(-14), olderThan = dayStart(-30), limit = 3).map(::toEntry)
        }
    }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            activity = dao.activityByDay(dayStart(-(17 * 7 - 1)))
            types = dao.typeCounts(); words = dao.totalWords()
            total = types.sumOf { it.n }
        }
    }

    val fmt = remember { SimpleDateFormat("EEE d MMM yyyy", Locale.getDefault()) }

    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp), contentPadding = PaddingValues(vertical = 8.dp)) {

        // ── DAILY REVIEW ──
        item {
            Box2("DAILY REVIEW") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("◀", style = NoesisEntryBody.copy(color = NoesisViolet), modifier = Modifier.clickable { offset-- }.padding(8.dp))
                    Text(if (offset == 0) "TODAY" else fmt.format(Date(dayStart(offset))).uppercase(), style = NoesisSectionHeader.copy(color = NoesisBone))
                    Text("▶", style = NoesisEntryBody.copy(color = if (offset < 0) NoesisViolet else NoesisGhostText),
                        modifier = Modifier.clickable(enabled = offset < 0) { offset++ }.padding(8.dp))
                }
                if (dayEntries.isEmpty()) Text("Nothing captured this day.", style = NoesisMicro.copy(color = NoesisGhostText))
                else {
                    val w = dayEntries.sumOf { it.content.trim().split(Regex("\\s+")).size }
                    val byType = dayEntries.groupingBy { it.entryType }.eachCount().entries.sortedByDescending { it.value }
                    val open = dayEntries.filter { it.isUnresolved }
                    Text("${dayEntries.size} ${if (dayEntries.size == 1) "entry" else "entries"} · $w words", style = NoesisMeta.copy(color = NoesisIvory))
                    Text(byType.joinToString("  ·  ") { "${it.value} ${it.key.lowercase()}" }, style = NoesisMicro.copy(color = NoesisGray))
                    if (dayConcepts.isNotEmpty()) Text("Concepts: " + dayConcepts.joinToString(", ") { "${it.label} (${it.n})" }, style = NoesisMicro.copy(color = NoesisVioletDim))
                    if (open.isNotEmpty()) Text("Still open: " + open.take(3).joinToString(" · ") { it.displayId }, style = NoesisMicro.copy(color = NoesisWarning))
                }
            }
        }
        items(dayEntries.size, key = { dayEntries[it].entryNumber }) { i ->
            val e = dayEntries[i]
            Box(Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) { EntryCard(entry = e, onClick = { onOpenEntry(e.entryNumber) }) }
        }

        // ── RESURFACE & RANDOM ──
        item {
            Box2("RESURFACE") {
                Text("Older thoughts about ideas you've been writing about lately.", style = NoesisMicro.copy(color = NoesisGhostText))
                if (resurfaced.isEmpty()) Text("Nothing to resurface yet — this needs entries older than 30 days that share concepts with recent ones.", style = NoesisMicro.copy(color = NoesisGrayDim))
                resurfaced.forEach { e -> EntryCard(entry = e, onClick = { onOpenEntry(e.entryNumber) }) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Action("SHUFFLE") { resurfaceTick++ }
                }
            }
        }
        item {
            Box2("RANDOM THOUGHT") {
                random?.let { e -> EntryCard(entry = e, onClick = { onOpenEntry(e.entryNumber) }) } ?: Text("Your archive is empty.", style = NoesisMicro.copy(color = NoesisGrayDim))
                Action("ANOTHER") { resurfaceTick++ }
            }
        }

        // ── STATISTICS ──
        item { Box2("ACTIVITY · LAST 17 WEEKS") { Heatmap(activity); StreakLine(activity) } }
        item {
            Box2("ARCHIVE STATISTICS") {
                Text("$total entries · $words words · ${if (total > 0) words / total else 0} words per entry", style = NoesisMeta.copy(color = NoesisIvory))
                val max = (types.maxOfOrNull { it.n } ?: 1).coerceAtLeast(1)
                types.forEach { t ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(t.label, style = NoesisMicro.copy(color = NoesisGray), modifier = Modifier.width(92.dp))
                        Box(Modifier.weight(1f).height(6.dp).background(BorderFaint)) { Box(Modifier.fillMaxHeight().fillMaxWidth(t.n / max.toFloat()).background(NoesisViolet)) }
                        Text("${t.n}", style = NoesisMicro.copy(color = NoesisIvory))
                    }
                }
                Text("ENTRIES PER WEEK", style = NoesisMicro.copy(color = NoesisGhostText))
                WeeklyBars(activity)
            }
        }
        item { Spacer(Modifier.height(80.dp)) }
    }
}

private fun countsByDay(activity: List<DayCount>) = activity.associate { it.day to it.n }
private val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

@Composable
private fun Heatmap(activity: List<DayCount>) {
    val counts = remember(activity) { countsByDay(activity) }
    val max = (counts.values.maxOrNull() ?: 1).coerceAtLeast(1)
    val accent = NoesisViolet; val faint = BorderFaint
    Canvas(Modifier.fillMaxWidth().height(110.dp)) {
        val weeks = 17; val gap = 3.dp.toPx()
        val cell = minOf((size.width - gap * (weeks - 1)) / weeks, (size.height - gap * 6) / 7)
        // column = week (oldest left), row = weekday; the last column ends today
        val today = Calendar.getInstance()
        val todayRow = (today.get(Calendar.DAY_OF_WEEK) + 5) % 7           // Monday = 0
        for (w in 0 until weeks) for (d in 0 until 7) {
            val back = (weeks - 1 - w) * 7 + (todayRow - d)
            if (back < 0) continue
            val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -back) }
            val n = counts[dayFmt.format(cal.time)] ?: 0
            drawRect(
                color = if (n == 0) faint else accent.copy(alpha = 0.25f + 0.75f * (n / max.toFloat())),
                topLeft = Offset(w * (cell + gap), d * (cell + gap)), size = Size(cell, cell)
            )
        }
    }
}

@Composable
private fun StreakLine(activity: List<DayCount>) {
    val counts = remember(activity) { countsByDay(activity) }
    var streak = 0
    val cal = Calendar.getInstance()
    if ((counts[dayFmt.format(cal.time)] ?: 0) == 0) cal.add(Calendar.DAY_OF_YEAR, -1)   // today not written yet doesn't break the streak
    while ((counts[dayFmt.format(cal.time)] ?: 0) > 0) { streak++; cal.add(Calendar.DAY_OF_YEAR, -1) }
    val best = counts.maxByOrNull { it.value }
    Text("Current streak: $streak day${if (streak == 1) "" else "s"}" + (best?.let { "  ·  busiest day: ${it.key} (${it.value})" } ?: ""),
        style = NoesisMicro.copy(color = NoesisGray))
}

@Composable
private fun WeeklyBars(activity: List<DayCount>) {
    val counts = remember(activity) { countsByDay(activity) }
    val weeks = remember(counts) {
        (11 downTo 0).map { w ->
            (0 until 7).sumOf { d ->
                val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -(w * 7 + d)) }
                counts[dayFmt.format(cal.time)] ?: 0
            }
        }
    }
    val max = (weeks.maxOrNull() ?: 1).coerceAtLeast(1)
    Row(Modifier.fillMaxWidth().height(54.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
        weeks.forEach { n -> Box(Modifier.weight(1f).height((46f * n / max).coerceAtLeast(2f).dp).background(if (n > 0) NoesisViolet else BorderFaint)) }
    }
}
