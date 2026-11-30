package pro.veor.phantomcontrol

internal fun developmentLabel(state: String) = when (state) {
    "queued" -> "В очереди"
    "running" -> "Codex готовит изменения"
    "prepared" -> "Изменения подготовлены — проверка и публикация ещё не выполнены"
    "failed" -> "Не удалось подготовить изменения"
    "cancelled" -> "Поручение отменено — дальнейшие вызовы и публикации не запланированы"
    else -> "Требуется проверка результата"
}

internal fun DevelopmentJob.canCancel() = state in setOf("queued","running") && !cancelRequested
internal fun DevelopmentJob.canStopCiRepair() = state=="prepared" && publicationState=="draft_pr" &&
    ciState!="passed" && !cancelRequested

internal fun DevelopmentJob.progressLabel(): String = if(cancelRequested && state=="running")
    "Отмена запрошена — ожидается безопасное завершение текущего вызова" else when(publicationState) {
    "draft_pr" -> when(ciState) {
        "passed" -> "GitHub Actions: проверка точного коммита пройдена. PR ожидает ревью"
        "failed" -> when(ciFailure) {
            "not_started" -> "GitHub Actions: проверка не запустилась — требуется доступ к CI; выпуск запрещён"
            "verification_failed" -> "GitHub Actions: ошибка сборки, тестов или анализа — выпуск запрещён"
            "cancelled" -> "GitHub Actions: проверка отменена — выпуск запрещён"
            "timed_out" -> "GitHub Actions: время проверки истекло — выпуск запрещён"
            else -> "GitHub Actions: проверка не пройдена — выпуск запрещён"
        }
        "running" -> "GitHub Actions: проверка выполняется"
        "waiting" -> "Черновой PR создан — ожидает GitHub Actions"
        "unknown" -> "GitHub Actions: результат не подтверждён"
        else -> "Черновой PR создан — ожидает проверки GitHub Actions"
    }
    "needs_review" -> "Публикация требует проверки — автоматическое слияние запрещено"
    else -> developmentLabel(state)
}

internal fun developmentRefreshDue(lastAttemptMs: Long?, nowMs: Long, fresh: Boolean,
    jobs: List<DevelopmentJob>, force: Boolean = false): Boolean {
    if (force || lastAttemptMs == null) return true
    val interval = when {
        !fresh -> 30_000L
        jobs.any { it.needsProgressPolling() } -> 10_000L
        else -> 60_000L
    }
    return nowMs - lastAttemptMs >= interval
}
