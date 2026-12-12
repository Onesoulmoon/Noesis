package com.necrosed.noesis.data.repository

import android.content.Context
import com.necrosed.noesis.ai.AiRole
import com.necrosed.noesis.ai.GemmaCompositionEngine
import com.necrosed.noesis.ai.OnDeviceModelManager
import com.necrosed.noesis.ai.toEntities
import com.necrosed.noesis.analysis.ConceptMatcher
import com.necrosed.noesis.analysis.PersistenceEngine
import com.necrosed.noesis.analysis.TextAnalyzer
import com.necrosed.noesis.analysis.TokenizedEntry
import com.necrosed.noesis.analysis.detectLanguage
import com.necrosed.noesis.data.db.dao.CompositionDao
import com.necrosed.noesis.data.db.dao.ConceptDao
import com.necrosed.noesis.data.db.dao.EntryDao
import com.necrosed.noesis.data.db.entity.*
import com.necrosed.noesis.data.model.*
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// ═══════════════════════════════════════════════════════════════
// ENTRY REPOSITORY
//
// The primary write path for user thoughts. Every capture:
//   1. Assigns a permanent sequential entry number
//   2. Writes the entry to the encrypted DB
//   3. Runs the NLP pipeline asynchronously
//   4. Updates or creates concept relations
//   5. Recalculates persistence levels
//
// The analysis runs AFTER the entry is committed — the user
// sees their thought archived immediately, analysis follows.
// ═══════════════════════════════════════════════════════════════

