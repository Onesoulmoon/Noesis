package com.necrosed.noesis.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.necrosed.noesis.ai.AiRole
import com.necrosed.noesis.data.db.NoesisDatabase
import com.necrosed.noesis.data.model.*
import com.necrosed.noesis.data.repository.ConceptRepository
import com.necrosed.noesis.data.repository.EntryRepository
import kotlinx.coroutines.Dispatchers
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
        EntryRepository(db.entryDao(), db.conceptDao(), db.compositionDao())
    }
    private val conceptRepo: ConceptRepository by lazy {
        ConceptRepository(db.conceptDao(), db.entryDao())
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

    @OptIn(kotlinx.coroutines.FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val entries: StateFlow<List<Entry>> = combine(_searchQuery.debounce(200), _streamLimit) { q, limit -> q to limit }
        .distinctUntilChanged()
        .flatMapLatest { (q, limit) ->
            if (q.isBlank()) entryRepo.observeStream(limit)
            else entryRepo.searchStream(q, limit)
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Total active entries (independent of how many pages are loaded). */
    val activeCount: StateFlow<Int> = entryRepo.observeActiveCount()
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    fun loadMoreEntries() {
        if (_streamLimit.value <= entries.value.size) _streamLimit.value += PAGE_SIZE
    }

    // Recent entries for home screen preview (last 5)
    val recentEntries: StateFlow<List<Entry>> = entries
        .map { it.take(5) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // ─── CONCEPTS ───────────────────────────────────────────────

    val concepts: StateFlow<List<Concept>> = conceptRepo
        .observeAllRanked()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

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

    fun onCaptureTextChange(text: String) {
        _captureText.value = text
        _captureStatus.value = CaptureStatus.Idle
    }

    fun archiveThought() {
        val text = _captureText.value.trim()
        if (text.isBlank() || _captureStatus.value is CaptureStatus.Archiving) return
        
        _captureText.value = ""
        _captureStatus.value = CaptureStatus.Archiving

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val number = entryRepo.captureEntry(CaptureInput(text))
                _captureStatus.value = CaptureStatus.Archived(
                    entryId = "N-${number.toString().padStart(4, '0')}"
                )
                _stats.value = conceptRepo.getStats(_window.value)

                viewModelScope.launch(Dispatchers.IO) {
                    try {
                        entryRepo.analyzeCapturedEntry(number)
                        _compositionStatus.value = CompositionStatus.Composing(number)
                        entryRepo.composeEntry(number, role = _selectedRole.value)
                        _compositionStatus.value = CompositionStatus.Ready(number)
                    } catch (e: Throwable) {
                        _compositionStatus.value = CompositionStatus.Error(number, e.message ?: "Local composition failed")
                    }
                }
            } catch (e: Exception) {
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

    fun composeSelectedEntry(
        entryNumber: Int,
        role: AiRole = _selectedRole.value,
        mode: String = "default"
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                _compositionStatus.value = CompositionStatus.Composing(entryNumber)
                _selectedComposition.value = entryRepo.composeEntry(entryNumber, role = role, mode = mode)
                _compositionStatus.value = CompositionStatus.Ready(entryNumber)
            } catch (e: Throwable) {
                _compositionStatus.value = CompositionStatus.Error(entryNumber, e.message ?: "Local composition failed")
            }
        }
    }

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
            _selectedEntry.value = entryRepo.getEntry(entryNumber)
            _selectedEntryRevisions.value = entryRepo.getRevisions(entryNumber)
            _selectedComposition.value = entryRepo.getComposition(entryNumber)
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

    fun openConcept(conceptNumber: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            _selectedConcept.value = conceptRepo.getConcept(conceptNumber)
            _selectedConceptEntries.value =
                conceptRepo.getEntriesForConcept(conceptNumber)
        }
    }

    fun clearSelectedConcept() {
        _selectedConcept.value = null
        _selectedConceptEntries.value = emptyList()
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
    data class Composing(val entryNumber: Int) : CompositionStatus()
    data class Ready(val entryNumber: Int) : CompositionStatus()
    data class Error(val entryNumber: Int, val message: String) : CompositionStatus()
}

sealed class ModelStatus {
    object Checking : ModelStatus()
    data class NotInstalled(val ramGb: Long, val freeStorageGb: Long) : ModelStatus()
    data class Downloading(val progress: Int) : ModelStatus()
    object Ready : ModelStatus()
    data class Incompatible(val reason: String) : ModelStatus()
    data class Error(val message: String) : ModelStatus()
}
