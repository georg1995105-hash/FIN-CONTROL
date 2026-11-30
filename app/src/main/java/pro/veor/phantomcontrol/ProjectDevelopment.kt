package pro.veor.phantomcontrol

import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal const val MAX_DEVELOPMENT_INPUT_CHARS=16*1024
internal fun developmentInputFits(text:String,limit:Int=MAX_DEVELOPMENT_INPUT_CHARS)=chatInputFits(text,limit)
internal fun developmentInputLimit(features:Set<String>)=
    if("development_long_inputs_v1" in features)MAX_DEVELOPMENT_INPUT_CHARS else 4000

internal data class DevelopmentProject(val id: String, val base: String?, val paths: List<String>,
    val totalPaths:Int=paths.size)
internal data class DevelopmentLimits(val requestChars: Int = 900, val sourcePaths: Int = 6)
internal data class DevelopmentCatalog(val projects: List<DevelopmentProject>,
    val limits: DevelopmentLimits = DevelopmentLimits())
internal data class DevelopmentJob(val id: String, val state: String, val commit: String?,
    val publicationState: String? = null, val pullRequestUrl: String? = null,
    val ciState: String? = null, val cancelRequested: Boolean = false,
    val ciFailure: String? = null)
/** A prepared Git candidate is not the final result: its draft PR and independent CI
 * arrive later from the publisher. Keep observing while the app is in foreground.
 * Terminal failures and independently verified final CI results need no polling.
 */
internal fun DevelopmentJob.needsProgressPolling(): Boolean = when (state) {
    "queued", "running" -> true
    "prepared" -> when (publicationState) {
        "needs_review" -> false
        "draft_pr" -> ciState != "passed" && ciState != "failed"
        else -> true
    }
    else -> false
}

internal data class DevelopmentRequest(val id: String, val project: String, val base: String,
    val profile: String, val prompt: String, val paths: List<String>)
internal data class DevelopmentReceipt(val id: String, val state: String, val commit: String?,
    val cancelRequested: Boolean = false)

private val devProjectId = Regex("[a-z][a-z0-9-]{0,39}")
private val devSha = Regex("[0-9a-f]{40}")
private val devProfile = Regex("codex:[a-zA-Z0-9_.-]+/[a-zA-Z0-9_-]+")
private val devAllowedStates = setOf("queued", "running", "prepared", "failed", "needs_review", "cancelled")

private fun JSONObject.developmentCancelRequested():Boolean {
    if(!has("cancel_requested"))return false
    return get("cancel_requested").also{require(it is Boolean)} as Boolean
}

internal fun JSONObject.readDevelopmentCatalog(instance: String): DevelopmentCatalog {
    require(getString("instance_id") == instance)
    val scope=optJSONObject("scope_limits")
    val catalogLimit=if(scope==null)30 else {
        require(scope.getInt("version")==1 && scope.getInt("catalog_paths")==128)
        128
    }
    val rows = getJSONArray("projects")
    require(rows.length() in 1..12)
    val extended=optJSONObject("extended_limits")
    val advertised=extended ?: optJSONObject("limits")
    val limits=if(advertised==null) DevelopmentLimits() else {
        require(advertised.getInt("version")==if(extended==null)2 else 3)
        if(extended!=null)require(advertised.getInt("request_wire_bytes")==MAX_CHAT_INPUT_WIRE_BYTES)
        DevelopmentLimits(advertised.getInt("request_chars"),advertised.getInt("source_paths")).also {
            require(it.requestChars in 1..(if(extended==null)4000 else MAX_DEVELOPMENT_INPUT_CHARS) && it.sourcePaths in 1..30)
        }
    }
    return DevelopmentCatalog(List(rows.length()) { i ->
        val item = rows.getJSONObject(i)
        val id = item.getString("id")
        val base = if (item.isNull("base")) null else item.getString("base")
        val files = item.getJSONArray("paths")
        require(devProjectId.matches(id) && (base == null || devSha.matches(base)) &&
            files.length() in 1..catalogLimit)
        val paths=List(files.length()) { n ->
            files.getString(n).also { require(it.length in 1..280 && ".." !in it && !it.startsWith('/')) }
        }
        require(paths.distinct().size==paths.size)
        val total=if(item.has("paths_total"))item.getInt("paths_total") else paths.size
        require(total in paths.size..128 && (scope==null || total==paths.size))
        DevelopmentProject(id,base,paths,total)
    }.also { require(it.distinctBy(DevelopmentProject::id).size == it.size) },limits)
}

