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
    @Test fun pairingKeepsSettingsWhileStartupRestoresTheJournalAndReplacementDoesNotLeakIt() {
        val settings=ControlNavigation().select(6).select(3)
        assertEquals(settings,settings.bindJournal(null,"new",""))
        assertEquals(settings,settings.bindJournal(null,null,""))
        assertEquals(ControlNavigation().select(3),settings.bindJournal("old",null,""))
        val dialogs=ControlNavigation().select(2).select(10)
        assertEquals(dialogs,ControlNavigation().bindJournal(null,"cached",dialogs.encode()))
        assertEquals(ControlNavigation(),settings.bindJournal("old","new",""))
        assertEquals(ControlNavigation(),dialogs.bindJournal("cached",null,""))
        assertEquals(ControlNavigation(),dialogs.bindJournal("cached","cached",dialogs.encode(),true))
        assertEquals(dialogs,dialogs.bindJournal("cached","cached",settings.encode()))
    }
    @Test fun settingsAndDialogHistoryUseTheirOwningTabs() {
        val settings=ControlNavigation().select(3)
        assertEquals(3,settings.tab);assertEquals(3,settings.page)
        assertEquals(0,settings.select(0).page)
        val dialogs=settings.select(13)
        assertEquals(1,dialogs.tab);assertEquals(13,dialogs.page)
        assertEquals(3,dialogs.select(6).page)
        assertEquals(0,ControlNavigation.restore("0||0,3|2|8|6").select(0).page)
        assertEquals(3,ControlNavigation.restore("0||0,3|2|8|6").page)
    }
    @Test fun reportReturnsToItsOriginalPageAndSurvivesProcessRestoration() {
        for(origin in listOf(ControlNavigation(),ControlNavigation().select(7))) {
            val report=origin.select(14)
            assertEquals(origin.tab,report.tab)
            assertEquals(14,report.page)
            assertEquals(origin,ControlNavigation.restore(report.encode()).back())
        }
    }
    @Test fun corruptedOrInvalidSavedStateFallsBackSafely() {
        for (value in listOf("", "9||0|2|8|6", "0||0|2|8|6,99", "0||0|2|8|6,2"))
            assertEquals(ControlNavigation(), ControlNavigation.restore(value))
    }
}
