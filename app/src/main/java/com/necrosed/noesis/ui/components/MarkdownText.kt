package com.necrosed.noesis.ui.components

import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import com.necrosed.noesis.ui.theme.NoesisGray
import com.necrosed.noesis.ui.theme.NoesisPanelHigh
import com.necrosed.noesis.ui.theme.NoesisViolet

/**
 * Light Markdown for reading entries: # headings, **bold**, *italic*, `code`, ``` blocks,
 * - lists, > quotes and #tags. The stored text is never changed — this only affects display.
 */
@Composable
fun MarkdownText(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    val annotated = remember(text) { markdownToAnnotated(text) }
    SelectionContainer { Text(annotated, style = style, modifier = modifier) }
}

private val inlineRegex = Regex(
    "(\\*\\*[^*\\n]+\\*\\*)|(?<![\\w*])(\\*[^*\\n]+\\*)(?![\\w*])|(?<!\\w)(_[^_\\n]+_)(?!\\w)|(`[^`\\n]+`)|((?<![\\p{L}\\p{N}_#])#[\\p{L}\\p{N}_-]{2,32})"
)

fun markdownToAnnotated(src: String): AnnotatedString = buildAnnotatedString {
    var inCode = false
    val lines = src.split('\n')
    lines.forEachIndexed { idx, raw ->
        if (raw.trimStart().startsWith("```")) { inCode = !inCode; return@forEachIndexed }
        if (inCode) {
            withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = NoesisPanelHigh, fontSize = 13.sp)) { append(raw.ifEmpty { " " }) }
        } else {
            var line = raw
            var lineStyle: SpanStyle? = null
            val heading = Regex("^(#{1,3})\\s+(.*)$").find(line)
            when {
                heading != null -> {
                    line = heading.groupValues[2]
                    lineStyle = SpanStyle(fontWeight = FontWeight.Bold, fontSize = (20 - heading.groupValues[1].length * 2).sp)
                }
                Regex("^\\s*[-*+]\\s+").containsMatchIn(line) -> line = "• " + line.replace(Regex("^\\s*[-*+]\\s+"), "")
                line.startsWith("> ") -> {
                    line = "▎" + line.removePrefix("> ")
                    lineStyle = SpanStyle(fontStyle = FontStyle.Italic, color = NoesisGray)
                }
            }
            val emit: () -> Unit = {
                var last = 0
                for (m in inlineRegex.findAll(line)) {
                    append(line.substring(last, m.range.first))
                    val t = m.value
                    when {
                        t.startsWith("**") -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(t.removeSurrounding("**")) }
                        t.startsWith("`") -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = NoesisPanelHigh)) { append(t.removeSurrounding("`")) }
                        t.startsWith("#") -> withStyle(SpanStyle(color = NoesisViolet, fontWeight = FontWeight.Medium)) { append(t) }
                        else -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(t.substring(1, t.length - 1)) }
                    }
                    last = m.range.last + 1
                }
                append(line.substring(last))
            }
            if (lineStyle != null) withStyle(lineStyle) { emit() } else emit()
        }
        if (idx < lines.lastIndex) append('\n')
    }
}
