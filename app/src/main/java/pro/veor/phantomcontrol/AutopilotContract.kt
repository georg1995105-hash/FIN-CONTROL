package pro.veor.phantomcontrol

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private const val repairTarget="phantom-control-api.service"
private val policyHash=Regex("[a-f0-9]{64}")
internal fun autopilotPhaseLabel(phase:String)=when(phase) {
    "enabled"->"Включён владельцем";"disabled"->"Выключен"
    "signal"->"Обнаружен сигнал";"verify"->"Независимая проверка"
    "reserved","recovery_reserved"->"Ремонт зарезервирован"
    "running","recovery_dispatch_committed"->"Восстановление начато"
    "succeeded","recovery_verified"->"Результат подтверждён"
    "needs_review","recovery_needs_review","postcheck_unconfirmed"->"Результат требует проверки"
    "recovery_aborted"->"Отменено до начала изменений"
    "rollback","rollback_started"->"Выполняется откат"
    "rollback_verified"->"Откат подтверждён"
    "rollback_unconfirmed"->"Откат требует проверки"
    "recovery_owner_reconciled"->"Работа проверена оператором"
    else->"Событие автопилота"
}
data class AutopilotPolicy(val id:String,val sha:String,val source:String,val acceptance:String) {
    fun validate()=apply {
        require(Regex("[a-z0-9][a-z0-9-]{0,63}").matches(id) && policyHash.matches(sha) &&
            Regex("[a-f0-9]{40}").matches(source) && policyHash.matches(acceptance))
    }
    fun json()=JSONObject().put("id",id).put("sha256",sha).put("version",1)
        .put("runbook","control-api-restart").put("target",repairTarget).put("scope","control-api")
        .put("permissions",JSONArray(listOf("restart:$repairTarget"))).put("max_repairs_per_6h",1)
        .put("source_sha",source).put("acceptance_sha256",acceptance)
}
data class AutopilotState(val instance:String,val state:String,val enabled:Boolean,val revision:Long,
    val policy:AutopilotPolicy?,val executorReady:Boolean,val canEnable:Boolean,val observedAt:Double,val reason:String?) {
    fun validate(expected:String)=apply {
        canonicalQuickId(instance);require(instance==expected && state in setOf("on","off","unknown") && revision>=0)
        require(observedAt.isFinite() && observedAt>0 && (reason==null || reason.length<=200))
        policy?.validate()
        require(canEnable==(executorReady && policy!=null))
        require(if(!enabled)state=="off" else if(executorReady && policy!=null)state in setOf("on","unknown") else state=="unknown")
    }
    fun json()=JSONObject().put("instance_id",instance).put("state",state).put("enabled",enabled)
        .put("revision",revision).put("policy",policy?.json()?:JSONObject.NULL).put("executor_ready",executorReady)
        .put("can_enable",canEnable).put("observed_at",observedAt).put("reason",reason?:JSONObject.NULL)
}
internal data class AutopilotIntent(val instance:String,val id:String,val revision:Long,val policy:String?,val enabled:Boolean) {
    fun validate()=apply {canonicalQuickId(instance);canonicalQuickId(id);require(revision>=0 && revision<Long.MAX_VALUE && (policy==null||policyHash.matches(policy)))}
    fun json()=JSONObject().put("instance_id",instance).put("request_id",id).put("revision",revision)
        .put("policy_sha256",policy?:JSONObject.NULL).put("enabled",enabled)
}
/** No automatic retry of an uncertain ON. An explicit OFF supersedes it with a new CAS request. */
internal fun prepareAutopilotIntent(previous:AutopilotIntent?,state:AutopilotState,enabled:Boolean,
    id:()->String={UUID.randomUUID().toString()}):AutopilotIntent {
    state.validate(state.instance)
    previous?.validate()
    require(previous==null || previous.instance==state.instance)
    if(previous?.enabled==enabled)return previous
    require(!enabled || state.canEnable)
    return AutopilotIntent(state.instance,id(),state.revision,state.policy?.sha,enabled).validate()
}
internal data class AutopilotEvent(val seq:Long,val request:String,val phase:String,val at:Double,val detail:String) {
    fun json()=JSONObject().put("seq",seq).put("request_id",request).put("phase",phase).put("at",at).put("detail",detail)
}
internal data class AutopilotPage(val instance:String,val after:Long,val events:List<AutopilotEvent>,val next:Long,val more:Boolean) {
    fun validate(expected:String)=apply {
        canonicalQuickId(instance);require(instance==expected && after>=0 && next>=after && events.size<=64)
        require(events.zipWithNext().all{(a,b)->a.seq<b.seq})
        events.forEach { canonicalQuickId(it.request);require(it.seq>after && it.phase.length in 1..80 &&
            it.detail.length<=400 && it.at.isFinite() && it.at>0) }
        require(next==(events.lastOrNull()?.seq?:after) && (!more || events.size==64))
    }
    fun json()=JSONObject().put("instance_id",instance).put("after",after).put("events",JSONArray(events.map{it.json()}))
        .put("next_after",next).put("has_more",more)
}
internal fun JSONObject.readAutopilot(expected:String):AutopilotState {
    val policy=optJSONObject("policy")?.let { p ->
        require(p.getInt("version")==1 && p.getString("runbook")=="control-api-restart" &&
            p.getString("target")==repairTarget && p.getString("scope")=="control-api" && p.getInt("max_repairs_per_6h")==1)
        val permissions=p.getJSONArray("permissions")
        require(permissions.length()==1 && permissions.getString(0)=="restart:$repairTarget")
        AutopilotPolicy(p.getString("id"),p.getString("sha256"),p.getString("source_sha"),p.getString("acceptance_sha256")).validate()
    }
    return AutopilotState(getString("instance_id"),getString("state"),getBoolean("enabled"),getLong("revision"),policy,
        getBoolean("executor_ready"),getBoolean("can_enable"),getDouble("observed_at"),if(isNull("reason"))null else getString("reason")).validate(expected)
}
internal fun JSONObject.readAutopilotIntent()=AutopilotIntent(getString("instance_id"),getString("request_id"),getLong("revision"),
    if(isNull("policy_sha256"))null else getString("policy_sha256"),getBoolean("enabled")).validate()
internal fun JSONObject.readAutopilotPage(expected:String,after:Long):AutopilotPage {
    val entries=getJSONArray("events")
    return AutopilotPage(getString("instance_id"),after,(0 until entries.length()).map { i ->
        entries.getJSONObject(i).let{AutopilotEvent(it.getLong("seq"),it.getString("request_id"),it.getString("phase"),it.getDouble("at"),it.getString("detail"))}
    },getLong("next_after"),getBoolean("has_more")).validate(expected)
}
