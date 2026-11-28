package pro.veor.phantomcontrol
import org.junit.Assert.*
import org.junit.Test

class AssessmentTest {
    @Test fun faultCannotDisappearBehindMissingEvidence(){
        val services=listOf(ServiceStatus("Payments","failed",""),ServiceStatus("VPN","unknown",""))
        val a=Assessment("confirmed_faults",false,listOf(AssessmentFinding("Payments","failed","investigate_cause"),AssessmentFinding("VPN","unknown","obtain_current_evidence")))
        assertEquals(a,a.validate(services))
        assertTrue(runCatching{a.copy(state="no_fault_observed").validate(services)}.isFailure)
        assertTrue(runCatching{a.copy(findings=a.findings.take(1)).validate(services)}.isFailure)
        assertTrue(runCatching{a.copy(coverageComplete=true).validate(services)}.isFailure)
    }
    @Test fun cachedEventPagesAreBoundedValidatedAndReplaced(){
        val id=java.util.UUID.randomUUID().toString()
        val p=CachedTaskEvents(0,TaskEventPage(id,"succeeded",listOf(TaskEvent(2,"succeeded",1.0)),2,false))
        assertEquals(p,p.validate())
        assertTrue(runCatching{p.copy(after=2).validate()}.isFailure)
        assertTrue(runCatching{p.copy(page=p.page.copy(id="not-a-uuid")).validate()}.isFailure)
        var pages=emptyList<CachedTaskEvents>()
        repeat(15){pages=retainEventPage(pages,p.copy(page=p.page.copy(id=java.util.UUID.randomUUID().toString())))}
        assertEquals(EVENT_CACHE_LIMIT,pages.size)
        val old=pages.last()
        val updated=old.copy(after=2,page=old.page.copy(events=listOf(TaskEvent(3,"succeeded",2.0)),nextAfter=3))
        val merged=retainEventPage(pages,updated)
        assertEquals(EVENT_CACHE_LIMIT,merged.size)
        assertEquals(updated,merged.first())
        assertEquals(1,merged.count{it.page.id==old.page.id})
    }
    @Test fun eventCursorRequiresStrictOrderAndMatchingTask(){
        val p=TaskEventPage("task","succeeded",listOf(TaskEvent(2,"queued",1.0),TaskEvent(4,"succeeded",2.0)),4,false)
        assertEquals(p,p.validate("task",1))
        assertTrue(runCatching{p.validate("other",1)}.isFailure)
        assertTrue(runCatching{p.copy(events=p.events.reversed()).validate("task",1)}.isFailure)
        assertTrue(runCatching{p.copy(nextAfter=3).validate("task",1)}.isFailure)
        assertTrue(runCatching{p.copy(hasMore=true).validate("task",1)}.isFailure)
    }
}
