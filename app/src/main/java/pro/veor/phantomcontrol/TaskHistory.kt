package pro.veor.phantomcontrol

import java.util.UUID

internal const val MAX_CHAT_ANSWER_CHARS=16*1024

/** An authenticated, terminal-only page. The cursor is an opaque task ID in the same journal. */
data class TaskHistoryPage(val kind:String,val before:String?,val tasks:List<Task>,val nextBefore:String?,val hasMore:Boolean) {
    fun validate():TaskHistoryPage {
        fun validId(id:String)=UUID.fromString(id).toString()==id
        require(kind in setOf("chat","diagnose")&&(before==null||validId(before)))
        require(tasks.size<=40&&tasks.distinctBy{it.id}.size==tasks.size)
        require(tasks.all{it.id!=before&&validId(it.id)&&it.kind==kind&&
            it.state in setOf("succeeded","failed","needs_review","cancelled")&&
            taskTitleFits(it.kind,it.title)&&it.result.length<=MAX_CHAT_ANSWER_CHARS&&
            (it.parentId==null||kind=="chat"&&validId(it.parentId))&&
            it.model!=null&&it.model.length in 1..200})
        require(if(hasMore)tasks.isNotEmpty()&&nextBefore==tasks.last().id else nextBefore==null)
        return this
    }
}
