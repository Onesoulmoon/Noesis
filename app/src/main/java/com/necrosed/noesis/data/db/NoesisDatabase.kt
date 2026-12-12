package com.necrosed.noesis.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import net.sqlcipher.database.SQLiteDatabase
import net.sqlcipher.database.SupportFactory
import com.necrosed.noesis.data.db.dao.ConceptDao
import com.necrosed.noesis.data.db.dao.EntryDao
import com.necrosed.noesis.data.db.dao.CompositionDao
import com.necrosed.noesis.data.db.entity.*
import com.necrosed.noesis.security.KeystoreManager

// ═══════════════════════════════════════════════════════════════
// NOESIS — ENCRYPTED DATABASE
//
// Room over SQLCipher. The database file is encrypted at rest.
// The passphrase is generated once by SecureRandom, stored in
// EncryptedSharedPreferences (Android Keystore backed), and
// never appears in plaintext outside of KeystoreManager.
//
// noesis_archive.db is the only persistent state in the app.
// No cloud. No analytics. No logs. The archive stays local.
// ═══════════════════════════════════════════════════════════════

@Database(
    entities = [
        EntryEntity::class,
        EntryRevisionEntity::class,
        EntrySequenceEntity::class,
        ConceptEntity::class,
        ConceptEntryRelationEntity::class,
        CompositionEntity::class,
        CompositionSectionEntity::class,
        CompositionQuestionEntity::class, EntryTagEntity::class, DraftEntity::class, SearchHistoryEntity::class, RecentEntryEntity::class],
    version = 8,
    exportSchema = true
)
abstract class NoesisDatabase : RoomDatabase() {

    abstract fun entryDao(): EntryDao
    abstract fun conceptDao(): ConceptDao
    abstract fun compositionDao(): CompositionDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS compositions (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, entry_number INTEGER NOT NULL, title TEXT NOT NULL, subtitle TEXT, keyInsight TEXT, rawJson TEXT NOT NULL, modelId TEXT NOT NULL, status TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_compositions_entry_number ON compositions(entry_number)")
                db.execSQL("CREATE TABLE IF NOT EXISTS composition_sections (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, composition_id INTEGER NOT NULL, position INTEGER NOT NULL, type TEXT NOT NULL, title TEXT NOT NULL, content TEXT NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_composition_sections_composition_id ON composition_sections(composition_id)")
                db.execSQL("CREATE TABLE IF NOT EXISTS composition_questions (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, composition_id INTEGER NOT NULL, position INTEGER NOT NULL, question TEXT NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_composition_questions_composition_id ON composition_questions(composition_id)")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE composition_sections ADD COLUMN interpretation TEXT")
                db.execSQL("ALTER TABLE composition_sections ADD COLUMN source_fragments TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE composition_sections ADD COLUMN epistemic_status TEXT")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE compositions ADD COLUMN role TEXT NOT NULL DEFAULT 'SYNTHESIS'")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS index_entries_status_created_at ON entries(status, created_at)")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE entries ADD COLUMN entry_type TEXT NOT NULL DEFAULT 'THOUGHT'")
                db.execSQL("ALTER TABLE entries ADD COLUMN is_pinned INTEGER NOT NULL DEFAULT 0")
                db.execSQL("DROP INDEX IF EXISTS index_entries_status_created_at")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_entries_status_is_pinned_created_at ON entries(status, is_pinned, created_at)")
                db.execSQL("CREATE TABLE IF NOT EXISTS entry_tags (entry_number INTEGER NOT NULL, tag TEXT NOT NULL, PRIMARY KEY(entry_number, tag))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_entry_tags_tag ON entry_tags(tag)")
                db.execSQL("CREATE TABLE IF NOT EXISTS drafts (id INTEGER NOT NULL, content TEXT NOT NULL, entry_type TEXT, updated_at INTEGER NOT NULL, PRIMARY KEY(id))")
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS search_history (query TEXT NOT NULL, searched_at INTEGER NOT NULL, PRIMARY KEY(query))")
                db.execSQL("CREATE TABLE IF NOT EXISTS recent_entries (entry_number INTEGER NOT NULL, accessed_at INTEGER NOT NULL, PRIMARY KEY(entry_number))")
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE concepts ADD COLUMN description TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE concepts ADD COLUMN aliases TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE concepts ADD COLUMN is_manual INTEGER NOT NULL DEFAULT 0")
            }
        }

        private const val DB_NAME = "noesis_archive.db"

        @Volatile
        private var INSTANCE: NoesisDatabase? = null

        fun getInstance(context: Context): NoesisDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: buildDatabase(context).also { INSTANCE = it }
            }
        }

        private fun buildDatabase(context: Context): NoesisDatabase {
            val passphrase = KeystoreManager.getOrCreatePassphrase(context)
            val factory = SupportFactory(
                SQLiteDatabase.getBytes(passphrase),
                null,
                false
            )
            // Wipe the passphrase from memory after handing to SQLCipher
            KeystoreManager.wipeCharArray(passphrase)

            return Room.databaseBuilder(
                context.applicationContext,
                NoesisDatabase::class.java,
                DB_NAME
            )
                .openHelperFactory(factory)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
                .build()
        }
    }
}
