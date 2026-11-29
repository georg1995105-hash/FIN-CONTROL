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
    @Test fun sharedQuotaRequiresFreshExplicitAllowance(){
        val now=1795900000L
        val allowed=CodexUsage(now,true,emptyMap())
        val blocked=allowed.copy(ordinaryUsageAllowed=false)
        val unknown=allowed.copy(ordinaryUsageAllowed=null)
        val sol="codex:fixture-sol/high"
        val terra="codex:fixture-terra/low"
        assertFalse(codexQuotaDeferred(sol,allowed,false,now))
        assertTrue(codexQuotaDeferred(sol,blocked,false,now))
        assertTrue(codexQuotaDeferred(terra,blocked,false,now))
        assertTrue(codexQuotaDeferred(sol,unknown,false,now))
        assertTrue(codexQuotaDeferred(sol,null,false,now))
        assertTrue(codexQuotaDeferred(sol,allowed,true,now))
        assertTrue(codexQuotaDeferred(sol,allowed,false,now+901))
        assertTrue(codexQuotaDeferred(sol,allowed,false,now-11))
        assertFalse(codexQuotaDeferred("gpt-fixture/high",blocked,false,now))
        assertFalse(codexQuotaDeferred("local-readonly",blocked,false,now))
        assertFalse(codexQuotaDeferred(null,blocked,false,now))
    }
    @Test fun independentProfilesFirstOnlyWhileDeferred(){
        val ids=listOf("codex:fixture/low","codex:fixture/high","gpt-fixture/high","codex:other/low")
        assertEquals(ids,quotaAwareProfiles(ids,false))
        assertEquals(listOf(ids[2],ids[0],ids[1],ids[3]),quotaAwareProfiles(ids,true))
        assertEquals(ids.take(2),quotaAwareProfiles(ids.take(2),true))
        assertEquals(emptyList<String>(),quotaAwareProfiles(emptyList(),true))
    }
    @Test fun opaqueAndDuplicateProfilesRemainExact(){
        val ids=listOf("local-readonly","opaque/model/custom","opaque/model/custom","opaque/model/future")
        assertEquals(ids.distinct(),profileGroups(ids).values.flatten())
    }
}
