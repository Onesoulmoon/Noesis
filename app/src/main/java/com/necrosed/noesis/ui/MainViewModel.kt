package com.necrosed.noesis.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.necrosed.noesis.ai.AiRole
import com.necrosed.noesis.data.db.NoesisDatabase
import com.necrosed.noesis.data.model.*
import com.necrosed.noesis.data.repository.ConceptRepository
import com.necrosed.noesis.data.repository.EntryRepository
import com.necrosed.noesis.ai.ComposeStage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

// ═══════════════════════════════════════════════════════════════
// NOESIS — MAIN VIEW MODEL
//
// The home screen evolves as the archive matures:
//   < 10 entries  → pure capture terminal
//   10–30 entries → capture + recent stream preview
//   > 30 entries  → capture + stream preview + pattern panel
//
// The archive does not nag. The analysis surface earns its place.
// ═══════════════════════════════════════════════════════════════

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private companion object { const val PAGE_SIZE = 60 }

    private val db: NoesisDatabase by lazy {
        NoesisDatabase.getInstance(application)
    }
    private val entryRepo: EntryRepository by lazy {
        EntryRepository(db.entryDao(), db.conceptDao(), db.compositionDao(), db)
    }
    private val conceptRepo: ConceptRepository by lazy {
        ConceptRepository(db.conceptDao(), db.entryDao(), db)
    }

    // ─── LOADING ────────────────────────────────────────────────

    private val _isLoading = MutableStateFlow(true)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    // ─── CAPTURE & ROLE STATE ────────────────────────────────────

    private val _captureText = MutableStateFlow("")
    val captureText: StateFlow<String> = _captureText.asStateFlow()

    private val _selectedRole = MutableStateFlow(AiRole.SYNTHESIS)
    val selectedRole: StateFlow<AiRole> = _selectedRole.asStateFlow()

    private val _captureStatus = MutableStateFlow<CaptureStatus>(CaptureStatus.Idle)
    val captureStatus: StateFlow<CaptureStatus> = _captureStatus.asStateFlow()

    private val _compositionStatus = MutableStateFlow<CompositionStatus>(CompositionStatus.Unavailable)
    val compositionStatus: StateFlow<CompositionStatus> = _compositionStatus.asStateFlow()

    private val _modelStatus = MutableStateFlow<ModelStatus>(ModelStatus.Checking)
    val modelStatus: StateFlow<ModelStatus> = _modelStatus.asStateFlow()

    private val _selectedComposition = MutableStateFlow<Composition?>(null)
    val selectedComposition: StateFlow<Composition?> = _selectedComposition.asStateFlow()

    // ─── STREAM ─────────────────────────────────────────────────

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    // Incremental loading: start with one page, grow when the user nears the end of the list.
    private val _streamLimit = MutableStateFlow(PAGE_SIZE)

    // Chip filters (type / tag / pinned / open / archived / date / sort). Typed operators are parsed on top of these.
    private val _filters = MutableStateFlow(com.necrosed.noesis.search.StreamFilters())
    val filters: StateFlow<com.necrosed.noesis.search.StreamFilters> = _filters.asStateFlow()
    fun setFilters(f: com.necrosed.noesis.search.StreamFilters) { _filters.value = f; _streamLimit.value = PAGE_SIZE }

    @OptIn(kotlinx.coroutines.FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val entries: StateFlow<List<Entry>> = combine(_searchQuery.debounce(200), _filters, _streamLimit) { q, f, limit -> Triple(q, f, limit) }
        .distinctUntilChanged()
        .flatMapLatest { (q, f, limit) -> entryRepo.observeSearch(com.necrosed.noesis.search.SearchParser.merge(q, f), limit) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val topTags = entryRepo.observeTopTags()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val searchHistory: StateFlow<List<String>> = entryRepo.observeSearchHistory()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val recentEntries: StateFlow<List<Entry>> = entryRepo.observeRecent()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun clearSearchHistory() { viewModelScope.launch(Dispatchers.IO) { entryRepo.clearSearchHistory() } }

    /** Remember a search once the user has paused on it (not every keystroke). */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun startSearchHistoryRecorder() {
        viewModelScope.launch(Dispatchers.IO) {
            _searchQuery.debounce(1500).filter { it.trim().length >= 2 }.distinctUntilChanged()
                .collect { entryRepo.recordSearch(it) }
        }
    }

    // ── Multi-select (long-press an entry) ──
    private val _selection = MutableStateFlow<Set<Int>>(emptySet())
    val selection: StateFlow<Set<Int>> = _selection.asStateFlow()
    fun toggleSelect(n: Int) { _selection.value = _selection.value.let { if (n in it) it - n else it + n } }
    fun selectAllVisible() { _selection.value = entries.value.map { it.entryNumber }.toSet() }
    fun clearSelection() { _selection.value = emptySet() }

    private fun bulk(block: suspend (List<Int>) -> Unit) {
        val sel = _selection.value.toList()
        if (sel.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) { block(sel); _selection.value = emptySet() }
    }
    fun bulkArchive() = bulk { entryRepo.archiveMany(it) }
    fun bulkRestore() = bulk { entryRepo.restoreMany(it) }
    fun bulkPin(pinned: Boolean) = bulk { entryRepo.pinMany(it, pinned) }
    fun bulkSetType(type: String) = bulk { entryRepo.setTypeMany(it, type) }
    fun bulkPurge() = bulk { entryRepo.purgeMany(it) }

    // Swipe actions on a single row
    fun swipePin(n: Int, pinned: Boolean) { viewModelScope.launch(Dispatchers.IO) { entryRepo.pinMany(listOf(n), pinned) } }
    fun swipeArchive(n: Int) { viewModelScope.launch(Dispatchers.IO) { entryRepo.archiveMany(listOf(n)) } }
    fun swipeRestore(n: Int) { viewModelScope.launch(Dispatchers.IO) { entryRepo.restoreMany(listOf(n)) } }

    /** Total active entries (independent of how many pages are loaded). */
    val activeCount: StateFlow<Int> = entryRepo.observeActiveCount()
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    fun loadMoreEntries() {
        if (_streamLimit.value <= entries.value.size) _streamLimit.value += PAGE_SIZE
    }

    // ─── CONCEPTS ───────────────────────────────────────────────

    val concepts: StateFlow<List<Concept>> = conceptRepo
        .observeAllRanked()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Search + sort for the concept list
    enum class ConceptSort(val label: String) { IMPORTANCE("IMPORTANCE"), FREQUENCY("FREQUENCY"), RECENT("RECENT"), ALPHA("A–Z") }
    private val _conceptQuery = MutableStateFlow("")
    val conceptQuery: StateFlow<String> = _conceptQuery.asStateFlow()
    private val _conceptSort = MutableStateFlow(ConceptSort.IMPORTANCE)
    val conceptSort: StateFlow<ConceptSort> = _conceptSort.asStateFlow()
    fun setConceptQuery(q: String) { _conceptQuery.value = q }
    fun cycleConceptSort() { _conceptSort.value = ConceptSort.values()[(_conceptSort.value.ordinal + 1) % ConceptSort.values().size] }

    val visibleConcepts: StateFlow<List<Concept>> = combine(concepts, _conceptQuery, _conceptSort) { list, q, sort ->
        val needle = q.trim().lowercase()
        val filtered = if (needle.isEmpty()) list else list.filter { c ->
            c.label.lowercase().contains(needle) || c.aliases.any { it.lowercase().contains(needle) } || c.description.lowercase().contains(needle)
        }
        when (sort) {
            ConceptSort.IMPORTANCE -> filtered.sortedByDescending { it.importance }
            ConceptSort.FREQUENCY  -> filtered.sortedByDescending { it.observationCount }
            ConceptSort.RECENT     -> filtered.sortedByDescending { it.lastObserved }
            ConceptSort.ALPHA      -> filtered.sortedBy { it.label.lowercase() }
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val significantConcepts: StateFlow<List<Concept>> = conceptRepo
        .observeSignificant()
        .map { it.take(3) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // ─── PERSISTENT DASHBOARD ──────────────────────────────────
    val persistentDashboardConcepts: StateFlow<List<Concept>> = concepts
        .map { list ->
            val now = System.currentTimeMillis()
            val fiveDaysMs = 5L * 24 * 60 * 60 * 1000L
            val sevenDaysMs = 7L * 24 * 60 * 60 * 1000L
            list.filter { c ->
                c.observationCount >= 3 &&
                (now - c.firstObserved) >= fiveDaysMs &&
                (now - c.lastObserved) <= sevenDaysMs
            }.sortedByDescending { it.observationCount }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // ─── ARCHIVE STATS ──────────────────────────────────────────

    private val _window = MutableStateFlow(AnalysisWindow.DAYS_30)
    val window: StateFlow<AnalysisWindow> = _window.asStateFlow()

    private val _stats = MutableStateFlow<ArchiveStats?>(null)
    val stats: StateFlow<ArchiveStats?> = _stats.asStateFlow()

    // ─── ARCHIVE MATURITY ───────────────────────────────────────

    val archiveMaturity: StateFlow<ArchiveMaturity> = activeCount
        .map { n ->
            when {
                n >= 30 -> ArchiveMaturity.MATURE
                n >= 10 -> ArchiveMaturity.DEVELOPING
                else    -> ArchiveMaturity.NASCENT
            }
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ArchiveMaturity.NASCENT)

    // ─── CONCEPT DETAIL ─────────────────────────────────────────

    private val _selectedConcept = MutableStateFlow<Concept?>(null)
    val selectedConcept: StateFlow<Concept?> = _selectedConcept.asStateFlow()

    private val _selectedConceptEntries = MutableStateFlow<List<Entry>>(emptyList())
    val selectedConceptEntries: StateFlow<List<Entry>> = _selectedConceptEntries.asStateFlow()

    // ─── ENTRY DETAIL ───────────────────────────────────────────

    private val _selectedEntry = MutableStateFlow<Entry?>(null)
    val selectedEntry: StateFlow<Entry?> = _selectedEntry.asStateFlow()

    private val _selectedEntryRevisions = MutableStateFlow<List<Revision>>(emptyList())
    val selectedEntryRevisions: StateFlow<List<Revision>> = _selectedEntryRevisions.asStateFlow()

    // ─── CAPTURE / DRAFT STATE ──────────────────────────────────
    private val _captureType = MutableStateFlow<String?>(null)
    val captureType: StateFlow<String?> = _captureType.asStateFlow()
    private val _draftRestored = MutableStateFlow(false)
    val draftRestored: StateFlow<Boolean> = _draftRestored.asStateFlow()

    private val _selectedEntryRelated = MutableStateFlow<List<Entry>>(emptyList())
    val selectedEntryRelated: StateFlow<List<Entry>> = _selectedEntryRelated.asStateFlow()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val selectedEntryTags: StateFlow<List<String>> = _selectedEntry
        .map { it?.entryNumber }
        .distinctUntilChanged()
        .flatMapLatest { n -> if (n == null) flowOf(emptyList()) else entryRepo.observeTags(n) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // ─── COMPOSE QUEUE STATE ────────────────────────────────────
    private class ComposeRequest(val entryNumber: Int, val role: AiRole, val mode: String) {
        @Volatile var cancelled = false
    }

    private val composeQueue = Channel<ComposeRequest>(Channel.UNLIMITED)
    private val pendingRequests = java.util.concurrent.CopyOnWriteArrayList<ComposeRequest>()
    @Volatile private var currentRequest: ComposeRequest? = null
    @Volatile private var currentJob: Job? = null

    // ─── GRAPH / CONCEPT STATE ──────────────────────────────────
    private val _graphData = MutableStateFlow<ConceptRepository.GraphData?>(null)
    val graphData: StateFlow<ConceptRepository.GraphData?> = _graphData.asStateFlow()
    private val _selectedConceptFrequency = MutableStateFlow<List<Int>>(emptyList())
    val selectedConceptFrequency: StateFlow<List<Int>> = _selectedConceptFrequency.asStateFlow()
    private val _linkResults = MutableStateFlow<List<Entry>>(emptyList())
    val linkResults: StateFlow<List<Entry>> = _linkResults.asStateFlow()
    private val _conceptMessage = MutableStateFlow<String?>(null)
    val conceptMessage: StateFlow<String?> = _conceptMessage.asStateFlow()

    // ─── INIT ───────────────────────────────────────────────────

    init {
        entryRepo.configureComposition(application)
        viewModelScope.launch(Dispatchers.IO) {
            val manager = entryRepo.compositionManager(application)
            val c = manager.compatibility()
            _modelStatus.value = when {
                !c.compatible -> ModelStatus.Incompatible(c.reason ?: "Device is not compatible")
                manager.isInstalled() -> ModelStatus.Ready
                else -> ModelStatus.NotInstalled(c.ramGb, c.freeStorageGb)
            }
        }
        viewModelScope.launch {
            delay(300)
            _isLoading.value = false
        }
        observeStats()
        startComposeWorker()
        startDraftAutosave()
        startSearchHistoryRecorder()
        viewModelScope.launch(Dispatchers.IO) { try { entryRepo.backfillTags() } catch (_: Exception) {} }
    }

    private fun observeStats() {
        // Recompute only when the entry count or window changes — not on every row emission.
        viewModelScope.launch(Dispatchers.IO) {
            combine(activeCount, _window) { _, w -> w }
                .collectLatest { w -> _stats.value = conceptRepo.getStats(w) }
        }
    }

    // ─── ROLE MANAGEMENT ────────────────────────────────────────

    fun selectRole(role: AiRole) {
        _selectedRole.value = role
    }

    // ─── CAPTURE ACTIONS ────────────────────────────────────────

    fun setCaptureType(t: String?) { _captureType.value = t }

    fun onCaptureTextChange(text: String) {
        _captureText.value = text
        _captureStatus.value = CaptureStatus.Idle
        if (text.isBlank()) {            // the user emptied the box on purpose → drop the draft
            _draftRestored.value = false
            viewModelScope.launch(Dispatchers.IO) { entryRepo.clearDraft() }
        }
    }

    /** Autosave: persists the unsent text shortly after typing stops. Survives crashes and app kills. */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private fun startDraftAutosave() {
        viewModelScope.launch(Dispatchers.IO) {
            val d = entryRepo.loadDraft()
            if (d != null && _captureText.value.isEmpty() && d.content.isNotBlank()) {
                _captureText.value = d.content
                _captureType.value = d.entryType
                _draftRestored.value = true
            }
            combine(_captureText, _captureType) { t, ty -> t to ty }
                .debounce(400)
                .collect { (t, ty) -> if (t.isNotBlank()) entryRepo.saveDraft(t, ty) }
        }
    }

    /** Called when the app leaves the foreground, so nothing typed in the last moments is lost. */
    fun flushDraft() {
        viewModelScope.launch(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
            val t = _captureText.value
            if (t.isNotBlank()) entryRepo.saveDraft(t, _captureType.value)
        }
    }

    // Pin / type / tags for the open entry
    fun togglePin(entryNumber: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            val e = entryRepo.getEntry(entryNumber) ?: return@launch
            entryRepo.setPinned(entryNumber, !e.isPinned)
            _selectedEntry.value = entryRepo.getEntry(entryNumber)
        }
    }

    fun setEntryType(entryNumber: Int, type: String) {
        viewModelScope.launch(Dispatchers.IO) {
            entryRepo.setType(entryNumber, type)
            _selectedEntry.value = entryRepo.getEntry(entryNumber)
        }
    }

    fun archiveThought() {
        val text = _captureText.value.trim()
        if (text.isBlank() || _captureStatus.value is CaptureStatus.Archiving) return
        val type = _captureType.value

        _captureText.value = ""
        _captureType.value = null
        _draftRestored.value = false
        _captureStatus.value = CaptureStatus.Archiving

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val number = entryRepo.captureEntry(CaptureInput(text, entryType = type))
                entryRepo.clearDraft()   // only now is the draft safely in the archive
                _captureStatus.value = CaptureStatus.Archived(
                    entryId = "N-${number.toString().padStart(4, '0')}"
                )
                _stats.value = conceptRepo.getStats(_window.value)

                // Lightweight NLP runs right away; the heavy model run is queued (and only
                // if the local model is installed — otherwise there is nothing to run).
                viewModelScope.launch(Dispatchers.IO) {
                    try { entryRepo.analyzeCapturedEntry(number) } catch (_: Exception) { /* analysis is best-effort */ }
                    if (_modelStatus.value is ModelStatus.Ready && com.necrosed.noesis.ai.AiSettings.autoCompose(getApplication())) enqueueCompose(number, _selectedRole.value, "default")
                }
            } catch (e: Exception) {
                // Nothing is lost: put the text back (the draft is still saved too)
                if (_captureText.value.isEmpty()) { _captureText.value = text; _captureType.value = type }
                _captureStatus.value = CaptureStatus.Error(e.message ?: "Unknown error")
            }
        }
    }

    fun clearCaptureStatus() {
        _captureStatus.value = CaptureStatus.Idle
    }

    fun installLocalModel() {
        if (_modelStatus.value is ModelStatus.Downloading) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val manager = entryRepo.compositionManager(getApplication())
                val c = manager.compatibility()
                if (!c.compatible) {
                    _modelStatus.value = ModelStatus.Incompatible(c.reason ?: "Device is not compatible")
                    return@launch
                }
                _modelStatus.value = ModelStatus.Downloading(0)
                manager.download { progress -> _modelStatus.value = ModelStatus.Downloading(progress) }
                _modelStatus.value = ModelStatus.Ready
            } catch (e: Throwable) {
                _modelStatus.value = ModelStatus.Error(e.message ?: "Model download failed")
            }
        }
    }

    // ─── COMPOSE QUEUE ──────────────────────────────────────────
    // One request runs at a time (the model needs several GB of RAM). Requests queue in order,
    // can be cancelled individually, and never block the UI.

    private fun startComposeWorker() {
        viewModelScope.launch(Dispatchers.IO) {
            for (req in composeQueue) {
                if (req.cancelled) continue
                pendingRequests.remove(req)
                currentRequest = req
                val job = viewModelScope.launch(Dispatchers.IO) { runCompose(req) }
                currentJob = job
                job.join()
                currentJob = null; currentRequest = null
            }
        }
    }

    private suspend fun runCompose(req: ComposeRequest) {
        val n = req.entryNumber
        try {
            _compositionStatus.value = CompositionStatus.Composing(n, ComposeStage.QUEUED)
            val result = entryRepo.composeEntry(n, role = req.role, mode = req.mode) { stage ->
                _compositionStatus.value = CompositionStatus.Composing(n, stage)
            }
            if (_selectedEntry.value?.entryNumber == n) _selectedComposition.value = result
            _compositionStatus.value = CompositionStatus.Ready(n)
        } catch (e: CancellationException) {
            _compositionStatus.value = CompositionStatus.Cancelled(n)
            throw e
        } catch (e: Throwable) {
            _compositionStatus.value = CompositionStatus.Error(n, e.message ?: "Local composition failed")
        }
    }

    private fun enqueueCompose(entryNumber: Int, role: AiRole, mode: String) {
        // Ignore duplicates: already running or already waiting for this entry.
        if (currentRequest?.entryNumber == entryNumber ||
            pendingRequests.any { it.entryNumber == entryNumber && !it.cancelled }) return
        val req = ComposeRequest(entryNumber, role, mode)
        pendingRequests.add(req)
        if (currentRequest != null) {
            _compositionStatus.value = CompositionStatus.Queued(entryNumber, pendingRequests.size)
        }
        composeQueue.trySend(req)
    }

    fun composeSelectedEntry(
        entryNumber: Int,
        role: AiRole = _selectedRole.value,
        mode: String = "default"
    ) = enqueueCompose(entryNumber, role, mode)

    /** Cancel a queued or running composition. A running native generation can't be interrupted;
     *  it is allowed to finish in the background and its result is discarded. */
    fun cancelCompose(entryNumber: Int) {
        if (currentRequest?.entryNumber == entryNumber) currentJob?.cancel()
        else pendingRequests.firstOrNull { it.entryNumber == entryNumber }?.let {
            it.cancelled = true; pendingRequests.remove(it)
            _compositionStatus.value = CompositionStatus.Cancelled(entryNumber)
        }
    }

    /** Free model memory (called on memory pressure). No-op while a generation is running. */
    fun releaseModel() = entryRepo.releaseModel()

    fun saveComposition(composition: Composition) {
        viewModelScope.launch(Dispatchers.IO) {
            entryRepo.updateComposition(composition)
            _selectedComposition.value = entryRepo.getComposition(composition.entryNumber)
        }
    }

    // ─── STREAM ACTIONS ─────────────────────────────────────────

    fun setSearchQuery(q: String) { _searchQuery.value = q }

    fun openEntry(entryNumber: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            entryRepo.touchRecent(entryNumber)
            _selectedEntry.value = entryRepo.getEntry(entryNumber)
            _selectedEntryRevisions.value = entryRepo.getRevisions(entryNumber)
            _selectedComposition.value = entryRepo.getComposition(entryNumber)
            _selectedEntryRelated.value = entryRepo.relatedOlder(entryNumber)
        }
    }

    fun clearSelectedEntry() {
        _selectedEntry.value = null
        _selectedEntryRevisions.value = emptyList()
        _selectedComposition.value = null
    }

    fun toggleUnresolved(entryNumber: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            entryRepo.toggleUnresolved(entryNumber)
            _selectedEntry.value = entryRepo.getEntry(entryNumber)
        }
    }

    fun reviseEntry(entryNumber: Int, newContent: String) {
        viewModelScope.launch(Dispatchers.IO) {
            entryRepo.reviseEntry(entryNumber, newContent)
            _selectedEntry.value = entryRepo.getEntry(entryNumber)
            _selectedEntryRevisions.value = entryRepo.getRevisions(entryNumber)
            _selectedComposition.value = entryRepo.getComposition(entryNumber)
        }
    }

    fun archiveEntry(entryNumber: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            entryRepo.archiveEntry(entryNumber)
            clearSelectedEntry()
        }
    }

    fun purgeEntry(entryNumber: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            entryRepo.purgeEntry(entryNumber)
            clearSelectedEntry()
        }
    }

    // ─── CONCEPT ACTIONS ────────────────────────────────────────

    // Concept graph (loaded when the Graph tab is opened)
    fun loadGraph() { viewModelScope.launch(Dispatchers.IO) { _graphData.value = conceptRepo.graphData() } }
    fun clearConceptMessage() { _conceptMessage.value = null }

    fun openConcept(conceptNumber: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            _selectedConcept.value = conceptRepo.getConcept(conceptNumber)
            _selectedConceptEntries.value = conceptRepo.getEntriesForConcept(conceptNumber)
            _selectedConceptFrequency.value = conceptRepo.frequencyByMonth(conceptNumber)
        }
    }

    fun clearSelectedConcept() {
        _selectedConcept.value = null
        _selectedConceptEntries.value = emptyList()
        _selectedConceptFrequency.value = emptyList()
        _linkResults.value = emptyList()
    }

    private fun conceptEdit(reopen: Int?, block: suspend () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            try { block() } catch (e: Exception) { _conceptMessage.value = e.message ?: "That didn't work" }
            if (reopen != null) openConcept(reopen)
        }
    }

    fun createConcept(label: String, description: String) = conceptEdit(null) {
        val n = conceptRepo.createManual(label, description)
        if (n == null) _conceptMessage.value = "Name too short, or a concept with that name already exists"
        else openConcept(n)
    }
    fun renameConcept(n: Int, label: String) = conceptEdit(n) { if (!conceptRepo.rename(n, label)) _conceptMessage.value = "Name too short" }
    fun setConceptDescription(n: Int, text: String) = conceptEdit(n) { conceptRepo.setDescription(n, text) }
    fun addConceptAlias(n: Int, alias: String) = conceptEdit(n) { if (!conceptRepo.addAlias(n, alias)) _conceptMessage.value = "Alias too short" }
    fun removeConceptAlias(n: Int, alias: String) = conceptEdit(n) { conceptRepo.removeAlias(n, alias) }
    fun mergeConcept(from: Int, into: Int) = conceptEdit(null) { if (conceptRepo.merge(from, into)) openConcept(into) }
    fun deleteConcept(n: Int) = conceptEdit(null) { conceptRepo.deleteConcept(n); clearSelectedConcept() }
    fun linkEntryToConcept(n: Int, entryNumber: Int) = conceptEdit(n) { conceptRepo.linkEntry(n, entryNumber) }
    fun unlinkEntryFromConcept(n: Int, entryNumber: Int) = conceptEdit(n) { conceptRepo.unlinkEntry(n, entryNumber) }

    fun searchLinkCandidates(q: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _linkResults.value = if (q.isBlank()) emptyList()
            else entryRepo.observeSearch(com.necrosed.noesis.search.SearchParser.parse(q), 15).first()
        }
    }

    override fun onCleared() {
        entryRepo.releaseModel()
        super.onCleared()
    }

    // ─── WINDOW ─────────────────────────────────────────────────

    fun setWindow(w: AnalysisWindow) {
        _window.value = w // observeStats() reacts to this
    }
}

