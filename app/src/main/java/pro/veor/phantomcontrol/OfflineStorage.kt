package pro.veor.phantomcontrol

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

internal data class PendingRequest(
    val id:String,val kind:String,val model:String,val title:String,val parentId:String?,
    val attempted:Boolean=false,val acknowledged:Boolean=false,val blocked:Boolean=false
) {
    fun task()=Task(id,kind,when {
        blocked -> "needs_review"
        acknowledged -> "sent_waiting"
        else -> "waiting_connection"
    },title,if(blocked&&acknowledged)"Сервер подтвердил приём, но запись не найдена или не совпадает. Повтор запрещён." else if(blocked)"Отправка остановлена. Проверьте доступность исполнителя и очередь." else "",parentId,model)
    val sendable get()=!acknowledged&&!blocked
}

/** Text and conversation identity live in the same encrypted record as the outbox. */
internal data class DevelopmentDraft(val text:String="",val profile:String?=null,val paths:List<String> = emptyList(),
    val scopeChosen:Boolean=paths.isNotEmpty()) {
    init {
        require(developmentInputFits(text) && (profile==null || profile.length in 1..200) && paths.size<=30 &&
            paths.distinct().size==paths.size && paths.all{it.length in 1..280 && !it.startsWith('/') && ".." !in it})
    }
}
/** A changed registry can prune an explicit choice; it must never replace it. */
internal fun DevelopmentDraft.withRegisteredPaths(available:List<String>,limit:Int):DevelopmentDraft {
    require(limit in 1..30)
    return copy(paths=(if(scopeChosen)paths.filter{it in available} else available).take(limit),scopeChosen=true)
}
internal data class DraftTexts(val task:String="",val chat:String="",val taskKind:String?=null,
    val taskModel:String?=null,val chatModel:String?=null,
    val development:Map<String,DevelopmentDraft> = emptyMap(),val codexHandoff:String="",val quickEditor:QuickEditorDraft=QuickEditorDraft(),
    val navigation:String="") {
    init {
        require(task.length<=4000&&chatInputFits(chat))
        require(listOfNotNull(taskKind,taskModel,chatModel).all{it.length in 1..200})
        require(development.size<=12 && development.keys.all{Regex("[a-z][a-z0-9-]{0,39}").matches(it)} && developmentInputFits(codexHandoff))
        require(navigation.length<=512)
    }
    fun withChoice(kind:String,model:String)=if(kind=="chat")copy(chatModel=model) else copy(taskKind=kind,taskModel=model)
    /** A removed configured model remains selected but unavailable, never silently replaced. */
    fun modelFor(kind:String,available:List<String>):String? =
        (if(kind=="chat")chatModel else taskModel.takeIf{taskKind==kind})?:available.firstOrNull()
    fun matches(p:PendingRequest)=if(p.kind=="chat")chatModel==null||chatModel==p.model
        else (taskKind==null||taskKind==p.kind)&&(taskModel==null||taskModel==p.model)
}
internal data class ComposerState(val texts:DraftTexts=DraftTexts(),val parentId:String?=null,val pendingId:String?=null) {
    fun enqueue(p:PendingRequest,entered:DraftTexts,history:Boolean):ComposerState {
        require(entered.matches(p))
        if(p.kind=="chat"){
            require(pendingId==null&&p.parentId==(if(history)parentId else null)&&entered.chat.trim()==p.title)
            return copy(texts=entered.copy(chat=""),pendingId=if(history)p.id else null)
        }
        require(entered.task.trim()==p.title)
        return copy(texts=entered.copy(task=""))
    }
    fun reconcile(tasks:List<Task>,unresolved:List<PendingRequest> = emptyList()):ComposerState {
        if(unresolved.any{it.id==pendingId})return this
        val result=tasks.firstOrNull{it.id==pendingId&&it.kind=="chat"}?:return this
        return when(result.state){
            "succeeded"->copy(parentId=result.id,pendingId=null)
            "failed","needs_review","cancelled"->copy(pendingId=null)
            else->this
        }
    }
}
internal data class LocalRecord(
    val origin:String,val token:String?,val expiresAt:Long,val snapshot:Snapshot?,
    val pending:List<PendingRequest> = emptyList(),val locked:Boolean=false,val composer:ComposerState=ComposerState(),val history:List<TaskHistoryPage> = emptyList(),val eventPages:List<CachedTaskEvents> = emptyList(),
    val quickSave: PendingQuickSave? = null, val quickRuns: Map<String,PendingQuickRun> = emptyMap(),
    val developmentPending: PendingDevelopment? = null,
    val dialogPage: DialogPage? = null, val dialogMessages: List<DialogMessages> = emptyList(),
    val quickCatalog:QuickCatalog?=null,val quickHistory:List<QuickRunHistory> = emptyList(),
    val quickResults:List<QuickRunResult> = emptyList(),
    val autopilotIntent:AutopilotIntent?=null,val autopilotPage:AutopilotPage?=null,
) {
    fun lookupIds():List<String> = (pending.map{it.id}+listOfNotNull(composer.pendingId)).distinct()
    override fun toString()="LocalRecord(redacted)"
    fun client():ControlApi?=token?.takeIf{!locked && expiresAt>System.currentTimeMillis()}?.let{ControlApi.restore(origin,it,expiresAt)}
}

