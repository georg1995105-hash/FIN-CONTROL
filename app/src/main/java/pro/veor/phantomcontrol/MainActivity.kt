package pro.veor.phantomcontrol

import android.os.Bundle
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.collect
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancelAndJoin
import java.util.UUID
import java.io.File

class MainActivity : ComponentActivity() {
    private lateinit var state: ControlState
    override fun onStart() { super.onStart(); state.startPolling() }
    override fun onStop() { state.stopPolling(); super.onStop() }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        state = ViewModelProvider(this)[ControlState::class.java]
        val prefs = getSharedPreferences("appearance", MODE_PRIVATE)
        setContent {
            var theme by rememberSaveable { mutableStateOf(prefs.getString("theme","auto") ?: "auto") }
            val systemDark = isSystemInDarkTheme()
            val scheme = controlColors(theme, systemDark)
            val dark = theme == "navy" || theme == "graphite" || (theme == "auto" && systemDark)
            LaunchedEffect(dark) {
                val transparent = android.graphics.Color.TRANSPARENT
                val bars = if (dark) SystemBarStyle.dark(transparent)
                           else SystemBarStyle.light(transparent, transparent)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }
            MaterialTheme(colorScheme=scheme) {
                Surface(modifier=Modifier.fillMaxSize(),color=scheme.background) {
                    ControlScreen(state,theme) { theme=it; prefs.edit().putString("theme",it).apply() }
                }
            }
        }
    }
}
internal class ControlState(application:Application) : AndroidViewModel(application) {
    var origin by mutableStateOf("")
    var pairingCode by mutableStateOf("")
    var connected by mutableStateOf(false); private set
    var snapshot by mutableStateOf<Snapshot?>(null); private set
    var error by mutableStateOf<String?>(null); private set
    var busy by mutableStateOf(true); private set
    var refreshing by mutableStateOf(false); private set
    var eventTaskId by mutableStateOf<String?>(null); private set
    var eventPages by mutableStateOf<List<CachedTaskEvents>>(emptyList()); private set
    val currentEvents get()=eventPages.firstOrNull{it.page.id==eventTaskId}
    var historyKind by mutableStateOf<String?>(null); private set
    var historyPages by mutableStateOf<List<TaskHistoryPage>>(emptyList()); private set
    var dialogPage by mutableStateOf<DialogPage?>(null); private set
    var dialogMessages by mutableStateOf<List<DialogMessages>>(emptyList()); private set
    var stale by mutableStateOf(true); private set
    var composerInput by mutableStateOf(DraftTexts()); private set
    val draft get()=composerInput.task
    val chatDraft get()=composerInput.chat
    var savedDrafts by mutableStateOf(DraftTexts()); private set
    var draftSaveFailed by mutableStateOf(false); private set
    var draftSaving by mutableStateOf(false); private set
    var missingChatParent by mutableStateOf(false); private set
    var chatParent by mutableStateOf<Task?>(null); private set
    var pendingChat by mutableStateOf<String?>(null); private set
    var pending by mutableStateOf<List<PendingRequest>>(emptyList());private set
    var hasLocalData by mutableStateOf(false);private set
    var storageDamaged by mutableStateOf(false);private set
    var cacheLocked by mutableStateOf(false);private set
    var syncWarning by mutableStateOf(false);private set
    var projects by mutableStateOf<List<Project>>(emptyList());private set
    var selectedProject by mutableStateOf<Project?>(null);private set
    var developmentCatalog by mutableStateOf<DevelopmentCatalog?>(null);private set
    var developmentJobs by mutableStateOf<List<DevelopmentJob>>(emptyList());private set
    var developmentJobsFresh by mutableStateOf(false);private set
    private var lastDevelopmentAttemptMs:Long?=null
    var developmentReceipt by mutableStateOf<DevelopmentReceipt?>(null);private set
    private var pendingDevelopment:DevelopmentRequest?=null
    var developmentNeedsReview by mutableStateOf(false);private set
    private var developmentJournal:String?=null
    var projectPage by mutableStateOf<ProjectPage?>(null);private set
    var projectDecisionSaved by mutableIntStateOf(0);private set
    var updateCandidate by mutableStateOf<AppUpdate?>(null);private set
    var updateChecked by mutableStateOf(false);private set
    var quickCatalog by mutableStateOf<QuickCatalog?>(null);private set
    var quickHistory by mutableStateOf<List<QuickRunHistory>>(emptyList());private set
    var quickResult by mutableStateOf<QuickRunResult?>(null);private set
    var quickSavesConfirmed by mutableIntStateOf(0);private set
    var quickOrder by mutableStateOf<List<String>>(emptyList());private set
    var quickIcons by mutableStateOf<Map<String,String>>(emptyMap());private set
    var autopilotIntent by mutableStateOf<AutopilotIntent?>(null);private set
    var autopilotPage by mutableStateOf<AutopilotPage?>(null);private set
    var quickReportOpen by mutableStateOf(false);private set
    private var cachedQuickResultIds:Set<String> = emptySet()
    private val shortcutPrefs=application.getSharedPreferences("quick-shortcuts", android.content.Context.MODE_PRIVATE)
    private val repository=ControlRepository.get(application)
    private var polling:Job?=null
    private var draftWrite:Job?=null
    private var composerJournal:String?=null
    private var projectJournal:String?=null
    private var quickJournal:String?=null
    private var pendingDecision:Pair<String, DecisionDraft>?=null
    init {
        viewModelScope.launch { repository.state.collect{applyLocal(it)} }
        viewModelScope.launch {
            try{repository.initialize()}catch(_:Exception){error="Локальная синхронизация недоступна."}
            finally{busy=false}
            if(repository.state.value.connected)refresh()
        }
    }
    private fun applyLocal(v:LocalView){
        v.origin?.let{origin=it};hasLocalData=v.origin!=null;storageDamaged=v.damaged;cacheLocked=v.locked;syncWarning=v.syncWarning
        connected=v.connected;stale=v.stale;pending=v.pending;historyPages=v.history;eventPages=v.eventPages
        dialogPage=v.dialogPage;dialogMessages=v.dialogMessages
        autopilotIntent=v.autopilotIntent;autopilotPage=v.autopilotPage
        cachedQuickResultIds=v.quickResults.map{it.id}.toSet()
        if(v.locked || v.damaged)quickReportOpen=false
        snapshot=v.snapshot?.let{snap->snap.copy(tasks=(pending.map{it.task()}+snap.tasks).distinctBy{it.id})}
        val snap=snapshot
        val instance=snap?.instanceId
        if(!v.connected || projectJournal!=instance || snap?.features?.contains("project_memory_v1")!=true) {
            projects=emptyList();selectedProject=null;projectPage=null;pendingDecision=null
            projectJournal=instance
        }
        if (!v.connected || developmentJournal!=instance ||
            snap?.features?.contains("project_development_v1")!=true) {
            developmentCatalog=null;developmentJobs=emptyList()
            developmentJobsFresh=false;lastDevelopmentAttemptMs=null
            developmentReceipt=null
            developmentJournal=instance
        }
        if (!v.connected || quickJournal!=instance || snap?.features?.contains("quick_actions_v1")!=true) {
            quickCatalog=null;quickHistory=emptyList();quickResult=null
            quickJournal=instance
            val order=instance?.let{shortcutPrefs.getString("$it.order",null)}.orEmpty()
            quickOrder=order.split(',').filter{it.isNotEmpty()}.take(12)
            val icons=instance?.let{shortcutPrefs.getStringSet("$it.icons",emptySet())}.orEmpty()
            quickIcons=icons.mapNotNull { item ->
                val parts=item.split(':',limit=2)
                parts.takeIf{it.size==2 && it[1] in quickShortcutIcons}?.let{it[0] to it[1]}
            }.toMap()
        }
        if(snap?.features?.contains("quick_actions_v1")==true) {
            v.quickCatalog?.let { catalog ->
                quickCatalog=catalog
                if(catalog.version>=3) {
                    quickOrder=catalog.order
                    quickIcons=catalog.actions.associate{it.id to (it.settings?.icon?:"check")}
                }
            }
            quickHistory=v.quickHistory
            quickResult=v.quickResults.firstOrNull()?.copy(replayed=true)
        }
        if (!v.connected || snap?.features?.contains("ota_candidate_v1") != true) {
            updateCandidate=null
            updateChecked=false
        }
        pendingDevelopment=v.developmentPending?.draft
        developmentNeedsReview=v.developmentPending?.blocked==true
        val composer=v.composer
        if(snap==null||composer==null){
            chatParent=null;pendingChat=null;missingChatParent=false;eventTaskId=null;historyKind=null
            if(!v.damaged){draftWrite?.cancel();composerJournal=null;composerInput=DraftTexts();savedDrafts=DraftTexts();draftSaveFailed=false;draftSaving=false}
            return
        }
        if(composerJournal!=snap.instanceId){
            draftWrite?.cancel();composerJournal=snap.instanceId
            composerInput=composer.texts;draftSaveFailed=false;draftSaving=false
        }
        savedDrafts=composer.texts
        chatParent=snap.tasks.firstOrNull{it.id==composer.parentId&&it.kind=="chat"&&it.state=="succeeded"}
        missingChatParent=composer.parentId!=null&&chatParent==null
        pendingChat=composer.pendingId
    }
    fun startPolling(){
        if(polling?.isActive==true)return
        polling=viewModelScope.launch{
            pollOnce()
            while(true){delay(if(stale)30000L else 10000L);pollOnce()}
        }
    }
    fun stopPolling(){polling?.cancel();polling=null;persistDrafts(true)}
    fun editDraft(isChat:Boolean,text:String,kind:String,model:String?){
        if(busy||storageDamaged||cacheLocked||composerJournal==null||(if(isChat)!chatInputFits(text) else text.length>4000))return
        val changed=if(isChat)composerInput.copy(chat=text) else composerInput.copy(task=text)
        composerInput=if(model!=null&&model.length in 1..200&&kind.length in 1..200)changed.withChoice(kind,model) else changed
        persistDrafts()
    }
    fun editDevelopmentDraft(project:String,draft:DevelopmentDraft) {
        if(busy || storageDamaged || cacheLocked || composerJournal==null || projects.none{it.id==project}) return
        composerInput=composerInput.copy(development=composerInput.development+(project to draft))
        persistDrafts()
    }
    fun editQuickDraft(draft:QuickEditorDraft) {
        if(storageDamaged || cacheLocked || composerJournal==null)return
        composerInput=composerInput.copy(quickEditor=draft)
        persistDrafts()
    }
    fun saveNavigation(navigation:ControlNavigation) {
        if(storageDamaged || cacheLocked || composerJournal==null)return
        composerInput=composerInput.copy(navigation=navigation.encode())
        persistDrafts()
    }
    fun handoffToDevelopment(text:String) {
        if(busy || storageDamaged || cacheLocked || composerJournal==null || text.isBlank() || !developmentInputFits(text)) return
        composerInput=composerInput.copy(codexHandoff=text)
        persistDrafts(true)
    }
    fun acceptDevelopmentHandoff(project:String) {
        val text=composerInput.codexHandoff
        if(busy || text.isBlank() || storageDamaged || cacheLocked || projects.none{it.id==project}) return
        val previous=composerInput.development[project] ?: DevelopmentDraft()
        composerInput=composerInput.copy(development=composerInput.development+(project to previous.copy(text=text)),codexHandoff="")
        persistDrafts(true)
    }
    fun chooseExecutor(kind:String,model:String){
        if(busy||storageDamaged||cacheLocked||composerJournal==null||kind.length !in 1..200||model.length !in 1..200)return
        if(snapshot?.capabilities?.any{it.kind==kind&&model in it.models}!=true)return
        composerInput=composerInput.withChoice(kind,model)
        persistDrafts()
    }
    private fun persistDrafts(immediate:Boolean=false){
        val instance=composerJournal?:return
        if(busy||storageDamaged||cacheLocked)return
        val texts=composerInput
        val previous=draftWrite
        val inFlight=previous?.isActive==true||draftSaving
        previous?.cancel()
        if(texts==savedDrafts&&!inFlight){draftSaveFailed=false;return}
        draftSaving=true;draftSaveFailed=false
        draftWrite=viewModelScope.launch{
            try{
                previous?.join()
                if(!immediate)delay(250)
                repository.saveDrafts(instance,texts)
                applyLocal(repository.state.value)
                draftSaveFailed=false;draftSaving=false
            }catch(e:CancellationException){throw e}
            catch(_:Exception){draftSaveFailed=true;draftSaving=false}
        }
    }
    fun disconnect(){
        if(busy)return
        runWork{
            try{draftWrite?.cancelAndJoin();repository.clear(true)}finally{if(!repository.state.value.connected){pairingCode="";composerInput=DraftTexts();chatParent=null;pendingChat=null}}
        }
    }
    fun clearLocal(){
        if(busy||connected)return
        runWork{draftWrite?.cancelAndJoin();repository.clear(false);origin="";pairingCode="";composerInput=DraftTexts();chatParent=null;pendingChat=null}
    }
    fun connect(){
        if(busy||connected||storageDamaged)return
        val address=try{ControlEndpoint.normalize(origin)}catch(_:Exception){error="Введите корректный HTTPS-адрес.";return}
        val code=pairingCode.trim()
        if(!code.matches(Regex("[A-Za-z0-9_-]{43}"))){error="Введите одноразовый код подключения.";return}
        pairingCode=""
        runWork{repository.pair(address,code)}
    }
    fun refresh(){if(connected&&!refreshing)runWork{
        repository.refresh()
        applyLocal(repository.state.value)
        // An explicit refresh must discover newly deployed native actions even
        // when an older catalog was already restored from encrypted storage.
        if(connected && !stale && quickCatalog!=null &&
            snapshot?.features?.contains("quick_actions_v1")==true)
            quickCatalog=repository.quickCatalog()
        refreshDevelopmentJobsIfDue(force=true)
    }}
    private suspend fun refreshDevelopmentJobsIfDue(force:Boolean=false) {
        val snap=snapshot ?: return
        val instance=snap.instanceId ?: return
        if(!connected || stale || "project_development_v1" !in snap.features)return
        val now=android.os.SystemClock.elapsedRealtime()
        if(!developmentRefreshDue(lastDevelopmentAttemptMs,now,developmentJobsFresh,developmentJobs,force))return
        lastDevelopmentAttemptMs=now
        try{
            val jobs=repository.developmentJobs()
            applyLocal(repository.state.value)
            if(connected && snapshot?.instanceId==instance &&
                snapshot?.features?.contains("project_development_v1")==true) {
                developmentJobs=jobs
                developmentJobsFresh=true
                lastDevelopmentAttemptMs=android.os.SystemClock.elapsedRealtime()
            }
        }catch(e:CancellationException){throw e}
        catch(e:Exception){
            if(snapshot?.instanceId==instance)developmentJobsFresh=false
            throw e
        }
    }
    private suspend fun pollOnce(){
        if(!connected||busy||refreshing)return
        refreshing=true
        val oldError=error
        val wasStale=stale
        try{
            repository.refresh()
            applyLocal(repository.state.value)
            if(!busy&&wasStale&&!stale&&error==oldError)error=null
            if(!busy) {
                try{refreshDevelopmentJobsIfDue(force=wasStale&&!stale)}
                catch(e:CancellationException){throw e}
                catch(e:Exception){
                    if(e is ApiHttpException&&e.status==401)throw e
                    // Keep the last valid list, but never present it as fresh.
                }
                if(snapshot?.features?.contains("quick_actions_v3")==true &&
                    quickHistory.any{it.state in setOf("queued","running","paused")}) {
                    try {
                        quickHistory=repository.quickHistory()
                        quickHistory.firstOrNull{it.id==quickResult?.id}?.let { run ->
                            quickResult=quickResult?.copy(state=run.state,analysis=run.analysis)
                        }
                    }catch(e:CancellationException){throw e}
                    catch(e:Exception){if(e is ApiHttpException && e.status==401)throw e}
                }
            }
        }catch(e:CancellationException){throw e}
        catch(e:Exception){if(!busy||(e is ApiHttpException&&e.status==401))reportError(e,true)}
        finally{refreshing=false}
    }
    fun selectConversation(parent:Task?){
        if(busy)return
        if(parent!=null&&(parent.kind!="chat"||parent.state!="succeeded"||snapshot?.features?.contains("chat_parent")!=true))return
        runWork{repository.selectConversation(parent?.id);applyLocal(repository.state.value)}
    }
    fun loadDialogs(query:String,before:String?=null){
        if(!busy)runWork{repository.dialogs(query,before)}
    }
    fun loadDialogMessages(root:String,before:String?=null){
        if(!busy)runWork{repository.dialogMessages(root,before)}
    }
    fun changeDialog(dialog:DialogSummary,operation:String,title:String?=null){
        if(!busy)runWork{repository.changeDialog(dialog,operation,title)}
    }
    fun canQueue(selectedKind:String,selectedModel:String):Boolean {
        val snap=snapshot?:return false
        return !storageDamaged&&!cacheLocked&&pending.size<20&&OfflinePolicy.durable(snap)&&
            (selectedKind!="chat"||!missingChatParent)&&
            selectedKind in setOf("chat","diagnose")&&snap.capabilities.any{it.kind==selectedKind&&selectedModel in it.models}
    }
    fun submit(selectedKind:String,selectedModel:String){
        val isChat=selectedKind=="chat";val message=if(isChat)chatDraft else draft
        if(busy||message.isBlank()||(if(isChat)!chatInputFits(message,chatInputLimit(snapshot?.features.orEmpty())) else message.length>4000)||(isChat&&pendingChat!=null)||!canQueue(selectedKind,selectedModel))return
        val parent=if(isChat&&snapshot?.features?.contains("chat_parent")==true)chatParent?.id else null
        val id=UUID.randomUUID().toString()
        runWork{
            draftWrite?.cancelAndJoin()
            val entered=composerInput.withChoice(selectedKind,selectedModel)
            repository.enqueue(PendingRequest(id,selectedKind,selectedModel,message.trim(),parent),entered)
            composerInput=if(isChat)entered.copy(chat="") else entered.copy(task="")
            applyLocal(repository.state.value)
            draftSaveFailed=false;draftSaving=false
            if(connected)repository.refresh()
            applyLocal(repository.state.value)
        }
    }
    fun discard(id:String){runWork{repository.discard(id);applyLocal(repository.state.value)}}
    fun retry(id:String){runWork{repository.retry(id);if(connected)repository.refresh()}}
    fun openHistory(kind:String){
        if(busy||storageDamaged||cacheLocked||snapshot?.features?.contains("task_history_v1")!=true)return
        historyKind=kind
        if(connected&&!stale)loadHistory(kind,null)
    }
    fun loadHistory(kind:String,before:String?){
        if(busy||!connected||stale||historyKind!=kind)return
        runWork{repository.history(kind,before);applyLocal(repository.state.value)}
    }
    fun closeHistory(){if(!busy)historyKind=null}
    fun loadProjects() {
        if(!connected || stale || busy)return
        runWork { projects=repository.projectCatalog() }
    }
    fun openProject(project:Project) {
        if(busy || !connected || stale || project !in projects)return
        selectedProject=project
        projectPage=null
        runWork {
            projectPage=repository.projectHistory(project.id,null)
            if(snapshot?.features?.contains("project_development_v1")==true) {
                developmentCatalog=repository.developmentCatalog()
                refreshDevelopmentJobsIfDue(force=true)
            }
        }
    }
    fun loadProjectPage(before:Long?) {
        val project=selectedProject ?: return
        if(!connected || stale || busy)return
        runWork { projectPage=repository.projectHistory(project.id,before) }
    }
    fun writeProjectDecision(draft:DecisionDraft) {
        if(busy || !connected || stale || draft.projectId!=selectedProject?.id)return
        val request=pendingDecision?.takeIf { it.second==draft } ?: (UUID.randomUUID().toString() to draft)
        pendingDecision=request
        runWork {
            repository.recordDecision(request.first,draft)
            pendingDecision=null
            projectDecisionSaved++
            // The write is acknowledged. A failed history read must not turn
            // that receipt into an apparent failed write or stale empty page.
            projectPage=null
            try { projectPage=repository.projectHistory(draft.projectId,null) }
            catch(e:CancellationException){throw e}
            catch(e:Exception) {
                if(e is ApiHttpException && e.status in setOf(401,409))throw e
                error="Решение сохранено сервером. История пока недоступна. Нажмите «Последние записи»."
            }
        }
    }
    fun refreshDevelopment() {
        if(busy || !connected || stale ||
            snapshot?.features?.contains("project_development_v1")!=true)return
        runWork {
            developmentCatalog=repository.developmentCatalog()
            refreshDevelopmentJobsIfDue(force=true)
        }
    }
    fun submitDevelopment(project: String, profile: String, prompt: String, paths: List<String>) {
        val registered=developmentCatalog?.projects?.firstOrNull{it.id==project} ?: return
        val base=registered.base ?: return
        if(busy || !connected || stale ||
            snapshot?.features?.contains("project_development_v1")!=true ||
            paths.isEmpty() || !registered.paths.containsAll(paths))return
        val limits=developmentCatalog?.limits ?: return
        if(!developmentInputFits(prompt,limits.requestChars) || paths.size>limits.sourcePaths) return
        val text=prompt.trim()
        val previous=pendingDevelopment?.takeIf {
            it.project==project && it.base==base && it.profile==profile &&
                it.prompt==text && it.paths==paths
        }
        val request=previous ?: DevelopmentRequest(UUID.randomUUID().toString(),
            project,base,profile,text,paths)
        try{request.validate()}catch(_:Exception){return}
        pendingDevelopment=request
        runWork {
            developmentReceipt=repository.submitDevelopment(request)
            pendingDevelopment=null
            try{refreshDevelopmentJobsIfDue(force=true)}
            catch(e:CancellationException){throw e}
            catch(_:Exception){error="Поручение принято. Список задач обновить не удалось."}
        }
    }
    fun hasPendingDevelopment(project:String):Boolean = pendingDevelopment?.project==project
    fun cancelDevelopment(job:DevelopmentJob) {
        val stopCiRepair=job.canStopCiRepair()
        val feature=if(stopCiRepair)"development_ci_repair_v1" else "development_cancel_v1"
        if(busy || !connected || stale || !developmentJobsFresh ||
            (!job.canCancel() && !stopCiRepair) || snapshot?.features?.contains(feature)!=true)return
        runWork {
            val receipt=repository.cancelDevelopment(job.id,stopCiRepair)
            developmentJobs=developmentJobs.map{current->if(current.id==job.id)
                current.copy(state=receipt.state,commit=receipt.commit,cancelRequested=receipt.cancelRequested) else current}
            try{refreshDevelopmentJobsIfDue(force=true)}
            catch(e:CancellationException){throw e}
            catch(_:Exception){developmentJobsFresh=false;error="Запрос отмены принят. Актуальный результат ещё не получен."}
        }
    }
    fun retryPendingDevelopment() {
        val pending=pendingDevelopment ?: return
        if(busy || stale || !connected || developmentNeedsReview ||
            snapshot?.features?.contains("project_development_v1")!=true)return
        runWork {
            developmentReceipt=repository.submitDevelopment(pending)
            refreshDevelopmentJobsIfDue(force=true)
        }
    }
    fun loadQuickActions() {
        if(busy||!connected||stale||snapshot?.features?.contains("quick_actions_v1")!=true)return
        runWork {
            try {
                // Commit only a fully validated response; never display a partial catalog.
                val catalog=repository.quickCatalog()
                val history=repository.quickHistory()
                quickCatalog=catalog
                quickHistory=history
            } catch(e:Exception) {
                if ((getApplication<Application>().applicationInfo.flags and
                    android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0)
                    android.util.Log.e("ControlQuickActions", "Catalog load failed: "+e.javaClass.simpleName)
                throw e
            }
        }
    }
    // After an acknowledged mutation, a failed refresh must not turn a
    // confirmed server operation into an ambiguous request that users retry.
    private suspend fun refreshQuickCatalogAfterMutation(warning:String) {
        try { quickCatalog=repository.quickCatalog() }
        catch(e:CancellationException) { throw e }
        catch(_:Exception) { error=warning }
    }
    fun saveQuickAction(title:String,steps:List<String>,previous:QuickDefinition?=null,settings:QuickSettings?=previous?.settings) {
        if(busy||!connected||stale||snapshot?.features?.contains("quick_actions_v1")!=true)return
        runWork {
            draftWrite?.cancelAndJoin()
            if(previous==null) repository.quickSave(title,steps,settings)
            else repository.quickEdit(previous,title,steps,settings)
            composerInput=composerInput.copy(quickEditor=QuickEditorDraft())
            quickSavesConfirmed++
            refreshQuickCatalogAfterMutation(
                "Быстрое действие сохранено, но список не обновился. Нажмите «Обновить список».")
        }
    }
    fun deleteQuickAction(id:String) {
        if(busy||!connected||stale||snapshot?.features?.contains("quick_actions_v1")!=true)return
        runWork {
            repository.quickDelete(id)
            quickOrder=quickOrder-id
            quickIcons=quickIcons-id
            saveQuickAppearance()
            refreshQuickCatalogAfterMutation(
                "Удаление подтверждено сервером, но список не обновился. Нажмите «Обновить список».")
        }
    }
    fun moveQuickActionUp(id:String) {
        val ids=orderedQuickDefinitions(quickCatalog?.actions.orEmpty(),quickOrder).map{it.id}.toMutableList()
        val index=ids.indexOf(id)
        if(index<=0)return
        java.util.Collections.swap(ids,index,index-1)
        quickCatalog?.layoutRevision?.let { revision ->
            if(!busy && connected && !stale)runWork {
                repository.quickLayout(revision,ids)
                refreshQuickCatalogAfterMutation("Порядок сохранён, но список не обновился.")
            }
            return
        }
        quickOrder=ids
        saveQuickAppearance()
    }
    fun chooseQuickIcon(id:String,icon:String) {
        if(icon !in quickShortcutIcons || quickCatalog?.actions?.none{it.id==id}!=false)return
        quickCatalog?.actions?.firstOrNull{it.id==id}?.takeIf{it.settings!=null}?.let { action ->
            if(!busy && connected && !stale)runWork {
                repository.quickEdit(action,action.title,action.steps,requireNotNull(action.settings).copy(icon=icon))
                refreshQuickCatalogAfterMutation("Значок сохранён, но список не обновился.")
            }
            return
        }
        quickIcons=quickIcons+(id to icon)
        saveQuickAppearance()
    }
    private fun saveQuickAppearance() {
        val instance=quickJournal?:return
        shortcutPrefs.edit()
            .putString("$instance.order",quickOrder.joinToString(","))
            .putStringSet("$instance.icons",quickIcons.map{(id,icon)->"$id:$icon"}.toSet())
            .apply()
    }
    fun runQuickAction(actionId:String) {
        if(busy||!connected||stale||quickCatalog?.allDefinitions()?.none{it.id==actionId}!=false)return
        runWork {
            val action=quickCatalog?.allDefinitions()?.single{it.id==actionId}?:return@runWork
            if(!canRunQuickAction(action))return@runWork
            quickResult=repository.quickRun(actionId,if((quickCatalog?.version?:2)>=3)action.revision else null)
            try { quickHistory=repository.quickHistory() }
            catch(e:CancellationException) { throw e }
            catch(_:Exception) {
                error="Ответ по запуску получен, но историю обновить не удалось. Нажмите «Обновить список»."
            }
        }
    }
    fun canRunQuickAction(action:QuickDefinition):Boolean {
        val catalog=quickCatalog?:return false
        val profile=action.settings?.profile
        return action.steps.isNotEmpty() && catalog.builtins.firstOrNull{it.id==action.id}?.available!=false &&
            action.steps.all{it in catalog.available} &&
            (action.settings?.mode=="no_ai" || profile==null || profile in catalog.analysisProfiles) &&
            quickHistory.none{it.actionId==action.id && it.state in setOf("queued","running","paused")}
    }
    fun openQuickResult(id:String) {
        if(busy || storageDamaged || cacheLocked)return
        runWork {
            quickResult=if(connected && !stale && snapshot?.features?.contains("quick_actions_v3")==true)
                repository.quickResult(id) else repository.cachedQuickResult(id)
            quickReportOpen=true
        }
    }
    fun canOpenQuickResult(id:String)=!busy && !storageDamaged && !cacheLocked &&
        (id in cachedQuickResultIds || connected && !stale && snapshot?.features?.contains("quick_actions_v3")==true)
    fun closeQuickReport(){quickReportOpen=false}
    fun checkForUpdate() {
        if (busy || !connected || stale) return
        runWork {
            updateCandidate=repository.checkUpdate()
            updateChecked=true
        }
    }
    fun stageUpdate(onReady:(File)->Unit) {
        val update=updateCandidate ?: return
        if (busy || !connected || stale) return
        runWork { onReady(repository.downloadUpdate(update)) }
    }
    fun chooseHistoryConversation(task:Task){
        if(busy||historyKind!="chat"||task.kind!="chat"||task.state!="succeeded")return
        runWork{repository.selectConversation(task.id);applyLocal(repository.state.value);historyKind=null}
    }
    fun canOpenEvents(task:Task):Boolean =
        !busy&&!storageDamaged&&!cacheLocked&&snapshot?.features?.contains("task_events_v1")==true&&
        pending.none{it.id==task.id}&&((connected&&!stale)||eventPages.any{it.page.id==task.id})
    fun openEvents(task:Task){
        if(!canOpenEvents(task))return
        eventTaskId=task.id
        if(connected&&!stale)loadEvents(task.id,0)
    }
    fun loadEvents(id:String,after:Long){
        if(busy||!connected||stale||eventTaskId!=id)return
        runWork{repository.events(id,after);applyLocal(repository.state.value)}
    }
    fun closeEvents(){if(!busy)eventTaskId=null}
    fun cancel(task:Task){
        if(!connected||busy||stale||task.state !in setOf("queued","paused"))return
        runWork{repository.transition(task.id,"cancel")}
    }
    fun switchAutopilot(enabled:Boolean) {
        if(!connected || stale || busy || snapshot?.features?.contains("autopilot_v1")!=true)return
        runWork {repository.switchAutopilot(enabled)}
    }
    fun loadAutopilotEvents(after:Long=0) {
        if(!connected || stale || busy || snapshot?.features?.contains("autopilot_v1")!=true)return
        runWork {repository.autopilotEvents(after)}
    }
    fun transition(task:Task,action:String){
        if(!connected||busy||stale)return
        runWork{repository.transition(task.id,action)}
    }
    private fun runWork(action:suspend ()->Unit){
        if(busy)return
        busy=true;error=null
        viewModelScope.launch{
            val hadSession=connected
            try{action()}catch(e:CancellationException){throw e}
            catch(e:Exception){reportError(e,hadSession)}
            finally{busy=false;if(draftWrite?.isActive!=true&&(composerInput!=savedDrafts||draftSaving))persistDrafts()}
        }
    }
    private fun reportError(e:Exception,hadSession:Boolean){
        error=when{
            e is ApiHttpException&&e.status==401 -> if(hadSession)"Сеанс истёк или отозван. Подключитесь снова." else "Код недействителен, использован или истёк. Получите новый код."
            e is ApiHttpException&&e.status==409 -> "Состояние задачи изменилось. Обновите список."
            e is ApiHttpException -> e.message
            e is javax.net.ssl.SSLException -> "Защищённое соединение не подтверждено. Проверьте адрес, дату устройства и сертификат сервера."
            e is java.net.UnknownHostException -> "Не удалось найти сервер. Проверьте HTTPS-адрес и подключение к сети."
            e is java.net.ConnectException -> "Сервер не отвечает. Проверьте подключение к сети и доступность CONTROL."
            e is java.io.IOException -> if(hadSession) "Связь с сервером прервана. Сохранённые поручения остаются в журнале."
                else "Результат подключения не подтверждён. Проверьте сеть; если код уже использован, получите новый."
            e is IllegalStateException&&e.message?.startsWith("Локальный выход")==true -> e.message
            else -> "Операция не подтверждена. Сохранённые поручения не удалены."
        }
    }
}
private val titles=listOf("Главная","Поручения","Чат","Настройки","Инфраструктура","Проекты","Меню","Быстрые действия","Codex","История поручений","Лимиты","Обновления и подключение","Автопилот","Диалоги","Анализ")
internal fun statusLabel(value:String)=when(value){
    "ok"->"Работает";"degraded"->"Нестабильно";"failed"->"Ошибка";"unknown"->"Не проверено"
    "queued"->"В очереди";"running"->"Выполняется";"succeeded"->"Завершено";"needs_review"->"Требуется проверка"
    "dispatch_started"->"Вызов исполнителя начат";"requeued_before_dispatch"->"Восстановлено до запуска";"disabled"->"Выключен";"enabled"->"Включён";"cancelled"->"Отменено";"paused"->"Приостановлено";"waiting_connection"->"Ожидает связи";"sent_waiting"->"Отправлено, ожидается статус";else->value
}
private fun kindLabel(value:String)=when(value){"diagnose"->"Диагностика (только чтение)";"develop"->"Разработка";"chat"->"Чат";else->value}
private fun modelLabel(value:String)=if(value=="local-readonly")"Штатная диагностика" else value
@Composable internal fun ProfilePicker(profiles:List<String>,selected:String?,enabled:Boolean,onSelect:(String)->Unit){
    var open by rememberSaveable { mutableStateOf(false) }
    var group by rememberSaveable { mutableStateOf<String?>(null) }
    val groups=remember(profiles){profileGroups(profiles)}
    if(profiles.size<=8){
        profiles.forEach{m->FilterChip(m==selected,{onSelect(m)},{Text(modelLabel(m))},enabled=enabled)}
        return
    }
    selected?.let{Text(modelLabel(it),style=MaterialTheme.typography.bodyMedium)}
    OutlinedButton(onClick={group=null;open=true},enabled=enabled){Text("Выбрать модель")}
    if(open&&enabled){
        val entries=groups[group]
        AlertDialog(onDismissRequest={open=false},title={Text(if(entries==null)"Модели" else "Уровень рассуждения")},
            text={key(group){Column(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(4.dp)){
                if(entries==null){
                    groups.keys.forEach{name->
                        OutlinedButton(onClick={group=name},modifier=Modifier.fillMaxWidth()){Text(name)}
                    }
                }else{
                    Text(checkNotNull(group),style=MaterialTheme.typography.titleSmall)
                    entries.forEach{profile->
                        FilterChip(profile==selected,{onSelect(profile);open=false},{Text(modelLabel(profile))},modifier=Modifier.fillMaxWidth())
                    }
                }
            }}},
            confirmButton={TextButton(onClick={open=false}){Text("Закрыть")}},
            dismissButton={if(entries!=null)TextButton(onClick={group=null}){Text("Все модели")}})
    }
}
@Composable private fun ControlScreen(s:ControlState,theme:String,onTheme:(String)->Unit){
    // A revoked journal replaces the whole navigation subtree, including its
    // remembered slot lambdas. Replacing only the state delegate can leave old
    // tab callbacks updating a different state from the visible page.
    key(s.cacheLocked) { ControlNavigationScreen(s,theme,onTheme) }
}
@Composable private fun ControlNavigationScreen(s:ControlState,theme:String,onTheme:(String)->Unit){
    var navigation by rememberSaveable(stateSaver = Saver<ControlNavigation, String>(
        save = { it.encode() }, restore = { ControlNavigation.restore(it) }
    )) { mutableStateOf(ControlNavigation.restore(s.composerInput.navigation)) }
    var navigationInstance by rememberSaveable { mutableStateOf(s.snapshot?.instanceId) }
    LaunchedEffect(s.snapshot?.instanceId,s.cacheLocked) {
        val next=s.snapshot?.instanceId
        navigation=navigation.bindJournal(navigationInstance,next,s.composerInput.navigation,s.cacheLocked)
        navigationInstance=next
        if(next!=null && !s.cacheLocked)s.saveNavigation(navigation)
    }
    val page = navigation.page
    val navigate: (Int) -> Unit = {
        if(navigation.page==14 && it!=14)s.closeQuickReport()
        navigation = navigation.select(it);s.saveNavigation(navigation)
    }
    val closeReport:()->Unit={s.closeQuickReport();navigation=navigation.back();s.saveNavigation(navigation)}
    val pageState = key(s.snapshot?.instanceId) { rememberSaveableStateHolder() }
    BackHandler(navigation.canGoBack) {
        if(navigation.page==14)s.closeQuickReport()
        navigation = navigation.back();s.saveNavigation(navigation)
    }
    val icons=listOf(ControlIcons.Home,Icons.Filled.List,ControlIcons.Chat,
        Icons.Filled.Settings,Icons.Filled.Refresh,Icons.Filled.Build,Icons.Filled.Menu,Icons.Filled.Build,ControlIcons.Code)
    val hasProjects=s.snapshot?.features?.contains("project_memory_v1")==true
    val hasActions=s.snapshot?.features?.contains("quick_actions_v1")==true
    val railPages=ControlNavigation.roots
    LaunchedEffect(s.quickReportOpen,s.quickResult?.id) {
        if(s.quickReportOpen && s.quickResult!=null)navigate(14)
    }
    // Automatically load each section once per journal/visit. A failed
    // request must not trigger an unbounded retry loop as busy toggles.
    var projectAutoLoad by remember { mutableStateOf<String?>(null) }
    var quickAutoLoad by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(page,hasProjects,hasActions,s.connected,s.stale,s.busy) {
        val journal=s.snapshot?.instanceId
        if(page !in setOf(5,8) || !hasProjects || !s.connected || s.stale) projectAutoLoad=null
        if(page !in setOf(0,7) || !hasActions || !s.connected || s.stale) quickAutoLoad=null
        if(!s.busy && s.connected && !s.stale && journal!=null) {
            if(page in setOf(5,8) && hasProjects && s.projects.isEmpty() && projectAutoLoad!=journal) {
                projectAutoLoad=journal
                s.loadProjects()
            }
            if(page in setOf(0,7) && hasActions && s.quickCatalog==null && quickAutoLoad!=journal) {
                quickAutoLoad=journal
                s.loadQuickActions()
            }
        }
    }
    val historyKind=s.historyKind
    if(historyKind!=null){
        val history=s.historyPages.firstOrNull{it.kind==historyKind}
        AlertDialog(onDismissRequest={s.closeHistory()},title={Text("Серверная история")},
            text={Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                if(s.stale||!s.connected)Text("Сохранённая страница — нет связи с сервером.")
                if(history==null)Text(if(s.busy)"Загрузка…" else "Страница ещё не сохранена.")
                else{
                    Text("Записей на странице: "+history.tasks.size,style=MaterialTheme.typography.bodySmall)
                    if(history.tasks.isEmpty())Text("Завершённых задач нет.")
                    key(history.before){
                        history.tasks.forEach{task->
                            Card(Modifier.fillMaxWidth()){Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                                Text(task.title,style=MaterialTheme.typography.titleMedium)
                                Text(statusLabel(task.state))
                                task.model?.let{Text(modelLabel(it),style=MaterialTheme.typography.bodySmall)}
                                if(task.result.isNotBlank())Text(task.result)
                                if(task.kind=="chat"&&task.state=="succeeded"&&s.snapshot?.features?.contains("chat_parent")==true)
                                    TextButton(onClick={s.chooseHistoryConversation(task)},enabled=!s.busy){Text("Продолжить диалог")}
                            }}
                        }
                    }
                }
            }},
            confirmButton={TextButton(onClick={s.closeHistory()},enabled=!s.busy){Text("Закрыть")}},
            dismissButton={Row {
                if(history?.before!=null||history==null)TextButton(onClick={s.loadHistory(historyKind,null)},enabled=!s.busy&&s.connected&&!s.stale){Text("К началу")}
                if(history?.hasMore==true)TextButton(onClick={s.loadHistory(historyKind,history.nextBefore)},enabled=!s.busy&&s.connected&&!s.stale){Text("Далее")}
            }})
    }
    val eventId=s.eventTaskId
    val cached=s.currentEvents
    val events=cached?.page
    if(eventId!=null)AlertDialog(
        onDismissRequest={s.closeEvents()},
        title={Text("Этапы выполнения")},
        text={Column(Modifier.heightIn(max=360.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            if(s.stale||!s.connected)Text("Сохранённые этапы — нет связи с сервером.")
            if(events==null)Text(if(s.busy)"Загрузка…" else "Этапы ещё не сохранены.")
            else{
                Text("Состояние при получении: "+statusLabel(events.state))
                if(events.events.isEmpty())Text("Записи отсутствуют.")
                events.events.forEach{event->
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                        horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        Text(statusLabel(event.state),Modifier.weight(1f),
                            style=MaterialTheme.typography.bodyMedium)
                        Text(formatQuotaTime(event.at.toLong()),style=MaterialTheme.typography.labelSmall,
                            color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }},
        confirmButton={TextButton(onClick={s.closeEvents()},enabled=!s.busy){Text("Закрыть")}},
        dismissButton={Row{
            if(events==null||cached?.after!=0L)TextButton(onClick={s.loadEvents(eventId,0)},enabled=!s.busy&&s.connected&&!s.stale){Text("К началу")}
            if(events?.hasMore==true)TextButton(onClick={s.loadEvents(eventId,events.nextAfter)},enabled=!s.busy&&s.connected&&!s.stale){Text("Далее")}
        }}
    )
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()){
        if(maxWidth>=700.dp){
            Column(Modifier.fillMaxSize()) {
                if(!keyboardOpen)ControlBrandHeader(s)
                Row(Modifier.weight(1f)) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.background) {
                        Column(Modifier.verticalScroll(rememberScrollState()),
                            verticalArrangement=Arrangement.spacedBy(6.dp)) {
                            railPages.forEach { id ->
                                NavigationRailItem(selected=navigation.tab==railPages.indexOf(id), onClick={navigate(id)},
                                    icon={Icon(icons[id],titles[id])},label={Text(when(id) { 4->"Сервисы"; 7->"Действия"; else->titles[id] },maxLines=1)})
                            }
                        }
                    }
                    pageState.SaveableStateProvider(page) {
                        if(page==2) ChatScreen(s,Modifier.weight(1f),{navigate(13)},{navigate(8)},{navigate(1)})
                        else Body(Modifier.weight(1f),s,page,theme,onTheme,navigate,closeReport)
                    }
                }
            }
        }else{
            // Four stable destinations avoid cramped labels and tiny touch targets
            // on narrow phones. Remaining sections stay one tap away in Menu.
            val mainPages=ControlNavigation.roots
            Scaffold(containerColor=MaterialTheme.colorScheme.background,topBar={if(!keyboardOpen)ControlBrandHeader(s)},bottomBar={
                if (!keyboardOpen) NavigationBar(containerColor=MaterialTheme.colorScheme.background) {
                    mainPages.forEach { id ->
                        NavigationBarItem(
                            selected=navigation.tab==mainPages.indexOf(id),
                            onClick={navigate(id)},
                            icon={Icon(icons[id],titles[id])},
                            label={Text(titles[id],maxLines=1,softWrap=false)})
                    }
                }
            }) { padding ->
                pageState.SaveableStateProvider(page) {
                    if(page==2) ChatScreen(s,Modifier.padding(padding),{navigate(13)},{navigate(8)},{navigate(1)})
                    else Body(Modifier.padding(padding),s,page,theme,onTheme,navigate,closeReport)
                }
            }
        }
    }
}