// ─── SUPPORTING TYPES ───────────────────────────────────────────

sealed class CaptureStatus {
    object Idle                           : CaptureStatus()
    object Archiving                      : CaptureStatus()
    data class Archived(val entryId: String) : CaptureStatus()
    data class Error(val message: String) : CaptureStatus()
}

enum class ArchiveMaturity {
    NASCENT,     // < 10 entries: capture terminal only
    DEVELOPING,  // 10–30 entries: capture + recent stream
    MATURE       // > 30 entries: capture + stream + pattern panel
}

sealed class CompositionStatus {
    object Unavailable : CompositionStatus()
    data class Queued(val entryNumber: Int, val position: Int) : CompositionStatus()
    data class Composing(val entryNumber: Int, val stage: ComposeStage = ComposeStage.GENERATING) : CompositionStatus()
    data class Ready(val entryNumber: Int) : CompositionStatus()
    data class Cancelled(val entryNumber: Int) : CompositionStatus()
    data class Error(val entryNumber: Int, val message: String) : CompositionStatus()
}

val CompositionStatus.entryNumberOrNull: Int? get() = when (this) {
    is CompositionStatus.Queued -> entryNumber
    is CompositionStatus.Composing -> entryNumber
    is CompositionStatus.Ready -> entryNumber
    is CompositionStatus.Cancelled -> entryNumber
    is CompositionStatus.Error -> entryNumber
    CompositionStatus.Unavailable -> null
}

sealed class ModelStatus {
    object Checking : ModelStatus()
    data class NotInstalled(val ramGb: Long, val freeStorageGb: Long) : ModelStatus()
    data class Downloading(val progress: Int) : ModelStatus()
    object Ready : ModelStatus()
    data class Incompatible(val reason: String) : ModelStatus()
    data class Error(val message: String) : ModelStatus()
}