internal fun JSONObject.readDevelopmentJobs(instance: String): List<DevelopmentJob> {
    require(getString("instance_id") == instance)
    val rows = getJSONArray("jobs")
    require(rows.length() <= 30)
    return List(rows.length()) { i ->
        val obj = rows.getJSONObject(i)
        val id = obj.getString("id")
        val state = obj.getString("state")
        val commit = if (obj.isNull("commit")) null else obj.getString("commit")
        require(UUID.fromString(id).toString() == id && state in devAllowedStates &&
            (commit == null || devSha.matches(commit)))
        val publication = obj.optJSONObject("publication")
        val publicationState = publication?.getString("state")
        require(publicationState == null || publicationState in setOf("draft_pr","needs_review"))
        val url = publication?.optString("url")?.takeIf { it.isNotBlank() }
        require(url == null || (publicationState == "draft_pr" &&
            Regex("https://github[.]com/[A-Za-z0-9-]{1,39}/[A-Za-z0-9_.-]{1,100}/pull/[1-9][0-9]*").matches(url)))
        val ci=publication?.optString("ci")?.takeIf{it.isNotBlank()}
        require(ci == null || (publicationState=="draft_pr" &&
            ci in setOf("waiting","running","passed","failed","unknown")))
        val ciFailure=if(publication==null || publication.isNull("ci_failure")) null else publication.getString("ci_failure")
        require(ciFailure==null || (ci=="failed" && ciFailure in setOf(
            "not_started","verification_failed","cancelled","timed_out","other_failure")))
        val cancelled=obj.developmentCancelRequested()
        require(state!="cancelled" || cancelled)
        DevelopmentJob(id, state, commit, publicationState, url, ci, cancelled,ciFailure)
    }.also { require(it.distinctBy(DevelopmentJob::id).size == it.size) }
}

internal fun DevelopmentRequest.validate() {
    require(UUID.fromString(id).toString() == id && devProjectId.matches(project) &&
        devSha.matches(base) && devProfile.matches(profile) && prompt.isNotBlank() &&
        developmentInputFits(prompt) && paths.size in 1..30 && paths.distinct().size == paths.size)
}

internal fun JSONObject.readDevelopmentReceipt(id: String): DevelopmentReceipt {
    require(getString("id") == id)
    val state = getString("state")
    val commit = if (isNull("commit")) null else getString("commit")
    require(state in devAllowedStates && (commit == null || devSha.matches(commit)))
    val cancelled=developmentCancelRequested()
    require(state!="cancelled" || cancelled)
    return DevelopmentReceipt(id, state, commit, cancelled)
}

internal fun DevelopmentRequest.jsonBody(instance: String): JSONObject {
    validate()
    return JSONObject().put("request_id", id).put("instance_id", instance)
        .put("project_id", project).put("base", base).put("profile", profile)
        .put("request", prompt).put("paths", JSONArray(paths))
}


/** Keep an uncertain development request bound to the exact server journal. */
internal data class PendingDevelopment(val instanceId: String, val draft: DevelopmentRequest,
    val blocked: Boolean = false) {
    init {
        require(UUID.fromString(instanceId).toString() == instanceId)
        draft.validate()
    }
}

internal fun PendingDevelopment.offlineJson(): JSONObject =
    JSONObject().put("instance_id", instanceId).put("body", draft.jsonBody(instanceId))
        .put("blocked", blocked)

internal fun JSONObject.readPendingDevelopment(): PendingDevelopment {
    val instance = getString("instance_id")
    val body = getJSONObject("body")
    require(body.getString("instance_id") == instance)
    val rawPaths = body.getJSONArray("paths")
    val draft = DevelopmentRequest(body.getString("request_id"), body.getString("project_id"),
        body.getString("base"), body.getString("profile"), body.getString("request"),
        List(rawPaths.length()) { rawPaths.getString(it) })
    return PendingDevelopment(instance, draft, optBoolean("blocked", false))
}
