package app.glaud.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

internal sealed interface Block {
    data class Heading(val level: Int, val text: String) : Block
    data class Item(val bullet: String, val depth: Int, val text: String) : Block
    data class Paragraph(val text: String) : Block
}

/** The small part of Markdown that summaries use: headings, lists, checklists and paragraphs. */
internal fun parseMarkdown(text: String): List<Block> = text.lines().filter { it.isNotBlank() }.map { line ->
    val trimmed = line.trim()
    val depth = (line.length - line.trimStart().length) / 2
    val heading = Regex("(#{1,6})\\s+(.*)").matchEntire(trimmed)
    val task = Regex("[-*•]\\s+\\[([ xX])]\\s+(.*)").matchEntire(trimmed)
    val bullet = Regex("[-*•]\\s+(.*)").matchEntire(trimmed)
    val numbered = Regex("(\\d+[.)])\\s+(.*)").matchEntire(trimmed)
    when {
        heading != null -> Block.Heading(heading.groupValues[1].length, heading.groupValues[2].trimEnd(':', '#', ' '))
        task != null -> Block.Item(if (task.groupValues[1] == " ") "☐" else "☑", depth, task.groupValues[2])
        bullet != null -> Block.Item("•", depth, bullet.groupValues[1])
        numbered != null -> Block.Item(numbered.groupValues[1], depth, numbered.groupValues[2])
        else -> Block.Paragraph(trimmed)
    }
}

/** Handles `**bold**`, `*italic*` and `` `code` ``. Unmatched symbols stay as they are. */
internal fun inline(text: String): AnnotatedString = buildAnnotatedString {
    var last = 0
    for (match in Regex("\\*\\*(.+?)\\*\\*|`(.+?)`|(?<![*\\w])\\*(?!\\s)(.+?)(?<!\\s)\\*(?!\\w)").findAll(text)) {
        append(text.substring(last, match.range.first))
        val (bold, code, italic) = match.destructured
        when {
            bold.isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(bold) }
            code.isNotEmpty() -> append(code)
            else -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(italic) }
        }
        last = match.range.last + 1
    }
    append(text.substring(last))
}

@Composable
fun Markdown(text: String, modifier: Modifier = Modifier) = SelectionContainer {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (block in parseMarkdown(text)) {
            when (block) {
                is Block.Heading -> Text(
                    inline(block.text), Modifier.padding(top = 12.dp),
                    style = if (block.level <= 2) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                )
                is Block.Item -> Row(Modifier.padding(start = (block.depth * 16).dp)) {
                    Text(block.bullet, Modifier.width(24.dp), color = MaterialTheme.colorScheme.primary)
                    Text(inline(block.text), style = MaterialTheme.typography.bodyLarge)
                }
                is Block.Paragraph -> Text(inline(block.text), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