@Composable internal fun ControlCard(
    title:String?, subtitle:String?=null, modifier:Modifier=Modifier,
    content:@Composable ColumnScope.()->Unit
) {
    Card(
        modifier=modifier.fillMaxWidth(),
        shape=RoundedCornerShape(18.dp),
        colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceContainerLow),
        border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement=Arrangement.spacedBy(10.dp)
        ) {
            if (title != null) Text(title,style=MaterialTheme.typography.titleMedium)
            if(!subtitle.isNullOrBlank()) Text(subtitle,style=MaterialTheme.typography.bodyMedium,
                color=MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

@Composable internal fun ControlColumns(
    wide: Boolean,
    start: @Composable ColumnScope.() -> Unit,
    end: @Composable ColumnScope.() -> Unit,
) {
    val spacing = Arrangement.spacedBy(14.dp)
    if (wide) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = spacing) {
            Column(Modifier.weight(1f), verticalArrangement = spacing, content = start)
            Column(Modifier.weight(1f), verticalArrangement = spacing, content = end)
        }
    } else {
        Column(Modifier.fillMaxWidth(), verticalArrangement = spacing) {
            start()
            end()
        }
    }
}

@Composable private fun DashboardConnection(s:ControlState,snap:Snapshot?,navigate:(Int)->Unit) {
    ControlCard(null) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("Состояние CONTROL",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
            StateTag(if(!s.connected)"unknown" else if(s.stale)"degraded" else "ok",
                if(!s.connected)"Не подключён" else if(s.stale)"Нет связи" else "Подключён")
        }
        if(snap!=null && snap.automation==null)TextButton(onClick={navigate(12)}) {
            Text("Автопилот: "+if(s.stale)"Не подтверждён" else statusLabel(snap.autopilot))
        }
        if(snap?.automation!=null)AutopilotControls(s,compact=true,onDetails={navigate(12)})
        if(snap==null)Text(if(s.connected)"Ожидание данных сервера." else
            "Подключите персональный сервер, чтобы увидеть задачи, квоты и сервисы.")
        else Text("Наблюдение: "+observationTime(snap.observedAt),
            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        if(!s.connected || s.stale)Button(onClick={if(s.connected)s.refresh() else navigate(3)},enabled=!s.busy) {
            Text(if(s.connected)"Обновить состояние" else "Подключение")
        }
    }
}

