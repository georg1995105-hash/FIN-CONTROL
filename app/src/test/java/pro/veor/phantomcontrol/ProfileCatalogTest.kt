package pro.veor.phantomcontrol

import org.junit.Assert.*
import org.junit.Test

class ProfileCatalogTest {
    @Test fun expandedCatalogPreservesAllExactIds(){
        val levels=listOf("low","medium","high","xhigh","max","ultra")
        val ids=(1..10).flatMap { i -> levels.take(if(i<=8)6 else 5).map{"codex:fixture-"+i+"/"+it} }
        val grouped=profileGroups(ids)
        assertEquals(58,ids.size)
        assertEquals(10,grouped.size)
        assertEquals(ids,grouped.values.flatten())
        assertEquals("codex:fixture-1/ultra",grouped.getValue("codex:fixture-1").last())
        assertFalse("codex:fixture-10/ultra" in grouped.values.flatten())
    }
    @Test fun opaqueAndDuplicateProfilesRemainExact(){
        val ids=listOf("local-readonly","opaque/model/custom","opaque/model/custom","opaque/model/future")
        assertEquals(ids.distinct(),profileGroups(ids).values.flatten())
    }
}
