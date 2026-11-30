package pro.veor.phantomcontrol

import java.net.HttpURLConnection
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import org.json.JSONObject
import org.json.JSONArray

data class ServiceStatus(val name: String, val state: String, val detail: String)
data class Capability(val kind: String, val models: List<String>)
data class Task(val id: String, val kind: String, val state: String, val title: String, val result: String, val parentId: String? = null, val model:String?=null)
data class Snapshot(val services: List<ServiceStatus>, val capabilities: List<Capability>, val tasks: List<Task>, val observedAt: String, val autopilot: String, val features: Set<String> = emptySet(), val instanceId:String? = null, val assessment:Assessment? = null, val codexUsage:CodexUsage? = null, internal val work:WorkSnapshot? = null, internal val automation:AutopilotState? = null)
class ApiHttpException(val status:Int): Exception("Сервер отклонил запрос (HTTP $status).")
class ControlApi private constructor(origin: String, internal val token: String?, internal val expiresAt:Long=0) {
    private val endpoint = ControlEndpoint.normalize(origin)
    init { require(token == null || token.matches(Regex("[A-Za-z0-9_-]{43}"))) }
    companion object {
        internal fun restore(origin:String,token:String,expiresAt:Long)=ControlApi(origin,token,expiresAt)
        fun pair(origin: String, code: String): ControlApi {
            require(code.matches(Regex("[A-Za-z0-9_-]{43}"))) { "Неверный формат кода." }
            val result = ControlApi(origin, null).request("/v1/session", JSONObject().put("code", code))
            val ttl=result.getInt("expires_in")
            require(ttl in 1..43200)
            return ControlApi(origin, result.getString("token"),System.currentTimeMillis()+ttl*1000L)
        }
    }
    fun revoke() { require(request("/v1/session/revoke", JSONObject()).getBoolean("revoked")) }