private fun observationTime(value: String): String =
    runCatching { formatQuotaTime(java.time.OffsetDateTime.parse(value).toEpochSecond()) }
        .getOrDefault("Время недоступно")

@Composable private fun DashboardMetric(label: String, count: Int, modifier: Modifier) {
    Surface(modifier,shape=RoundedCornerShape(15.dp),color=MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(horizontal=10.dp,vertical=8.dp)) {
            Text(count.toString(),style=MaterialTheme.typography.titleLarge)
            Text(label,style=MaterialTheme.typography.labelSmall, maxLines=2)
        }
    }
}
@Composable private fun DashboardTasks(s:ControlState,snap:Snapshot?,navigate:(Int)->Unit) {
    snap?.work?.let { work -> WorkQueueCard(s,work,true);return }
    val hasDevelopment=snap?.features?.contains("project_development_v1")==true
    val active=snap?.tasks.orEmpty().filter{
        it.state in setOf("queued","running","paused","waiting_connection","sent_waiting")
    }
    val development=if(hasDevelopment) s.developmentJobs.filter{it.needsProgressPolling()} else emptyList()
    ControlCard("Активные поручения") {
        if(s.stale || snap==null || (hasDevelopment && !s.developmentJobsFresh)) {
            Text("Данные поручений ещё не подтверждены. Последние известные состояния:",
                style=MaterialTheme.typography.bodySmall)
        } else if(active.isEmpty() && development.isEmpty()) {
            Text("Сейчас нет выполняемых поручений.")
        }
        development.take(4).forEach { job ->
            Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text("Разработка · "+job.id.take(8),style=MaterialTheme.typography.titleSmall)
                Text(job.progressLabel(),style=MaterialTheme.typography.bodySmall)
                HorizontalDivider()
            }
        }
        active.take(4).forEach { task ->
            Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(task.title,style=MaterialTheme.typography.titleSmall,
                    maxLines=2,overflow=TextOverflow.Ellipsis)
                StateTag(task.state)
                HorizontalDivider()
            }
        }
        if(hasDevelopment)TextButton(onClick={navigate(5)}){Text("Поручения разработки")}
        TextButton(onClick={navigate(1)}){Text("Все задачи")}
    }
}
@Composable private fun DashboardRecent(s:ControlState,snap: Snapshot,navigate:(Int)->Unit) {
    snap.work?.let { work ->
        WorkQueueCard(s,work,false,limit=1)
        TextButton(onClick={navigate(9)}){Text("История поручений")}
        return
    }
    val recent = snap.tasks.filter { it.state in setOf("succeeded","failed","needs_review") }.take(1)
    val development=if(snap.features.contains("project_development_v1"))
        s.developmentJobs.filterNot{it.needsProgressPolling()}.take(1) else emptyList()
    if (recent.isNotEmpty() || development.isNotEmpty()) ControlCard("Последние результаты") {
        if(development.isNotEmpty() && (!s.developmentJobsFresh || s.stale))
            Text("Разработка: последние известные состояния",style=MaterialTheme.typography.bodySmall)
        development.forEach { job ->
            Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text("Разработка · "+job.id.take(8),style=MaterialTheme.typography.titleSmall)
                Text(job.progressLabel(),style=MaterialTheme.typography.bodySmall)
                TextButton(onClick={navigate(5)}){Text("В проекты")}
                HorizontalDivider()
            }
        }
        recent.forEach { task ->
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(task.title,Modifier.weight(1f),style=MaterialTheme.typography.titleSmall,
                    maxLines=2,overflow=TextOverflow.Ellipsis)
                TextButton(onClick={navigate(if(task.kind=="chat") 2 else 1)}) {
                    Text(statusLabel(task.state))
                }
            }
        }
    }
}

