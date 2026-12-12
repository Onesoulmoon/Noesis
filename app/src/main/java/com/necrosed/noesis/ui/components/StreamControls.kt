package com.necrosed.noesis.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import com.necrosed.noesis.data.db.dao.TagCount
import com.necrosed.noesis.data.db.entity.EntryType
import com.necrosed.noesis.data.model.Entry
import com.necrosed.noesis.search.SortOrder
import com.necrosed.noesis.search.StreamFilters
import com.necrosed.noesis.ui.theme.*

// ═══════════════════════════════════════════════════════════════
// Search, filters, multi-select and swipe rows for the Stream
// ═══════════════════════════════════════════════════════════════

@Composable
private fun Chip(text: String, on: Boolean, onClick: () -> Unit) {
    Text(
        text = text,
        style = NoesisMicro.copy(color = if (on) NoesisViolet else NoesisGrayDim),
        modifier = Modifier
            .border(0.5.dp, if (on) NoesisViolet else NoesisGhostText)
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 5.dp)
    )
}

/** Search box + operator hint + history (shown while focused with an empty box). */
@Composable
fun StreamSearchField(
    query: String, onQuery: (String) -> Unit,
    history: List<String>, onClearHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().border(0.5.dp, if (focused) NoesisViolet else NoesisGhostText).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicTextField(
                value = query, onValueChange = onQuery, singleLine = true,
                textStyle = NoesisInput, cursorBrush = SolidColor(NoesisViolet),
                modifier = Modifier.weight(1f).onFocusChanged { focused = it.isFocused },
                decorationBox = { inner ->
                    if (query.isEmpty()) Text("search · tag:  type:  concept:  before:  after:  is:pinned", style = NoesisInput.copy(color = NoesisGhostText))
                    inner()
                }
            )
            if (query.isNotEmpty()) Text("✕", style = NoesisMicro.copy(color = NoesisGrayDim),
                modifier = Modifier.clickable { onQuery("") }.padding(start = 12.dp))
        }
        if (focused && query.isEmpty() && history.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().background(NoesisPanel).border(0.5.dp, NoesisGhostText).padding(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("RECENT SEARCHES", style = NoesisMicro.copy(color = NoesisVioletDim))
                    Text("CLEAR", style = NoesisMicro.copy(color = NoesisGrayDim), modifier = Modifier.clickable { onClearHistory() })
                }
                history.forEach { h ->
                    Text(h, style = NoesisInput.copy(color = NoesisIvory), maxLines = 1,
                        modifier = Modifier.fillMaxWidth().clickable { onQuery(h) }.padding(vertical = 6.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StreamFilterPanel(
    filters: StreamFilters, onChange: (StreamFilters) -> Unit,
    topTags: List<TagCount>, modifier: Modifier = Modifier
) {
    var open by remember { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(
                (if (open) "▾ FILTERS" else "▸ FILTERS") + if (filters.activeCount > 0) " (${filters.activeCount})" else "",
                style = NoesisMicro.copy(color = if (filters.activeCount > 0) NoesisViolet else NoesisGrayDim),
                modifier = Modifier.clickable { open = !open }.padding(vertical = 4.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (filters.activeCount > 0) Text("RESET", style = NoesisMicro.copy(color = NoesisGrayDim),
                    modifier = Modifier.clickable { onChange(StreamFilters()) })
                Text("SORT: ${filters.sort.label}", style = NoesisMicro.copy(color = NoesisVioletDim),
                    modifier = Modifier.clickable {
                        val all = SortOrder.values()
                        onChange(filters.copy(sort = all[(filters.sort.ordinal + 1) % all.size]))
                    }.padding(vertical = 4.dp))
            }
        }
        if (open) {
            Text("TYPE", style = NoesisMicro.copy(color = NoesisGhostText))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                EntryType.all.forEach { t ->
                    Chip(t, t in filters.types) { onChange(filters.copy(types = if (t in filters.types) filters.types - t else filters.types + t)) }
                }
            }
            Text("SHOW", style = NoesisMicro.copy(color = NoesisGhostText))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip("PINNED", filters.pinnedOnly) { onChange(filters.copy(pinnedOnly = !filters.pinnedOnly)) }
                Chip("OPEN", filters.openOnly) { onChange(filters.copy(openOnly = !filters.openOnly)) }
                Chip("ARCHIVED", filters.archived) { onChange(filters.copy(archived = !filters.archived)) }
                listOf(null to "ANY TIME", 1 to "TODAY", 7 to "7 DAYS", 30 to "30 DAYS").forEach { (d, label) ->
                    Chip(label, filters.afterDays == d) { onChange(filters.copy(afterDays = d)) }
                }
            }
            if (topTags.isNotEmpty()) {
                Text("TAGS", style = NoesisMicro.copy(color = NoesisGhostText))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    topTags.forEach { t ->
                        Chip("#${t.tag} ${t.n}", t.tag in filters.tags) {
                            onChange(filters.copy(tags = if (t.tag in filters.tags) filters.tags - t.tag else filters.tags + t.tag))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun RecentEntriesStrip(entries: List<Entry>, onOpen: (Int) -> Unit, modifier: Modifier = Modifier) {
    if (entries.isEmpty()) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("RECENTLY OPENED", style = NoesisMicro.copy(color = NoesisGhostText))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            entries.forEach { e ->
                Text(
                    e.displayId + "  " + e.content.lineSequence().first().take(22),
                    style = NoesisMicro.copy(color = NoesisIvory), maxLines = 1,
                    modifier = Modifier.border(0.5.dp, NoesisGhostText).clickable { onOpen(e.entryNumber) }.padding(horizontal = 8.dp, vertical = 5.dp)
                )
            }
        }
    }
}

@Composable
fun SelectionBar(
    count: Int, archivedView: Boolean,
    onSelectAll: () -> Unit, onCancel: () -> Unit,
    onPin: () -> Unit, onUnpin: () -> Unit,
    onArchiveOrRestore: () -> Unit, onSetType: (String) -> Unit, onPurge: () -> Unit
) {
    var typeOpen by remember { mutableStateOf(false) }
    var confirmPurge by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(NoesisPanelHigh).padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("$count SELECTED", style = NoesisMicro.copy(color = NoesisViolet))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("ALL", style = NoesisMicro.copy(color = NoesisGrayDim), modifier = Modifier.clickable { onSelectAll() })
                Text("CANCEL", style = NoesisMicro.copy(color = NoesisGrayDim), modifier = Modifier.clickable { onCancel() })
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("PIN", false, onPin); Chip("UNPIN", false, onUnpin)
            Chip(if (archivedView) "RESTORE" else "ARCHIVE", false, onArchiveOrRestore)
            Chip("TYPE ▾", typeOpen) { typeOpen = !typeOpen }
            Text(if (confirmPurge) "TAP AGAIN: DELETE FOREVER" else "DELETE", style = NoesisMicro.copy(color = NoesisWarning),
                modifier = Modifier.border(0.5.dp, NoesisWarning).clickable { if (confirmPurge) { onPurge(); confirmPurge = false } else confirmPurge = true }
                    .padding(horizontal = 8.dp, vertical = 5.dp))
        }
        if (typeOpen) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            EntryType.all.forEach { t -> Chip(t, false) { onSetType(t); typeOpen = false } }
        }
    }
}

/** Entry row with swipe actions: → pin / unpin, ← archive (or restore when viewing archived). */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun SwipeEntryRow(
    entry: Entry, archivedView: Boolean, selectionMode: Boolean, selected: Boolean,
    onClick: () -> Unit, onLongClick: () -> Unit,
    onPinToggle: () -> Unit, onArchiveOrRestore: () -> Unit
) {
    val state = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
        when (v) {
            SwipeToDismissBoxValue.StartToEnd -> { onPinToggle(); false }       // snap back after pinning
            SwipeToDismissBoxValue.EndToStart -> { onArchiveOrRestore(); true } // row leaves the list
            else -> false
        }
    })
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = !selectionMode,
        enableDismissFromEndToStart = !selectionMode,
        backgroundContent = {
            val dir = state.dismissDirection
            Row(
                Modifier.fillMaxSize().background(NoesisPanelHigh).padding(horizontal = 16.dp),
                horizontalArrangement = if (dir == SwipeToDismissBoxValue.StartToEnd) Arrangement.Start else Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (dir == SwipeToDismissBoxValue.StartToEnd) (if (entry.isPinned) "◇ UNPIN" else "◆ PIN")
                    else (if (archivedView) "↺ RESTORE" else "▣ ARCHIVE"),
                    style = NoesisMicro.copy(color = NoesisViolet)
                )
            }
        }
    ) {
        EntryCard(entry = entry, onClick = onClick, onLongClick = onLongClick, selected = selected)
    }
}
