package pro.veor.phantomcontrol

import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal data class DialogSummary(val rootId:String,val title:String,val revision:Long,
    val updated:Double,val lastTaskId:String,val messageCount:Int,val state:String)
internal data class DialogPage(val query:String,val before:String?,val dialogs:List<DialogSummary>,
    val nextBefore:String?,val hasMore:Boolean)
internal data class DialogMessages(val rootId:String,val before:String?,val tasks:List<Task>,
    val nextBefore:String?,val hasMore:Boolean)

private fun dialogId(id:String)=id.also{require(UUID.fromString(it).toString()==it)}
internal fun JSONObject.readDialogPage(query:String,before:String?):DialogPage {
    require(query.length<=160 && (before==null || before.length<=512))
    val list=getJSONArray("dialogs")
    require(list.length()<=40)
    val dialogs=(0 until list.length()).map { i -> list.getJSONObject(i).let {
        DialogSummary(dialogId(it.getString("root_id")),it.getString("title"),it.getLong("revision"),
            it.getDouble("updated"),dialogId(it.getString("last_task_id")),it.getInt("message_count"),it.getString("state"))
    } }
    require(dialogs.distinctBy{it.rootId}.size==dialogs.size && dialogs.all {
        it.title.isNotBlank() && it.title.length<=160 && it.revision>=0 && it.updated.isFinite() &&
            it.updated>=0 && it.messageCount>0 && it.state in taskStates
    })
    val next=if(isNull("next_before"))null else getString("next_before")
    val more=getBoolean("has_more")
    require(more==(next!=null) && (next==null || next.length in 1..512))
    return DialogPage(query,before,dialogs,next,more)
}
private val taskStates=setOf("queued","running","paused","succeeded","failed","cancelled","needs_review")
internal fun JSONObject.readDialogMessages(before:String?):DialogMessages {
    val root=dialogId(getString("root_id"));before?.let(::dialogId)
    val list=getJSONArray("tasks");require(list.length()<=40)
    val tasks=(0 until list.length()).map { i -> list.getJSONObject(i).let {
        Task(dialogId(it.getString("id")),it.getString("kind"),it.getString("state"),it.getString("title"),
            it.getString("result"),if(it.isNull("parent_id"))null else dialogId(it.getString("parent_id")),it.getString("model"))
    } }
    require(tasks.distinctBy{it.id}.size==tasks.size && tasks.all {it.kind=="chat" && taskTitleFits(it.kind,it.title) && it.result.length<=MAX_CHAT_ANSWER_CHARS && it.state in taskStates})
    val next=if(isNull("next_before"))null else dialogId(getString("next_before"))
    val more=getBoolean("has_more");require(more==(next!=null) && (next==null || tasks.lastOrNull()?.id==next))
    return DialogMessages(root,before,tasks,next,more)
}
internal fun DialogPage.offlineJson()=JSONObject().put("query",query).put("before",before?:JSONObject.NULL)
    .put("dialogs",JSONArray(dialogs.map { d -> JSONObject().put("root_id",d.rootId).put("title",d.title)
        .put("revision",d.revision).put("updated",d.updated).put("last_task_id",d.lastTaskId)
        .put("message_count",d.messageCount).put("state",d.state) }))
    .put("next_before",nextBefore?:JSONObject.NULL).put("has_more",hasMore)
internal fun DialogMessages.offlineJson()=JSONObject().put("root_id",rootId).put("before",before?:JSONObject.NULL)
    .put("tasks",JSONArray(tasks.map { t -> JSONObject().put("id",t.id).put("kind",t.kind).put("state",t.state)
        .put("title",t.title).put("result",t.result).put("parent_id",t.parentId?:JSONObject.NULL).put("model",t.model) }))
    .put("next_before",nextBefore?:JSONObject.NULL).put("has_more",hasMore)

/** Stable metadata retry key; no task/model invocation and no new key after an uncertain reply. */
internal fun dialogChangeId(instance:String,dialog:DialogSummary,operation:String,title:String?) =
    UUID.nameUUIDFromBytes(listOf(instance,dialog.rootId,dialog.revision.toString(),operation,title.orEmpty())
        .joinToString("\u0000").toByteArray(Charsets.UTF_8)).toString()