@Composable private fun DashboardInfra(s:ControlState,snap:Snapshot,navigate:(Int)->Unit) {
    ControlCard(null) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Text("Инфраструктура",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
            TextButton(onClick={navigate(4)}){Text("Подробнее")}
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            DashboardMetric("Сервисы",snap.services.size,Modifier.weight(1f))
            DashboardMetric("Сбои",snap.services.count{it.state=="failed"},Modifier.weight(1f))
            DashboardMetric("Проверить",snap.services.count{it.state in setOf("degraded","unknown")},Modifier.weight(1f))
        }
        val problems=snap.services.filter{it.state!="ok"}
        if(problems.isEmpty())Text(if(snap.services.isEmpty())"Наблюдений пока нет." else
            "Подтверждённых отказов в наблюдениях нет.")
        problems.take(3).forEach{item->
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(item.name,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)
                StateTag(if(s.stale)"unknown" else item.state)
            }
        }
    }
}

@Composable private fun StateTag(state:String, override:String?=null) {
    val content=override?:statusLabel(state)
    val palette=MaterialTheme.colorScheme
    val (container, foreground)=when(state) {
        "failed","needs_review","blocked"->palette.errorContainer to palette.onErrorContainer
        "ok","succeeded"->palette.tertiaryContainer to palette.onTertiaryContainer
        "running","queued","degraded","waiting_connection","sent_waiting"->
            palette.primaryContainer to palette.onPrimaryContainer
        else->palette.surfaceContainerHigh to palette.onSurfaceVariant
    }
    Surface(shape=RoundedCornerShape(100.dp),color=container,contentColor=foreground) {
        Text(content,style=MaterialTheme.typography.labelMedium,
            modifier=Modifier.padding(horizontal=10.dp,vertical=5.dp))
    }
}