internal object OfflinePolicy {
    fun reconcile(previous:Snapshot?,remote:Snapshot,pinnedParent:String?=null):Snapshot {
        require(previous?.instanceId==null || previous.instanceId==remote.instanceId){"Серверный журнал изменился."}
        val live=remote.tasks.map{it.id}.toSet()
        val terminal=setOf("succeeded","failed","needs_review","cancelled")
        val archived=previous?.tasks.orEmpty().filter{it.id !in live && it.state in terminal}
        return remote.copy(tasks=(remote.tasks+archived.sortedBy{if(it.id==pinnedParent)0 else 1}).distinctBy{it.id}.take(120))
    }
    fun durable(s:Snapshot?)=s?.instanceId!=null && "durable_outbox_v1" in s.features
    fun acknowledgeVisible(pending:List<PendingRequest>,remote:Snapshot):List<PendingRequest> {
        val tasks=remote.tasks.associateBy{it.id}
        return pending.mapNotNull{p->
            val t=tasks[p.id]
            when{
                t==null -> if(p.acknowledged&&"task_lookup_v1" in remote.features)p.copy(blocked=true) else p
                t.kind==p.kind&&t.model==p.model&&t.title==p.title&&t.parentId==p.parentId -> null
                else -> p.copy(blocked=true)
            }
        }
    }
    fun maySend(p:PendingRequest,s:Snapshot)=durable(s)&&p.kind in setOf("chat","diagnose")&&
        (p.kind!="chat"||chatInputFits(p.title,chatInputLimit(s.features)))&&
        s.capabilities.any{it.kind==p.kind&&p.model in it.models}
}

private fun JSONArray.objects()=(0 until length()).map{getJSONObject(it)}
private fun JSONArray.strings()=(0 until length()).map{getString(it)}
private fun JSONObject.optional(key:String)=if(isNull(key))null else getString(key)
private fun array(items:List<JSONObject>)=JSONArray(items)
private fun Snapshot.json()=JSONObject().put("services",array(services.map{JSONObject().put("name",it.name).put("state",it.state).put("detail",it.detail)}))
    .put("capabilities",array(capabilities.map{JSONObject().put("kind",it.kind).put("models",JSONArray(it.models))}))
    .put("tasks",array(tasks.map{JSONObject().put("id",it.id).put("kind",it.kind).put("state",it.state).put("title",it.title).put("result",it.result).put("parent",it.parentId?:JSONObject.NULL).put("model",it.model?:JSONObject.NULL)}))
    .put("at",observedAt).put("autopilot",autopilot).put("features",JSONArray(features.toList())).put("instance",instanceId?:JSONObject.NULL)
    .put("assessment",assessment?.toJson()?:JSONObject.NULL)
    .put("codexUsage",codexUsage?.toJson()?:JSONObject.NULL)
    .put("work",work?.toJson()?:JSONObject.NULL)
    .put("automation",automation?.json()?:JSONObject.NULL)
