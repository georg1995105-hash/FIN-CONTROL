package pro.veor.phantomcontrol

import org.junit.Assert.*
import org.junit.Test

class DevelopmentPresentationTest {
    private val running=DevelopmentJob("a","prepared",null,"draft_pr",ciState="running")
    private val passed=running.copy(ciState="passed")
    private val failed=running.copy(ciState="failed")
    private val quarantine=running.copy(publicationState="needs_review",ciState=null)

    @Test fun sameStatusForDashboardAndProjects() {
        assertTrue(running.progressLabel().contains("выполняется"))
        assertTrue(passed.progressLabel().contains("пройдена"))
        assertTrue(failed.progressLabel().contains("выпуск запрещён"))
        assertTrue(quarantine.progressLabel().contains("слияние запрещено"))
    }
    @Test fun coldStartAndExternalJobsAreDiscoveredWithoutOpeningProjects() {
        assertTrue(developmentRefreshDue(null,0,false,emptyList()))
        assertFalse(developmentRefreshDue(0,10000,true,emptyList()))
        assertTrue(developmentRefreshDue(0,60000,true,emptyList()))
    }
    @Test fun activePollingAndFailureBackoff() {
        assertFalse(developmentRefreshDue(0,9999,true,listOf(running)))
        assertTrue(developmentRefreshDue(0,10000,true,listOf(running)))
        assertFalse(developmentRefreshDue(0,29999,false,listOf(running)))
        assertTrue(developmentRefreshDue(0,30000,false,listOf(running)))
        assertFalse(developmentRefreshDue(0,59999,true,listOf(passed,failed,quarantine)))
        assertTrue(developmentRefreshDue(0,60000,true,listOf(passed,failed,quarantine)))
        assertTrue(developmentRefreshDue(0,1,true,emptyList(),true))
    }
    @Test fun cancellationWaitsForServerAndDoesNotHideUnknownOutcome() {
        val queued=DevelopmentJob("q","queued",null)
        assertTrue(queued.canCancel())
        val stopping=queued.copy(state="running",cancelRequested=true)
        assertFalse(stopping.canCancel())
        assertTrue(stopping.needsProgressPolling())
        assertTrue(stopping.progressLabel().contains("ожидается безопасное завершение"))
        val cancelled=stopping.copy(state="cancelled")
        assertFalse(cancelled.canCancel());assertFalse(cancelled.needsProgressPolling())
        assertTrue(cancelled.progressLabel().startsWith("Поручение отменено"))
        val unknown=stopping.copy(state="needs_review")
        assertTrue(unknown.progressLabel().contains("Требуется проверка"))
        assertFalse(unknown.progressLabel().contains("Поручение отменено"))
    }
    @Test fun workflowThatNeverStartedDoesNotClaimSourceVerificationFailure() {
        val blocked=failed.copy(ciFailure="not_started")
        assertTrue(blocked.progressLabel().contains("не запустилась"))
        assertTrue(blocked.progressLabel().contains("выпуск запрещён"))
        assertFalse(blocked.progressLabel().contains("ошибка сборки"))
        assertTrue(failed.copy(ciFailure="verification_failed").progressLabel().contains("ошибка сборки"))
        assertFalse(passed.copy(ciFailure="not_started").progressLabel().contains("не запустилась"))
        val work=WorkTask("a","development","owner","Request","prepared","failed",null,null,
            listOf(WorkEvidence("publication",state="draft_pr",ci="failed",ciFailure="not_started")))
        assertEquals(blocked.progressLabel(),work.progressLabel())
        assertTrue(work.copy(evidence=listOf(WorkEvidence("publication",state="draft_pr",ci="passed")))
            .progressLabel().contains("пройдена"))
    }
    @Test fun stopCiRepairPreservesDraftInsteadOfClaimingItsCancellation() {
        assertTrue(running.canStopCiRepair());assertFalse(running.canCancel())
        val stopped=running.copy(cancelRequested=true)
        assertFalse(stopped.canStopCiRepair());assertTrue(stopped.needsProgressPolling())
        assertEquals(running.progressLabel(),stopped.progressLabel())
        assertFalse(passed.canStopCiRepair());assertFalse(quarantine.canStopCiRepair())
        assertFalse(running.copy(state="needs_review").canStopCiRepair())
    }
}