@Composable private fun ActionTile(title:String,subtitle:String,enabled:Boolean=true,onClick:()->Unit) {
    Surface(onClick=onClick,enabled=enabled,modifier=Modifier.fillMaxWidth(),
        shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.heightIn(min=56.dp).padding(horizontal=4.dp,vertical=8.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                Text(title,style=MaterialTheme.typography.titleSmall)
                Text(subtitle,style=MaterialTheme.typography.bodySmall,maxLines=2,
                    color=MaterialTheme.colorScheme.onSurfaceVariant,overflow=TextOverflow.Ellipsis)
            }
            Icon(Icons.Filled.KeyboardArrowRight,null,Modifier.size(20.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable private fun ChatBubble(text: String, outgoing: Boolean, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(
            topStart=18.dp,topEnd=18.dp,
            bottomStart=if(outgoing) 18.dp else 4.dp,
            bottomEnd=if(outgoing) 4.dp else 18.dp,
        ),
        color = if (outgoing) scheme.primaryContainer else scheme.surfaceContainerHigh,
        contentColor = if (outgoing) scheme.onPrimaryContainer else scheme.onSurface,
    ) {
        if (outgoing) Text(text,Modifier.padding(horizontal=14.dp,vertical=11.dp),
            style=MaterialTheme.typography.bodyLarge)
        else ChatMarkdown(text)
    }
}

@Composable internal fun TaskResultCard(
    t:Task,s:ControlState,isChat:Boolean,continueChat:(Task)->Unit
) {
    val local=s.pending.firstOrNull{it.id==t.id}
    ControlCard(if(isChat) null else t.title,if(isChat) null else kindLabel(t.kind)) {
        if (isChat) ChatBubble(t.title,true,Modifier.align(Alignment.End).padding(start=28.dp))
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            StateTag(t.state)
            Spacer(Modifier.weight(1f))
            if(local==null&&s.snapshot?.features?.contains("task_events_v1")==true)
                TextButton(onClick={s.openEvents(t)},enabled=s.canOpenEvents(t)){Text("Этапы")}
        }
        if(t.state=="running") LinearProgressIndicator(Modifier.fillMaxWidth())
        if(isChat && t.result.isNotBlank()) {
            ChatBubble(t.result,false,Modifier.align(Alignment.Start).padding(end=24.dp))
        } else if(t.result.isNotBlank()) {
            Surface(shape=RoundedCornerShape(16.dp),
                color=MaterialTheme.colorScheme.surfaceVariant) {
                Text(t.result,Modifier.fillMaxWidth().padding(14.dp),
                    style=MaterialTheme.typography.bodyMedium)
            }
        }
        if(isChat&&t.parentId!=null)
            Text("Ответ с учётом предыдущего диалога",
                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        if(isChat&&t.state=="succeeded"&&s.snapshot?.features?.contains("chat_parent")==true)
            TextButton(onClick={continueChat(t)},enabled=!s.busy){Text("Продолжить диалог")}
        if(local!=null&&!local.attempted)
            TextButton(onClick={s.discard(t.id)},enabled=!s.busy){Text("Удалить неотправленное")}
        if(local?.blocked==true&&!local.acknowledged)
            OutlinedButton(onClick={s.retry(t.id)},enabled=!s.busy){Text("Повторить отправку")}
        if(local==null&&t.state in setOf("queued","paused")) {
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                if(s.snapshot?.features?.contains("pause_queued")==true)
                    OutlinedButton(onClick={s.transition(t,if(t.state=="queued")"pause" else "resume")},
                        enabled=!s.busy&&!s.stale&&s.connected) {
                        Text(if(t.state=="queued")"Приостановить" else "Возобновить")
                    }
                if(s.snapshot?.features?.contains("cancel_queued")==true)
                    TextButton(onClick={s.cancel(t)},enabled=!s.busy&&!s.stale&&s.connected) {
                        Text("Отменить")
                    }
            }
        }
    }
}

@Composable internal fun OfficialChatHandoff(s: ControlState) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var open by remember { mutableStateOf(false) }
    var includeContext by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    val parent = s.chatParent
    val enabled = !s.busy && !s.storageDamaged && !s.cacheLocked && s.pendingChat == null
    TextButton(onClick = { includeContext = false; notice = ""; open = true }, enabled = enabled) {
        Text("Открыть обычный ChatGPT")
    }
    if (open && enabled) {
        val text = chatHandoffText(s.chatDraft, parent?.title, parent?.result, includeContext)
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("Передача в ChatGPT") },
            text = {
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Официальный чат откроется отдельно. Вставьте сообщение и отправьте его сами. Ответ не синхронизируется автоматически.")
                    if (parent != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = includeContext, onCheckedChange = { includeContext = it; notice = "" })
                            Text("Включить предыдущий вопрос и ответ")
                        }
                    }
                    if (text.isNotBlank()) {
                        Text("Предпросмотр", style = MaterialTheme.typography.titleSmall)
                        androidx.compose.foundation.text.selection.SelectionContainer { Text(text) }
                        TextButton(onClick = {
                            try {
                                val clip = android.content.ClipData.newPlainText("ChatGPT", text)
                                clip.description.extras = android.os.PersistableBundle().apply {
                                    putBoolean("android.content.extra.IS_SENSITIVE", true)
                                }
                                context.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(clip)
                                notice = "Скопировано. Черновик сохранён в приложении."
                            } catch (_: Exception) { notice = "Не удалось скопировать сообщение." }
                        }) { Text("Скопировать сообщение") }
                    }
                    if (notice.isNotEmpty()) Text(notice, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse("https://chatgpt.com/")))
                        open = false
                    } catch (_: android.content.ActivityNotFoundException) {
                        notice = "Нет приложения для открытия официального сайта."
                    } catch (_: SecurityException) {
                        notice = "Не удалось открыть официальный сайт."
                    }
                }) { Text("Открыть ChatGPT") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Закрыть") } }
        )
    }
}