private fun JSONObject.snapshot()=Snapshot(getJSONArray("services").objects().map{ServiceStatus(it.getString("name"),it.getString("state"),it.getString("detail"))},
    getJSONArray("capabilities").objects().map{Capability(it.getString("kind"),it.getJSONArray("models").strings())},
    getJSONArray("tasks").objects().map{Task(it.getString("id"),it.getString("kind"),it.getString("state"),it.getString("title"),it.getString("result"),it.optional("parent"),it.optional("model"))},
    getString("at"),getString("autopilot"),getJSONArray("features").strings().toSet(),optional("instance"),optJSONObject("assessment")?.readAssessment(),optionalCodexUsage(),optJSONObject("work")?.readWorkSnapshot(getString("instance")),optJSONObject("automation")?.readAutopilot(getString("instance"))).also{it.assessment?.validate(it.services)}
private fun PendingRequest.json()=JSONObject().put("id",id).put("kind",kind).put("model",model).put("title",title).put("parent",parentId?:JSONObject.NULL)
    .put("attempted",attempted).put("ack",acknowledged).put("blocked",blocked)
private fun JSONObject.pending()=PendingRequest(getString("id"),getString("kind"),getString("model"),getString("title"),optional("parent"),
    getBoolean("attempted"),getBoolean("ack"),getBoolean("blocked")).also{
    require(UUID.fromString(it.id).toString()==it.id&&taskTitleFits(it.kind,it.title)&&it.kind in setOf("chat","diagnose"))
    require(!it.acknowledged||it.attempted)
}
private fun ComposerState.json()=JSONObject().put("task",texts.task).put("chat",texts.chat)
    .put("taskKind",texts.taskKind?:JSONObject.NULL).put("taskModel",texts.taskModel?:JSONObject.NULL).put("chatModel",texts.chatModel?:JSONObject.NULL)
    .put("parent",parentId?:JSONObject.NULL).put("pending",pendingId?:JSONObject.NULL)
    .put("codexHandoff",texts.codexHandoff).put("development",JSONObject().apply {
        texts.development.forEach{(id,draft)->put(id,JSONObject().put("text",draft.text)
            .put("profile",draft.profile?:JSONObject.NULL).put("paths",JSONArray(draft.paths)).put("scopeChosen",draft.scopeChosen))}
    })
    .put("quickEditor",texts.quickEditor.json())
    .put("navigation",texts.navigation)
private fun JSONObject.developmentDrafts():Map<String,DevelopmentDraft> {
    val data=optJSONObject("development")?:return emptyMap()
    require(data.length()<=12)
    return data.keys().asSequence().associateWith{id->data.getJSONObject(id).let {
        val chosen=if(it.has("scopeChosen"))it.get("scopeChosen").also{value->require(value is Boolean)} as Boolean else true
        DevelopmentDraft(it.getString("text"),it.optional("profile"),it.getJSONArray("paths").strings(),chosen)
    }}
}
private fun JSONObject.composer()=ComposerState(DraftTexts(getString("task"),getString("chat"),optional("taskKind"),optional("taskModel"),optional("chatModel"),developmentDrafts(),optString("codexHandoff"),optJSONObject("quickEditor")?.quickEditor()?:QuickEditorDraft(),optString("navigation")),optional("parent"),optional("pending")).also{
    for(id in listOfNotNull(it.parentId,it.pendingId))require(UUID.fromString(id).toString()==id)
}
private fun Task.historyJson()=JSONObject().put("id",id).put("kind",kind).put("state",state).put("title",title).put("result",result)
    .put("parent",parentId?:JSONObject.NULL).put("model",model?:JSONObject.NULL)
private fun JSONObject.historyTask()=Task(getString("id"),getString("kind"),getString("state"),getString("title"),getString("result"),optional("parent"),optional("model"))
private fun TaskHistoryPage.json()=JSONObject().put("kind",kind).put("before",before?:JSONObject.NULL)
    .put("tasks",array(tasks.map{it.historyJson()})).put("next",nextBefore?:JSONObject.NULL).put("more",hasMore)
