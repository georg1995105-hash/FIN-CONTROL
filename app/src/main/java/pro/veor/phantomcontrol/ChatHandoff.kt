package pro.veor.phantomcontrol

/** Only the visible draft and an explicitly selected previous turn may leave the app.
 * No task identifiers, credentials, server metadata, or automatic sending. */
internal fun chatHandoffText(draft: String, previousQuestion: String?, previousAnswer: String?, includePrevious: Boolean): String {
    if (!includePrevious || previousQuestion == null || previousAnswer == null) return draft
    return buildString {
        append("Предыдущий вопрос:\n")
        append(previousQuestion)
        append("\n\nПредыдущий ответ:\n")
        append(previousAnswer)
        if (draft.isNotBlank()) {
            append("\n\nНовое поручение:\n")
            append(draft)
        }
    }
}


internal data class DevelopmentHandoff(val text:String,val reduced:Boolean=false,val draftOnly:Boolean=false,val draftExcerpt:Boolean=false)
internal fun prepareDevelopmentHandoff(draft:String,question:String?,answer:String?):DevelopmentHandoff {
    val complete=chatHandoffText(draft,question,answer,true)
    if(complete.length<=4000)return DevelopmentHandoff(complete)
    // Preserve the owner's entire draft. The label explicitly says draft only.
    if(draft.isNotBlank() && draft.length<=4000)return DevelopmentHandoff(draft,true,true)
    fun prefix(value:String?,limit:Int):String {
        val cut=value.orEmpty().take(limit)
        return if(cut.lastOrNull()?.isHighSurrogate()==true)cut.dropLast(1) else cut
    }
    if(draft.isNotBlank())return DevelopmentHandoff(prefix(draft,3900)+
        "\n[Выдержка из поручения. Полный черновик сохранён в чате.]",true,false,true)
    val excerpt=chatHandoffText("",prefix(question,1900),prefix(answer,1800),true)+
        "\n[Контекст сокращён для поручения. Полный ответ сохранён в чате.]"
    return DevelopmentHandoff(excerpt,true,false)
}
