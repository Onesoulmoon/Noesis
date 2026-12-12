package com.necrosed.noesis.search

import androidx.sqlite.db.SimpleSQLiteQuery
import com.necrosed.noesis.data.db.entity.EntryType
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

enum class SortOrder(val label: String) { NEWEST("NEWEST"), OLDEST("OLDEST"), MODIFIED("MODIFIED"), RELEVANCE("RELEVANCE") }

/** A fully-parsed search: free-text terms plus structured filters. */
data class SearchSpec(
    val terms: List<String> = emptyList(),
    val tags: Set<String> = emptySet(),
    val types: Set<String> = emptySet(),
    val concepts: List<String> = emptyList(),
    val afterMs: Long? = null,
    val beforeMs: Long? = null,
    val pinnedOnly: Boolean = false,
    val openOnly: Boolean = false,
    val archived: Boolean = false,
    val sort: SortOrder = SortOrder.NEWEST
)

/** Filters chosen with the chips (combined with anything typed as operators). */
data class StreamFilters(
    val types: Set<String> = emptySet(),
    val tags: Set<String> = emptySet(),
    val pinnedOnly: Boolean = false,
    val openOnly: Boolean = false,
    val archived: Boolean = false,
    val afterDays: Int? = null,
    val sort: SortOrder = SortOrder.NEWEST
) {
    val activeCount: Int get() = (if (types.isNotEmpty()) 1 else 0) + tags.size + (if (pinnedOnly) 1 else 0) +
        (if (openOnly) 1 else 0) + (if (archived) 1 else 0) + (if (afterDays != null) 1 else 0) + (if (sort != SortOrder.NEWEST) 1 else 0)
}

/**
 * Operators (all optional, combine freely):
 *   tag:philosophy   type:question   concept:consciousness
 *   before:2026-01-01   after:2026-01-01   after:7d   after:today
 *   is:pinned   is:open   is:archived
 *   "exact phrase"   plain words (all must match)
 */
object SearchParser {
    private val token = Regex("\"([^\"]+)\"|(\\S+)")
    private val op = Regex("^(tag|type|before|after|concept|is):(.+)$", RegexOption.IGNORE_CASE)

    fun parse(text: String): SearchSpec {
        var spec = SearchSpec()
        val terms = mutableListOf<String>()
        for (m in token.findAll(text)) {
            val phrase = m.groups[1]?.value
            if (phrase != null) { terms.add(phrase); continue }
            val raw = m.groups[2]!!.value
            val o = op.find(raw)
            if (o == null) { terms.add(raw); continue }
            val key = o.groupValues[1].lowercase(Locale.US)
            val value = o.groupValues[2].trim('"')
            spec = when (key) {
                "tag" -> spec.copy(tags = spec.tags + value.removePrefix("#").lowercase(Locale.US))
                "type" -> EntryType.all.firstOrNull { it.startsWith(value.uppercase(Locale.US)) }?.let { spec.copy(types = spec.types + it) } ?: spec
                "concept" -> spec.copy(concepts = spec.concepts + value)
                "before" -> parseDate(value)?.let { spec.copy(beforeMs = it) } ?: spec
                "after" -> parseDate(value)?.let { spec.copy(afterMs = it) } ?: spec
                "is" -> when (value.lowercase(Locale.US)) {
                    "pinned" -> spec.copy(pinnedOnly = true)
                    "open", "unresolved" -> spec.copy(openOnly = true)
                    "archived" -> spec.copy(archived = true)
                    else -> spec
                }
                else -> spec
            }
        }
        return spec.copy(terms = terms.filter { it.isNotBlank() })
    }

    /** yyyy-MM-dd, today, yesterday, or Nd (N days ago). Local midnight. */
    fun parseDate(v: String): Long? {
        val s = v.lowercase(Locale.US)
        val cal = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        return when {
            s == "today" -> cal.timeInMillis
            s == "yesterday" -> cal.apply { add(Calendar.DAY_OF_YEAR, -1) }.timeInMillis
            Regex("^\\d{1,4}d$").matches(s) -> cal.apply { add(Calendar.DAY_OF_YEAR, -s.dropLast(1).toInt()) }.timeInMillis
            else -> try { SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }.parse(s)?.time } catch (_: Exception) { null }
        }
    }

    /** Typed operators + chip filters → one spec. Chips narrow further (AND). */
    fun merge(text: String, f: StreamFilters): SearchSpec {
        val t = parse(text)
        val chipAfter = f.afterDays?.let { parseDate("${it}d") }
        return t.copy(
            tags = t.tags + f.tags,
            types = if (t.types.isNotEmpty() && f.types.isNotEmpty()) t.types intersect f.types else t.types + f.types,
            pinnedOnly = t.pinnedOnly || f.pinnedOnly,
            openOnly = t.openOnly || f.openOnly,
            archived = t.archived || f.archived,
            afterMs = listOfNotNull(t.afterMs, chipAfter).maxOrNull(),
            sort = f.sort
        )
    }
}

object SearchSql {
    private fun like(s: String) = "%" + s.lowercase(Locale.US).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

    fun build(spec: SearchSpec, limit: Int): SimpleSQLiteQuery {
        val where = StringBuilder("e.status = ?")
        val args = mutableListOf<Any>(if (spec.archived) "ARCHIVED" else "ACTIVE")

        for (t in spec.terms) { where.append(" AND LOWER(e.content) LIKE ? ESCAPE '\\'"); args.add(like(t)) }
        for (tag in spec.tags) {
            where.append(" AND EXISTS (SELECT 1 FROM entry_tags t WHERE t.entry_number = e.entry_number AND t.tag = ?)"); args.add(tag)
        }
        if (spec.types.isNotEmpty()) {
            where.append(" AND e.entry_type IN (${spec.types.joinToString(",") { "?" }})"); args.addAll(spec.types)
        }
        for (c in spec.concepts) {
            where.append(" AND EXISTS (SELECT 1 FROM concept_entry_relations r JOIN concepts c ON c.concept_number = r.concept_number " +
                "WHERE r.entry_number = e.entry_number AND (LOWER(c.label) LIKE ? ESCAPE '\\' OR LOWER(c.surface_forms) LIKE ? ESCAPE '\\'))")
            args.add(like(c)); args.add(like(c))
        }
        spec.afterMs?.let { where.append(" AND e.created_at >= ?"); args.add(it) }
        spec.beforeMs?.let { where.append(" AND e.created_at < ?"); args.add(it) }
        if (spec.pinnedOnly) where.append(" AND e.is_pinned = 1")
        if (spec.openOnly) where.append(" AND e.is_unresolved = 1")

        val order = when {
            spec.sort == SortOrder.OLDEST -> "e.created_at ASC"
            spec.sort == SortOrder.MODIFIED -> "e.last_modified_at DESC"
            spec.sort == SortOrder.RELEVANCE && spec.terms.isNotEmpty() -> {
                // occurrences of each term in the text, most first
                val parts = spec.terms.joinToString(" + ") { "((LENGTH(e.content) - LENGTH(REPLACE(LOWER(e.content), ?, ''))) / LENGTH(?))" }
                spec.terms.forEach { args.add(it.lowercase(Locale.US)); args.add(it.lowercase(Locale.US)) }
                "($parts) DESC, e.created_at DESC"
            }
            else -> "e.is_pinned DESC, e.created_at DESC"
        }
        args.add(limit)
        return SimpleSQLiteQuery("SELECT e.* FROM entries e WHERE $where ORDER BY $order LIMIT ?", args.toTypedArray())
    }
}