@Composable private fun Body(
    modifier:Modifier,s:ControlState,page:Int,theme:String,
    onTheme:(String)->Unit,navigate:(Int)->Unit,onCloseReport:()->Unit
) {
    val scroll=rememberScrollState()
    val scope=rememberCoroutineScope()
    val snap=s.snapshot
    BoxWithConstraints(modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter) {
        val tabletGrid=maxWidth>=670.dp
        Column(
            Modifier.widthIn(max=1000.dp).fillMaxWidth().fillMaxHeight()
                .verticalScroll(scroll).padding(horizontal=16.dp,vertical=20.dp),
            verticalArrangement=Arrangement.spacedBy(16.dp)
        ) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if(page==0)"Центр управления" else titles[page],
                        style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold)
                }
            }
            // Polling must not insert/remove a child in the scrolling column.
            Box(Modifier.fillMaxWidth().height(4.dp)) {
                if(s.busy||s.refreshing)LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if(s.error!=null||s.storageDamaged||s.cacheLocked||s.syncWarning) {
                ControlCard("Требуется внимание") {
                    s.error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                    if(s.storageDamaged)Text("Локальное хранилище недоступно. Данные не перезаписаны.")
                    if(s.cacheLocked)Text("Сеанс отозван. Для доступа к данным подключитесь снова.")
                    if(s.syncWarning)Text("Поручения сохранены. Фоновая отправка временно недоступна.")
                }
            }
            if(s.stale)StateTag("waiting_connection","Нет актуальных данных сервера")
            when(page) {
                0 -> {
                    DashboardConnection(s,snap,navigate)
                    if(snap!=null)DashboardInfra(s,snap,navigate)
                    if(s.connected && snap?.features?.contains("quick_actions_v1")==true)
                        HomeQuickActions(s) { navigate(7) }
                    if(snap!=null) {
                        ControlColumns(tabletGrid,
                            start={DashboardRecent(s,snap,navigate)},
                            end={DashboardTasks(s,snap,navigate)})
                    }
                }
                1,2 -> {
                    val isChat=page==2
                    ControlColumns(tabletGrid, start={
                        val available=snap?.capabilities.orEmpty().filter{
                            if(isChat)it.kind=="chat" else it.kind!="chat"
                        }
                        ControlCard(if(isChat)"Сообщение в чат" else "Новое поручение") {
                            if(isChat&&snap?.features?.contains("chat_parent")==true) {
                                Text(if(s.missingChatParent)"Предыдущий диалог недоступен. Выберите другой." else
                                    if(s.chatParent==null)"Без предыдущего контекста" else
                                        "Продолжение: "+s.chatParent!!.title.take(80),
                                    style=MaterialTheme.typography.bodySmall)
                                TextButton(onClick={s.selectConversation(null)},enabled=!s.busy){
                                    Text("Новый диалог")
                                }
                                if(s.pendingChat!=null) {
                                    val waiting=snap.tasks.firstOrNull{it.id==s.pendingChat&&it.state=="queued"}
                                    val quotaWait="codex_usage_v1" in snap.features &&
                                        codexQuotaDeferred(waiting?.model,snap.codexUsage,s.stale,System.currentTimeMillis()/1000)
                                    if(quotaWait) StateTag("queued","Ожидает квоту Codex")
                                    else StateTag("running","Ответ готовится")
                                }
                            }
                            if(available.isEmpty()) Text("Сервер пока не предоставил доступного исполнителя.")
                            else {
                                val selectedKind=if(isChat)"chat" else
                                    s.composerInput.taskKind?.takeIf{kind->available.any{it.kind==kind}}
                                        ?:available.first().kind
                                val selected=available.firstOrNull{it.kind==selectedKind}
                                val selectedModel=s.composerInput.modelFor(selectedKind,selected?.models.orEmpty())
                                if(!isChat) {
                                    Text("Режим",style=MaterialTheme.typography.titleSmall)
                                    available.forEach{c->
                                        FilterChip(c.kind==selectedKind,{
                                            if(c.kind!=selectedKind)c.models.firstOrNull()?.let{
                                                s.chooseExecutor(c.kind,it)
                                            }
                                        },{Text(kindLabel(c.kind))},enabled=!s.busy)
                                    }
                                }
                                if(!isChat && selected?.models?.size!=1)
                                    Text("Модель",style=MaterialTheme.typography.titleSmall)
                                val sharedQuotaDeferred=isChat&&snap?.features?.contains("codex_usage_v1")==true&&
                                    codexQuotaDeferred("codex:",snap?.codexUsage,s.stale,System.currentTimeMillis()/1000)
                                ProfilePicker(quotaAwareProfiles(selected?.models.orEmpty(),sharedQuotaDeferred),selectedModel,
                                    !s.busy&&!s.storageDamaged&&!s.cacheLocked) {
                                    s.chooseExecutor(selectedKind,it)
                                }
                                val quotaDeferred=sharedQuotaDeferred&&selectedModel?.startsWith("codex:")==true
                                if(quotaDeferred) {
                                    val usage=snap?.codexUsage
                                    val denied=!s.stale&&usage?.isFresh(System.currentTimeMillis()/1000)==true&&
                                        usage?.ordinaryUsageAllowed==false
                                    StateTag("unknown",if(denied)"Квота Codex приостановлена" else "Квота Codex не подтверждена")
                                    Text("Сообщение останется в очереди до подтверждения доступной квоты. Смена модели Codex не снимает общее ограничение.",
                                        style=MaterialTheme.typography.bodySmall)
                                    Text(if(selected?.models.orEmpty().any{!it.startsWith("codex:")})
                                        "Можно выбрать другого подключённого исполнителя."
                                        else "Другой исполнитель чата не подключён.",
                                        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                    if(s.pendingChat!=null)Text("Для смены исполнителя уже ожидающего запроса сначала отмените его в истории.",
                                        style=MaterialTheme.typography.bodySmall)
                                }
                                if(isChat&&selectedModel?.startsWith("gpt-")==true)
                                    Text("Отдельный API: возможна отдельная оплата.",
                                        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                val message=if(isChat)s.chatDraft else s.draft
                                OutlinedTextField(message,{
                                    s.editDraft(isChat,it,selectedKind,selectedModel)
                                },Modifier.fillMaxWidth(),label={
                                    Text(if(isChat)"Сообщение" else "Поручение")
                                },minLines=1,maxLines=4,enabled=!s.busy&&!s.storageDamaged&&!s.cacheLocked,
                                    shape=RoundedCornerShape(18.dp))
                                if(isChat) key(snap?.instanceId) {
                                    ChatTextFile(!s.busy&&!s.storageDamaged&&!s.cacheLocked,
                                        message) { s.editDraft(true,it,selectedKind,selectedModel) }
                                }
                                val saved=if(isChat)s.savedDrafts.chat else s.savedDrafts.task
                                if(message.isNotEmpty()||message!=saved||s.draftSaving) {
                                    Text(if(s.draftSaveFailed)"Черновик не сохранён" else
                                        if(message==saved&&!s.draftSaving)"Черновик сохранён" else
                                            "Сохранение черновика…",
                                        style=MaterialTheme.typography.bodySmall)
                                }
                                Button(onClick={selectedModel?.let{s.submit(selectedKind,it)}},
                                    enabled=!s.busy&&message.isNotBlank()&&message.length<=4000&&
                                        selectedModel!=null&&s.canQueue(selectedKind,selectedModel)&&
                                        (!isChat||s.pendingChat==null),
                                    modifier=if(isChat) Modifier.align(Alignment.End)
                                        else Modifier.fillMaxWidth().heightIn(min=48.dp)) {
                                    Text(if(s.stale||!s.connected)"Сохранить поручение" else
                                        if(quotaDeferred)"Сохранить в очередь" else
                                        if(isChat)"Отправить" else "Запустить")
                                }
                            }
                            if(isChat) OfficialChatHandoff(s)
                            if(isChat&&snap?.capabilities?.any{it.kind=="diagnose"&&"local-readonly" in it.models}==true) {
                                TextButton(onClick={
                                    s.chooseExecutor("diagnose","local-readonly")
                                    navigate(1)
                                },enabled=!s.busy&&!s.storageDamaged&&!s.cacheLocked){
                                    Text("Диагностика без ИИ")
                                }
                            }
                        }
                    },end={
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                            Text(if(isChat)"История диалогов" else "История задач",
                                style=MaterialTheme.typography.titleLarge,modifier=Modifier.weight(1f))
                            if(snap?.features?.contains("task_history_v1")==true)
                                TextButton(onClick={s.openHistory(if(isChat)"chat" else "diagnose")},
                                    enabled=!s.busy&&!s.storageDamaged&&!s.cacheLocked){
                                    Text("Вся история")
                                }
                        }
                        val tasks=snap?.tasks.orEmpty().filter{
                            if(isChat)it.kind=="chat" else it.kind!="chat"
                        }
                        if(tasks.isEmpty())ControlCard("Пока пусто"){
                            Text(if(isChat)"Начните новый разговор." else "Создайте первое поручение.")
                        }
                        tasks.take(30).forEach{task->
                            TaskResultCard(task,s,isChat) {
                                s.selectConversation(it)
                                scope.launch{scroll.animateScrollTo(0)}
                            }
                        }
                    })
                }
                4 -> {
                    ControlColumns(tabletGrid,start={
                        ControlCard("Диагностика","Проверка состояния сервисов") {
                            StateTag(snap?.autopilot?:"unknown","Автопилот: "+statusLabel(snap?.autopilot?:"unknown"))
                            val a=snap?.assessment
                            Text(if(s.stale)"Нет свежих подтверждённых данных" else if(a==null)
                                "Сервер не предоставил заключение." else when(a.state){
                                    "confirmed_faults"->"Есть подтверждённые отказы"
                                    "insufficient_evidence"->"Недостаточно данных"
                                    "degraded_observations"->"Обнаружена нестабильность"
                                    else->"Отказов в наблюдениях не обнаружено"
                                })
                            if(a?.coverageComplete==false)Text("Проверены не все необходимые показатели.")
                            Button(onClick={navigate(1)},
                                enabled=snap?.capabilities?.any{it.kind=="diagnose"}==true){
                                Text("Поручить диагностику")
                            }
                        }
                        snap?.assessment?.findings.orEmpty().forEach{finding->
                            ControlCard(finding.name,"Требует внимания"){
                                StateTag(finding.state)
                                Text(when(finding.nextStep) {
                                    "investigate_cause"->"Нужно установить причину отказа"
                                    "confirm_observation"->"Нужно подтвердить нестабильность"
                                    else->"Нужно получить актуальные данные"
                                })
                            }
                        }
                    },end={
                        val findings=snap?.assessment?.findings.orEmpty().map { it.name }.toSet()
                        val services=snap?.services.orEmpty()
                        if(services.isEmpty())ControlCard("Сервисы"){
                            Text("Наблюдений пока нет.")
                        }
                        else ControlCard("Сервисы"){
                            services.forEachIndexed{index,item->
                                if(tabletGrid || item.name !in findings) {
                                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                                        Text(item.name,Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
                                        StateTag(if(s.stale)"unknown" else item.state)
                                    }
                                }
                                Text(if(s.stale)"Обновите подключение" else item.detail,
                                    style=MaterialTheme.typography.bodySmall,
                                    color=MaterialTheme.colorScheme.onSurfaceVariant)
                                if(index < services.lastIndex) HorizontalDivider()
                            }
                        }
                    })
                }
                5 -> ProjectsScreen(s,tabletGrid)
                8 -> CodexScreen(s,tabletGrid)
                9 -> TaskArchiveScreen(s)
                10 -> CodexQuotaCard(snap?.codexUsage,s.stale)
                11 -> ControlCard("Обновления") { UpdateSection(s) }
                12 -> AutopilotScreen(s)
                14 -> QuickReportScreen(s,onCloseReport)
                13 -> DialogHistoryScreen(s) { navigate(2) }
                7 -> QuickActionsSection(s,tabletGrid)
                6 -> {
                    ControlColumns(tabletGrid,start={
                    ControlCard("Работа") {
                        ActionTile("Новое поручение","Диагностика и доступные исполнители"){navigate(1)}
                        ActionTile("Проекты","Репозитории и области работы"){navigate(5)}
                        ActionTile("Инфраструктура","Наблюдения MONITOR и диагностика"){navigate(4)}
                        ActionTile("История поручений","Все исполнители и результаты"){navigate(9)}
                        ActionTile("Быстрые действия","Создать и упорядочить"){navigate(7)}
                        ActionTile("Автопилот","Полномочия и журнал"){navigate(12)}
                    }
                    },end={
                    ControlCard("Приложение") {
                        ActionTile("Лимиты и использование","Данные провайдера"){navigate(10)}
                        ActionTile("Настройки","Темы, безопасность, подключение"){navigate(3)}
                        ActionTile("Обновления и подключение","Версия и OTA"){navigate(11)}
                    }
                    })
                    Text("PHANTOM CONTROL · "+BuildConfig.VERSION_NAME,
                        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                3 -> {
                    ControlColumns(tabletGrid,start={
                        ControlCard("Подключение") {
                            OutlinedTextField(s.origin,{s.origin=it},Modifier.fillMaxWidth(),
                                label={Text("HTTPS-адрес")},singleLine=true,
                                enabled=!s.busy&&!s.connected&&!s.hasLocalData&&!s.storageDamaged)
                            if(!s.connected)OutlinedTextField(s.pairingCode,{s.pairingCode=it},
                                Modifier.fillMaxWidth(),label={Text("Одноразовый код")},singleLine=true,
                                visualTransformation=PasswordVisualTransformation(),enabled=!s.busy)
                            Text(if(s.connected)"Сеанс активен. Срок действия до 12 часов." else
                                "Код действует 10 минут. Получите его через доверенный канал владельца.",
                                style=MaterialTheme.typography.bodySmall)
                            var confirmClear by remember { mutableStateOf(false) }
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                Button(onClick={s.connect()},enabled=!s.busy&&!s.connected&&!s.storageDamaged){
                                    Text("Подключить")
                                }
                                OutlinedButton(onClick={
                                    if(s.pending.isEmpty()&&s.draft.isEmpty()&&s.chatDraft.isEmpty())
                                        s.disconnect() else confirmClear=true
                                },enabled=!s.busy&&s.connected){Text("Выйти")}
                            }
                            if(!s.connected&&(s.hasLocalData||s.storageDamaged))
                                TextButton(onClick={confirmClear=true},enabled=!s.busy){
                                    Text("Удалить локальные данные")
                                }
                            if(confirmClear)AlertDialog(onDismissRequest={confirmClear=false},
                                title={Text("Удалить локальные данные?")},
                                text={Text("Сохранённые данные и неотправленные поручения будут удалены. Серверные задачи не отменяются.")},
                                confirmButton={TextButton(onClick={
                                    confirmClear=false
                                    if(s.connected)s.disconnect() else s.clearLocal()
                                }){Text("Удалить")}},
                                dismissButton={TextButton(onClick={confirmClear=false}){Text("Отмена")}})
                        }
                    },end={
                        ControlCard("Оформление") {
                            listOf("auto" to "Авто","light" to "Светлая",
                                "graphite" to "Графит","navy" to "Тёмно-синяя")
                                .chunked(2).forEach{group->
                                    Row(Modifier.fillMaxWidth(),
                                        horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                                        group.forEach{(key,label)->
                                            FilterChip(theme==key,{onTheme(key)},{Text(label)},
                                                modifier=Modifier.weight(1f))
                                        }
                                    }
                                }
                        }
                        if(snap?.features?.contains("codex_usage_v1")==true)
                            CodexQuotaCard(snap.codexUsage,s.stale)
                        if(snap?.features?.contains("ota_candidate_v1")==true)
                            ControlCard("Обновления") {
                                UpdateSection(s)
                            }
                    })
                }
            }
        }
    }
}

