package pro.veor.phantomcontrol

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class CodexQuotaWindow(val usedPercent: Int, val durationMinutes: Long?, val resetsAt: Long?)

data class CodexUsage(
    val observedAt: Long,
    val ordinaryUsageAllowed: Boolean?,
    val windows: Map<String, CodexQuotaWindow>
) {
    fun isFresh(now: Long): Boolean = now - observedAt in -10L..900L

    fun toJson(): JSONObject {
        val payload = JSONObject()
        windows.forEach { (name, window) ->
            payload.put(name, JSONObject()
                .put("usedPercent", window.usedPercent)
                .put("windowDurationMins", window.durationMinutes ?: JSONObject.NULL)
                .put("resetsAt", window.resetsAt ?: JSONObject.NULL))
        }
        return JSONObject().put("observedAt", observedAt)
            .put("ordinaryUsageAllowed", ordinaryUsageAllowed ?: JSONObject.NULL)
            .put("windows", payload)
    }
}

internal fun JSONObject.readCodexUsage(): CodexUsage {
    fun JSONObject.number(name: String, range: LongRange): Long? {
        val value = get(name)
        if (value == JSONObject.NULL) return null
        require(value is Int || value is Long)
        return (value as Number).toLong().also { require(it in range) }
    }
    val permission = get("ordinaryUsageAllowed")
    require(permission == JSONObject.NULL || permission is Boolean)
    val source = getJSONObject("windows")
    val windows = listOf("primary", "secondary").filter { source.has(it) }.associateWith { name ->
        val window = source.getJSONObject(name)
        CodexQuotaWindow(
            requireNotNull(window.number("usedPercent", 0L..Int.MAX_VALUE.toLong())).toInt(),
            window.number("windowDurationMins", 1L..Long.MAX_VALUE),
            window.number("resetsAt", 0L..253402300799L)
        )
    }
    require(windows.size == source.length())
    return CodexUsage(requireNotNull(number("observedAt", 1L..253402300799L)),
        permission as? Boolean, windows)
}

internal fun JSONObject.optionalCodexUsage(): CodexUsage? =
    optJSONObject("codexUsage")?.let { runCatching { it.readCodexUsage() }.getOrNull() }

internal fun formatQuotaTime(epochSeconds: Long): String =
    Instant.ofEpochSecond(epochSeconds).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))
