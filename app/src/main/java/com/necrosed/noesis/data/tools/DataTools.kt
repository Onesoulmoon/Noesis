package com.necrosed.noesis.data.tools

import androidx.sqlite.db.SimpleSQLiteQuery
import com.necrosed.noesis.data.db.NoesisDatabase
import com.necrosed.noesis.data.db.entity.EntryStatus
import com.necrosed.noesis.data.db.entity.EntryType
import com.necrosed.noesis.data.repository.EntryRepository
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

enum class ExportFormat(val label: String, val mime: String, val ext: String) {
    MARKDOWN("MARKDOWN (.zip)", "application/zip", "zip"),
    JSON("JSON", "application/json", "json"),
    TXT("PLAIN TEXT", "text/plain", "txt")
}

data class ImportReport(val added: Int, val skipped: Int, val failed: Int, val note: String = "")

/**
 * Export, encrypted backup/restore and Markdown import.
 * Exports are plain text on purpose (so other tools can read them); backups are encrypted with a password you choose.
 */
object DataTools {

    private fun iso(ms: Long) = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date(ms))
    private fun day(ms: Long) = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ms))
    private fun id(n: Int) = "N-" + n.toString().padStart(4, '0')

    // ─────────────────────────── EXPORT ───────────────────────────

    suspend fun export(db: NoesisDatabase, format: ExportFormat, out: OutputStream) {
        val entries = db.entryDao().getAllExportable()
        val tags = db.entryDao().getAllTags().groupBy({ it.entryNumber }, { it.tag })
        when (format) {
            ExportFormat.JSON -> out.write(buildJson(db, entries, tags).toString(2).toByteArray())
            ExportFormat.TXT -> out.write(buildString {
                entries.forEach { e ->
                    appendLine("${id(e.entryNumber)}  ${iso(e.createdAt)}  [${e.entryType}${if (e.status == EntryStatus.ARCHIVED) ", archived" else ""}]")
                    appendLine(e.content); appendLine(); appendLine("-".repeat(40)); appendLine()
                }
            }.toByteArray())
            ExportFormat.MARKDOWN -> ZipOutputStream(out).use { zip ->
                entries.forEach { e ->
                    zip.putNextEntry(ZipEntry("${day(e.createdAt)}_${id(e.entryNumber)}.md"))
                    zip.write(markdownFor(e.entryNumber, e.content, e.createdAt, e.lastModifiedAt, e.entryType, e.status, e.isPinned, e.isUnresolved, tags[e.entryNumber] ?: emptyList()).toByteArray())
                    zip.closeEntry()
                }
            }
        }
    }

    private fun markdownFor(n: Int, content: String, created: Long, modified: Long, type: String, status: String, pinned: Boolean, open: Boolean, tags: List<String>) = buildString {
        appendLine("---")
        appendLine("id: ${id(n)}"); appendLine("created: ${iso(created)}"); appendLine("modified: ${iso(modified)}")
        appendLine("type: ${type.lowercase(Locale.US)}"); appendLine("status: ${status.lowercase(Locale.US)}")
        appendLine("pinned: $pinned"); appendLine("open: $open")
        if (tags.isNotEmpty()) appendLine("tags: [${tags.joinToString(", ")}]")
        appendLine("---"); appendLine(); append(content); appendLine()
    }

    private suspend fun buildJson(db: NoesisDatabase, entries: List<com.necrosed.noesis.data.db.entity.EntryEntity>, tags: Map<Int, List<String>>): JSONObject {
        val concepts = db.conceptDao().getAll()
        val rel = db.conceptDao().getAllRelations()
        val label = concepts.associate { it.conceptNumber to it.label }
        return JSONObject().apply {
            put("format", "noesis-export"); put("version", 1); put("exported_at", iso(System.currentTimeMillis()))
            put("entries", JSONArray().also { arr -> entries.forEach { e -> arr.put(JSONObject().apply {
                put("id", id(e.entryNumber)); put("number", e.entryNumber); put("content", e.content)
                put("created_at", e.createdAt); put("modified_at", e.lastModifiedAt); put("language", e.language)
                put("type", e.entryType); put("status", e.status); put("pinned", e.isPinned); put("open", e.isUnresolved)
                put("tags", JSONArray(tags[e.entryNumber] ?: emptyList<String>()))
            }) } })
            put("concepts", JSONArray().also { arr -> concepts.forEach { c -> arr.put(JSONObject().apply {
                put("label", c.label); put("description", c.description); put("aliases", JSONArray(c.aliases.split("|").filter { it.isNotBlank() }))
                put("manual", c.isManual); put("mentions", c.observationCount); put("level", c.persistenceLevel)
            }) } })
            put("links", JSONArray().also { arr -> rel.forEach { r -> label[r.conceptNumber]?.let { l -> arr.put(JSONObject().apply { put("concept", l); put("entry", r.entryNumber) }) } } })
        }
    }

    // ─────────────────────────── BACKUP ───────────────────────────
    // File layout: "NOESISBK1" | salt(16) | iv(12) | AES-256-GCM( gzip( json ) ), key = PBKDF2-HMAC-SHA256(password, salt, 150k)
    // Restore MERGES into the current archive: existing entries are never overwritten or removed.

    private const val MAGIC = "NOESISBK1"

    private fun key(password: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, 150_000, 256)
        return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
    }

    suspend fun createBackup(db: NoesisDatabase, password: CharArray): ByteArray {
        val entries = db.entryDao().getAllExportable()
        val tags = db.entryDao().getAllTags().groupBy({ it.entryNumber }, { it.tag })
        val json = buildJson(db, entries, tags).toString().toByteArray()
        val gz = ByteArrayOutputStream().also { b -> GZIPOutputStream(b).use { it.write(json) } }.toByteArray()
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv)) }
        return MAGIC.toByteArray() + salt + iv + cipher.doFinal(gz)
    }

    /** Returns the decrypted JSON, or null if the password is wrong / the file is not a Noesis backup. */
    fun openBackup(bytes: ByteArray, password: CharArray): JSONObject? = try {
        val m = MAGIC.toByteArray()
        if (bytes.size < m.size + 28 || !bytes.copyOfRange(0, m.size).contentEquals(m)) null
        else {
            val salt = bytes.copyOfRange(m.size, m.size + 16); val iv = bytes.copyOfRange(m.size + 16, m.size + 28)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv)) }
            val gz = cipher.doFinal(bytes, m.size + 28, bytes.size - m.size - 28)
            JSONObject(String(GZIPInputStream(ByteArrayInputStream(gz)).readBytes()))
        }
    } catch (_: Exception) { null }

    /** Merge a decrypted backup (or a JSON export) into the archive. */
    suspend fun restore(db: NoesisDatabase, repo: EntryRepository, json: JSONObject): ImportReport {
        var added = 0; var skipped = 0; var failed = 0
        val arr = json.optJSONArray("entries") ?: return ImportReport(0, 0, 0, "No entries found in this file")
        val newNumbers = mutableListOf<Int>()
        for (i in 0 until arr.length()) {
            try {
                val o = arr.getJSONObject(i)
                val n = repo.importEntry(
                    content = o.getString("content"), createdAt = o.optLong("created_at", System.currentTimeMillis()),
                    modifiedAt = o.optLong("modified_at", System.currentTimeMillis()), status = o.optString("status", EntryStatus.ACTIVE),
                    language = o.optString("language"), unresolved = if (o.has("open")) o.getBoolean("open") else null,
                    type = o.optString("type").ifBlank { null }, pinned = o.optBoolean("pinned", false), dedupeByTime = true
                )
                if (n == null) skipped++ else { added++; newNumbers.add(n) }
            } catch (_: Exception) { failed++ }
        }
        // Concepts the user wrote by hand (names, descriptions, aliases) come back too
        val cr = com.necrosed.noesis.data.repository.ConceptRepository(db.conceptDao(), db.entryDao(), db)
        val concepts = json.optJSONArray("concepts")
        if (concepts != null) for (i in 0 until concepts.length()) {
            try {
                val o = concepts.getJSONObject(i)
                if (!o.optBoolean("manual", false) && o.optString("description").isBlank() && (o.optJSONArray("aliases")?.length() ?: 0) == 0) continue
                val label = o.getString("label")
                val existing = db.conceptDao().getAll().firstOrNull { it.label.equals(label, true) }?.conceptNumber
                    ?: cr.createManual(label, o.optString("description")) ?: continue
                if (o.optString("description").isNotBlank()) cr.setDescription(existing, o.getString("description"))
                o.optJSONArray("aliases")?.let { a -> for (k in 0 until a.length()) cr.addAlias(existing, a.getString(k)) }
            } catch (_: Exception) { }
        }
        // Concept links for the new entries are rebuilt by the normal analysis, not copied
        newNumbers.forEach { try { repo.analyzeCapturedEntry(it) } catch (_: Exception) {} }
        return ImportReport(added, skipped, failed, "Concept links were rebuilt by analysis.")
    }

    // ───────────────────── MARKDOWN IMPORT ─────────────────────

    data class ParsedNote(val body: String, val created: Long?, val type: String?, val tags: List<String>)

    fun parseMarkdown(text: String): ParsedNote {
        var body = text.trim(); var created: Long? = null; var type: String? = null; var tags = emptyList<String>()
        if (body.startsWith("---")) {
            val end = body.indexOf("\n---", 3)
            if (end > 0) {
                val fm = body.substring(3, end)
                body = body.substring(end + 4).trim()
                for (line in fm.lines()) {
                    val kv = line.split(":", limit = 2); if (kv.size < 2) continue
                    val k = kv[0].trim().lowercase(Locale.US); val v = kv[1].trim().trim('"')
                    when (k) {
                        "created", "date", "created_at" -> created = parseDate(v)
                        "type" -> type = EntryType.all.firstOrNull { it.equals(v, true) }
                        "tags" -> tags = v.trim('[', ']').split(",").map { it.trim().trim('"', '\'', '#') }.filter { it.isNotBlank() }
                    }
                }
            }
        }
        return ParsedNote(body, created, type, tags)
    }

    private fun parseDate(v: String): Long? {
        for (f in listOf("yyyy-MM-dd'T'HH:mm:ssZ", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd")) {
            try { return SimpleDateFormat(f, Locale.US).parse(v)?.time } catch (_: Exception) { }
        }
        return v.toLongOrNull()
    }

    suspend fun importMarkdown(repo: EntryRepository, texts: List<String>): ImportReport {
        var added = 0; var skipped = 0; var failed = 0
        val numbers = mutableListOf<Int>()
        for (t in texts) {
            try {
                val p = parseMarkdown(t)
                if (p.body.isBlank()) { skipped++; continue }
                val withTags = if (p.tags.isEmpty()) p.body else p.body + "\n\n" + p.tags.joinToString(" ") { "#$it" }
                val now = System.currentTimeMillis()
                val n = repo.importEntry(withTags, p.created ?: now, p.created ?: now, EntryStatus.ACTIVE, null, null, p.type, false, dedupeByTime = false)
                if (n == null) skipped++ else { added++; numbers.add(n) }
            } catch (_: Exception) { failed++ }
        }
        numbers.forEach { try { repo.analyzeCapturedEntry(it) } catch (_: Exception) {} }
        return ImportReport(added, skipped, failed)
    }
}