private fun JSONObject.historyPage()=TaskHistoryPage(getString("kind"),optional("before"),getJSONArray("tasks").objects().map{it.historyTask()},optional("next"),getBoolean("more")).validate()
private fun CachedTaskEvents.json()=JSONObject().put("after",after).put("id",page.id).put("state",page.state)
    .put("events",array(page.events.map{JSONObject().put("seq",it.seq).put("state",it.state).put("at",it.at)}))
    .put("next",page.nextAfter).put("more",page.hasMore)
private fun JSONObject.cachedEvents()=CachedTaskEvents(getLong("after"),TaskEventPage(getString("id"),getString("state"),
    getJSONArray("events").objects().map{TaskEvent(it.getLong("seq"),it.getString("state"),it.getDouble("at"))},
    getLong("next"),getBoolean("more"))).validate()
private fun PendingQuickSave.json() = JSONObject().put("id", id).put("title", title).put("steps", JSONArray(steps))
    .put("settings",settings?.json()?:JSONObject.NULL)
private fun JSONObject.pendingQuickSave(): PendingQuickSave = prepareQuickSave(
    null, getString("title"), getJSONArray("steps").strings(), quickStepNames.keys,optJSONObject("settings")?.quickSettings(),
) { getString("id") }

private fun LocalRecord.json()=JSONObject().put("version",1).put("origin",origin).put("token",token?:JSONObject.NULL).put("expires",expiresAt)
    .put("snapshot",snapshot?.json()?:JSONObject.NULL).put("pending",array(pending.map{it.json()})).put("locked",locked).put("composer",composer.json()).put("history",array(history.map{it.json()})).put("eventPages",array(eventPages.map{it.json()}))
    .put("quickSave",quickSave?.json()?:JSONObject.NULL).put("quickRuns",JSONObject().apply {
        quickRuns.forEach{(action,attempt)->put(action,JSONObject().put("id",attempt.id).put("revision",attempt.revision?:JSONObject.NULL))}
    })
    .put("developmentPending",developmentPending?.offlineJson()?:JSONObject.NULL)
    .put("dialogPage",dialogPage?.offlineJson()?:JSONObject.NULL)
    .put("dialogMessages",array(dialogMessages.map{it.offlineJson()}))
    .put("quickCatalog",quickCatalog?.json()?:JSONObject.NULL)
    .put("quickHistory",snapshot?.instanceId?.let{quickHistory.quickJson(it)}?:JSONObject.NULL)
    .put("quickResults",array(quickResults.map{it.offlineJson()}))
    .put("autopilotIntent",autopilotIntent?.json()?:JSONObject.NULL)
    .put("autopilotPage",autopilotPage?.json()?:JSONObject.NULL)
