package com.necrosed.noesis.data.repository

import androidx.room.withTransaction
import com.necrosed.noesis.analysis.ConceptTerms
import com.necrosed.noesis.analysis.PersistenceEngine
import com.necrosed.noesis.data.db.entity.ConceptEntryRelationEntity
import com.necrosed.noesis.data.db.entity.PersistenceLevel
import com.necrosed.noesis.data.db.dao.ConceptDao
import com.necrosed.noesis.data.db.dao.EntryDao
import com.necrosed.noesis.data.db.entity.ConceptEntity
import com.necrosed.noesis.data.model.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// ═══════════════════════════════════════════════════════════════
// CONCEPT REPOSITORY
//
// Reads, aggregates, and exposes concept data to the ViewModel.
// Concept writes are handled inside EntryRepository's analysis
// pipeline — concepts are always derived from entries, never
// created directly by the user.
// ═══════════════════════════════════════════════════════════════

class ConceptRepository(
    private val conceptDao: ConceptDao,
    private val entryDao: EntryDao,
    private val db: androidx.room.RoomDatabase? = null
) {
    private val persistEngine = PersistenceEngine()

    // ─── OBSERVE ────────────────────────────────────────────────

    fun observeAllRanked(): Flow<List<Concept>> =
        conceptDao.observeAllRanked().map { entities ->
            entities.map { it.toDomain() }
        }

    fun observeSignificant(): Flow<List<Concept>> =
        conceptDao.observeAllRanked().map { entities ->
            entities
                .filter { it.persistenceLevel != "NONE" }
                .map { it.toDomain() }
        }

    // ─── SINGLE CONCEPT ─────────────────────────────────────────

    suspend fun getConcept(conceptNumber: Int): Concept? {
        val entity = conceptDao.getByNumber(conceptNumber) ?: return null
        val related = getRelatedConcepts(conceptNumber)
        return entity.toDomain(related)
    }

    private suspend fun getRelatedConcepts(conceptNumber: Int): List<RelatedConcept> {
        val related = conceptDao.getRelatedConcepts(conceptNumber)
        val selfRelations = conceptDao.getRelationsForConcept(conceptNumber)
        val selfCount = selfRelations.size

        return related.map { relatedEntity ->
            val relatedRelations = conceptDao.getRelationsForConcept(relatedEntity.conceptNumber)
            val shared = conceptDao.getCoOccurrenceCount(conceptNumber, relatedEntity.conceptNumber)
            val strength = persistEngine.coOccurrenceStrength(
                sharedEntries = shared,
                totalA        = selfCount,
                totalB        = relatedRelations.size
            )
            RelatedConcept(
                conceptNumber       = relatedEntity.conceptNumber,
                label               = relatedEntity.label,
                coOccurrenceStrength = strength
            )
        }.filter { it.coOccurrenceStrength > 0f }
            .sortedByDescending { it.coOccurrenceStrength }
            .take(6)
    }

    // ─── ENTRIES FOR CONCEPT ────────────────────────────────────

    suspend fun getEntriesForConcept(conceptNumber: Int): List<Entry> {
        val entities = entryDao.getEntriesForConcept(conceptNumber)
        val relations = conceptDao.getRelationsForConcept(conceptNumber)
            .associateBy { it.entryNumber }

        return entities.map { entity ->
            val rel = relations[entity.entryNumber]
            Entry(
                entryNumber    = entity.entryNumber,
                displayId      = "N-${entity.entryNumber.toString().padStart(4, '0')}",
                content        = entity.content,
                status         = entity.status,
                language       = entity.language,
                isUnresolved   = entity.isUnresolved,
                createdAt      = entity.createdAt,
                lastModifiedAt = entity.lastModifiedAt,
                revisionCount  = 0,
                conceptLinks   = listOf(
                    ConceptLink(
                        conceptNumber = conceptNumber,
                        label         = "",
                        confidence    = rel?.confidence ?: 0f,
                        matchedTerms  = rel?.matchedTerms?.split("|") ?: emptyList()
                    )
                )
            )
        }
    }

    // ─── USER EDITS ─────────────────────────────────────────────
    // Names and aliases the user adds also feed the matching engine (stem / surface forms),
    // so future entries are linked automatically; existing entries are linked right away.

    private suspend fun <T> tx(block: suspend () -> T): T =
        if (db != null) db.withTransaction { block() } else block()

    private fun parts(s: String) = s.split("|").map { it.trim() }.filter { it.isNotBlank() }

    suspend fun createManual(label: String, description: String = ""): Int? = tx {
        val clean = ConceptTerms.clean(label)
        if (clean.length < 2 || conceptDao.countByLabel(clean) > 0) return@tx null
        val term = ConceptTerms.termFor(clean) ?: return@tx null
        val now = System.currentTimeMillis()
        val number = entryDao.nextConceptNumber()
        conceptDao.insertConcept(ConceptEntity(
            conceptNumber = number, label = clean, stem = term.stem, surfaceForms = term.form,
            language = "en", persistenceLevel = PersistenceLevel.NONE, observationCount = 0,
            firstObserved = now, lastObserved = now, confidence = 100,
            description = description.trim(), isManual = true
        ))
        relinkByText(number)
        number
    }

    suspend fun rename(n: Int, label: String): Boolean {
        val clean = ConceptTerms.clean(label)
        if (clean.length < 2) return false
        conceptDao.updateLabel(n, clean)
        return true
    }

    suspend fun setDescription(n: Int, text: String) = conceptDao.updateDescription(n, text.trim())

    suspend fun addAlias(n: Int, alias: String): Boolean = tx {
        val e = conceptDao.getByNumber(n) ?: return@tx false
        val term = ConceptTerms.termFor(alias, e.language) ?: return@tx false
        val aliases = (parts(e.aliases) + ConceptTerms.clean(alias)).distinctBy { it.lowercase() }
        val stems = (parts(e.stem) + term.stem).distinct()
        val forms = (parts(e.surfaceForms) + term.form).distinct()
        conceptDao.updateMatching(n, stems.joinToString("|"), forms.joinToString("|"), aliases.joinToString("|"))
        relinkByText(n)
        true
    }

    suspend fun removeAlias(n: Int, alias: String) = tx {
        val e = conceptDao.getByNumber(n) ?: return@tx
        val term = ConceptTerms.termFor(alias, e.language)
        val aliases = parts(e.aliases).filterNot { it.equals(alias, true) }
        val stems = parts(e.stem).filterNot { it == term?.stem && it != ConceptTerms.termFor(e.label, e.language)?.stem }
        val forms = parts(e.surfaceForms).filterNot { it == term?.form }
        conceptDao.updateMatching(n, stems.joinToString("|").ifBlank { e.stem }, forms.joinToString("|"), aliases.joinToString("|"))
    }

    /** Folds [from] into [into]: its links, name and matching terms move over, then it is deleted. */
    suspend fun merge(from: Int, into: Int): Boolean = tx {
        if (from == into) return@tx false
        val a = conceptDao.getByNumber(into) ?: return@tx false
        val b = conceptDao.getByNumber(from) ?: return@tx false
        val stems = (parts(a.stem) + parts(b.stem)).distinct()
        val forms = (parts(a.surfaceForms) + parts(b.surfaceForms) + b.label.lowercase()).distinct()
        val aliases = (parts(a.aliases) + parts(b.aliases) + b.label).distinctBy { it.lowercase() }.filterNot { it.equals(a.label, true) }
        conceptDao.updateMatching(into, stems.joinToString("|"), forms.joinToString("|"), aliases.joinToString("|"))
        conceptDao.moveRelations(from, into)
        conceptDao.deleteRelationsForConcept(from)
        conceptDao.deleteConcept(from)
        recalc(into)
        true
    }

    suspend fun deleteConcept(n: Int) = tx {
        conceptDao.deleteRelationsForConcept(n)
        conceptDao.deleteConcept(n)
    }

    suspend fun linkEntry(n: Int, entryNumber: Int) = tx {
        val e = entryDao.getByNumber(entryNumber) ?: return@tx
        conceptDao.insertRelation(ConceptEntryRelationEntity(n, entryNumber, 1.0f, "manual", e.createdAt))
        recalc(n)
    }

    suspend fun unlinkEntry(n: Int, entryNumber: Int) = tx {
        conceptDao.deleteRelation(n, entryNumber)
        recalc(n)
    }

    /** Links existing entries that mention the concept's name or any alias as a whole word. */
    suspend fun relinkByText(n: Int) {
        val c = conceptDao.getByNumber(n) ?: return
        val terms = (listOf(c.label) + parts(c.aliases)).map { it.lowercase() }.distinct()
        val already = conceptDao.getRelationsForConcept(n).map { it.entryNumber }.toMutableSet()
        for (t in terms) {
            val pattern = "%" + t.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
            for (e in entryDao.findByContentLike(pattern)) {
                if (e.entryNumber in already || !ConceptTerms.appearsIn(t, e.content)) continue
                conceptDao.insertRelation(ConceptEntryRelationEntity(n, e.entryNumber, 0.6f, t, e.createdAt))
                already.add(e.entryNumber)
            }
        }
        recalc(n)
    }

    private suspend fun recalc(n: Int) {
        val concept = conceptDao.getByNumber(n) ?: return
        val times = conceptDao.getObservationTimes(n)
        val since14d = System.currentTimeMillis() - 14L * 24 * 60 * 60 * 1000L
        val a = persistEngine.assess(concept, times, times.count { it >= since14d })
        conceptDao.updatePersistence(
            conceptNumber = n, level = a.level, count = a.observationCount,
            lastObserved = times.maxOrNull() ?: concept.lastObserved, spanDays = a.spanDays,
            recent14d = a.recentCount14d, confidence = a.confidence
        )
        if (times.isNotEmpty()) {
            // keep first_observed honest after merges / links
            val first = times.minOrNull()!!
            if (first != concept.firstObserved) conceptDao.updateConcept(conceptDao.getByNumber(n)!!.copy(firstObserved = first))
        }
    }

    /** Mentions per calendar month for the last [months] months, oldest first. */
    suspend fun frequencyByMonth(n: Int, months: Int = 12): List<Int> {
        val cal = java.util.Calendar.getInstance()
        val nowKey = cal.get(java.util.Calendar.YEAR) * 12 + cal.get(java.util.Calendar.MONTH)
        val counts = IntArray(months)
        for (t in conceptDao.getObservationTimes(n)) {
            cal.timeInMillis = t
            val idx = months - 1 - (nowKey - (cal.get(java.util.Calendar.YEAR) * 12 + cal.get(java.util.Calendar.MONTH)))
            if (idx in 0 until months) counts[idx]++
        }
        return counts.toList()
    }

    /**
     * 0–100 "how much does this idea matter to you": frequency (log scale), how recently it appeared,
     * persistence level and how long it has been around. A heuristic for sorting, not a measurement.
     */
    fun importanceOf(e: ConceptEntity, now: Long = System.currentTimeMillis()): Int {
        val freq = minOf(1.0, kotlin.math.ln(1.0 + e.observationCount) / kotlin.math.ln(31.0))
        val days = (now - e.lastObserved).coerceAtLeast(0) / 86_400_000.0
        val recency = kotlin.math.exp(-days / 30.0)
        val pers = when (e.persistenceLevel) { "DEEPLY_PERSISTENT" -> 1.0; "PERSISTENT" -> 0.75; "RECURRING" -> 0.4; else -> 0.0 }
        val span = minOf(1.0, e.spanDays / 180.0)
        return (40 * freq + 25 * recency + 20 * pers + 15 * span).let { kotlin.math.round(it).toInt() }
    }

    // ─── GRAPH ──────────────────────────────────────────────────

    data class GraphData(val concepts: List<Concept>, val edges: List<com.necrosed.noesis.data.db.dao.CoEdge>)

    /** The most important concepts (capped so the graph stays fast) and how often each pair shares entries. */
    suspend fun graphData(maxNodes: Int = 120): GraphData {
        val top = conceptDao.getAll().map { it to importanceOf(it) }
            .sortedByDescending { it.second }.take(maxNodes).map { it.first }
        if (top.isEmpty()) return GraphData(emptyList(), emptyList())
        val ids = top.map { it.conceptNumber }
        val edges = conceptDao.getCoOccurrences(ids)      // ids ≤ 120, used twice → well under SQLite's 999-variable limit
        return GraphData(top.map { it.toDomain() }, edges)
    }

    // ─── STATS ──────────────────────────────────────────────────

    suspend fun getStats(window: AnalysisWindow): ArchiveStats {
        val active      = entryDao.getActiveCount()
        val unresolved  = entryDao.getUnresolvedCount()
        val persistent  = conceptDao.getPersistentCount()
        val totalConcepts = conceptDao.getCount()
        val oldest      = entryDao.getOldestActive()?.createdAt
        return ArchiveStats(active, unresolved, persistent, totalConcepts, oldest, window)
    }

    suspend fun getWidgetStats(): Triple<Int, Int, Int> {
        val active     = entryDao.getActiveCount()
        val persistent = conceptDao.getWidgetPersistentCount()
        val unresolved = entryDao.getUnresolvedCount()
        return Triple(active, persistent, unresolved)
    }

    // ─── ENTITY → DOMAIN ────────────────────────────────────────

    private fun ConceptEntity.toDomain(
        related: List<RelatedConcept> = emptyList()
    ) = Concept(
        conceptNumber  = conceptNumber,
        displayId      = "C-${conceptNumber.toString().padStart(4, '0')}",
        label          = label,
        stem           = stem,
        surfaceForms   = surfaceForms.split("|").filter { it.isNotBlank() },
        language       = language,
        persistenceLevel = PLevel.from(persistenceLevel),
        observationCount = observationCount,
        firstObserved  = firstObserved,
        lastObserved   = lastObserved,
        spanDays       = spanDays,
        recentCount14d = recentCount14d,
        confidence     = confidence,
        relatedConcepts = related,
        description    = description,
        aliases        = aliases.split("|").filter { it.isNotBlank() },
        isManual       = isManual,
        importance     = importanceOf(this)
    )
}
