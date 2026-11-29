package pro.veor.phantomcontrol

import org.junit.Assert.*
import org.junit.Test

class ChatHandoffTest {
    @Test fun draftOnlyByDefault() {
        assertEquals("new", chatHandoffText("new", "old", "answer", false))
        assertEquals("", chatHandoffText("", "old", "answer", false))
    }
    @Test fun explicitlySelectedPreviousTurn() {
        val value = chatHandoffText("new", "old", "answer", true)
        assertEquals("Предыдущий вопрос:\nold\n\nПредыдущий ответ:\nanswer\n\nНовое поручение:\nnew", value)
    }
    @Test fun missingContextNeverInvented() {
        assertEquals("new", chatHandoffText("new", null, "answer", true))
        assertEquals("new", chatHandoffText("new", "old", null, true))
        assertFalse(chatHandoffText("", "old", "answer", true).contains("Новое поручение"))
    }
}