// ───────────────────── INTEGRITY ─────────────────────

data class IntegrityIssue(val label: String, val count: Int, val repairable: Boolean)
data class IntegrityReport(val databaseOk: Boolean, val databaseMessage: String, val issues: List<IntegrityIssue>)

object IntegrityChecker {

    private fun scalar(db: NoesisDatabase, sql: String): Int =
        db.query(SimpleSQLiteQuery(sql)).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    fun check(db: NoesisDatabase): IntegrityReport {
        val msg = db.query(SimpleSQLiteQuery("PRAGMA integrity_check")).use { c -> if (c.moveToFirst()) c.getString(0) else "no result" }
        val issues = listOf(
            IntegrityIssue("Concept links pointing at missing entries", scalar(db, "SELECT COUNT(*) FROM concept_entry_relations r LEFT JOIN entries e ON e.entry_number = r.entry_number WHERE e.entry_number IS NULL"), true),
            IntegrityIssue("Concept links pointing at missing concepts", scalar(db, "SELECT COUNT(*) FROM concept_entry_relations r LEFT JOIN concepts c ON c.concept_number = r.concept_number WHERE c.concept_number IS NULL"), true),
            IntegrityIssue("Tags of missing entries", scalar(db, "SELECT COUNT(*) FROM entry_tags t LEFT JOIN entries e ON e.entry_number = t.entry_number WHERE e.entry_number IS NULL"), true),
            IntegrityIssue("Compositions of missing entries", scalar(db, "SELECT COUNT(*) FROM compositions c LEFT JOIN entries e ON e.entry_number = c.entry_number WHERE e.entry_number IS NULL"), true),
            IntegrityIssue("Concepts whose mention count disagrees with their links", scalar(db, "SELECT COUNT(*) FROM concepts c WHERE c.observation_count != (SELECT COUNT(*) FROM concept_entry_relations r WHERE r.concept_number = c.concept_number)"), true),
            IntegrityIssue("Purged entries that still hold text", scalar(db, "SELECT COUNT(*) FROM entries WHERE status = 'PURGED' AND LENGTH(content) > 0"), true)
        ).filter { it.count > 0 }
        return IntegrityReport(msg.equals("ok", true), msg, issues)
    }

    /** Only removes rows that point at nothing and recounts derived numbers. Never touches an entry's text. */
    fun repair(db: NoesisDatabase) {
        val w = db.openHelper.writableDatabase
        w.beginTransaction()
        try {
            w.execSQL("DELETE FROM concept_entry_relations WHERE entry_number NOT IN (SELECT entry_number FROM entries)")
            w.execSQL("DELETE FROM concept_entry_relations WHERE concept_number NOT IN (SELECT concept_number FROM concepts)")
            w.execSQL("DELETE FROM entry_tags WHERE entry_number NOT IN (SELECT entry_number FROM entries)")
            w.execSQL("DELETE FROM compositions WHERE entry_number NOT IN (SELECT entry_number FROM entries)")
            w.execSQL("UPDATE concepts SET observation_count = (SELECT COUNT(*) FROM concept_entry_relations r WHERE r.concept_number = concepts.concept_number)")
            w.execSQL("UPDATE entries SET content = '' WHERE status = 'PURGED' AND LENGTH(content) > 0")
            w.setTransactionSuccessful()
        } finally { w.endTransaction() }
    }
}
