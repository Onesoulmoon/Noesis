package com.necrosed.noesis.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** What kind of note an entry is. Stored as its name; unknown values fall back to THOUGHT. */
object EntryType {
    const val THOUGHT = "THOUGHT"
    const val IDEA = "IDEA"
    const val QUESTION = "QUESTION"
    const val OBSERVATION = "OBSERVATION"
    const val REFLECTION = "REFLECTION"
    const val RESEARCH = "RESEARCH"

    val all = listOf(THOUGHT, IDEA, QUESTION, OBSERVATION, REFLECTION, RESEARCH)
    fun normalize(t: String?): String = all.firstOrNull { it == t?.uppercase() } ?: THOUGHT
}

/** #hashtags found in an entry's text. */
@Entity(
    tableName = "entry_tags",
    primaryKeys = ["entry_number", "tag"],
    indices = [Index(value = ["tag"])]
)
data class EntryTagEntity(
    @ColumnInfo(name = "entry_number") val entryNumber: Int,
    @ColumnInfo(name = "tag") val tag: String
)

/**
 * The unsent text in the capture box, stored in the same encrypted database as everything else
 * (never in plain preferences). Single row, id = 1.
 */
@Entity(tableName = "drafts")
data class DraftEntity(
    @PrimaryKey val id: Int = 1,
    @ColumnInfo(name = "content") val content: String,
    @ColumnInfo(name = "entry_type") val entryType: String?,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)

/** Recent searches (kept in the encrypted database, newest first, capped at 30). */
@Entity(tableName = "search_history")
data class SearchHistoryEntity(
    @PrimaryKey @ColumnInfo(name = "query") val query: String,
    @ColumnInfo(name = "searched_at") val searchedAt: Long
)

/** Entries opened recently. */
@Entity(tableName = "recent_entries")
data class RecentEntryEntity(
    @PrimaryKey @ColumnInfo(name = "entry_number") val entryNumber: Int,
    @ColumnInfo(name = "accessed_at") val accessedAt: Long
)
