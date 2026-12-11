package com.necrosed.noesis.data.db.dao

import androidx.room.*
import com.necrosed.noesis.data.db.entity.DraftEntity
import com.necrosed.noesis.data.db.entity.EntryEntity
import com.necrosed.noesis.data.db.entity.EntryTagEntity
import com.necrosed.noesis.data.db.entity.EntryRevisionEntity
import com.necrosed.noesis.data.db.entity.EntrySequenceEntity
import com.necrosed.noesis.data.db.entity.EntryStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface EntryDao {

    // ─── SEQUENCE ───────────────────────────────────────────────

    @Query("SELECT * FROM entry_sequence WHERE id = 1")
    suspend fun getSequence(): EntrySequenceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSequence(seq: EntrySequenceEntity)

    @Transaction
    suspend fun nextEntryNumber(): Int {
        val seq = getSequence() ?: EntrySequenceEntity()
        val next = seq.nextEntryNumber
        upsertSequence(seq.copy(nextEntryNumber = next + 1))
        return next
    }

    @Transaction
    suspend fun nextConceptNumber(): Int {
        val seq = getSequence() ?: EntrySequenceEntity()
        val next = seq.nextConceptNumber
        upsertSequence(seq.copy(nextConceptNumber = next + 1))
        return next
    }

    // ─── INSERT ─────────────────────────────────────────────────

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEntry(entry: EntryEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRevision(revision: EntryRevisionEntity): Long

    // ─── QUERY ──────────────────────────────────────────────────

    @Query("SELECT * FROM entries WHERE status != 'PURGED' ORDER BY created_at DESC")
    fun observeAllActive(): Flow<List<EntryEntity>>

    @Query("SELECT * FROM entries ORDER BY created_at DESC")
    fun observeAll(): Flow<List<EntryEntity>>

    @Query("SELECT * FROM entries WHERE status = 'ACTIVE' ORDER BY created_at DESC")
    suspend fun getAllActive(): List<EntryEntity>

    @Query("SELECT * FROM entries WHERE entry_number = :number LIMIT 1")
    suspend fun getByNumber(number: Int): EntryEntity?

    @Query("""
        SELECT * FROM entries
        WHERE status != 'PURGED'
        AND content = :content
        AND created_at >= :since
        ORDER BY created_at DESC
        LIMIT 1
    """)
    suspend fun findRecentDuplicate(content: String, since: Long): EntryEntity?

    @Query("SELECT * FROM entries WHERE status = 'ACTIVE' ORDER BY is_pinned DESC, created_at DESC LIMIT :limit")
    suspend fun getRecent(limit: Int = 5): List<EntryEntity>

    @Query("SELECT COUNT(*) FROM entries WHERE status = 'ACTIVE'")
    suspend fun getActiveCount(): Int

    @Query("SELECT COUNT(*) FROM entries WHERE status = 'ACTIVE' AND is_unresolved = 1")
    suspend fun getUnresolvedCount(): Int

    // Stream query
    @Query("SELECT * FROM entries WHERE status = 'ACTIVE' ORDER BY created_at DESC")
    fun streamActive(): Flow<List<EntryEntity>>

    @Query("""
        SELECT * FROM entries
        WHERE status = 'ACTIVE'
        AND (content LIKE '%' || :query || '%')
        ORDER BY created_at DESC
    """)
    fun searchEntries(query: String): Flow<List<EntryEntity>>

    // Incremental loading: only the newest [limit] rows are held in memory.
    @Query("SELECT * FROM entries WHERE status = 'ACTIVE' ORDER BY created_at DESC LIMIT :limit")
    fun streamActiveLimited(limit: Int): Flow<List<EntryEntity>>

    @Query("""
        SELECT * FROM entries
        WHERE status = 'ACTIVE'
        AND (content LIKE '%' || :query || '%')
        ORDER BY is_pinned DESC, created_at DESC
        LIMIT :limit
    """)
    fun searchEntriesLimited(query: String, limit: Int): Flow<List<EntryEntity>>

    // ── pin / type / tags / draft ──
    @Query("UPDATE entries SET is_pinned = :pinned WHERE entry_number = :n")
    suspend fun setPinned(n: Int, pinned: Boolean)

    @Query("UPDATE entries SET entry_type = :type, last_modified_at = :ts WHERE entry_number = :n")
    suspend fun setType(n: Int, type: String, ts: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTags(tags: List<EntryTagEntity>)

    @Query("DELETE FROM entry_tags WHERE entry_number = :n")
    suspend fun deleteTags(n: Int)

    @Query("SELECT tag FROM entry_tags WHERE entry_number = :n ORDER BY tag")
    fun observeTags(n: Int): Flow<List<String>>

    @Query("SELECT COUNT(*) FROM entry_tags")
    suspend fun countTags(): Int

    @Query("SELECT * FROM drafts WHERE id = 1")
    suspend fun getDraft(): DraftEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDraft(d: DraftEntity)

    @Query("DELETE FROM drafts")
    suspend fun clearDraft()

    // Cheap reactive counter: re-emits only when the count changes, not on every row edit.
    @Query("SELECT COUNT(*) FROM entries WHERE status = 'ACTIVE'")
    fun observeActiveCount(): Flow<Int>

    // Entries referencing a concept (via relations)
    @Query("""
        SELECT e.* FROM entries e
        INNER JOIN concept_entry_relations r ON e.entry_number = r.entry_number
        WHERE r.concept_number = :conceptNumber
        AND e.status != 'PURGED'
        ORDER BY e.created_at DESC
    """)
    suspend fun getEntriesForConcept(conceptNumber: Int): List<EntryEntity>

    // ─── REVISIONS ──────────────────────────────────────────────

    @Query("""
        SELECT * FROM entry_revisions
        WHERE entry_number = :entryNumber
        ORDER BY revision_number ASC
    """)
    suspend fun getRevisions(entryNumber: Int): List<EntryRevisionEntity>

    @Query("""
        SELECT MAX(revision_number) FROM entry_revisions
        WHERE entry_number = :entryNumber
    """)
    suspend fun getLatestRevisionNumber(entryNumber: Int): Int?

    // ─── UPDATE ─────────────────────────────────────────────────

    @Query("""
        UPDATE entries
        SET status = :status, last_modified_at = :now
        WHERE entry_number = :entryNumber
    """)
    suspend fun updateStatus(entryNumber: Int, status: String, now: Long = System.currentTimeMillis())

    @Query("""
        UPDATE entries
        SET is_unresolved = :unresolved, last_modified_at = :now
        WHERE entry_number = :entryNumber
    """)
    suspend fun updateUnresolved(entryNumber: Int, unresolved: Boolean, now: Long = System.currentTimeMillis())

    @Query("""
        UPDATE entries
        SET language = :language
        WHERE entry_number = :entryNumber
    """)
    suspend fun updateLanguage(entryNumber: Int, language: String)

    // ─── PURGE ──────────────────────────────────────────────────

    @Query("""
        UPDATE entries
        SET content = '', status = 'PURGED',
            purged_at = :now, last_modified_at = :now
        WHERE entry_number = :entryNumber
    """)
    suspend fun purgeEntry(entryNumber: Int, now: Long = System.currentTimeMillis())

    @Query("DELETE FROM entry_revisions WHERE entry_number = :entryNumber")
    suspend fun deleteRevisions(entryNumber: Int)

    // ─── STATS ──────────────────────────────────────────────────

    @Query("""
        SELECT COUNT(*) FROM entries
        WHERE status = 'ACTIVE'
        AND created_at >= :since
    """)
    suspend fun getCountSince(since: Long): Int

    @Query("SELECT * FROM entries WHERE status = 'ACTIVE' ORDER BY created_at ASC LIMIT 1")
    suspend fun getOldestActive(): EntryEntity?
}
