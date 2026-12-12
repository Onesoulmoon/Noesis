package com.necrosed.noesis.data.db.dao

import androidx.room.*
import com.necrosed.noesis.data.db.entity.*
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

    // ── search ──
    @RawQuery(observedEntities = [EntryEntity::class, EntryTagEntity::class, ConceptEntryRelationEntity::class, ConceptEntity::class])
    fun searchRaw(query: androidx.sqlite.db.SupportSQLiteQuery): Flow<List<EntryEntity>>

    @Query("SELECT t.tag AS tag, COUNT(*) AS n FROM entry_tags t JOIN entries e ON e.entry_number = t.entry_number WHERE e.status = 'ACTIVE' GROUP BY t.tag ORDER BY n DESC, t.tag LIMIT :limit")
    fun observeTopTags(limit: Int): Flow<List<TagCount>>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertSearch(h: SearchHistoryEntity)
    @Query("SELECT query FROM search_history ORDER BY searched_at DESC LIMIT :n") fun observeSearchHistory(n: Int): Flow<List<String>>
    @Query("DELETE FROM search_history") suspend fun clearSearchHistory()
    @Query("DELETE FROM search_history WHERE query NOT IN (SELECT query FROM search_history ORDER BY searched_at DESC LIMIT 30)") suspend fun trimSearchHistory()

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun touchRecent(r: RecentEntryEntity)
    @Query("SELECT e.* FROM entries e JOIN recent_entries r ON r.entry_number = e.entry_number WHERE e.status = 'ACTIVE' ORDER BY r.accessed_at DESC LIMIT :n")
    fun observeRecent(n: Int): Flow<List<EntryEntity>>
    @Query("DELETE FROM recent_entries WHERE entry_number NOT IN (SELECT entry_number FROM recent_entries ORDER BY accessed_at DESC LIMIT 30)") suspend fun trimRecent()

    @Query("SELECT * FROM entries WHERE status = 'ACTIVE' AND LOWER(content) LIKE :pattern ESCAPE '\\'")
    suspend fun findByContentLike(pattern: String): List<EntryEntity>

    // ── export / import / stats / review ──
    @Query("SELECT * FROM entries WHERE status IN ('ACTIVE','ARCHIVED') ORDER BY created_at ASC")
    suspend fun getAllExportable(): List<EntryEntity>

    @Query("SELECT * FROM entry_tags") suspend fun getAllTags(): List<EntryTagEntity>

    @Query("SELECT COUNT(*) FROM entries WHERE created_at = :ts AND content = :content") suspend fun countByContentAt(content: String, ts: Long): Int
    @Query("SELECT COUNT(*) FROM entries WHERE content = :content AND status != 'PURGED'") suspend fun countByContent(content: String): Int

    @Query("SELECT strftime('%Y-%m-%d', created_at / 1000, 'unixepoch', 'localtime') AS day, COUNT(*) AS n FROM entries WHERE status IN ('ACTIVE','ARCHIVED') AND created_at >= :since GROUP BY day")
    suspend fun activityByDay(since: Long): List<DayCount>

    @Query("SELECT entry_type AS label, COUNT(*) AS n FROM entries WHERE status = 'ACTIVE' GROUP BY entry_type ORDER BY n DESC")
    suspend fun typeCounts(): List<LabelCount>

    @Query("SELECT COALESCE(SUM(LENGTH(content) - LENGTH(REPLACE(content, ' ', '')) + 1), 0) FROM entries WHERE status = 'ACTIVE'")
    suspend fun totalWords(): Long

    @Query("SELECT * FROM entries WHERE status = 'ACTIVE' AND created_at >= :start AND created_at < :end ORDER BY created_at ASC")
    suspend fun getBetween(start: Long, end: Long): List<EntryEntity>

    @Query("""SELECT c.label AS label, COUNT(*) AS n FROM concept_entry_relations r
        JOIN concepts c ON c.concept_number = r.concept_number
        JOIN entries e ON e.entry_number = r.entry_number
        WHERE e.status = 'ACTIVE' AND e.created_at >= :start AND e.created_at < :end
        GROUP BY c.concept_number ORDER BY n DESC LIMIT 8""")
    suspend fun conceptsForRange(start: Long, end: Long): List<LabelCount>

    @Query("SELECT * FROM entries WHERE status = 'ACTIVE' ORDER BY RANDOM() LIMIT 1")
    suspend fun randomActive(): EntryEntity?

    /** Older entries that share concepts with entry [n], most shared first. */
    @Query("""SELECT e.* FROM entries e JOIN concept_entry_relations r ON r.entry_number = e.entry_number
        WHERE e.status = 'ACTIVE' AND e.entry_number != :n
          AND e.created_at < (SELECT created_at FROM entries WHERE entry_number = :n)
          AND r.concept_number IN (SELECT concept_number FROM concept_entry_relations WHERE entry_number = :n)
        GROUP BY e.entry_number ORDER BY COUNT(*) DESC, e.created_at DESC LIMIT :limit""")
    suspend fun relatedOlder(n: Int, limit: Int): List<EntryEntity>

    /** Old entries about concepts you've written about recently (random pick). */
    @Query("""SELECT e.* FROM entries e JOIN concept_entry_relations r ON r.entry_number = e.entry_number
        WHERE e.status = 'ACTIVE' AND e.created_at < :olderThan
          AND r.concept_number IN (SELECT r2.concept_number FROM concept_entry_relations r2
                JOIN entries e2 ON e2.entry_number = r2.entry_number WHERE e2.status = 'ACTIVE' AND e2.created_at >= :since)
        GROUP BY e.entry_number ORDER BY RANDOM() LIMIT :limit""")
    suspend fun resurface(since: Long, olderThan: Long, limit: Int): List<EntryEntity>

    // ── bulk ──
    @Query("UPDATE entries SET status = :status WHERE entry_number IN (:numbers)") suspend fun updateStatusBulk(numbers: List<Int>, status: String)
    @Query("UPDATE entries SET is_pinned = :pinned WHERE entry_number IN (:numbers)") suspend fun setPinnedBulk(numbers: List<Int>, pinned: Boolean)
    @Query("UPDATE entries SET entry_type = :type, last_modified_at = :ts WHERE entry_number IN (:numbers)") suspend fun setTypeBulk(numbers: List<Int>, type: String, ts: Long)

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

data class TagCount(val tag: String, val n: Int)

data class DayCount(val day: String, val n: Int)
data class LabelCount(val label: String, val n: Int)
