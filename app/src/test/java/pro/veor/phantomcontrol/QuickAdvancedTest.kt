package pro.veor.phantomcontrol

import org.junit.Assert.*
import org.junit.Test

class QuickAdvancedTest {
    @Test fun retryKeepsOriginalRevisionAfterCatalogChanges() {
        val first=prepareQuickRun(null,4){"00000000-0000-4000-8000-000000000001"}
        assertSame(first,prepareQuickRun(first,7){error("No new ID during reconciliation")})
        assertEquals(4L,first.revision)
    }
    @Test fun incompleteAnalysisDraftCanBeRetainedUntilProfileIsChosen() {
        val draft=QuickEditorDraft(open=true,settings=QuickSettings(mode="analysis"))
        assertEquals("analysis",draft.settings.mode)
        assertTrue(runCatching{draft.settings.validate()}.isFailure)
        assertTrue(runCatching{QuickSettings(description="€".repeat(2800)).validate()}.isFailure)
    }
    @Test fun editingSettingsChangesSaveIdentityAndRetainsPreviousIntent() {
        val first=prepareQuickSave(null,"VPN",listOf("vpn"),setOf("vpn"),QuickSettings(scope="vpn")) {
            "00000000-0000-4000-8000-000000000001"
        }
        val changed=prepareQuickSave(first,"VPN",listOf("vpn"),setOf("vpn"),QuickSettings(description="Other intent",scope="vpn")) {
            "00000000-0000-4000-8000-000000000002"
        }
        assertNotEquals(first.id,changed.id)
        assertEquals("",first.settings?.description)
    }
}
