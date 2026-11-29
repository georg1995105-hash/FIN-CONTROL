package pro.veor.phantomcontrol

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatMarkdownTest {
    @Test fun keepsPlainTextAndCodeSeparate() {
        val input = "Ответ\n```kotlin\nprintln(42)\n```\nГотово"
        assertEquals(listOf(ChatBlock("Ответ"), ChatBlock("println(42)", "kotlin"),
            ChatBlock("Готово")), chatBlocks(input))
    }

    @Test fun preservesAnUnfinishedCodeBlock() {
        assertEquals(listOf(ChatBlock("val x = 42", "")), chatBlocks("```\nval x = 42"))
    }

    @Test fun leavesAnInlineFenceAsProse() {
        assertEquals(listOf(ChatBlock("текст ``` пример")), chatBlocks("текст ``` пример"))
    }
}
