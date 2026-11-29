package pro.veor.phantomcontrol

import java.util.UUID
import org.json.JSONObject

internal data class Project(val id: String, val name: String, val repository: String)
internal data class ProjectDecision(val seq: Long, val title: String, val detail: String, val revision: String?, val createdAt: Long)
internal data class ProjectPage(val projectId: String, val decisions: List<ProjectDecision>, val nextBefore: Long?)
internal data class DecisionDraft(val projectId: String, val title: String, val detail: String, val revision: String?)

private val projectIdPattern = Regex("[a-z][a-z0-9-]{0,39}")
internal val revisionPattern = Regex("[0-9a-f]{40}")

internal fun JSONObject.readProjects(instance: String): List<Project> {
    require(getString("instance_id") == instance)
    val rows = getJSONArray("projects")
    require(rows.length() in 1..30)
    return List(rows.length()) { i ->
        val row = rows.getJSONObject(i)
        Project(row.getString("id"), row.getString("name"), row.getString("repository")).also {
            require(projectIdPattern.matches(it.id) && it.name.length in 1..80 && it.repository.length in 1..120)
        }
    }.also { require(it.distinctBy(Project::id).size == it.size) }
}

internal fun JSONObject.readProjectPage(instance: String, project: String, before: Long?): ProjectPage {
    require(getString("instance_id") == instance && getString("project_id") == project)
    val rows = getJSONArray("decisions")
    require(has("next_before") && rows.length() <= 20)
    val decisions = List(rows.length()) { i ->
        val row = rows.getJSONObject(i)
        val id = row.getString("request_id")
        val revision = if(row.isNull("revision")) null else row.getString("revision")
        require(UUID.fromString(id).toString() == id && (revision == null || revisionPattern.matches(revision)))
        ProjectDecision(row.getLong("seq"), row.getString("title"), row.getString("detail"), revision, row.getLong("created_at")).also {
            require(it.seq > 0 && (before == null || it.seq < before) &&
                it.title.length in 1..160 && it.detail.length in 1..4000 && it.createdAt in 1..253402300799L)
        }
    }
    require(decisions.zipWithNext().all { (a, b) -> a.seq > b.seq })
    val next = if(isNull("next_before")) null else getLong("next_before")
    require(next == null || (decisions.size == 20 && decisions.last().seq == next))
    return ProjectPage(project, decisions, next)
}
