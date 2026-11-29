package pro.veor.phantomcontrol

import org.junit.Assert.*
import org.junit.Test

class QuickSaveRetryTest {
    private val allowed=setOf("health","quota","projects","update")
    private val id1="00000000-0000-4000-8000-000000000001"
    private val id2="00000000-0000-4000-8000-000000000002"

    @Test fun lostAcknowledgementReusesOriginalIdentity() {
        val first=prepareQuickSave(null," Check ",listOf("health"),allowed){id1}
        val retry=prepareQuickSave(first,"Check",listOf("health"),allowed) {
            fail("A retry must not allocate another ID")
            id2
        }
        assertSame(first,retry)
        assertEquals(id1,retry.id)
        assertEquals("Check",retry.title)
    }

    @Test fun editedDefinitionGetsNewIdentity() {
        val first=prepareQuickSave(null,"Check",listOf("health"),allowed){id1}
        val changed=prepareQuickSave(first,"Check",listOf("quota"),allowed){id2}
        assertEquals(id2,changed.id)
        assertEquals(listOf("health"),first.steps)
        assertEquals(listOf("quota"),changed.steps)
    }

    @Test fun rejectsInvalidOrAmbiguousRequests() {
        listOf(
            "" to listOf("health"),
            "check" to emptyList(),
            "check" to listOf("health","health"),
            "check" to listOf("shell"),
            "check" to listOf("health","quota","projects","update","health"),
        ).forEach { (title,steps) ->
            assertTrue(runCatching{prepareQuickSave(null,title,steps,allowed){id1}}.isFailure)
        }
        assertTrue(runCatching{
            prepareQuickSave(null,"check",listOf("health"),allowed){"not-a-uuid"}
        }.isFailure)
    }
}
