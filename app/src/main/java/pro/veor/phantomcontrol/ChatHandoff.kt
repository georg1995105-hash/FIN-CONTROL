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
