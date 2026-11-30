package pro.veor.phantomcontrol

import org.junit.Assert.*
import org.junit.Test

class QuickBuiltinTest {
    private val id="00000000-0000-4000-8000-000000000001"
    @Test fun nativeReportUsesFixedScopeWithoutModelAndPreservesMissingSource() {
        val monitor=QuickBuiltin(id,"monitor",listOf("health"),true,null).validate(listOf("health"))
        assertEquals("MONITOR",monitor.title)
        assertEquals("no_ai",monitor.definition().settings?.mode)
        assertNull(monitor.definition().settings?.profile)
        val missing=QuickBuiltin(id,"panel",listOf("panel"),false,"source_not_configured").validate(listOf("health"))
        assertFalse(missing.available)
        assertTrue(runCatching{missing.copy(available=true,reason=null).validate(listOf("health"))}.isFailure)
    }
    @Test fun unqualifiedRepairCannotBeEnabledOrTurnedIntoAnArbitraryOperation() {
        val repair=QuickBuiltin(id,"fix_all",emptyList(),false,"reviewed_executor_not_available")
        assertFalse(repair.validate(emptyList()).available)
        for(changed in listOf(repair.copy(available=true),repair.copy(reason=null),
            repair.copy(steps=listOf("health")),repair.copy(key="shell")))
            assertTrue(runCatching{changed.validate(listOf("health"))}.isFailure)
        assertTrue(runCatching{QuickBuiltin(id,"monitor",listOf("panel"),true,null).validate(listOf("panel"))}.isFailure)
    }
}
