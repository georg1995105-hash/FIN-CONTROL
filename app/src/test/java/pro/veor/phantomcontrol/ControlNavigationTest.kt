package pro.veor.phantomcontrol

import org.junit.Assert.*
import org.junit.Test

class ControlNavigationTest {
    @Test fun tabsRetainNestedPagesAndBackReturnsToPreviousTab() {
        val menu = ControlNavigation().select(6).select(3).select(12)
        val chat = menu.select(2)
        assertEquals(2, chat.page)
        assertEquals(12, chat.select(6).page)
        assertEquals(menu, chat.back())
        assertEquals(3, menu.back().page)
        assertEquals(6, menu.back().back().page)
        assertEquals(0, menu.back().back().back().page)
    }
    @Test fun processRestorationPreservesEveryStack() {
        val state = ControlNavigation().select(6).select(5).select(8).select(9).select(2)
        assertEquals(state, ControlNavigation.restore(state.encode()))
        assertEquals(state, state.select(2))
    }
    @Test fun corruptedOrInvalidSavedStateFallsBackSafely() {
        for (value in listOf("", "9||0|2|8|6", "0||0|2|8|6,99", "0||0|2|8|6,2"))
            assertEquals(ControlNavigation(), ControlNavigation.restore(value))
    }
}