private fun JSONObject.record():LocalRecord {
    require(getInt("version")==1)
    val pending=getJSONArray("pending").objects().map{it.pending()}
    require(pending.size<=20&&pending.map{it.id}.distinct().size==pending.size)
    val token=optional("token")
    require(token==null||token.matches(Regex("[A-Za-z0-9_-]{43}")))
    val history=optJSONArray("history")?.objects()?.map{it.historyPage()}.orEmpty()
    require(history.size<=2&&history.distinctBy{it.kind}.size==history.size)
    val events=optJSONArray("eventPages")?.objects()?.map{it.cachedEvents()}.orEmpty()
    require(events.size<=EVENT_CACHE_LIMIT&&events.distinctBy{it.page.id}.size==events.size)
    val quickSave=optJSONObject("quickSave")?.pendingQuickSave()
    val quickRuns=optJSONObject("quickRuns")?.let { commands ->
        require(commands.length() <= MAX_PENDING_QUICK_RUNS)
        commands.keys().asSequence().associate { id ->
            val value=commands.optJSONObject(id)
            val attempt=if(value==null)PendingQuickRun(canonicalQuickId(commands.getString(id)))
                else PendingQuickRun(canonicalQuickId(value.getString("id")),if(value.isNull("revision"))null else value.getLong("revision").also{require(it>=0)})
            canonicalQuickId(id) to attempt
        }
    }.orEmpty()
    require(quickRuns.values.distinctBy{it.id}.size == quickRuns.size)
    val developmentPending = optJSONObject("developmentPending")?.readPendingDevelopment()
    val dialogPage=optJSONObject("dialogPage")?.let {
        it.readDialogPage(it.getString("query"),it.optional("before"))
    }
    val dialogMessages=optJSONArray("dialogMessages")?.objects()?.map{it.readDialogMessages(it.optional("before"))}.orEmpty()
    require(dialogMessages.size<=4 && dialogMessages.distinctBy{it.rootId}.size==dialogMessages.size)
    val snapshot=optJSONObject("snapshot")?.snapshot()
    val quickCatalog=optJSONObject("quickCatalog")?.quickCatalog(requireNotNull(snapshot?.instanceId))
    val quickHistory=optJSONObject("quickHistory")?.quickHistory(requireNotNull(snapshot?.instanceId)).orEmpty()
    val quickResults=optJSONArray("quickResults")?.objects()?.map{it.cachedQuickResult()}.orEmpty()
    require(quickResults.size<=4 && quickResults.distinctBy{it.id}.size==quickResults.size)
    val autopilotIntent=optJSONObject("autopilotIntent")?.readAutopilotIntent()?.also{require(it.instance==snapshot?.instanceId)}
    val autopilotPage=optJSONObject("autopilotPage")?.let{it.readAutopilotPage(requireNotNull(snapshot?.instanceId),it.getLong("after"))}
    return LocalRecord(ControlEndpoint.normalize(getString("origin")),token,getLong("expires"),
        snapshot,pending,getBoolean("locked"),optJSONObject("composer")?.composer()?:ComposerState(),history,events,
        quickSave,quickRuns,developmentPending,dialogPage,dialogMessages,quickCatalog,quickHistory,quickResults,autopilotIntent,autopilotPage)
}

/** Single encrypted, atomically replaced record. No pairing code, plaintext token or backup. */
internal class OfflineStore(context:Context) {
    private val file=AtomicFile(File(context.noBackupFilesDir,"control-state.v1"))
    private val alias="phantom-control-offline-v1"
    private val aad="pro.veor.phantomcontrol/state/v1".toByteArray(Charsets.UTF_8)
    // 120 bounded snapshot records plus six bounded cached pages and durable intents.
    private val limit=16*1024*1024
    private fun keys()=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
    private fun key(create:Boolean):SecretKey {
        val existing=keys().getKey(alias,null)
        if(existing!=null)return existing as SecretKey
        require(create){"Ключ локального хранилища недоступен."}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").run{
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).setRandomizedEncryptionRequired(true).build())
            generateKey()
        }
    }
    fun read():LocalRecord? {
        val bytes=try{file.openRead().use{input->
            val out=java.io.ByteArrayOutputStream();val buf=ByteArray(8192)
            while(true){val n=input.read(buf);if(n<0)break;require(out.size()+n<=limit);out.write(buf,0,n)}
            out.toByteArray()
        }}catch(e:java.io.FileNotFoundException){
            if(file.baseFile.exists()||File(file.baseFile.path+".bak").exists())throw e
            return null
        }
        require(bytes.size in 29..limit && bytes[0]==1.toByte())
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(false),GCMParameterSpec(128,bytes.copyOfRange(1,13)))
        cipher.updateAAD(aad)
        return JSONObject(String(cipher.doFinal(bytes,13,bytes.size-13),Charsets.UTF_8)).record()
    }
    fun write(record:LocalRecord) {
        val plain=record.json().toString().toByteArray(Charsets.UTF_8)
        require(plain.size<limit-29)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key(true));cipher.updateAAD(aad)
        require(cipher.iv.size==12)
        val bytes=byteArrayOf(1)+cipher.iv+cipher.doFinal(plain)
        val out=file.startWrite()
        try{out.write(bytes);file.finishWrite(out)}catch(e:Exception){file.failWrite(out);throw e}
        check(read()==record){"Не удалось подтвердить сохранение локальных данных."}
    }
    fun clear(){keys().deleteEntry(alias);file.delete();require(!file.baseFile.exists())}
}