    private fun request(path: String, body: JSONObject? = null,quickVersion:Int=2): JSONObject {
        val c = ControlEndpoint.url(endpoint, path).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 8000
            c.readTimeout = 15000
            c.useCaches = false
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("X-Phantom-Long-Answers", "1")
            c.setRequestProperty("X-Phantom-Long-Inputs", "1")
            c.setRequestProperty("X-Phantom-Long-Development", "1")
            c.setRequestProperty("X-Phantom-Development-Cancel", "1")
            if(path=="/v1/projects/development")c.setRequestProperty("X-Phantom-Development-Sources","1")
            if (path.startsWith("/v1/actions")) c.setRequestProperty("X-Phantom-Quick-Steps", quickVersion.toString())
            require((path == "/v1/session") == (token == null))
            if (token != null) c.setRequestProperty("Authorization", "Bearer " + token)
            if (body != null) {
                val data = body.toString().toByteArray(StandardCharsets.UTF_8)
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.setFixedLengthStreamingMode(data.size)
                c.outputStream.use { it.write(data) }
            }
            val status = c.responseCode
            if (status !in 200..299) throw ApiHttpException(status)
            require(c.contentType?.substringBefore(';')?.trim()?.equals("application/json", true) == true) { "Неверный тип ответа." }
            val data = c.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    require(out.size() + n <= 1024 * 1024) { "Слишком большой ответ." }
                    out.write(buf, 0, n)
                }
                out.toString("UTF-8")
            }
            return JSONObject(data)
        } finally { c.disconnect() }
    }
    private fun objects(a: JSONArray): List<JSONObject> = (0 until a.length()).map { a.getJSONObject(it) }
    private fun tasks(body:JSONObject):List<Task> = objects(body.getJSONArray("tasks")).map {
        Task(it.getString("id"), it.getString("kind"), it.getString("state"), it.getString("title"), it.optString("result"), if(it.isNull("parent_id")) null else it.getString("parent_id"),if(it.isNull("model"))null else it.getString("model"))
    }
    fun snapshot(known:List<String> = emptyList()): Snapshot {
        require(known.size<=21&&known.distinct().size==known.size&&known.all{java.util.UUID.fromString(it).toString()==it})
        val s = request("/v1/status")
        require(s.getInt("version") == 1) { "Несовместимый API." }
        val services = objects(s.getJSONArray("services")).map { ServiceStatus(it.getString("name"), it.getString("state"), it.optString("detail")) }
        val caps = objects(s.getJSONArray("capabilities")).map {
            val a = it.getJSONArray("models")
            Capability(it.getString("kind"), (0 until a.length()).map { j -> a.getString(j) })
        }
        val flags=s.optJSONArray("features")
        val features=if(flags==null) emptySet() else (0 until flags.length()).map { flags.getString(it) }.toSet()
        val instance=s.optString("instance_id", "").ifBlank{null}
        require(instance==null || java.util.UUID.fromString(instance).toString()==instance)
        val listed=request("/v1/tasks")
        val lookup="task_lookup_v1" in features
        if(lookup)require(instance!=null&&listed.getString("instance_id")==instance){"Серверный журнал изменился."}
        val recent=tasks(listed)
        val missing=known.filter{id->recent.none{it.id==id}}
        val extra=if(lookup) missing.chunked(20).flatMap { batch ->
            val found=request("/v1/tasks/lookup",JSONObject().put("ids",JSONArray(batch)).put("instance_id",instance))
            require(found.getString("instance_id")==instance)
            tasks(found).also{items->require(items.size==items.distinctBy{it.id}.size&&items.all{it.id in batch})}
        }else emptyList()
        val assessment=if("assessment_v1" in features){
            val a=s.getJSONObject("assessment")
            require(a.getString("mode")=="read_only"&&!a.getBoolean("repair_allowed"))
            val counts=a.getJSONObject("counts")
            require(listOf("ok","degraded","failed","unknown").all{state->counts.getInt(state)==services.count{it.state==state}})
            a.readAssessment().validate(services)
        }else null
        return Snapshot(services, caps, recent+extra, s.optString("observed_at"), s.getString("autopilot"),features,instance,assessment,
            if ("codex_usage_v1" in features) s.optionalCodexUsage() else null,
            if("task_envelope_v1" in features) s.getJSONObject("work").readWorkSnapshot(requireNotNull(instance)) else null,
            if("autopilot_v1" in features) s.getJSONObject("automation").readAutopilot(requireNotNull(instance)) else null)
    }
    internal fun switchAutopilot(intent:AutopilotIntent) {
        val result=request("/v1/autopilot/switch",intent.validate().json())
        require(result.getString("instance_id")==intent.instance && result.getString("request_id")==intent.id &&
            result.getLong("revision")==intent.revision+1 && result.getBoolean("enabled")==intent.enabled)
        require(!intent.enabled || result.getString("policy_sha256")==intent.policy)
    }
    internal fun autopilotEvents(instance:String,after:Long)=request("/v1/autopilot/events",
        JSONObject().put("instance_id",instance).put("after",after)).readAutopilotPage(instance,after)
    fun history(kind:String,instanceId:String,before:String?):TaskHistoryPage {
        require(kind in setOf("chat","diagnose")&&java.util.UUID.fromString(instanceId).toString()==instanceId)
        require(before==null||java.util.UUID.fromString(before).toString()==before)
        val body=request("/v1/tasks/history",JSONObject().put("kind",kind).put("instance_id",instanceId).put("before",before?:JSONObject.NULL))
        require(body.getString("instance_id")==instanceId&&body.has("next_before"))
        val next=if(body.isNull("next_before"))null else body.getString("next_before")
        return TaskHistoryPage(kind,before,tasks(body),next,body.getBoolean("has_more")).validate()
    }
    fun events(id:String,instanceId:String,after:Long=0):TaskEventPage {
        require(java.util.UUID.fromString(id).toString()==id&&java.util.UUID.fromString(instanceId).toString()==instanceId&&after>=0)
        val body=request("/v1/tasks/events",JSONObject().put("id",id).put("instance_id",instanceId).put("after",after))
        require(body.getString("instance_id")==instanceId)
        return TaskEventPage(body.getString("id"),body.getString("state"),
            objects(body.getJSONArray("events")).map{TaskEvent(it.getLong("seq"),it.getString("state"),it.getDouble("at"))},
            body.getLong("next_after"),body.getBoolean("has_more")).validate(id,after)
    }
    fun submit(id: String, kind: String, model: String, title: String, parentId:String?=null,instanceId:String?=null): String {
        val body=JSONObject().put("request_id", id).put("kind", kind).put("model", model).put("title", title)
        if(parentId!=null)body.put("parent_id",parentId)
        if(instanceId!=null)body.put("instance_id",instanceId)
        return request("/v1/tasks",body).getString("id").also { require(it == id) { "Несовпадение ID задачи." } }
    }
    private fun taskControlBody(id:String,instanceId:String?):JSONObject=JSONObject().put("id",id).apply{if(instanceId!=null)put("instance_id",instanceId)}
    fun transition(id:String,action:String,instanceId:String?=null) {
        require(action in setOf("pause","resume"))
        require(request("/v1/tasks/"+action,taskControlBody(id,instanceId)).getString("state")==(if(action=="pause")"paused" else "queued"))
    }
    internal fun projects(instance: String) = request("/v1/projects").readProjects(instance)
    internal fun dialogs(instance:String,query:String,before:String?):DialogPage {
        val body=request("/v1/dialogs/list",JSONObject().put("instance_id",instance).put("query",query)
            .put("before",before?:JSONObject.NULL))
        require(body.getString("instance_id")==instance)
        return body.readDialogPage(query,before)
    }
    internal fun dialogMessages(instance:String,root:String,before:String?):DialogMessages {
        val body=request("/v1/dialogs/messages",JSONObject().put("instance_id",instance).put("root_id",root)
            .put("before",before?:JSONObject.NULL))
        require(body.getString("instance_id")==instance && body.getString("root_id")==root)
        return body.readDialogMessages(before)
    }
    internal fun changeDialog(instance:String,dialog:DialogSummary,operation:String,title:String?) {
        require(operation in setOf("rename","archive"))
        val body=JSONObject().put("instance_id",instance).put("root_id",dialog.rootId).put("revision",dialog.revision)
            .put("request_id",dialogChangeId(instance,dialog,operation,title))
        if(operation=="rename")body.put("title",requireNotNull(title))
        val result=request("/v1/dialogs/$operation",body)
        require(result.getString("root_id")==dialog.rootId && result.getLong("revision")==dialog.revision+1)
        if(operation=="archive")require(result.getBoolean("hidden"))
        else require(result.getString("title")==title?.trim())
    }
    internal fun developmentCatalog(instance: String) =
        request("/v1/projects/development").readDevelopmentCatalog(instance)
    internal fun developmentJobs(instance: String) =
        request("/v1/projects/development/jobs").readDevelopmentJobs(instance)
    internal fun submitDevelopment(instance: String, draft: DevelopmentRequest): DevelopmentReceipt =
        request("/v1/projects/development/jobs", draft.jsonBody(instance))
            .readDevelopmentReceipt(draft.id)
    internal fun cancelDevelopment(instance: String, id: String, stopCiRepair:Boolean=false): DevelopmentReceipt {
        require(UUID.fromString(id).toString()==id)
        val body=JSONObject().put("instance_id",instance).put("id",id)
        if(stopCiRepair)body.put("scope","ci_repair")
        return request("/v1/projects/development/cancel",body)
            .readDevelopmentReceipt(id).also{require(it.cancelRequested)}
    }

    internal fun projectHistory(instance: String, project: String, before: Long?) =
        request("/v1/projects/history", JSONObject().put("instance_id", instance)
            .put("project_id", project).put("before", before ?: JSONObject.NULL))
            .readProjectPage(instance, project, before)

    internal fun recordDecision(instance: String, id: String, draft: DecisionDraft) {
        val reply = request("/v1/projects/decisions", JSONObject().put("instance_id", instance)
            .put("request_id", id).put("project_id", draft.projectId).put("title", draft.title)
            .put("detail", draft.detail).put("revision", draft.revision ?: JSONObject.NULL))
        require(reply.getString("instance_id") == instance && reply.getString("project_id") == draft.projectId &&
            reply.getString("request_id") == id)
    }
    internal fun quickCatalog(instance: String,version:Int=2): QuickCatalog =
        request("/v1/actions",quickVersion=version).quickCatalog(instance)

    internal fun quickHistory(instance: String,version:Int=2): List<QuickRunHistory> =
        request("/v1/actions/history", JSONObject().put("instance_id", instance),version).quickHistory(instance)

    internal fun quickSave(instance: String, id: String, title: String, steps: List<String>,
                           previous: QuickDefinition? = null, settings:QuickSettings?=null) {
        canonicalQuickId(id)
        require(title.isNotBlank() && title.length <= 80 && steps.isNotEmpty() &&
                steps.size <= (if(settings==null)4 else quickStepNames.size) && steps.distinct().size == steps.size &&
                steps.all { it in quickStepNames })
        val body = JSONObject().put("instance_id", instance)
            .put("id", id).put("title", title).put("steps", JSONArray(steps))
        settings?.validate()?.let{body.put("settings",it.json())}
        if (previous != null) {
            require(previous.id == id)
            body.put("revision", requireNotNull(previous.revision))
        }
        val result = request("/v1/actions/save", body)
        require(result.getString("id") == id && result.getBoolean("saved"))
    }

    internal fun quickDelete(instance: String, id: String): Boolean {
        canonicalQuickId(id)
        val reply = request("/v1/actions/delete", JSONObject().put("instance_id", instance).put("id", id))
        require(reply.getString("id") == id)
        return reply.getBoolean("deleted")
    }

    internal fun quickRun(instance: String, id: String, actionId: String,revision:Long?=null): QuickRunResult {
        canonicalQuickId(id)
        canonicalQuickId(actionId)
        val body=JSONObject().put("instance_id", instance).put("id", id).put("action_id", actionId)
        revision?.let{body.put("revision",it)}
        return request("/v1/actions/run",body,if(revision==null)2 else 3).quickRun(id)
    }

    internal fun quickLayout(instance:String,revision:Long,order:List<String>) {
        require(revision>=0 && order.size<=64 && order.distinct().size==order.size)
        order.forEach(::canonicalQuickId)
        val id=java.util.UUID.nameUUIDFromBytes((instance+":"+revision+":"+order.joinToString(",")).toByteArray()).toString()
        val result=request("/v1/actions/layout",JSONObject().put("instance_id",instance).put("request_id",id)
            .put("revision",revision).put("order",JSONArray(order)),3)
        require(result.getString("instance_id")==instance && result.getString("request_id")==id && result.getLong("revision")==revision+1)
    }
    internal fun quickResult(instance:String,id:String)=request("/v1/actions/result",
        JSONObject().put("instance_id",instance).put("id",canonicalQuickId(id)),3).quickRun(id)

    internal fun availableUpdate() = request("/v1/updates/manifest").readUpdate()

    internal fun downloadUpdate(update: AppUpdate, file: File) {
        val connection = ControlEndpoint.url(endpoint, "/v1/updates/apk").openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 8000
            connection.readTimeout = 15000
            connection.useCaches = false
            connection.setRequestProperty("Accept", APK_TYPE)
            connection.setRequestProperty("Accept-Encoding", "identity")
            connection.setRequestProperty("Authorization", "Bearer " + checkNotNull(token))
            if (connection.responseCode != 200) throw ApiHttpException(connection.responseCode)
            require(connection.contentType == APK_TYPE && connection.contentLengthLong == update.bytes)
            val digest = MessageDigest.getInstance("SHA-256")
            var received = 0L
            connection.inputStream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        val size = input.read(buffer)
                        if (size < 0) break
                        received += size
                        require(received <= update.bytes)
                        digest.update(buffer, 0, size)
                        output.write(buffer, 0, size)
                    }
                    output.fd.sync()
                }
            }
            require(received == update.bytes && digest.digest().asHex() == update.apkHash)
        } finally { connection.disconnect() }
    }
    fun cancel(id:String,instanceId:String?=null) {
        require(request("/v1/tasks/cancel",taskControlBody(id,instanceId)).getString("state")=="cancelled")
    }
}

internal fun JSONObject.readAssessment()=Assessment(getString("state"),getBoolean("coverage_complete"),
    getJSONArray("findings").let{a->(0 until a.length()).map{i->a.getJSONObject(i).let{AssessmentFinding(it.getString("name"),it.getString("state"),it.getString("next_step"))}}})
internal fun Assessment.toJson()=JSONObject().put("state",state).put("coverage_complete",coverageComplete)
    .put("findings",JSONArray(findings.map{JSONObject().put("name",it.name).put("state",it.state).put("next_step",it.nextStep)}))
