package pro.veor.phantomcontrol

import android.content.ClipData
import android.content.ClipboardManager
import android.os.PersistableBundle
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

internal data class ChatBlock(val text: String, val language: String? = null)

internal fun chatBlocks(message: String): List<ChatBlock> {
    val blocks = mutableListOf<ChatBlock>()
    val lines = mutableListOf<String>()
    var language: String? = null
    fun flush() {
        if (lines.isNotEmpty()) blocks += ChatBlock(lines.joinToString("\n"), language)
        lines.clear()
    }
    for (line in message.lines()) {
        if (line.startsWith("```") && (language == null || line.trim() == "```")) {
            flush()
            language = if (language == null) line.drop(3).trim().take(24) else null
        } else {
            lines += line
        }
    }
    flush()
    return blocks
}

private val inlinePattern = Regex("""`([^`]+)`|\*\*([^*]+)\*\*|\*([^*\n]+)\*""")

private fun lineText(line: String) = buildAnnotatedString {
    val heading = Regex("^#{1,6} +").find(line)
    val raw = if (heading == null) line else line.drop(heading.value.length)
    val value = raw.replaceFirst(Regex("^[-*] +"), "• ")
    fun content() {
        var end = 0
        inlinePattern.findAll(value).forEach { hit ->
            append(value.substring(end, hit.range.first))
            when {
                hit.groups[1] != null -> withStyle(SpanStyle(fontFamily=FontFamily.Monospace)) {
                    append(hit.groupValues[1])
                }
                hit.groups[2] != null -> withStyle(SpanStyle(fontWeight=FontWeight.Bold)) {
                    append(hit.groupValues[2])
                }
                else -> withStyle(SpanStyle(fontStyle=FontStyle.Italic)) { append(hit.groupValues[3]) }
            }
            end = hit.range.last + 1
        }
        append(value.substring(end))
    }
    if (heading == null) content() else withStyle(SpanStyle(fontWeight=FontWeight.Bold)) { content() }
}

@Composable
internal fun ChatMarkdown(message: String) {
    val blocks = remember(message) { chatBlocks(message) }
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    SelectionContainer {
        Column(Modifier.padding(horizontal=14.dp, vertical=11.dp),
            verticalArrangement=Arrangement.spacedBy(8.dp)) {
            blocks.forEach { block ->
                if (block.language == null) {
                    val formatted = remember(block.text) {
                        buildAnnotatedString {
                            block.text.lines().forEachIndexed { index, line ->
                                if (index > 0) append("\n")
                                append(lineText(line))
                            }
                        }
                    }
                    Text(formatted, style=MaterialTheme.typography.bodyLarge)
                } else {
                    Surface(shape=MaterialTheme.shapes.medium, color=MaterialTheme.colorScheme.surfaceContainerLow) {
                        Column(Modifier.fillMaxWidth().padding(horizontal=10.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween) {
                                Text(block.language.ifBlank { "Код" }, Modifier.padding(top=14.dp),
                                    style=MaterialTheme.typography.labelSmall)
                                TextButton(
                                    onClick={
                                        clipboard?.setPrimaryClip(ClipData.newPlainText("Код", block.text).apply {
                                            description.extras =
                                                PersistableBundle().apply {
                                                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                                                }
                                        })
                                    },
                                    enabled=clipboard!=null,
                                ) { Text("Копировать") }
                            }
                            Text(block.text, Modifier.horizontalScroll(rememberScrollState()).padding(bottom=10.dp),
                                fontFamily=FontFamily.Monospace, style=MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}
