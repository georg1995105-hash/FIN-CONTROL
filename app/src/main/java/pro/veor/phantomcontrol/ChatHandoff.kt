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
internal fun prepareDevelopmentHandoff(draft:String,question:String?,answer:String?,limit:Int=4000):DevelopmentHandoff {
    require(limit in 900..MAX_DEVELOPMENT_INPUT_CHARS)
    val complete=chatHandoffText(draft,question,answer,true)
    if(developmentInputFits(complete,limit))return DevelopmentHandoff(complete)
    // Preserve the owner's entire draft. The label explicitly says draft only.
    if(draft.isNotBlank() && developmentInputFits(draft,limit))return DevelopmentHandoff(draft,true,true)
    fun prefix(value:String?,count:Int):String {
        val cut=value.orEmpty().take(count)
        return if(cut.lastOrNull()?.isHighSurrogate()==true)cut.dropLast(1) else cut
    }
    fun excerpt(value:String,suffix:String):String {
        var low=0;var high=minOf(value.length,limit-suffix.length)
        while(low<high) {
            val middle=(low+high+1)/2
            if(developmentInputFits(prefix(value,middle)+suffix,limit))low=middle else high=middle-1
        }
        return prefix(value,low)+suffix
    }
    if(draft.isNotBlank())return DevelopmentHandoff(excerpt(draft,
        "\n[Выдержка из поручения. Полный черновик сохранён в чате.]"),true,false,true)
    val context=chatHandoffText("",prefix(question,(limit-200)/2),prefix(answer,(limit-200)/2),true)
    return DevelopmentHandoff(excerpt(context,
        "\n[Контекст сокращён для поручения. Полный ответ сохранён в чате.]"),true,false)
}
