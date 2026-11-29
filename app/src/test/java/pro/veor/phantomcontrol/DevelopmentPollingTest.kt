package pro.veor.phantomcontrol

import org.junit.Assert.*
import org.junit.Test

class DevelopmentPollingTest {
    private val id = "00000000-0000-4000-8000-000000000001"
    private fun job(state: String, publication: String? = null, ci: String? = null) =
        DevelopmentJob(id, state, null, publicationState = publication, ciState = ci)

    @Test fun queuedAndRunningAlwaysNeedProgress() {
        assertTrue(job("queued").needsProgressPolling())
        assertTrue(job("running").needsProgressPolling())
    }

    @Test fun preparedCandidateStillNeedsPublisherAndActions() {
        assertTrue(job("prepared").needsProgressPolling())
        assertTrue(job("prepared", "draft_pr").needsProgressPolling())
        for (ci in listOf("waiting", "running", "unknown")) {
            assertTrue("Candidate must be observed until independent CI finishes: $ci",
                job("prepared", "draft_pr", ci).needsProgressPolling())
        }
    }

    @Test fun completeOrQuarantinedCandidatesStopPolling() {
        assertFalse(job("prepared", "draft_pr", "passed").needsProgressPolling())
        assertFalse(job("prepared", "draft_pr", "failed").needsProgressPolling())
        assertFalse(job("prepared", "needs_review").needsProgressPolling())
    }

    @Test fun terminalDevelopmentJobsDoNotWasteForegroundPolling() {
        for (state in listOf("failed", "needs_review")) {
            assertFalse(job(state).needsProgressPolling())
        }
        assertFalse(emptyList<DevelopmentJob>().any { it.needsProgressPolling() })
        assertTrue(listOf(job("failed"), job("prepared", "draft_pr", "running"))
            .any { it.needsProgressPolling() })
    }
}
