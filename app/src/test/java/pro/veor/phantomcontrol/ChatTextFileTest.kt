package pro.veor.phantomcontrol

import java.io.ByteArrayInputStream
import java.nio.charset.CharacterCodingException
import org.junit.Assert.*
import org.junit.Test

class ChatTextFileTest {
    @Test fun importsUtf8TextWithoutLosingTheExistingDraft() {
        val file = "\uFEFFСтрока 1\r\nСтрока 2".byteInputStream()
        assertEquals("Вопрос\n\nСтрока 1\nСтрока 2", appendChatText("Вопрос", readChatText(file)))
    }

    @Test fun rejectsOversizeBinaryAndInvalidUtf8() {
        assertThrows(IllegalArgumentException::class.java) { readChatText("я".repeat(MAX_CHAT_INPUT_CHARS+1).byteInputStream()) }
        assertThrows(IllegalArgumentException::class.java) { readChatText("word\u0000".byteInputStream()) }
        assertThrows(CharacterCodingException::class.java) {
            readChatText(ByteArrayInputStream(byteArrayOf(0xC3.toByte(), 0x28)))
        }
        assertNull(appendChatText("x".repeat(MAX_CHAT_INPUT_CHARS-1), "y"))
    }
}
