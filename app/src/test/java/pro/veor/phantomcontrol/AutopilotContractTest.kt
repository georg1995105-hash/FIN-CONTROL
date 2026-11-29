package pro.veor.phantomcontrol

import org.junit.Assert.*
import org.junit.Test

class AutopilotContractTest {
    private val instance="b68bc56f-7d49-47b3-9276-1001cd1ec44f"
    private val request="e0326d83-5536-4390-bc82-cc27190f14f2"
    private val policy=AutopilotPolicy("control-api-recovery-v1","a".repeat(64),"b".repeat(40),"c".repeat(64))
    private val off=AutopilotState(instance,"off",false,8,policy,true,true,2000000000.0,null)
    private fun rejects(action:()->Unit) {try {action();fail("Invalid state accepted")}catch(_:IllegalArgumentException) {}}
    @Test fun lostAcknowledgementRetainsItsIdentityButOffCanSupersedeAnUncertainOn() {
        val intent=prepareAutopilotIntent(null,off,true){request}
        assertEquals(intent,prepareAutopilotIntent(intent,off.copy(revision=9),true){error("Duplicate identity")})
        val stop=prepareAutopilotIntent(intent,off.copy(revision=9),false){instance}
        assertFalse(stop.enabled);assertEquals(9L,stop.revision);assertNotEquals(intent.id,stop.id)
    }
    @Test fun absentExecutorDisallowsOnButNeverBlocksOff() {
        val unavailable=off.copy(policy=null,executorReady=false,canEnable=false)
        rejects {prepareAutopilotIntent(null,unavailable,true){request}}
        assertFalse(prepareAutopilotIntent(null,unavailable,false){request}.enabled)
        unavailable.copy(enabled=true,state="unknown").validate(instance)
        rejects {unavailable.copy(enabled=true,state="on").validate(instance)}
        rejects {off.copy(instance=request).validate(instance)}
        rejects {prepareAutopilotIntent(AutopilotIntent(request,request,8,policy.sha,true),off,true)}
    }
    @Test fun eventsRejectReplaysForeignJournalsAndInventedCursors() {
        val event=AutopilotEvent(11,request,"disabled",2000000000.0,"owner_switch")
        AutopilotPage(instance,10,listOf(event),11,false).validate(instance)
        rejects {AutopilotPage(instance,11,listOf(event),11,false).validate(instance)}
        rejects {AutopilotPage(instance,10,listOf(event,event),11,false).validate(instance)}
        rejects {AutopilotPage(instance,10,listOf(event),12,false).validate(instance)}
        rejects {AutopilotPage(request,10,listOf(event),11,false).validate(instance)}
        rejects {AutopilotPage(instance,10,emptyList(),10,true).validate(instance)}
    }
}
