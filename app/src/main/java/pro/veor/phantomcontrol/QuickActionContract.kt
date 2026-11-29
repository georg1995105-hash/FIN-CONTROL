package pro.veor.phantomcontrol

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Quick actions are strictly read-only reports, never arbitrary commands or repair. */
internal val quickStepNames = mapOf(
    "health" to "Состояние сервисов",
    "quota" to "Квоты ChatGPT",
    "projects" to "Проекты",
    "update" to "Обновление приложения",
    "vpn" to "Проверка VPN",
    "backups" to "Резервные копии",
    "store" to "Сайт и магазин",
)

internal fun canonicalQuickId(value: String): String {
    require(UUID.fromString(value).toString() == value) { "Недопустимый идентификатор." }
    return value
}

internal data class QuickDefinition(val id: String, val title: String, val steps: List<String>, val revision: Long? = null)
internal val quickShortcutIcons = mapOf("check" to "Проверка", "list" to "Список", "project" to "Проект")

internal fun orderedQuickDefinitions(definitions: List<QuickDefinition>, order: List<String>): List<QuickDefinition> {
    val positions = order.withIndex().associate { it.value to it.index }
    return definitions.sortedBy { positions[it.id] ?: Int.MAX_VALUE }
}
internal data class QuickCatalog(
    val instanceId: String,
    val available: List<String>,
    val actions: List<QuickDefinition>,
    val canEdit: Boolean = false,
)
internal data class QuickReport(val step: String, val state: String, val description: String)
internal data class QuickRunResult(val id: String, val state: String, val replayed: Boolean, val reports: List<QuickReport>)
internal data class QuickRunHistory(val id: String, val actionId: String, val state: String)

private fun objects(array: JSONArray): List<JSONObject> =
    (0 until array.length()).map { array.getJSONObject(it) }

internal fun JSONObject.quickCatalog(expectedInstance: String): QuickCatalog {
    require(canonicalQuickId(getString("instance_id")) == expectedInstance)
    val steps = objects(getJSONArray("steps")).map {
        val step = it.getString("id")
        require(step in quickStepNames && it.getString("title").isNotBlank())
        step
    }
    require(steps.size == steps.distinct().size && steps.size <= quickStepNames.size)
    val actions = objects(getJSONArray("actions")).map {
        val id = canonicalQuickId(it.getString("id"))
        val title = it.getString("title")
        require(title.length in 1..80 && title.isNotBlank())
        val entries = it.getJSONArray("steps").let { arr -> (0 until arr.length()).map(arr::getString) }
        require(entries.isNotEmpty() && entries.size <= 4 && entries.distinct().size == entries.size &&
                entries.all { s -> s in steps })
        val revision = if (it.has("revision")) it.getLong("revision").also { value -> require(value >= 0) } else null
        QuickDefinition(id, title, entries, revision)
    }
    require(actions.size <= 12 && actions.distinctBy { it.id }.size == actions.size)
    return QuickCatalog(expectedInstance, steps, actions, optBoolean("edit_supported", false))
}

private fun JSONObject.summary(step: String): String = when (step) {
    "health", "vpn", "backups", "store" -> {
        val state = when(optString("state", "unknown")) {
            "confirmed_faults" -> "есть отказы"
            "no_fault_observed" -> "отказов не обнаружено"
            "degraded_observations" -> "есть нестабильность"
            else -> "недостаточно данных"
        }
        val c = optJSONObject("counts")
        val bad = c?.optInt("failed", 0) ?: 0
        val degraded = c?.optInt("degraded", 0) ?: 0
        val unknown = c?.optInt("unknown", 0) ?: 0
        val fresh = optBoolean("fresh", false)
        val count = optJSONArray("services")?.length() ?: 0
        val summary = (if (fresh) "Наблюдение актуально" else "Наблюдение устарело") +
            ". Сервисов: $count; ошибок: $bad; нестабильных: $degraded. Статус: $state."
        if (step == "health") summary else "$summary Без подтверждения: $unknown."
    }
    "quota" -> {
        val windows = optJSONObject("windows")
        val used = windows?.optJSONObject("primary")?.optInt("usedPercent", -1) ?: -1
        if (used in 0..100) "Использовано $used% основного лимита." else "Данные о лимите отсутствуют."
    }
    "projects" -> "Проектов: " + (optJSONArray("projects")?.length()?.toString() ?: "неизвестно") + "."
    "update" -> "Кандидат: " + optString("versionName", "неизвестен") + "."
    else -> "Неподдерживаемый тип результата."
}

internal fun JSONObject.quickRun(expectedId: String): QuickRunResult {
    require(canonicalQuickId(getString("id")) == expectedId)
    val state = getString("state")
    require(state in setOf("succeeded", "needs_review", "failed"))
    val reports = objects(getJSONArray("report")).map {
        val step = it.getString("step")
        val outcome = it.getString("state")
        require(step in quickStepNames && outcome in setOf("succeeded", "needs_review"))
        QuickReport(step, outcome, if (outcome == "succeeded") {
            it.getJSONObject("data").summary(step)
        } else "Не удалось получить подтверждённые данные. Изменения не выполнялись.")
    }
    require(reports.size <= 4 && reports.distinctBy { it.step }.size == reports.size)
    return QuickRunResult(expectedId, state, getBoolean("replayed"), reports)
}

internal fun JSONObject.quickHistory(expectedInstance: String): List<QuickRunHistory> {
    require(canonicalQuickId(getString("instance_id")) == expectedInstance)
    val runs = objects(getJSONArray("runs")).map {
        val state = it.getString("state")
        require(state in setOf("succeeded", "failed", "needs_review"))
        QuickRunHistory(canonicalQuickId(it.getString("id")), canonicalQuickId(it.getString("action_id")), state)
    }
    require(runs.size <= 40 && runs.distinctBy { it.id }.size == runs.size)
    return runs
}