@Composable
internal fun CodexQuotaCard(usage:CodexUsage?,offline:Boolean) {
    ControlCard("Квоты ChatGPT") {
        if(usage==null)Text("Сведения о квоте недоступны.")
        else {
            val fresh=!offline&&usage.isFresh(System.currentTimeMillis()/1000)
            StateTag(if(!fresh)"unknown" else if(usage.ordinaryUsageAllowed==true)"ok" else "degraded",
                when {
                    !fresh->"Сохранённое наблюдение"
                    usage.ordinaryUsageAllowed==true->"Обычное использование доступно"
                    usage.ordinaryUsageAllowed==false->"Обычное использование приостановлено"
                    else->"Доступность использования неизвестна"
                })
            usage.windows.forEach { (name,window)->
                val label=when(window.durationMinutes) {
                    300L->"5 часов"
                    10080L->"7 дней"
                    null->if(name=="primary")"Первое окно" else "Второе окно"
                    else->window.durationMinutes.toString()+" мин"
                }
                Text(label+" · использовано "+window.usedPercent+"%",
                    style=MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(
                    progress={window.usedPercent.coerceIn(0,100)/100f},
                    modifier=Modifier.fillMaxWidth().height(8.dp),
                    color=MaterialTheme.colorScheme.primary,
                    trackColor=MaterialTheme.colorScheme.surfaceVariant)
                window.resetsAt?.let{
                    Text("Сброс: "+formatQuotaTime(it),style=MaterialTheme.typography.bodySmall,
                        color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text("Проверено "+formatQuotaTime(usage.observedAt),
                style=MaterialTheme.typography.bodySmall,
                color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
