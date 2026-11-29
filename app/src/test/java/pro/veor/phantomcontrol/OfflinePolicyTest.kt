package pro.veor.phantomcontrol

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class OfflinePolicyTest {
    private val instance=UUID.randomUUID().toString()
    private val request=PendingRequest(UUID.randomUUID().toString(),"chat","codex:example/high","task",null)
    private fun snapshot(id:String=instance,tasks:List<Task> = emptyList())=Snapshot(emptyList(),
        listOf(Capability("chat",listOf(request.model))),tasks,"","disabled",setOf("durable_outbox_v1"),id)
    @Test fun noSilentModelFallback(){
        assertTrue(OfflinePolicy.maySend(request,snapshot()))
        assertFalse(OfflinePolicy.maySend(request.copy(model="codex:example/low"),snapshot()))
        assertFalse(OfflinePolicy.maySend(request.copy(kind="repair"),snapshot()))
        assertFalse(OfflinePolicy.maySend(request,snapshot().copy(instanceId=null)))
    }
    @Test fun sameIdentifierDoesNotProveMatchingRequest(){
        val exact=Task(request.id,request.kind,"queued",request.title,"",request.parentId,request.model)
        assertTrue(OfflinePolicy.acknowledgeVisible(listOf(request),snapshot(tasks=listOf(exact))).isEmpty())
        val conflict=OfflinePolicy.acknowledgeVisible(listOf(request),snapshot(tasks=listOf(exact.copy(title="different")))).single()
        assertTrue(conflict.blocked)
        assertFalse(conflict.sendable)
    }
    @Test fun replacedJournalRefused(){
        assertTrue(runCatching{OfflinePolicy.reconcile(snapshot(),snapshot(UUID.randomUUID().toString()))}.isFailure)
    }
    @Test fun terminalHistoryPreservedButStaleRunningStateNotAsserted(){
        val complete=Task(UUID.randomUUID().toString(),"chat","succeeded","old","answer",null,request.model)
        val running=complete.copy(id=UUID.randomUUID().toString(),state="running")
        val merged=OfflinePolicy.reconcile(snapshot(tasks=listOf(complete,running)),snapshot())
        assertEquals(listOf(complete),merged.tasks)
    }
    @Test fun draftSubmissionAndContextAreAtomicValues(){
        val text=DraftTexts("local",request.title)
        val composer=ComposerState(text)
        val admitted=composer.enqueue(request,text,true)
        assertEquals("local",admitted.texts.task)
        assertEquals("",admitted.texts.chat)
        assertEquals(request.id,admitted.pendingId)
        assertTrue(runCatching{admitted.enqueue(request,text,true)}.isFailure)
        val completed=Task(request.id,"chat","succeeded",request.title,"answer",null,request.model)
        assertEquals(admitted,admitted.reconcile(listOf(completed),listOf(request.copy(blocked=true))))
        val next=admitted.reconcile(listOf(completed))
        assertEquals(request.id,next.parentId)
        assertNull(next.pendingId)
        assertEquals(admitted,admitted.reconcile(emptyList()))
        assertNull(admitted.reconcile(listOf(completed.copy(state="needs_review"))).pendingId)
        assertTrue(runCatching{next.enqueue(request,text,true)}.isFailure)
        val local=request.copy(kind="diagnose",title="local")
        assertEquals(DraftTexts("",request.title),composer.enqueue(local,text,false).texts)
        assertTrue(runCatching{DraftTexts("x".repeat(4001),"")}.isFailure)
    }
    @Test fun chosenExecutorsNeverSilentlyFallback(){
        val text=DraftTexts(task="local",chat=request.title).withChoice("diagnose","local-readonly").withChoice("chat",request.model)
        assertEquals(request.model,text.modelFor("chat",listOf("new/medium")))
        assertEquals("local-readonly",text.modelFor("diagnose",listOf("another")))
        assertTrue(text.matches(request))
        assertFalse(text.matches(request.copy(model="new/medium")))
        assertTrue(runCatching{ComposerState(text).enqueue(request.copy(model="new/medium"),text,true)}.isFailure)
        assertEquals(request.model,ComposerState(text).enqueue(request,text,true).texts.chatModel)
        assertEquals("first",DraftTexts().modelFor("chat",listOf("first","second")))
    }
    @Test fun longAnswersAllowWholeRecordPagesBelowFortyWithoutAcceptingBrokenCursors(){
        val rows=(1..15).map{Task(UUID.randomUUID().toString(),"chat","succeeded","question","я".repeat(6000),null,request.model)}
        val page=TaskHistoryPage("chat",null,rows,rows.last().id,true)
        assertEquals(page,page.validate())
        assertTrue(runCatching{page.copy(tasks=emptyList()).validate()}.isFailure)
        assertTrue(runCatching{page.copy(nextBefore=UUID.randomUUID().toString()).validate()}.isFailure)
        assertTrue(runCatching{page.copy(tasks=rows.dropLast(1)+rows.last().copy(result="x".repeat(MAX_CHAT_ANSWER_CHARS+1))).validate()}.isFailure)
    }
    @Test fun historyPageRejectsWrongKindCursorAndDuplicates(){
        val rows=(1..40).map{Task(UUID.randomUUID().toString(),"chat","succeeded","old $it","answer",null,request.model)}
        val before=UUID.randomUUID().toString()
        val page=TaskHistoryPage("chat",before,rows,rows.last().id,true)
        assertEquals(page,page.validate())
        assertTrue(runCatching{page.copy(tasks=rows.dropLast(1)+rows.first()).validate()}.isFailure)
        assertTrue(runCatching{page.copy(nextBefore=before).validate()}.isFailure)
        assertTrue(runCatching{page.copy(kind="diagnose").validate()}.isFailure)
        assertTrue(runCatching{page.copy(tasks=rows.dropLast(1)+rows.last().copy(state="running")).validate()}.isFailure)
        val pinned=rows.last()
        val old=(1..119).map{Task(UUID.randomUUID().toString(),"chat","succeeded","archived","answer",null,request.model)}+pinned
        val merged=OfflinePolicy.reconcile(snapshot(tasks=old),snapshot(tasks=rows.take(20)),pinned.id)
        assertEquals(120,merged.tasks.size)
        assertTrue(merged.tasks.any{it.id==pinned.id})
    }
    @Test fun developmentDraftsRemainSeparateWhenAChatIsAdmitted(){
        val projects=mapOf("android" to DevelopmentDraft("Fix Android","codex:fixture/high",listOf("src/a.kt")),
            "server" to DevelopmentDraft("Fix server","codex:fixture/low",listOf("src/b.py")))
        val texts=DraftTexts(chat=request.title,development=projects)
        val queued=ComposerState(texts).enqueue(request,texts,true)
        assertEquals(projects,queued.texts.development)
        assertEquals("Fix server",queued.texts.development["server"]?.text)
        assertTrue(runCatching{DevelopmentDraft(paths=listOf("../secrets"))}.isFailure)
    }
    @Test fun acceptedChatRemainsTrackedAfterOutboxAcknowledgement(){
        val admitted=ComposerState(DraftTexts(chat=request.title)).enqueue(request,DraftTexts(chat=request.title),true)
        val record=LocalRecord("https://example.test",null,0,snapshot(),composer=admitted)
        assertEquals(listOf(request.id),record.lookupIds())
        val queued=(1..20).map{request.copy(id=UUID.randomUUID().toString(),kind="diagnose")}
        val full=record.copy(pending=queued)
        assertEquals(21,full.lookupIds().size)
        assertEquals(request.id,full.lookupIds().last())
        assertEquals(20,record.copy(pending=queued.take(19)+request).lookupIds().size)
        val completed=Task(request.id,"chat","succeeded",request.title,"answer",null,request.model)
        assertEquals(request.id,admitted.reconcile(listOf(completed)).parentId)
    }
    @Test fun acknowledgedRequestNeverResent(){
        val p=request.copy(attempted=true,acknowledged=true)
        assertFalse(p.sendable)
        assertEquals(p,OfflinePolicy.acknowledgeVisible(listOf(p),snapshot()).single())
    }
}
