package pro.veor.phantomcontrol

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val draftLimit = MAX_CHAT_INPUT_CHARS
private const val byteLimit = 4 * draftLimit

internal fun readChatText(input: InputStream): String {
    val buffer = ByteArray(byteLimit + 1)
    var size = 0
    while (size < buffer.size) {
        val count = input.read(buffer, size, buffer.size - size)
        if (count <= 0) break
        size += count
    }
    require(size <= byteLimit)
    val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(buffer, 0, size)).toString()
        .removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
    require(text.isNotBlank() && chatInputFits(text))
    require(text.none { it != '\n' && it != '\t' && it.isISOControl() })
    return text
}

internal fun appendChatText(draft: String, text: String): String? =
    if (draft.isBlank()) text.takeIf { chatInputFits(it) }
    else (draft + "\n\n" + text).takeIf { chatInputFits(it) }

@Composable
internal fun ChatTextFile(enabled: Boolean, draft: String, onImport: (String) -> Unit) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    val currentDraft by rememberUpdatedState(draft)
    val canImport by rememberUpdatedState(enabled)
    val importDraft by rememberUpdatedState(onImport)
    var error by remember { mutableStateOf<String?>(null) }
    var reading by remember { mutableStateOf(false) }
    val selectFile = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val selected = uri?.takeIf { it.scheme == "content" } ?: return@rememberLauncherForActivityResult
        if (!canImport) return@rememberLauncherForActivityResult
        scope.launch {
            reading = true
            error = null
            try {
                val text = withContext(Dispatchers.IO) {
                    requireNotNull(resolver.openInputStream(selected)).use(::readChatText)
                }
                if (canImport) {
                    val combined = appendChatText(currentDraft, text)
                    if (combined != null) importDraft(combined)
                    else error = "Текст вместе с черновиком превышает лимит сообщения (16 384 символа, 32 КиБ)."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: CharacterCodingException) {
                error = "Выберите текстовый файл в кодировке UTF-8."
            } catch (_: Exception) {
                error = "Не удалось добавить текст. Проверьте файл и его размер."
            } finally {
                reading = false
            }
        }
    }
    TextButton(onClick = { selectFile.launch("text/*") }, enabled = enabled && !reading) {
        Text(if (reading) "Чтение файла…" else "Добавить текст из файла")
    }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
}
