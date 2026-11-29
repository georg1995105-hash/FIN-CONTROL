package pro.veor.phantomcontrol

import java.util.UUID

/** Keep one request identity when a save acknowledgement is lost. */
internal data class PendingQuickSave(val id: String, val title: String, val steps: List<String>,val settings:QuickSettings?=null)

internal fun prepareQuickSave(
    previous: PendingQuickSave?,
    title: String,
    steps: List<String>,
    allowedSteps: Set<String>,
    settings:QuickSettings?=null,
    newId: () -> String = { UUID.randomUUID().toString() },
): PendingQuickSave {
    val cleanTitle = title.trim()
    require(cleanTitle.isNotEmpty() && cleanTitle.length <= 80)
    settings?.validate()
    require(steps.isNotEmpty() && steps.size <= (if(settings==null)4 else allowedSteps.size) &&
        steps.distinct().size == steps.size && steps.all { it in allowedSteps })
    val snapshot = steps.toList()
    if (previous != null && previous.title == cleanTitle && previous.steps == snapshot && previous.settings==settings) return previous
    val id = newId()
    require(UUID.fromString(id).toString() == id)
    return PendingQuickSave(id, cleanTitle, snapshot,settings)
}
