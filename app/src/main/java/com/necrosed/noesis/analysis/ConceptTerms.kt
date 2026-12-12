package com.necrosed.noesis.analysis

/** Builds the matching data (stem + surface form) the analysis engine uses for a user-typed concept name or alias. */
object ConceptTerms {
    data class Term(val stem: String, val form: String)

    fun clean(text: String): String = text.replace("|", " ").trim().replace(Regex("\\s+"), " ")

    fun termFor(text: String, language: String = "en"): Term? {
        val t = clean(text).lowercase()
        if (t.length < 2) return null
        val words = t.split(" ")
        val stem = if (words.size == 1) {
            try { analyzerFor(language).stem(words[0]).ifBlank { words[0] } } catch (_: Exception) { words[0] }
        } else t                         // multi-word names are matched as phrases of the written text
        return Term(stem, t)
    }

    /** True if [term] appears in [text] as a whole word / phrase (Unicode aware). */
    fun appearsIn(term: String, text: String): Boolean =
        Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(term.lowercase()) + "(?![\\p{L}\\p{N}])").containsMatchIn(text.lowercase())
}
