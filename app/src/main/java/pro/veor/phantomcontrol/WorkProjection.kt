package pro.veor.phantomcontrol

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class WorkEvidence(val kind:String,val sha:String?=null,val state:String?=null,
    val url:String?=null,val ci:String?=null,val ciFailure:String?=null)
data class WorkTask(val id:String,val kind:String,val origin:String,val title:String,
    val state:String,val phase:String,val updatedAt:Double?,val profile:String?,
    val evidence:List<WorkEvidence>) {
    val key:String get()=kind+":"+id
    val active:Boolean get()=state in setOf("queued","running","paused") ||
        (kind=="development" && state=="prepared" && phase !in setOf("passed","failed","needs_review"))
    fun phaseLabel():String=when(phase) {
        "queued"->"В очереди";"running"->"Выполняется";"paused"->"Приостановлено"
        "prepared"->"Git-кандидат подготовлен";"draft_pr"->"Черновой PR опубликован"
        "waiting"->"Ожидает GitHub Actions";"passed"->"CI пройден · выпуск не подтверждён"
        "succeeded"->"Завершено";"failed"->"Ошибка";"cancelled"->"Отменено"
        "needs_review"->"Требуется проверка";else->"Статус не подтверждён"
    }
}
data class WorkSnapshot(val instance:String,val revision:String,val restorePending:Boolean,
    val tasks:List<WorkTask>,val hasMore:Boolean)

internal fun WorkTask.progressLabel():String {
    if(kind!="development")return phaseLabel()
    val publication=if(state=="prepared")evidence.firstOrNull{it.kind=="publication"} else null
    return DevelopmentJob(id,state,evidence.firstOrNull{it.kind=="candidate"}?.sha,
        publicationState=publication?.state,ciState=publication?.ci,ciFailure=publication?.ciFailure).progressLabel()
}

private val workSha=Regex("[0-9a-f]{64}")
private val commitSha=Regex("[0-9a-f]{40}")
internal fun JSONObject.readWorkSnapshot(instance:String):WorkSnapshot {
    require(getInt("schema_version")==1 && getString("journal_instance")==instance &&
        UUID.fromString(instance).toString()==instance && workSha.matches(getString("revision")))
    val data=getJSONArray("tasks")
    require(data.length()<=64)
    val rows=List(data.length()) { i ->
        val row=data.getJSONObject(i)
        val id=row.getString("request_id")
        val kind=row.getString("kind")
        val title=row.getString("title")
        val state=row.getString("state")
        val phase=row.getString("phase")
        val origin=row.getString("origin")
        require(UUID.fromString(id).toString()==id && row.getString("journal_instance")==instance &&
            kind in setOf("diagnose","chat","development","quick_action") && origin in setOf("owner","autopilot") &&
            taskTitleFits(kind,title) && state in setOf("queued","running","paused","prepared","succeeded","failed","needs_review","cancelled") &&
            phase in setOf("queued","running","paused","prepared","succeeded","failed","needs_review","cancelled","draft_pr","waiting","passed","unknown"))
        val updated=if(row.isNull("updated_at")) null else row.getDouble("updated_at").also { require(it.isFinite() && it>=0) }
        val profile=if(row.isNull("profile")) null else row.getString("profile").also {require(it.length in 1..200)}
        val evidence=row.getJSONArray("evidence")
        require(evidence.length()<=8)
        WorkTask(id,kind,origin,title,state,phase,updated,profile,List(evidence.length()) { n ->
            val item=evidence.getJSONObject(n)
            when(item.getString("kind")) {
                "candidate"->WorkEvidence("candidate",sha=item.getString("sha").also {require(commitSha.matches(it))})
                "publication"->{
                    val status=item.getString("state")
                    require(status in setOf("draft_pr","needs_review"))
                    val url=item.optString("url").takeIf{it.isNotBlank()}
                    require(url==null || Regex("https://github[.]com/[A-Za-z0-9-]{1,39}/[A-Za-z0-9_.-]{1,100}/pull/[1-9][0-9]*").matches(url))
                    val ci=if(item.isNull("ci"))null else item.getString("ci")
                    require(ci==null || (status=="draft_pr" && ci in setOf("waiting","running","passed","failed","unknown")))
                    val failure=if(item.isNull("ci_failure"))null else item.getString("ci_failure")
                    require(failure==null || (ci=="failed" && failure in setOf(
                        "not_started","verification_failed","cancelled","timed_out","other_failure")))
                    WorkEvidence("publication",state=status,url=url,ci=ci,ciFailure=failure)
                }
                else->error("Unsupported work evidence")
            }
        })
    }
    require(rows.distinctBy{it.key}.size==rows.size)
    return WorkSnapshot(instance,getString("revision"),getBoolean("restore_pending"),rows,getBoolean("has_more"))
}

internal fun WorkSnapshot.toJson():JSONObject=JSONObject().put("schema_version",1)
    .put("journal_instance",instance).put("revision",revision).put("restore_pending",restorePending).put("has_more",hasMore)
    .put("tasks",JSONArray(tasks.map { task -> JSONObject().put("request_id",task.id).put("journal_instance",instance)
        .put("kind",task.kind).put("origin",task.origin).put("title",task.title).put("state",task.state).put("phase",task.phase)
        .put("updated_at",task.updatedAt ?: JSONObject.NULL).put("profile",task.profile ?: JSONObject.NULL)
        .put("evidence",JSONArray(task.evidence.map { item -> JSONObject().put("kind",item.kind)
            .apply { item.sha?.let{put("sha",it)};item.state?.let{put("state",it)}
                item.url?.let{put("url",it)};item.ci?.let{put("ci",it)};item.ciFailure?.let{put("ci_failure",it)} } })) }))
