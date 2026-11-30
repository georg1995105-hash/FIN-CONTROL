package pro.veor.phantomcontrol

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

internal data class LocalView(val origin:String?=null,val connected:Boolean=false,val snapshot:Snapshot?=null,
    val pending:List<PendingRequest> = emptyList(),val stale:Boolean=true,val damaged:Boolean=false,val locked:Boolean=false,val syncWarning:Boolean=false,val composer:ComposerState?=null,val history:List<TaskHistoryPage> = emptyList(),val eventPages:List<CachedTaskEvents> = emptyList(),val developmentPending:PendingDevelopment? = null,
    val dialogPage:DialogPage?=null,val dialogMessages:List<DialogMessages> = emptyList(),
    val quickCatalog:QuickCatalog?=null,val quickHistory:List<QuickRunHistory> = emptyList(),
    val quickResults:List<QuickRunResult> = emptyList(),val autopilotIntent:AutopilotIntent?=null,val autopilotPage:AutopilotPage?=null)

internal class ControlRepository private constructor(private val context:Context) {
    companion object {
        @Volatile private var instance:ControlRepository?=null
        fun get(context:Context)=instance?:synchronized(this){instance?:ControlRepository(context.applicationContext).also{instance=it}}
        const val JOB=73421
    }
    private val mutex=Mutex()
    private val store=OfflineStore(context)
    private val scheduler=context.getSystemService(JobScheduler::class.java)
    private var loaded=false
    private var damaged=false
    private var fresh=false
    private var syncWarning=false
    private var record:LocalRecord?=null
    private val mutable=MutableStateFlow(LocalView())
    val state:StateFlow<LocalView> = mutable
    private fun publish(){
        val r=record
        mutable.value=LocalView(r?.origin,!damaged&&r?.client()!=null,if(r?.locked==true)null else r?.snapshot,
            if(r?.locked==true)emptyList() else r?.pending.orEmpty(),!fresh||damaged,damaged,r?.locked==true,syncWarning,if(damaged||r?.locked==true)null else r?.composer,
            if(damaged||r?.locked==true)emptyList() else r?.history.orEmpty(),
            if(damaged||r?.locked==true)emptyList() else r?.eventPages.orEmpty(),
            if(damaged||r?.locked==true)null else r?.developmentPending,
            if(damaged||r?.locked==true)null else r?.dialogPage,
            if(damaged||r?.locked==true)emptyList() else r?.dialogMessages.orEmpty(),
            if(damaged||r?.locked==true)null else r?.quickCatalog,
            if(damaged||r?.locked==true)emptyList() else r?.quickHistory.orEmpty(),
            if(damaged||r?.locked==true)emptyList() else r?.quickResults.orEmpty(),
            if(damaged||r?.locked==true)null else r?.autopilotIntent,
            if(damaged||r?.locked==true)null else r?.autopilotPage)
    }
    private fun loadLocked(){
        if(loaded)return
        try{record=store.read()}catch(_:Exception){damaged=true}
        loaded=true;publish()
    }
    private fun save(r:LocalRecord){
        check(!damaged)
        if(record!=r)try{store.write(r);record=r}catch(e:Exception){damaged=true;fresh=false;publish();throw e}
        publish()
    }
    private fun needsSync(r:LocalRecord):Boolean =
        r.pending.any{it.sendable||it.acknowledged&&!it.blocked&&r.snapshot?.features?.contains("task_lookup_v1")==true} ||
        (r.developmentPending?.blocked==false &&
            r.developmentPending.instanceId==r.snapshot?.instanceId &&
            r.snapshot?.features?.contains("project_development_v1")==true)
    private fun schedule(){
        val r=record?:return
        if(damaged||r.client()==null||!needsSync(r))return
        // A scheduler error cannot undo a durable enqueue or cause a new request ID.
        syncWarning=try{
            scheduler.getPendingJob(JOB)==null&&scheduler.schedule(JobInfo.Builder(JOB,ComponentName(context,ControlSyncJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
                .setBackoffCriteria(30000,JobInfo.BACKOFF_POLICY_EXPONENTIAL).build())!=JobScheduler.RESULT_SUCCESS
        }catch(_:Exception){true}
        publish()
    }
    private suspend fun <T> locked(action:()->T):T=withContext(Dispatchers.IO){mutex.withLock{loadLocked();action()}}
    suspend fun initialize()=locked{schedule()}
    suspend fun pair(origin:String,code:String)=locked{
        check(!damaged){"Локальное хранилище недоступно."}
        val old=record
        require(old==null||old.origin==origin){"Сначала удалите данные прежнего сервера."}
        val client=ControlApi.pair(origin,code)
        // A first enrollment can retain its token even if the first status request fails.
        // Existing cached data cannot be unlocked until the original journal is verified.
        if(old==null){save(LocalRecord(origin,client.token,client.expiresAt,null));syncLocked();schedule();return@locked}
        val remote=client.snapshot(old.lookupIds())
        require(old?.snapshot?.instanceId==null||old.snapshot.instanceId==remote.instanceId){"Серверный журнал изменился. Автоматическая отправка остановлена."}
        fresh=true
        val merged=OfflinePolicy.reconcile(old.snapshot,remote,old.composer.parentId)
        val pending=OfflinePolicy.acknowledgeVisible(old.pending,remote)
        save(old.copy(token=client.token,expiresAt=client.expiresAt,snapshot=merged,locked=false,
            pending=pending,composer=old.composer.reconcile(remote.tasks,pending)))
        schedule()
    }
    private fun applyRemote(remote:Snapshot){
        val r=checkNotNull(record)
        if(r.snapshot?.instanceId!=null && r.snapshot.instanceId!=remote.instanceId){
            fresh=false;save(r.copy(token=null,locked=true))
            throw IllegalStateException("Серверный журнал изменился. Автоматическая отправка остановлена.")
        }
        fresh=true
        val merged=OfflinePolicy.reconcile(r.snapshot,remote,r.composer.parentId)
        val pending=OfflinePolicy.acknowledgeVisible(r.pending,remote)
        save(r.copy(snapshot=merged,pending=pending,composer=r.composer.reconcile(remote.tasks,pending)))
    }
    private fun replacePending(p:PendingRequest){
        val r=checkNotNull(record)
        save(r.copy(pending=r.pending.map{if(it.id==p.id)p else it}))
    }
    private fun syncLocked():Boolean {
        check(!damaged)
        val client=record?.client()?:run{fresh=false;publish();return false}
        try{
            applyRemote(client.snapshot(checkNotNull(record).lookupIds()))
            var sent=false
            for(original in checkNotNull(record).pending.filter{it.sendable}.take(4)){
                val current=checkNotNull(record)
                val remote=checkNotNull(current.snapshot)
                if(!OfflinePolicy.maySend(original,remote)){
                    replacePending(original.copy(blocked=true));continue
                }
                val attempted=original.copy(attempted=true)
                // Commit the attempt BEFORE any network write, including uncertain responses.
                replacePending(attempted)
                try{
                    client.submit(attempted.id,attempted.kind,attempted.model,attempted.title,attempted.parentId,remote.instanceId)
                    replacePending(attempted.copy(acknowledged=true));sent=true
                }catch(e:ApiHttpException){
                    if(e.status in 400..499 && e.status !in listOf(401,408,429)){
                        replacePending(attempted.copy(blocked=true));continue
                    }
                    throw e
                }
            }
            if(sent)applyRemote(client.snapshot(checkNotNull(record).lookupIds()))
            // This submission always reuses the originally encrypted request ID.
            // A lost HTTP response must never create a second Codex invocation.
            val development=checkNotNull(record).developmentPending
            if (development!=null && !development.blocked &&
                development.instanceId==checkNotNull(record).snapshot?.instanceId &&
                checkNotNull(record).snapshot?.features?.contains("project_development_v1")==true) {
                try {
                    client.submitDevelopment(development.instanceId,development.draft)
                    save(checkNotNull(record).copy(developmentPending=null))
                } catch(e:ApiHttpException) {
                    if(e.status in 400..499 && e.status !in listOf(401,408,429)){
                        save(checkNotNull(record).copy(developmentPending=development.copy(blocked=true)))
                    } else throw e
                }
            }
            fresh=true;publish()
            return needsSync(checkNotNull(record))
        }catch(e:Exception){
            fresh=false
            if(e is ApiHttpException&&e.status==401){
                val r=checkNotNull(record)
                // Preserve pending data encrypted, but a confirmed revocation locks the cache.
                try{save(r.copy(token=null,locked=true))}catch(_:Exception){record=r.copy(token=null,locked=true);damaged=true}
            }
            publish();throw e
        }
    }
    suspend fun refresh()=locked{syncLocked();schedule()}
    suspend fun saveDrafts(instance:String,texts:DraftTexts)=locked{
        check(!damaged)
        val r=checkNotNull(record)
        require(!r.locked&&r.snapshot?.instanceId==instance)
        save(r.copy(composer=r.composer.copy(texts=texts)))
    }
    suspend fun selectConversation(parent:String?)=locked{
        check(!damaged)
        val r=checkNotNull(record);val snap=checkNotNull(r.snapshot)
        require(!r.locked&&"chat_parent" in snap.features)
        val selected=if(parent==null)null else snap.tasks.firstOrNull{it.id==parent}
            ?:r.history.firstOrNull{it.kind=="chat"}?.tasks?.firstOrNull{it.id==parent}
            ?:r.dialogMessages.flatMap{it.tasks}.firstOrNull{it.id==parent}
        require(parent==null||selected?.let{it.kind=="chat"&&it.state=="succeeded"}==true)
        val pinned=if(selected!=null&&snap.tasks.none{it.id==selected.id})snap.copy(tasks=snap.tasks.take(119)+selected) else snap
        save(r.copy(snapshot=pinned,composer=r.composer.copy(parentId=parent,pendingId=null)))
    }
    suspend fun enqueue(p:PendingRequest,texts:DraftTexts)=locked{
        check(!damaged)
        val r=checkNotNull(record);val snap=checkNotNull(r.snapshot)
        require(!r.locked&&OfflinePolicy.maySend(p,snap)&&r.pending.size<20)
        require(r.pending.none{it.id==p.id})
        save(r.copy(pending=r.pending+p,composer=r.composer.enqueue(p,texts,"chat_parent" in snap.features)))
        schedule()
    }
    suspend fun discard(id:String)=locked{
        val r=checkNotNull(record);require(!r.locked)
        val p=r.pending.single{it.id==id};require(!p.attempted)
        save(r.copy(pending=r.pending.filter{it.id!=id},composer=if(r.composer.pendingId==id)r.composer.copy(pendingId=null) else r.composer))
    }
    suspend fun retry(id:String)=locked{
        val r=checkNotNull(record);require(!r.locked)
        val p=r.pending.single{it.id==id};require(p.blocked&&!p.acknowledged)
        replacePending(p.copy(blocked=false));schedule()
    }
    suspend fun history(kind:String,before:String?)=locked{
        check(!damaged)
        val r=checkNotNull(record);val snap=checkNotNull(r.snapshot)
        require(!r.locked&&"task_history_v1" in snap.features)
        val client=checkNotNull(r.client())
        try{
            val page=client.history(kind,checkNotNull(snap.instanceId),before)
            save(r.copy(history=r.history.filter{it.kind!=kind}+page))
        }catch(e:ApiHttpException){
            if(e.status==401||e.status==409)try{syncLocked()}catch(_:Exception){}
            throw e
        }
    }
    suspend fun events(id:String,after:Long)=locked{
        check(!damaged)
        val r=checkNotNull(record);val snap=checkNotNull(r.snapshot)
        require(!r.locked&&"task_events_v1" in snap.features&&r.pending.none{it.id==id})
        require(snap.tasks.any{it.id==id}||r.history.any{p->p.tasks.any{it.id==id}}||r.eventPages.any{it.page.id==id})
        val client=checkNotNull(r.client())
        try{
            val page=client.events(id,checkNotNull(snap.instanceId),after)
            save(r.copy(eventPages=retainEventPage(r.eventPages,CachedTaskEvents(after,page))))
        }
        catch(e:ApiHttpException){
            if(e.status==401||e.status==409){
                try{syncLocked()}catch(_:Exception){}
            }
            throw e
        }
    }
    private suspend fun <T> capabilityRequest(feature: String, action: (ControlApi, String) -> T): T = locked {
        val record = checkNotNull(record)
        val snapshot = checkNotNull(record.snapshot)
        require(!damaged && !record.locked && feature in snapshot.features)
        try {
            action(checkNotNull(record.client()), checkNotNull(snapshot.instanceId))
        } catch (error: ApiHttpException) {
            if (error.status == 401 || error.status == 409) try { syncLocked() } catch (_: Exception) {}
            throw error
        }
    }
    suspend fun switchAutopilot(enabled:Boolean)=capabilityRequest("autopilot_v1") { client,instance ->
        require(fresh){"Актуальное состояние не подтверждено."}
        val current=checkNotNull(record)
        val status=checkNotNull(current.snapshot?.automation).validate(instance)
        val intent=prepareAutopilotIntent(current.autopilotIntent,status,enabled)
        save(current.copy(autopilotIntent=intent))
        try { client.switchAutopilot(intent) }
        catch(error:Exception) {
            if(error is ApiHttpException && error.status in setOf(400,403,404,409))
                save(checkNotNull(record).copy(autopilotIntent=null))
            fresh=false;publish()
            throw error
        }
        save(checkNotNull(record).copy(autopilotIntent=null))
        // A durable acknowledgement is historical. Read current state before displaying ON/OFF.
        fresh=false;publish();syncLocked()
    }
    suspend fun autopilotEvents(after:Long)=capabilityRequest("autopilot_v1") { client,instance ->
        val page=client.autopilotEvents(instance,after)
        save(checkNotNull(record).copy(autopilotPage=page))
    }
    suspend fun projectCatalog() = capabilityRequest("project_memory_v1") { client, instance -> client.projects(instance) }
    suspend fun dialogs(query:String,before:String?) = capabilityRequest("conversation_index_v1") { client, instance ->
        val page=client.dialogs(instance,query,before)
        save(checkNotNull(record).copy(dialogPage=page))
    }
    suspend fun dialogMessages(root:String,before:String?) = capabilityRequest("conversation_index_v1") { client, instance ->
        val page=client.dialogMessages(instance,root,before)
        val r=checkNotNull(record)
        save(r.copy(dialogMessages=(listOf(page)+r.dialogMessages.filter{it.rootId!=root}).take(4)))
    }
    suspend fun changeDialog(dialog:DialogSummary,operation:String,title:String?) = capabilityRequest("conversation_index_v1") { client, instance ->
        client.changeDialog(instance,dialog,operation,title)
        val r=checkNotNull(record)
        val page=r.dialogPage?.let { page -> page.copy(dialogs=page.dialogs.mapNotNull {
            if(it.rootId!=dialog.rootId)it else if(operation=="archive")null
            else it.copy(title=checkNotNull(title).trim(),revision=dialog.revision+1)
        }) }
        save(r.copy(dialogPage=page))
    }
    suspend fun projectHistory(project: String, before: Long?) =
        capabilityRequest("project_memory_v1") { client, instance -> client.projectHistory(instance, project, before) }
    suspend fun recordDecision(id: String, draft: DecisionDraft) =
        capabilityRequest("project_memory_v1") { client, instance -> client.recordDecision(instance, id, draft) }
    suspend fun developmentCatalog() = capabilityRequest("project_development_v1") { client, instance ->
        client.developmentCatalog(instance) }
    suspend fun developmentJobs() = capabilityRequest("project_development_v1") { client, instance ->
        val jobs=client.developmentJobs(instance)
        val pending=record?.developmentPending
        if(pending?.instanceId==instance && jobs.any{it.id==pending.draft.id})
            save(checkNotNull(record).copy(developmentPending=null))
        jobs
    }
    suspend fun cancelDevelopment(id:String,stopCiRepair:Boolean=false) = capabilityRequest(
        if(stopCiRepair)"development_ci_repair_v1" else "development_cancel_v1") { client,instance ->
        client.cancelDevelopment(instance,id,stopCiRepair)
    }
    suspend fun submitDevelopment(request: DevelopmentRequest) = capabilityRequest("project_development_v1") { client, instance ->
        val pending=PendingDevelopment(instance,request)
        val old=checkNotNull(record)
        require(old.developmentPending == null ||
                (old.developmentPending.draft == request &&
                 old.developmentPending.instanceId == instance && !old.developmentPending.blocked)) {
            "Предыдущее поручение требует проверки; новый ID не создаётся."
        }
        // Save the fixed request ID before sending or scheduling anything.
        save(old.copy(developmentPending=pending))
        schedule()
        val receipt=try { client.submitDevelopment(instance,request) }
        catch(e:ApiHttpException){
            if(e.status in 400..499 && e.status !in listOf(401,408,429))
                save(checkNotNull(record).copy(developmentPending=pending.copy(blocked=true)))
            throw e
        }
        save(checkNotNull(record).copy(developmentPending=null))
        receipt
    }
    suspend fun quickCatalog() =
        capabilityRequest("quick_actions_v1") { client, instance ->
            val catalog=client.quickCatalog(instance,negotiatedQuickVersion(record?.snapshot?.features.orEmpty()))
            save(checkNotNull(record).copy(quickCatalog=catalog));catalog
        }
    suspend fun quickHistory() =
        capabilityRequest("quick_actions_v1") { client, instance ->
            val history=client.quickHistory(instance,negotiatedQuickVersion(record?.snapshot?.features.orEmpty()))
            val current=checkNotNull(record)
            val complete=history.filter{it.state in setOf("succeeded","failed","cancelled")}.map{it.id}.toSet()
            val results=current.quickResults.map{result->history.firstOrNull{it.id==result.id}?.let {
                result.copy(state=it.state,analysis=it.analysis)
            }?:result}
            save(current.copy(quickHistory=history,quickRuns=current.quickRuns.filterValues{it.id !in complete},quickResults=results));history
        }
    suspend fun quickSave(title: String, steps: List<String>,settings:QuickSettings?=null) =
        capabilityRequest("quick_actions_v1") { client, instance ->
            val current = checkNotNull(record)
            val attempt = prepareQuickSave(current.quickSave, title, steps, quickStepNames.keys,settings)
            // Persist the request before the server can commit it.
            save(current.copy(quickSave = attempt))
            client.quickSave(instance, attempt.id, attempt.title, attempt.steps,settings=attempt.settings)
            val admitted=checkNotNull(record)
            save(admitted.copy(quickSave = null,composer=admitted.composer.copy(texts=admitted.composer.texts.copy(quickEditor=QuickEditorDraft()))))
        }
    suspend fun quickDelete(id: String) =
        capabilityRequest("quick_actions_v1") { client, instance ->
            client.quickDelete(instance, id)
            val current = checkNotNull(record)
            save(current.copy(quickSave = current.quickSave?.takeUnless { it.id == id },
                quickRuns = current.quickRuns - id))
        }
    suspend fun quickEdit(previous: QuickDefinition, title: String, steps: List<String>,settings:QuickSettings?=previous.settings) =
        capabilityRequest("quick_actions_v1") { client, instance ->
            client.quickSave(instance, previous.id, title.trim(), steps, previous,settings)
        }
    suspend fun quickRun(actionId: String,revision:Long?=null) =
        capabilityRequest("quick_actions_v1") { client, instance ->
            canonicalQuickId(actionId)
            val current = checkNotNull(record)
            val attempt = prepareQuickRun(current.quickRuns[actionId],revision)
            val pending = current.quickRuns + (actionId to attempt)
            require(pending.size <= MAX_PENDING_QUICK_RUNS)
            save(current.copy(quickRuns = pending))
            val result = client.quickRun(instance, attempt.id, actionId,attempt.revision)
            rememberQuickResult(result)
            // A reported uncertain outcome must not acquire a fresh request ID.
            if (result.state in setOf("succeeded","failed","cancelled")) save(checkNotNull(record).copy(quickRuns = pending - actionId))
            result
        }
    suspend fun quickLayout(revision:Long,order:List<String>) = capabilityRequest("quick_actions_v3") { client, instance ->
        client.quickLayout(instance,revision,order)
    }
    private fun rememberQuickResult(result:QuickRunResult) {
        val current=checkNotNull(record)
        save(current.copy(quickResults=(listOf(result)+current.quickResults.filter{it.id!=result.id}).take(4)))
    }
    suspend fun quickResult(id:String)=capabilityRequest("quick_actions_v3") { client,instance ->
        client.quickResult(instance,id).also{rememberQuickResult(it)}
    }
    suspend fun cachedQuickResult(id:String)=locked {
        val current=checkNotNull(record);require(!damaged && !current.locked)
        current.quickResults.single{it.id==id}.copy(replayed=true).also{rememberQuickResult(it)}
    }
    suspend fun checkUpdate(): AppUpdate? = capabilityRequest("ota_candidate_v1") { client, _ ->
        val update = try { client.availableUpdate() } catch (error: ApiHttpException) {
            if (error.status == 404) return@capabilityRequest null
            throw error
        }
        update.takeIf { validateUpdate(context, it) }
    }
    suspend fun downloadUpdate(update: AppUpdate): File = capabilityRequest("ota_candidate_v1") { client, _ ->
        val directory = File(context.cacheDir, "updates")
        check(directory.isDirectory || directory.mkdir())
        val stage = File.createTempFile("download-", ".apk", directory)
        try {
            client.downloadUpdate(update, stage)
            verifyUpdateArchive(context, update, stage)
            val apk = File(directory, update.apkHash + ".apk")
            check(stage.renameTo(apk))
            apk
        } finally {
            stage.delete()
        }
    }
    suspend fun transition(id:String,action:String)=locked{
        check(!damaged)
        val r=checkNotNull(record);val client=checkNotNull(r.client())
        try{if(action=="cancel")client.cancel(id,r.snapshot?.instanceId) else client.transition(id,action,r.snapshot?.instanceId)}
        catch(e:ApiHttpException){
            if(e.status==409||e.status==401)syncLocked()
            throw e
        }
        syncLocked();schedule()
    }
    suspend fun clear(revoke:Boolean)=locked{
        var failure=false
        if(revoke)try{record?.client()?.revoke()}catch(e:ApiHttpException){failure=e.status!=401}catch(_:Exception){failure=true}
        scheduler.cancel(JOB)
        try{store.clear();damaged=false}catch(e:Exception){damaged=true;record=null;fresh=false;publish();throw e}
        record=null;fresh=false;syncWarning=false;publish()
        if(failure)throw IllegalStateException("Локальный выход выполнен. Отзыв на сервере не подтверждён.")
    }
    suspend fun backgroundSync():Boolean=locked{
        if(damaged||record?.client()==null||record?.let{needsSync(it)}!=true)return@locked false
        try{syncLocked()}catch(_:Exception){record?.client()!=null&&record?.let{needsSync(it)}==true}
    }
}

/** Android schedules persisted work only when there are unsent requests and a network. */
class ControlSyncJob:JobService(){
    private var task:Job?=null
    override fun onStartJob(params:JobParameters):Boolean{
        task=CoroutineScope(Dispatchers.Main.immediate).launch{
            val retry=ControlRepository.get(applicationContext).backgroundSync()
            if(isActive)jobFinished(params,retry)
        }
        return true
    }
    override fun onStopJob(params:JobParameters):Boolean{task?.cancel();task=null;return true}
    override fun onDestroy(){task?.cancel();super.onDestroy()}
}
