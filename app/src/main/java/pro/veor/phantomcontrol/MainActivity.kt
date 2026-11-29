package pro.veor.phantomcontrol

import android.os.Bundle
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.collect
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
            val dark = isSystemInDarkTheme()
            val scheme = when(theme) {
                "navy" -> darkColorScheme(primary=Color(0xFFAEC5E4),background=Color(0xFF0D1625),
                    surface=Color(0xFF1C2A3D),surfaceVariant=Color(0xFF2C3B50),
                    onSurfaceVariant=Color(0xFFBFCCDC),outlineVariant=Color(0xFF3B4B61))
                "graphite" -> darkColorScheme(primary=Color(0xFFC7D5E4),background=Color(0xFF121519),
                    surface=Color(0xFF22282F),surfaceVariant=Color(0xFF303943),
                    onSurfaceVariant=Color(0xFFCBD4DD),outlineVariant=Color(0xFF3C4652))
                "light" -> lightColorScheme(primary=Color(0xFF355D89),background=Color(0xFFF0F2F4),
                    surface=Color(0xFFE5E8ED),surfaceVariant=Color(0xFFD8DFE7),
                    onSurfaceVariant=Color(0xFF475569),outlineVariant=Color(0xFFC3CCD8))
                else -> if(dark) darkColorScheme(primary=Color(0xFFC7D5E4),background=Color(0xFF121519),
                    surface=Color(0xFF22282F),surfaceVariant=Color(0xFF303943),
                    onSurfaceVariant=Color(0xFFCBD4DD),outlineVariant=Color(0xFF3C4652))
                else lightColorScheme(primary=Color(0xFF355D89),background=Color(0xFFF0F2F4),
                    surface=Color(0xFFE5E8ED),surfaceVariant=Color(0xFFD8DFE7),
                    onSurfaceVariant=Color(0xFF475569),outlineVariant=Color(0xFFC3CCD8))
            }
            MaterialTheme(colorScheme=scheme) {
                // A theme does not paint the window itself. The tablet layout
                // has no Scaffold and must not expose the Android window color.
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
    var projectPage by mutableStateOf<ProjectPage?>(null);private set
    var projectDecisionSaved by mutableIntStateOf(0);private set
    var updateCandidate by mutableStateOf<AppUpdate?>(null);private set
    var updateChecked by mutableStateOf(false);private set
    var quickCatalog by mutableStateOf<QuickCatalog?>(null);private set
    var quickHistory by mutableStateOf<List<QuickRunHistory>>(emptyList());private set
    var quickResult by mutableStateOf<QuickRunResult?>(null);private set
    var quickSavesConfirmed by mutableIntStateOf(0);private set
    private val repository=ControlRepository.get(application)
    private var polling:Job?=null
    private var draftWrite:Job?=null
    private var composerJournal:String?=null
    private var projectJournal:String?=null
    private var quickJournal:String?=null
    private var unresolvedQuickRun:Pair<String,String>?=null
    private var pendingQuickSave:PendingQuickSave?=null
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
        snapshot=v.snapshot?.let{snap->snap.copy(tasks=(pending.map{it.task()}+snap.tasks).distinctBy{it.id})}
        val snap=snapshot
        val instance=snap?.instanceId
        if(!v.connected || projectJournal!=instance || snap?.features?.contains("project_memory_v1")!=true) {
            projects=emptyList();selectedProject=null;projectPage=null;pendingDecision=null
            projectJournal=instance
        }
        if (!v.connected || quickJournal!=instance || snap?.features?.contains("quick_actions_v1")!=true) {
            quickCatalog=null;quickHistory=emptyList();quickResult=null;unresolvedQuickRun=null;pendingQuickSave=null
            quickJournal=instance
        }
        if (!v.connected || snap?.features?.contains("ota_candidate_v1") != true) {
            updateCandidate=null
            updateChecked=false
        }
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
        if(busy||storageDamaged||cacheLocked||composerJournal==null||text.length>4000)return
        val changed=if(isChat)composerInput.copy(chat=text) else composerInput.copy(task=text)
        composerInput=if(model!=null&&model.length in 1..200&&kind.length in 1..200)changed.withChoice(kind,model) else changed
        persistDrafts()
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
    fun refresh(){if(connected&&!refreshing)runWork{repository.refresh();applyLocal(repository.state.value)}}
    private suspend fun pollOnce(){
        if(!connected||busy||refreshing)return
        refreshing=true
        val oldError=error
        val wasStale=stale
        try{
            repository.refresh()
            applyLocal(repository.state.value)
            if(!busy&&wasStale&&!stale&&error==oldError)error=null
        }catch(e:CancellationException){throw e}
        catch(e:Exception){if(!busy||(e is ApiHttpException&&e.status==401))reportError(e,true)}
        finally{refreshing=false}
    }
    fun selectConversation(parent:Task?){
        if(busy)return
        if(parent!=null&&(parent.kind!="chat"||parent.state!="succeeded"||snapshot?.features?.contains("chat_parent")!=true))return
        runWork{repository.selectConversation(parent?.id);applyLocal(repository.state.value)}
    }
    fun canQueue(selectedKind:String,selectedModel:String):Boolean {
        val snap=snapshot?:return false
        return !storageDamaged&&!cacheLocked&&pending.size<20&&OfflinePolicy.durable(snap)&&
            (selectedKind!="chat"||!missingChatParent)&&
            selectedKind in setOf("chat","diagnose")&&snap.capabilities.any{it.kind==selectedKind&&selectedModel in it.models}
    }
    fun submit(selectedKind:String,selectedModel:String){
        val isChat=selectedKind=="chat";val message=if(isChat)chatDraft else draft
        if(busy||message.isBlank()||message.length>4000||(isChat&&pendingChat!=null)||!canQueue(selectedKind,selectedModel))return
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
        loadProjectPage(null)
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
            projectPage=repository.projectHistory(draft.projectId,null)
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
    fun saveQuickAction(title:String,steps:List<String>) {
        if(busy||!connected||stale||snapshot?.features?.contains("quick_actions_v1")!=true)return
        val attempt=try {
            prepareQuickSave(pendingQuickSave,title,steps,quickStepNames.keys)
        } catch (_:IllegalArgumentException) { return }
        // A network timeout is not proof of failure. Keep the same request ID
        // for the same definition until the server confirms the save.
        pendingQuickSave=attempt
        runWork {
            repository.quickSave(attempt.id,attempt.title,attempt.steps)
            pendingQuickSave=null
            quickSavesConfirmed++
            refreshQuickCatalogAfterMutation(
                "Быстрое действие сохранено, но список не обновился. Нажмите «Обновить список».")
        }
    }
    fun deleteQuickAction(id:String) {
        if(busy||!connected||stale||snapshot?.features?.contains("quick_actions_v1")!=true)return
        runWork {
            repository.quickDelete(id)
            refreshQuickCatalogAfterMutation(
                "Удаление подтверждено сервером, но список не обновился. Нажмите «Обновить список».")
        }
    }
    fun runQuickAction(actionId:String) {
        if(busy||!connected||stale||quickCatalog?.actions?.none{it.id==actionId}!=false)return
        val id=unresolvedQuickRun?.takeIf{it.first==actionId}?.second?:UUID.randomUUID().toString()
        unresolvedQuickRun=actionId to id
        runWork {
            quickResult=repository.quickRun(id,actionId)
            unresolvedQuickRun=null
            try { quickHistory=repository.quickHistory() }
            catch(e:CancellationException) { throw e }
            catch(_:Exception) {
                error="Ответ по запуску получен, но историю обновить не удалось. Нажмите «Обновить список»."
            }
        }
    }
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
            e is IllegalStateException&&e.message?.startsWith("Локальный выход")==true -> e.message
            else -> "Операция не подтверждена. Сохранённые поручения не удалены."
        }
    }
}
private val titles=listOf("Главная","Задачи","Чат","Настройки","Инфраструктура","Проекты","Меню","Быстрые действия")
private fun statusLabel(value:String)=when(value){
    "ok"->"Работает";"degraded"->"Нестабильно";"failed"->"Ошибка";"unknown"->"Не проверено"
    "queued"->"В очереди";"running"->"Выполняется";"succeeded"->"Завершено";"needs_review"->"Требуется проверка"
    "dispatch_started"->"Вызов исполнителя начат";"requeued_before_dispatch"->"Восстановлено до запуска";"disabled"->"Выключен";"cancelled"->"Отменено";"paused"->"Приостановлено";"waiting_connection"->"Ожидает связи";"sent_waiting"->"Отправлено, ожидается статус";else->value
}
private fun kindLabel(value:String)=when(value){"diagnose"->"Диагностика (только чтение)";"develop"->"Разработка";"chat"->"Чат";else->value}
private fun modelLabel(value:String)=if(value=="local-readonly")"Штатная диагностика" else value
@Composable private fun ProfilePicker(profiles:List<String>,selected:String?,enabled:Boolean,onSelect:(String)->Unit){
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
    var page by rememberSaveable { mutableIntStateOf(0) }
    BackHandler(page!=0){page=0}
    val icons=listOf(Icons.Filled.Home,Icons.Filled.List,Icons.Filled.Email,
        Icons.Filled.Settings,Icons.Filled.Refresh,Icons.Filled.Build,Icons.Filled.Menu,Icons.Filled.Build)
    val hasProjects=s.snapshot?.features?.contains("project_memory_v1")==true
    val hasActions=s.snapshot?.features?.contains("quick_actions_v1")==true
    val railPages=listOf(0,2,1,6,4)+ (if(hasProjects)listOf(5)else emptyList())+
        (if(hasActions)listOf(7)else emptyList())
    // Automatically load each section once per journal/visit. A failed
    // request must not trigger an unbounded retry loop as busy toggles.
    var projectAutoLoad by remember { mutableStateOf<String?>(null) }
    var quickAutoLoad by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(page,hasProjects,hasActions,s.connected,s.stale,s.busy) {
        val journal=s.snapshot?.instanceId
        if(page!=5 || !hasProjects || !s.connected || s.stale) projectAutoLoad=null
        if(page!=7 || !hasActions || !s.connected || s.stale) quickAutoLoad=null
        if(!s.busy && s.connected && !s.stale && journal!=null) {
            if(page==5 && hasProjects && s.projects.isEmpty() && projectAutoLoad!=journal) {
                projectAutoLoad=journal
                s.loadProjects()
            }
            if(page==7 && hasActions && s.quickCatalog==null && quickAutoLoad!=journal) {
                quickAutoLoad=journal
                s.loadQuickActions()
            }
        }
        if(page==5 && !hasProjects && !s.busy) page=6
        if(page==7 && !hasActions && !s.busy) page=6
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
                    Text(statusLabel(event.state))
                    Text(java.time.Instant.ofEpochSecond(event.at.toLong()).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss")),style=MaterialTheme.typography.bodySmall)
                }
            }
        }},
        confirmButton={TextButton(onClick={s.closeEvents()},enabled=!s.busy){Text("Закрыть")}},
        dismissButton={Row{
            if(events==null||cached?.after!=0L)TextButton(onClick={s.loadEvents(eventId,0)},enabled=!s.busy&&s.connected&&!s.stale){Text("К началу")}
            if(events?.hasMore==true)TextButton(onClick={s.loadEvents(eventId,events.nextAfter)},enabled=!s.busy&&s.connected&&!s.stale){Text("Далее")}
        }}
    )
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()){
        if(maxWidth>=700.dp){
            Row(Modifier.fillMaxSize()){
                NavigationRail {
                    railPages.forEach { id ->
                        NavigationRailItem(selected=page==id, onClick={page=id},
                            icon={Icon(icons[id],titles[id])},label={Text(when(id) { 4->"Сервисы"; 7->"Действия"; else->titles[id] },maxLines=1)})
                    }
                }
                Body(Modifier.weight(1f),s,page,theme,onTheme,{page=it})
            }
        }else{
            // Four stable destinations avoid cramped labels and tiny touch targets
            // on narrow phones. Remaining sections stay one tap away in Menu.
            val mainPages=listOf(0,2,1,6)
            Scaffold(bottomBar={
                NavigationBar {
                    mainPages.forEach { id ->
                        NavigationBarItem(
                            selected=if(id==6) page !in 0..2 else page==id,
                            onClick={page=id},
                            icon={Icon(icons[id],titles[id])},
                            label={Text(titles[id],maxLines=1,softWrap=false)})
                    }
                }
            }) { padding ->
                Body(Modifier.padding(padding),s,page,theme,onTheme,{page=it})
            }
        }
    }
}