class EntryRepository(
    private val entryDao: EntryDao,
    private val conceptDao: ConceptDao,
    private val dbCompositionDao: CompositionDao,
    private val db: androidx.room.RoomDatabase? = null
) {
    private val textAnalyzer   = TextAnalyzer()
    private val conceptMatcher = ConceptMatcher()
    private val persistEngine  = PersistenceEngine()
    private var compositionEngine: GemmaCompositionEngine? = null
    private var modelManager: OnDeviceModelManager? = null

    fun configureComposition(context: Context) {
        if (compositionEngine == null) compositionEngine = GemmaCompositionEngine(context.applicationContext)
        // One shared manager (the engine already owns one) instead of a second instance
        if (modelManager == null) modelManager = compositionEngine!!.modelManager
    }

    /** Free the model from memory (idle / low-memory). Safe to call at any time. */
    fun releaseModel() { compositionEngine?.releaseIfIdle() }

    fun compositionManager(context: Context): OnDeviceModelManager {
        configureComposition(context)
        return modelManager!!
    }

    // ─── CAPTURE ────────────────────────────────────────────────

    suspend fun captureEntry(input: CaptureInput): Int {
        val trimmedContent = input.content.trim()
        val recentCutoff = System.currentTimeMillis() - 60_000L // 60s deduplication window
        val existing = entryDao.findRecentDuplicate(trimmedContent, recentCutoff)
        if (existing != null) {
            return existing.entryNumber
        }

        val entryNumber = entryDao.nextEntryNumber()
        val language    = if (input.language == "unknown")
                              detectLanguage(trimmedContent) else input.language
        val isUnresolved = textAnalyzer.isUnresolved(trimmedContent)

        val entity = EntryEntity(
            entryNumber    = entryNumber,
            content        = trimmedContent,
            language       = language,
            isUnresolved   = isUnresolved,
            createdAt      = System.currentTimeMillis(),
            lastModifiedAt = System.currentTimeMillis(),
            entryType      = resolveType(input.entryType, trimmedContent, isUnresolved)
        )
        entryDao.insertEntry(entity)
        saveTags(entryNumber, trimmedContent)

        // Capture is intentionally fast: raw thought is committed first.
        // NLP and COMPOSE are background work owned by the ViewModel.
        return entryNumber
    }

    /** Adds an entry from a backup or an imported file, keeping its original dates. Returns null if it already exists. */
    suspend fun importEntry(
        content: String, createdAt: Long, modifiedAt: Long, status: String, language: String?,
        unresolved: Boolean?, type: String?, pinned: Boolean, dedupeByTime: Boolean
    ): Int? {
        val text = content.trim()
        if (text.isBlank()) return null
        val exists = if (dedupeByTime) entryDao.countByContentAt(text, createdAt) > 0 else entryDao.countByContent(text) > 0
        if (exists) return null
        val number = entryDao.nextEntryNumber()
        val lang = language?.takeIf { it.isNotBlank() && it != "unknown" } ?: detectLanguage(text)
        val open = unresolved ?: textAnalyzer.isUnresolved(text)
        entryDao.insertEntry(EntryEntity(
            entryNumber = number, content = text, status = if (status == EntryStatus.ARCHIVED) EntryStatus.ARCHIVED else EntryStatus.ACTIVE,
            language = lang, isUnresolved = open, createdAt = createdAt, lastModifiedAt = modifiedAt,
            entryType = resolveType(type, text, open), isPinned = pinned
        ))
        saveTags(number, text)
        return number
    }

    /** The user's choice wins. Otherwise: a lone URL is research, an open question is a question. */
    private fun resolveType(chosen: String?, content: String, isUnresolved: Boolean): String {
        if (chosen != null) return EntryType.normalize(chosen)
        if (Regex("^https?://\\S+$").matches(content)) return EntryType.RESEARCH
        if (isUnresolved && content.trimEnd().endsWith("?")) return EntryType.QUESTION
        return EntryType.THOUGHT
    }

    private suspend fun saveTags(entryNumber: Int, content: String) {
        entryDao.deleteTags(entryNumber)
        val tags = com.necrosed.noesis.analysis.Tags.extract(content)
        if (tags.isNotEmpty()) entryDao.insertTags(tags.map { EntryTagEntity(entryNumber, it) })
    }

    /** One-time: tag existing entries (they pre-date the tags table). Safe to call repeatedly. */
    suspend fun backfillTags() {
        if (entryDao.countTags() > 0) return
        entryDao.getAllActive().forEach { saveTags(it.entryNumber, it.content) }
    }

    /** Older entries that share concepts with this one — "you've thought about this before". */
    suspend fun relatedOlder(entryNumber: Int, limit: Int = 4): List<Entry> =
        entryDao.relatedOlder(entryNumber, limit).map { it.toDomain(emptyList()) }

    // ── search / history / recents / bulk ──
    fun observeSearch(spec: com.necrosed.noesis.search.SearchSpec, limit: Int): Flow<List<Entry>> =
        entryDao.searchRaw(com.necrosed.noesis.search.SearchSql.build(spec, limit)).map { list -> list.map { it.toDomain(emptyList()) } }

    fun observeTopTags(limit: Int = 20) = entryDao.observeTopTags(limit)
    fun observeSearchHistory(): Flow<List<String>> = entryDao.observeSearchHistory(8)

    suspend fun recordSearch(q: String) {
        entryDao.upsertSearch(SearchHistoryEntity(q.trim(), System.currentTimeMillis())); entryDao.trimSearchHistory()
    }
    suspend fun clearSearchHistory() = entryDao.clearSearchHistory()

    suspend fun touchRecent(n: Int) { entryDao.touchRecent(RecentEntryEntity(n, System.currentTimeMillis())); entryDao.trimRecent() }
    fun observeRecent(): Flow<List<Entry>> = entryDao.observeRecent(6).map { list -> list.map { it.toDomain(emptyList()) } }

    suspend fun archiveMany(numbers: List<Int>) { if (numbers.isNotEmpty()) entryDao.updateStatusBulk(numbers, EntryStatus.ARCHIVED) }
    suspend fun restoreMany(numbers: List<Int>) { if (numbers.isNotEmpty()) entryDao.updateStatusBulk(numbers, EntryStatus.ACTIVE) }
    suspend fun pinMany(numbers: List<Int>, pinned: Boolean) { if (numbers.isNotEmpty()) entryDao.setPinnedBulk(numbers, pinned) }
    suspend fun setTypeMany(numbers: List<Int>, type: String) {
        if (numbers.isNotEmpty()) entryDao.setTypeBulk(numbers, EntryType.normalize(type), System.currentTimeMillis())
    }
    suspend fun purgeMany(numbers: List<Int>) { numbers.forEach { purgeEntry(it) } }

    suspend fun setPinned(entryNumber: Int, pinned: Boolean) = entryDao.setPinned(entryNumber, pinned)

    suspend fun setType(entryNumber: Int, type: String) =
        entryDao.setType(entryNumber, EntryType.normalize(type), System.currentTimeMillis())

    fun observeTags(entryNumber: Int): Flow<List<String>> = entryDao.observeTags(entryNumber)

    // Drafts live in the encrypted database
    suspend fun loadDraft(): DraftEntity? = entryDao.getDraft()
    suspend fun saveDraft(content: String, type: String?) =
        entryDao.upsertDraft(DraftEntity(1, content, type, System.currentTimeMillis()))
    suspend fun clearDraft() = entryDao.clearDraft()

    suspend fun analyzeCapturedEntry(entryNumber: Int) {
        val entry = entryDao.getByNumber(entryNumber) ?: return
        runAnalysis(entryNumber, entry.content, entry.language)
    }

    suspend fun composeEntry(
        entryNumber: Int,
        role: AiRole = AiRole.SYNTHESIS,
        mode: String = "default",
        onStage: (com.necrosed.noesis.ai.ComposeStage) -> Unit = {}
    ): Composition {
        val entry = entryDao.getByNumber(entryNumber) ?: error("Entry not found")

        // Don't re-run the model for input it has already composed: same entry text
        // (revising an entry deletes its composition) and same role, default mode.
        if (mode == "default") {
            getComposition(entryNumber)?.let { cached -> if (cached.role == role) return cached }
        }
        val engine = compositionEngine ?: error("Composition engine not configured")
        
        val promptSuffix = when (mode) {
            "concise"   -> "Make the result extremely concise."
            "analytical"-> "Provide a more deep, analytical structure."
            "literal"   -> "Stay as literal to the user's wording as possible."
            "reorganize"-> "Try a completely different structural architecture."
            else        -> ""
        }

        val result = engine.compose(entry.content, role = role, promptSuffix = promptSuffix, onStage = onStage)
        val (composition, sections, questions) = result.toEntities(entryNumber, role = role)
        val compositionDao = dbCompositionDao
        compositionDao.replace(composition, sections, questions)
        return compositionDao.get(entryNumber)!!.let { entity ->
            val sectionsDomain = compositionDao.getSections(entity.id).map { 
                CompositionSection(
                    type = it.type, 
                    title = it.title, 
                    content = it.content,
                    interpretation = it.interpretation,
                    sourceFragments = it.sourceFragments.split("|").filter { f -> f.isNotBlank() },
                    epistemicStatus = it.epistemicStatus
                ) 
            }
            val qs = compositionDao.getQuestions(entity.id).map { it.question }
            Composition(
                entryNumber = entryNumber,
                title = entity.title,
                subtitle = entity.subtitle,
                sections = sectionsDomain,
                keyInsight = entity.keyInsight,
                openQuestions = qs,
                modelId = entity.modelId,
                status = entity.status,
                role = AiRole.from(entity.role)
            )
        }
    }

    suspend fun getComposition(entryNumber: Int): Composition? {
        val entity = dbCompositionDao.get(entryNumber) ?: return null
        val sections = dbCompositionDao.getSections(entity.id).map { 
            CompositionSection(
                type = it.type, 
                title = it.title, 
                content = it.content,
                interpretation = it.interpretation,
                sourceFragments = it.sourceFragments.split("|").filter { f -> f.isNotBlank() },
                epistemicStatus = it.epistemicStatus
            ) 
        }
        val questions = dbCompositionDao.getQuestions(entity.id).map { it.question }
        return Composition(
            entryNumber = entryNumber,
            title = entity.title,
            subtitle = entity.subtitle,
            sections = sections,
            keyInsight = entity.keyInsight,
            openQuestions = questions,
            modelId = entity.modelId,
            status = entity.status,
            role = AiRole.from(entity.role)
        )
    }

    // ─── REVISE ─────────────────────────────────────────────────

    suspend fun reviseEntry(entryNumber: Int, newContent: String) {
        val entry = entryDao.getByNumber(entryNumber) ?: return
        // Nothing changed → no new revision, no re-analysis, composition stays valid.
        if (newContent.trim() == entry.content.trim()) return
        val latestRevNum = entryDao.getLatestRevisionNumber(entryNumber) ?: 0
        val revision = EntryRevisionEntity(
            entryNumber    = entryNumber,
            revisionNumber = latestRevNum + 1,
            content        = entry.content,  // Archive the CURRENT content as a revision
            createdAt      = System.currentTimeMillis()
        )
        entryDao.insertRevision(revision)

        val updated = entry.copy(
            content        = newContent.trim(),
            lastModifiedAt = System.currentTimeMillis()
        )
        entryDao.insertEntry(updated)  // REPLACE strategy handles upsert
        saveTags(entryNumber, updated.content)

        val language = detectLanguage(newContent)
        dbCompositionDao.delete(entryNumber)
        runAnalysis(entryNumber, newContent, language)
    }

    // ─── ARCHIVE / PURGE ────────────────────────────────────────

    suspend fun archiveEntry(entryNumber: Int) {
        entryDao.updateStatus(entryNumber, EntryStatus.ARCHIVED)
    }

    suspend fun purgeEntry(entryNumber: Int) {
        entryDao.purgeEntry(entryNumber)
        entryDao.deleteRevisions(entryNumber)
        entryDao.deleteTags(entryNumber)
        dbCompositionDao.delete(entryNumber)
    }

    suspend fun toggleUnresolved(entryNumber: Int) {
        val entry = entryDao.getByNumber(entryNumber) ?: return
        entryDao.updateUnresolved(entryNumber, !entry.isUnresolved)
    }

    suspend fun updateComposition(composition: Composition) {
        val entryNumber = composition.entryNumber
        val entity = CompositionEntity(
            entryNumber = entryNumber,
            title = composition.title,
            subtitle = composition.subtitle,
            keyInsight = composition.keyInsight,
            rawJson = "{}", // Manual edit loses raw LLM JSON but it's fine
            modelId = composition.modelId,
            role = composition.role.name,
            status = "EDITED"
        )
        val sections = composition.sections.mapIndexed { i, s ->
            CompositionSectionEntity(
                compositionId = 0,
                position = i,
                type = s.type,
                title = s.title,
                content = s.content,
                interpretation = s.interpretation,
                sourceFragments = s.sourceFragments.joinToString("|"),
                epistemicStatus = s.epistemicStatus
            )
        }
        val questions = composition.openQuestions.mapIndexed { i, q ->
            CompositionQuestionEntity(compositionId = 0, position = i, question = q)
        }
        dbCompositionDao.replace(entity, sections, questions)
    }

    // ─── OBSERVE ────────────────────────────────────────────────

    fun observeStream(): Flow<List<Entry>> =
        entryDao.streamActive().map { entities ->
            entities.map { it.toDomain(emptyList()) }
        }

    fun observeStream(limit: Int): Flow<List<Entry>> =
        entryDao.streamActiveLimited(limit).map { entities ->
            entities.map { it.toDomain(emptyList()) }
        }

    fun searchStream(query: String, limit: Int): Flow<List<Entry>> =
        entryDao.searchEntriesLimited(query, limit).map { entities ->
            entities.map { it.toDomain(emptyList()) }
        }

    fun observeActiveCount(): Flow<Int> = entryDao.observeActiveCount()

    fun searchStream(query: String): Flow<List<Entry>> =
        entryDao.searchEntries(query).map { entities ->
            entities.map { it.toDomain(emptyList()) }
        }

    suspend fun getEntry(entryNumber: Int): Entry? {
        val entity = entryDao.getByNumber(entryNumber) ?: return null
        val concepts = conceptDao.getConceptsForEntry(entryNumber)
        val links = concepts.map { c ->
            val rel = conceptDao.getRelationsForEntry(entryNumber)
                .firstOrNull { it.conceptNumber == c.conceptNumber }
            ConceptLink(
                conceptNumber = c.conceptNumber,
                label         = c.label,
                confidence    = rel?.confidence ?: 0f,
                matchedTerms  = rel?.matchedTerms?.split("|") ?: emptyList()
            )
        }
        return entity.toDomain(links)
    }

    suspend fun getRevisions(entryNumber: Int): List<Revision> =
        entryDao.getRevisions(entryNumber).map {
            Revision(it.revisionNumber, it.content, it.createdAt)
        }

    suspend fun getRecent(limit: Int = 5): List<Entry> =
        entryDao.getRecent(limit).map { it.toDomain(emptyList()) }

    suspend fun getStats(): Triple<Int, Int, Long?> {
        val active     = entryDao.getActiveCount()
        val unresolved = entryDao.getUnresolvedCount()
        val oldest     = entryDao.getOldestActive()?.createdAt
        return Triple(active, unresolved, oldest)
    }

    // ─── ANALYSIS PIPELINE ──────────────────────────────────────

    private suspend fun runAnalysis(entryNumber: Int, content: String, language: String) {
        // CPU-bound text analysis happens outside the transaction (keeps the DB lock short)
        val analysis = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            textAnalyzer.analyze(content, language)
        }
        if (analysis.filteredTokens.isEmpty()) return
        // All relation/concept writes commit together: one fsync instead of dozens,
        // and a crash can't leave half-written analysis behind.
        if (db != null) db.withTransaction { persistAnalysis(entryNumber, analysis, language) }
        else persistAnalysis(entryNumber, analysis, language)
    }

    private suspend fun persistAnalysis(entryNumber: Int, analysis: TokenizedEntry, language: String) {

        val allConcepts = conceptDao.getAll()
        val entryTs = entryDao.getByNumber(entryNumber)?.createdAt
            ?: System.currentTimeMillis()

        // 1. Match against existing concepts
        val matches = conceptMatcher.matchAgainstConcepts(analysis, allConcepts)
        for (match in matches) {
            conceptDao.insertRelation(
                ConceptEntryRelationEntity(
                    conceptNumber = match.conceptNumber,
                    entryNumber   = entryNumber,
                    confidence    = match.confidence,
                    matchedTerms  = match.matchedTerms.joinToString("|"),
                    observedAt    = entryTs
                )
            )
            recalculatePersistence(match.conceptNumber)
        }

        // 2. Propose new concept candidates
        val candidates = conceptMatcher.proposeCandidates(analysis, allConcepts)
        val existingStems = allConcepts.map { it.stem }.toSet()

        for (candidate in candidates) {
            if (candidate.stem in existingStems) continue
            val conceptNumber = entryDao.nextConceptNumber()
            val newConcept = ConceptEntity(
                conceptNumber    = conceptNumber,
                label            = candidate.label,
                stem             = candidate.stem,
                surfaceForms     = candidate.surfaceForms.joinToString("|"),
                language         = language,
                persistenceLevel = PersistenceLevel.NONE,
                observationCount = 1,
                firstObserved    = entryTs,
                lastObserved     = entryTs,
                confidence       = (candidate.confidence * 100).toInt()
            )
            conceptDao.insertConcept(newConcept)
            conceptDao.insertRelation(
                ConceptEntryRelationEntity(
                    conceptNumber = conceptNumber,
                    entryNumber   = entryNumber,
                    confidence    = candidate.confidence,
                    matchedTerms  = candidate.surfaceForms.joinToString("|"),
                    observedAt    = entryTs
                )
            )
        }
    }

    private suspend fun recalculatePersistence(conceptNumber: Int) {
        val concept   = conceptDao.getByNumber(conceptNumber) ?: return
        val relations = conceptDao.getRelationsForConcept(conceptNumber)
        val timestamps = relations.map { it.observedAt }
        val since14d  = System.currentTimeMillis() - (14L * 24 * 60 * 60 * 1000L)
        val recent14d = timestamps.count { it >= since14d }

        val assessment = persistEngine.assess(concept, timestamps, recent14d)

        conceptDao.updatePersistence(
            conceptNumber = conceptNumber,
            level         = assessment.level,
            count         = assessment.observationCount,
            lastObserved  = timestamps.maxOrNull() ?: concept.lastObserved,
            spanDays      = assessment.spanDays,
            recent14d     = assessment.recentCount14d,
            confidence    = assessment.confidence
        )
    }

    // ─── ENTITY → DOMAIN ────────────────────────────────────────

    private fun EntryEntity.toDomain(links: List<ConceptLink>) = Entry(
        entryNumber  = entryNumber,
        displayId    = "N-${entryNumber.toString().padStart(4, '0')}",
        content      = content,
        status       = status,
        language     = language,
        isUnresolved = isUnresolved,
        createdAt    = createdAt,
        lastModifiedAt = lastModifiedAt,
        revisionCount = 0,
        conceptLinks  = links,
        entryType     = entryType,
        isPinned      = isPinned
    )
}
