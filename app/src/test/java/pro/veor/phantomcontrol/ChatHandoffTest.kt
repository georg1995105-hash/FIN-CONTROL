package pro.veor.phantomcontrol

import org.junit.Assert.*
import org.junit.Test

class ChatHandoffTest {
    @Test fun longAnswerHandoffPreservesTheWholeOwnerDraftAndLabelsContextReduction() {
        val draft="я".repeat(4000)
        val value=prepareDevelopmentHandoff(draft,"question","a".repeat(12000))
        assertEquals(draft,value.text);assertTrue(value.reduced);assertTrue(value.draftOnly)
        val excerpt=prepareDevelopmentHandoff("","x"+"😀".repeat(2000),"😀".repeat(6000))
        assertTrue(excerpt.text.length<=4000);assertTrue(excerpt.reduced);assertFalse(excerpt.draftOnly)
        assertTrue(excerpt.text.contains("Контекст сокращён"))
        assertEquals(excerpt.text,String(excerpt.text.toByteArray(Charsets.UTF_8),Charsets.UTF_8))
        assertTrue(chatHandoffText("", "question", "a".repeat(12000), true).length>12000)
    }

    @Test fun longOwnerDraftIsExplicitlyExcerptedForBoundedDevelopmentWithoutLosingOriginal() {
        val draft="я".repeat(14000)
        val value=prepareDevelopmentHandoff(draft,null,null)
        assertTrue(value.draftExcerpt);assertTrue(value.text.length<=4000)
        assertTrue(value.text.contains("Выдержка из поручения"));assertEquals(14000,draft.length)
    }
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
