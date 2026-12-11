package com.necrosed.noesis.analysis

object Tags {
    // #word, not preceded by a word char or '#', 2–32 chars. Markdown headings ("# Title") don't match (space).
    private val regex = Regex("(?<![\\p{L}\\p{N}_#])#([\\p{L}\\p{N}_-]{2,32})")

    fun extract(text: String): List<String> =
        regex.findAll(text).map { it.groupValues[1].lowercase() }.distinct().toList()
}
