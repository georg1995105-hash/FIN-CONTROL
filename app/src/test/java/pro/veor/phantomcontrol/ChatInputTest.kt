package pro.veor.phantomcontrol

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class ChatInputTest {
    @Test fun largeDevelopmentProjectionRemainsBoundedAndDoesNotExtendLocalOperations() {
        val text="Поручение ".repeat(800)
        assertTrue(taskTitleFits("development",text))
        assertFalse(taskTitleFits("diagnose",text))
        assertFalse(taskTitleFits("development","я".repeat(MAX_DEVELOPMENT_INPUT_CHARS)))
    }
    @Test fun countsActualUnicodeAndEscapingWithoutSplittingSurrogates() {
        assertTrue(chatInputFits("я".repeat(14000)))
        assertTrue(chatInputFits("x".repeat(MAX_CHAT_INPUT_CHARS)))
        assertTrue(chatInputFits("😀".repeat(8000)))
        assertFalse(chatInputFits("😀".repeat(8192)))
        assertFalse(chatInputFits("я".repeat(MAX_CHAT_INPUT_CHARS)))
        assertFalse(chatInputFits("\u0001".repeat(6000)))
        assertFalse(chatInputFits("\uD800"));assertFalse(chatInputFits("\uDC00"))
    }
    @Test fun preservesDraftButDoesNotSendLongInputToOldServer() {
        val text="я".repeat(14000)
        assertEquals(text,DraftTexts(chat=text).chat)
        val p=PendingRequest(UUID.randomUUID().toString(),"chat","fixture",text,null)
        val s=Snapshot(emptyList(),listOf(Capability("chat",listOf("fixture"))),emptyList(),"","disabled",
            setOf("durable_outbox_v1"),UUID.randomUUID().toString())
        assertFalse(OfflinePolicy.maySend(p,s))
        assertTrue(OfflinePolicy.maySend(p,s.copy(features=s.features+"long_inputs_v1")))
        assertEquals(4000,chatInputLimit(s.features))
        assertTrue(taskTitleFits("chat",text));assertFalse(taskTitleFits("diagnose",text))
        assertEquals(text,readChatText(text.byteInputStream()))
    }
}
