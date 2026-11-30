package pro.veor.phantomcontrol

import org.junit.Assert.*
import org.junit.Test

class DevelopmentScopeTest {
    @Test fun changedCatalogPrunesWithoutAddingNewFiles() {
        val original=DevelopmentDraft(paths=listOf("src/chosen.kt","src/removed.kt"))
        val next=original.withRegisteredPaths(listOf("src/new.kt","src/chosen.kt"),30)
        assertEquals(listOf("src/chosen.kt"),next.paths)
        assertTrue(next.scopeChosen)
        assertTrue(next.withRegisteredPaths(listOf("src/other.kt"),30).paths.isEmpty())
    }
    @Test fun explicitEmptyChoiceSurvivesCatalogRefresh() {
        val empty=DevelopmentDraft(scopeChosen=true)
        assertEquals(empty,empty.withRegisteredPaths(listOf("src/new.kt"),30))
    }
    @Test fun newDraftChoosesDefaultsOnceWithinTheTurnBound() {
        val paths=(0..39).map{"src/file$it.kt"}
        val chosen=DevelopmentDraft().withRegisteredPaths(paths,30)
        assertEquals(paths.take(30),chosen.paths)
        assertEquals(chosen,chosen.withRegisteredPaths(paths.reversed(),30))
    }
}