@Composable private fun ControlCard(
    title:String, subtitle:String?=null, modifier:Modifier=Modifier,
    content:@Composable ColumnScope.()->Unit
) {
    Card(
        modifier=modifier.fillMaxWidth(),
        shape=RoundedCornerShape(24.dp),
        colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface),
        border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)
        ) {
            Text(title,style=MaterialTheme.typography.titleLarge)
            if(!subtitle.isNullOrBlank()) Text(subtitle,style=MaterialTheme.typography.bodyMedium,
                color=MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

@Composable private fun DashboardConnection(s:ControlState,snap:Snapshot?,navigate:(Int)->Unit) {
    ControlCard("CONTROL", "Подключение и состояние сервера") {
                        Row(verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            StateTag(if(!s.connected)"unknown" else if(s.stale)"degraded" else "ok",
                                if(!s.connected)"Не подключён" else if(s.stale)"Нет связи" else "Подключён")
                            if(snap!=null) StateTag(snap.autopilot,"Автопилот: "+statusLabel(snap.autopilot))
                        }
                        if(snap==null)Text(if(s.connected)"Ожидание данных сервера." else
                            "Подключите персональный сервер, чтобы увидеть задачи, квоты и сервисы.")
                        else {
                            val failed=snap.services.count{it.state=="failed"}
                            val degraded=snap.services.count{it.state=="degraded"}
                            val unknown=snap.services.count{it.state=="unknown"}
                            Text("Сервисов: "+snap.services.size+"  ·  Сбоев: "+failed+
                                "  ·  Нестабильно: "+degraded+"  ·  Не проверено: "+unknown,
                                style=MaterialTheme.typography.bodyMedium)
                            Text("Последнее наблюдение: "+snap.observedAt.ifBlank{"Нет данных"},
                                style=MaterialTheme.typography.bodySmall,
                                color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Button(onClick={if(s.connected)s.refresh() else navigate(3)},enabled=!s.busy){
                            Text(if(s.connected)"Обновить состояние" else "Подключение")
                        }
                    }
}
@Composable private fun DashboardTasks(s:ControlState,snap:Snapshot?,navigate:(Int)->Unit) {
    ControlCard("Активные поручения") {
                        val active=snap?.tasks.orEmpty().filter{
                            it.state in setOf("queued","running","paused","waiting_connection","sent_waiting")
                        }
                        if(active.isEmpty())Text("Сейчас нет выполняемых поручений.")
                        active.take(4).forEach { task->
                            Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                                Text(task.title,style=MaterialTheme.typography.titleSmall,
                                    maxLines=2,overflow=TextOverflow.Ellipsis)
                                StateTag(task.state)
                                HorizontalDivider()
                            }
                        }
                        TextButton(onClick={navigate(1)}){Text("Все задачи")}
                    }
}
@Composable private fun DashboardInfra(s:ControlState,snap:Snapshot,navigate:(Int)->Unit) {
    ControlCard("Инфраструктура","Краткая сводка наблюдений") {
                        val problems=snap.services.filter{it.state!="ok"}
                        if(problems.isEmpty())Text(if(snap.services.isEmpty())
                            "Наблюдений пока нет." else "Подтверждённых отказов в наблюдениях нет.")
                        problems.take(3).forEach{item->
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                Text(item.name,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)
                                StateTag(if(s.stale)"unknown" else item.state)
                            }
                        }
                        TextButton(onClick={navigate(4)}){Text("Подробнее")}
                    }
}

@Composable private fun StateTag(state:String, override:String?=null) {
    val content=override?:statusLabel(state)
    val color=when(state) {
        "failed","needs_review","blocked"->MaterialTheme.colorScheme.error
        "running","queued","degraded","waiting_connection","sent_waiting"->MaterialTheme.colorScheme.primary
        else->MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(shape=RoundedCornerShape(100.dp),color=MaterialTheme.colorScheme.surfaceVariant) {
        Text(content,color=color,style=MaterialTheme.typography.labelMedium,
            modifier=Modifier.padding(horizontal=12.dp,vertical=7.dp))
    }
}

@Composable private fun ActionTile(title:String,subtitle:String,enabled:Boolean=true,onClick:()->Unit) {
    OutlinedButton(
        onClick=onClick,enabled=enabled,
        modifier=Modifier.fillMaxWidth().heightIn(min=78.dp),
        shape=RoundedCornerShape(18.dp),
        contentPadding=PaddingValues(horizontal=16.dp,vertical=12.dp)
    ) {
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text(title,style=MaterialTheme.typography.titleSmall)
            Text(subtitle,style=MaterialTheme.typography.bodySmall,maxLines=2,
                overflow=TextOverflow.Ellipsis)
        }
    }
}

@Composable private fun TaskResultCard(
    t:Task,s:ControlState,isChat:Boolean,continueChat:(Task)->Unit
) {
    val local=s.pending.firstOrNull{it.id==t.id}
    ControlCard(t.title,if(isChat) t.model?.let{modelLabel(it)} else kindLabel(t.kind)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            StateTag(t.state)
            Spacer(Modifier.weight(1f))
            if(local==null&&s.snapshot?.features?.contains("task_events_v1")==true)
                TextButton(onClick={s.openEvents(t)},enabled=s.canOpenEvents(t)){Text("Этапы")}
        }
        if(t.result.isNotBlank()) {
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
            Button(onClick={continueChat(t)},enabled=!s.busy){Text("Продолжить диалог")}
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

@Composable private fun Body(
    modifier:Modifier,s:ControlState,page:Int,theme:String,
    onTheme:(String)->Unit,navigate:(Int)->Unit
) {
    val scroll=rememberScrollState()
    val scope=rememberCoroutineScope()
    LaunchedEffect(page){scroll.scrollTo(0)}
    val snap=s.snapshot
    BoxWithConstraints(modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter) {
        val tabletGrid=maxWidth>=720.dp
        Column(
            Modifier.widthIn(max=1000.dp).fillMaxWidth().fillMaxHeight()
                .verticalScroll(scroll).padding(horizontal=16.dp,vertical=20.dp),
            verticalArrangement=Arrangement.spacedBy(16.dp)
        ) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if(page==0)"PHANTOM CONTROL" else titles[page],
                        style=MaterialTheme.typography.headlineMedium)
                    Text(when(page) {
                        0->"Состояние и быстрый доступ"
                        1->"Поручения, очередь и результаты"
                        2->"Диалоги, модели и история"
                        3->"Подключение, обновления и темы"
                        4->"Наблюдения и диагностика"
                        5->"Ваши репозитории и решения"
                        7->"Проверки одним нажатием"
                        else->"Другие возможности"
                    },
                        style=MaterialTheme.typography.bodySmall,
                        color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick={s.refresh()},enabled=!s.busy&&!s.refreshing&&s.connected) {
                    Icon(Icons.Filled.Refresh,"Обновить")
                }
            }
            if(s.busy||s.refreshing)LinearProgressIndicator(Modifier.fillMaxWidth())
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
                    if(tabletGrid && snap?.features?.contains("codex_usage_v1")==true) {
                        Row(horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                            Box(Modifier.weight(1f)){DashboardConnection(s,snap,navigate)}
                            Box(Modifier.weight(1f)){CodexQuotaCard(snap.codexUsage,s.stale)}
                        }
                    } else {
                        DashboardConnection(s,snap,navigate)
                        if(snap?.features?.contains("codex_usage_v1")==true)
                            CodexQuotaCard(snap.codexUsage,s.stale)
                    }
                    ControlCard("Быстрый доступ","Выберите, что нужно сделать") {
                        Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.weight(1f)){
                                ActionTile("Спросить ИИ","Новый вопрос или продолжение",s.connected){navigate(2)}
                            }
                            Box(Modifier.weight(1f)){
                                ActionTile("Поручить задачу","Запустить диагностику",s.connected){navigate(1)}
                            }
                        }
                        Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.weight(1f)){
                                ActionTile("Сервисы","Состояние и проблемы",s.connected){navigate(4)}
                            }
                            Box(Modifier.weight(1f)){
                                ActionTile("Быстрые действия","Ваши готовые проверки",
                                    snap?.features?.contains("quick_actions_v1")==true){navigate(7)}
                            }
                        }
                    }
                    if(tabletGrid&&snap!=null) {
                        Row(horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                            Box(Modifier.weight(1f)){DashboardTasks(s,snap,navigate)}
                            Box(Modifier.weight(1f)){DashboardInfra(s,snap,navigate)}
                        }
                    } else {
                        DashboardTasks(s,snap,navigate)
                        if(snap!=null)DashboardInfra(s,snap,navigate)
                    }
                }
                1,2 -> {
                    val isChat=page==2
                    val available=snap?.capabilities.orEmpty().filter{
                        if(isChat)it.kind=="chat" else it.kind!="chat"
                    }
                    ControlCard(if(isChat)"Новый запрос" else "Новое поручение",
                        if(isChat)"Общайтесь с ИИ и возвращайтесь к своим диалогам" else
                            "Сформулируйте цель, выберите исполнителя и запустите задачу") {
                        if(isChat&&snap?.features?.contains("chat_parent")==true) {
                            Text(if(s.missingChatParent)"Предыдущий диалог недоступен. Выберите другой." else
                                if(s.chatParent==null)"Без предыдущего контекста" else
                                    "Продолжение: "+s.chatParent!!.title.take(80),
                                style=MaterialTheme.typography.bodyMedium)
                            TextButton(onClick={s.selectConversation(null)},enabled=!s.busy){
                                Text("Новый диалог")
                            }
                            if(s.pendingChat!=null)StateTag("running","Ответ готовится")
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
                            Text("Модель и уровень размышления",style=MaterialTheme.typography.titleSmall)
                            ProfilePicker(selected?.models.orEmpty(),selectedModel,
                                !s.busy&&!s.storageDamaged&&!s.cacheLocked) {
                                s.chooseExecutor(selectedKind,it)
                            }
                            val message=if(isChat)s.chatDraft else s.draft
                            OutlinedTextField(message,{
                                s.editDraft(isChat,it,selectedKind,selectedModel)
                            },Modifier.fillMaxWidth(),label={
                                Text(if(isChat)"Сообщение" else "Поручение")
                            },minLines=3,enabled=!s.busy&&!s.storageDamaged&&!s.cacheLocked,
                                shape=RoundedCornerShape(18.dp))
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
                                modifier=Modifier.fillMaxWidth().heightIn(min=52.dp)) {
                                Text(if(s.stale||!s.connected)"Сохранить поручение" else
                                    if(isChat)"Отправить" else "Запустить")
                            }
                        }
                    }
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
                }
                4 -> {
                    ControlCard("Диагностика","Проверки только читают данные. Автоматический ремонт не включён.") {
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
                        ControlCard(finding.name){
                            StateTag(finding.state)
                            Text(when(finding.nextStep) {
                                "investigate_cause"->"Нужно установить причину отказа"
                                "confirm_observation"->"Нужно подтвердить нестабильность"
                                else->"Нужно получить актуальные данные"
                            })
                        }
                    }
                    if(snap?.services.isNullOrEmpty())ControlCard("Сервисы"){
                        Text("Наблюдений пока нет.")
                    }
                    else snap!!.services.forEach{item->
                        ControlCard(item.name){
                            StateTag(if(s.stale)"unknown" else item.state)
                            Text(if(s.stale)"Обновите подключение" else item.detail)
                        }
                    }
                }
                5 -> ControlCard("Проекты","История решений и связанная разработка"){
                    ProjectsScreen(s)
                }
                7 -> ControlCard("Быстрые действия","Запуск реальных разрешённых серверных проверок"){
                    QuickActionsSection(s)
                }
                6 -> {
                    ControlCard("Разделы","Настройки и дополнительные возможности"){
                        ActionTile("Настройки","Подключение, безопасность и оформление"){navigate(3)}
                        ActionTile("Инфраструктура","Состояние сервисов и диагностика"){navigate(4)}
                        if(snap?.features?.contains("project_memory_v1")==true)
                            ActionTile("Проекты","История решений и изменений"){navigate(5)}
                        if(snap?.features?.contains("quick_actions_v1")==true)
                            ActionTile("Быстрые действия","Создание и запуск проверок"){navigate(7)}
                    }
                }
                3 -> {
                    ControlCard("Защищённое подключение","Данные и задания принадлежат только вашему серверу") {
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
                    ControlCard("Оформление","По умолчанию используется тема устройства") {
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
                        ControlCard("Обновления","Проверка подлинности APK перед установкой") {
                            UpdateSection(s)
                        }
                }
            }
        }
    }
}

@Composable
private fun CodexQuotaCard(usage:CodexUsage?,offline:Boolean) {
    ControlCard("Квоты ChatGPT","Использование и время восстановления лимитов") {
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
