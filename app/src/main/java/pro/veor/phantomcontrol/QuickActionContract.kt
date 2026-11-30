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
    "panel" to "Анализ панели",
)

internal val panelFindingNames=mapOf(
    "unsupported_api_version" to "Версия API не поддерживается",
    "metadata_unavailable_or_invalid" to "Метаданные панели не подтверждены",
    "runtime_evidence_unavailable" to "Состояние процессов не подтверждено",
    "panel_disconnected_nodes" to "Ноды не подключены к панели",
    "node_schema_unavailable" to "Данные нод не подтверждены",
    "profile_schema_unavailable" to "Данные профилей не подтверждены",
    "host_schema_unavailable" to "Данные хостов не подтверждены",
    "nodes_without_registered_profile" to "У нод отсутствует зарегистрированный профиль",
    "node_inbounds_outside_selected_profile" to "Входы нод не соответствуют профилю",
    "hosts_without_registered_inbound" to "У хостов отсутствует зарегистрированный вход",
    "hosts_referencing_missing_nodes" to "Хосты ссылаются на отсутствующие ноды",
    "configuration_changed_since_review" to "Профили изменены после проверки",
    "duplicate_outbound_tags" to "Повторяются обозначения выходов",
    "duplicate_balancer_tags" to "Повторяются обозначения балансировщиков",
    "missing_rule_outbound" to "Правила ссылаются на отсутствующие выходы",
    "missing_rule_balancer" to "Правила ссылаются на отсутствующие балансировщики",
    "missing_balancer_fallback" to "Резервный выход балансировщика отсутствует",
    "missing_dialer_outbound" to "Каскад ссылается на отсутствующий выход",
    "dialer_cycles" to "Обнаружены циклы каскадных ссылок",
)

internal fun canonicalQuickId(value: String): String {
    require(UUID.fromString(value).toString() == value) { "Недопустимый идентификатор." }
    return value
}

internal val quickModes=mapOf("no_ai" to "Без ИИ","automatic" to "По необходимости",
    "analysis" to "Интеллектуальный анализ","execute" to "Разрешённое выполнение")
internal val quickScopes=mapOf("control" to "CONTROL","vpn" to "VPN","backups" to "Бэкапы",
    "store" to "Магазин","projects" to "Проекты","panel" to "Панель")
internal data class QuickSettings(val description:String="",val icon:String="check",val mode:String="no_ai",
    val scope:String="control",val profile:String?=null) {
    fun validate(requireProfile:Boolean=true):QuickSettings {
        require(description.length<=4000 && description.toByteArray(Charsets.UTF_8).size<=8192 &&
            description.none{it.isISOControl() && it !in "\n\r\t"} && icon in quickShortcutIcons &&
            mode in quickModes && scope in quickScopes && (profile==null || profile.length in 1..200 && profile.startsWith("codex:")))
        require(!requireProfile || mode!="analysis" || profile!=null)
        return this
    }
}
internal data class QuickDefinition(val id: String, val title: String, val steps: List<String>,
    val revision: Long? = null,val settings:QuickSettings?=null)
internal val quickBuiltinNames=linkedMapOf("monitor" to "MONITOR","fix_all" to "Исправить всё",
    "panel" to "Анализ панели","vpn" to "Анализ VPN","store" to "Анализ магазина и бота","backups" to "Бэкапы")
private val builtinSteps=mapOf("monitor" to listOf("health"),"fix_all" to emptyList(),
    "panel" to listOf("panel"),"vpn" to listOf("vpn"),"store" to listOf("store"),"backups" to listOf("backups"))
internal const val MAX_PENDING_QUICK_RUNS=64+6
internal data class QuickBuiltin(val id:String,val key:String,val steps:List<String>,val available:Boolean,val reason:String?) {
    val title get()=quickBuiltinNames.getValue(key)
    fun validate(availableSteps:List<String>)=apply {
        canonicalQuickId(id)
        require(key in quickBuiltinNames && steps==builtinSteps[key] &&
            (reason==null || reason in setOf("source_not_configured","reviewed_executor_not_available")))
        require(if(key=="fix_all")!available && reason=="reviewed_executor_not_available"
            else available==steps.all{it in availableSteps} && (reason==null)==available)
    }
    fun definition()=QuickDefinition(id,title,steps,0,QuickSettings())
    fun json()=JSONObject().put("id",id).put("key",key).put("version",1).put("title",title)
        .put("steps",JSONArray(steps)).put("available",available).put("reason",reason?:JSONObject.NULL)
}
internal fun QuickCatalog.allDefinitions()=actions+builtins.map{it.definition()}
internal val quickShortcutIcons = mapOf("check" to "Проверка", "list" to "Список", "project" to "Проект",
    "shield" to "Защита","server" to "Сервер","store" to "Магазин","backup" to "Бэкапы")

internal fun orderedQuickDefinitions(definitions: List<QuickDefinition>, order: List<String>): List<QuickDefinition> {
    val positions = order.withIndex().associate { it.value to it.index }
    return definitions.sortedBy { positions[it.id] ?: Int.MAX_VALUE }
}
internal data class QuickCatalog(
    val instanceId: String,
    val available: List<String>,
    val actions: List<QuickDefinition>,
    val canEdit: Boolean = false,
    val version:Int=2,val maxActions:Int=12,val maxSteps:Int=4,val order:List<String> = emptyList(),
    val layoutRevision:Long?=null,val analysisProfiles:List<String> = emptyList(),val scopes:Map<String,Set<String>> = emptyMap(),
    val builtins:List<QuickBuiltin> = emptyList(),
)
internal data class QuickReport(val step: String, val state: String, val description: String)
internal data class QuickAnalysis(val id:String,val state:String,val result:String)
internal data class QuickRunResult(val id: String, val state: String, val replayed: Boolean,
    val reports: List<QuickReport>,val analysis:QuickAnalysis?=null,val analysisStatus:String="not_requested")
internal data class QuickRunHistory(val id: String, val actionId: String, val state: String,val analysis:QuickAnalysis?=null)
internal data class PendingQuickRun(val id:String,val revision:Long?=null) {
    init {canonicalQuickId(id);require(revision==null || revision>=0)}
}
internal fun prepareQuickRun(previous:PendingQuickRun?,revision:Long?,newId:()->String={UUID.randomUUID().toString()})=
    previous?:PendingQuickRun(newId(),revision)
internal data class QuickEditorDraft(val open:Boolean=false,val title:String="",val steps:List<String> = emptyList(),
    val settings:QuickSettings=QuickSettings(),val editingId:String?=null,val revision:Long?=null) {
    init {
        require(title.length<=80 && steps.size<=quickStepNames.size && steps.distinct().size==steps.size && steps.all{it in quickStepNames})
        settings.validate(false);editingId?.let(::canonicalQuickId);require(revision==null || revision>=0)
    }
}

internal fun QuickSettings.json()=JSONObject().put("description",description).put("icon",icon)
    .put("mode",mode).put("scope",scope).put("profile",profile?:JSONObject.NULL)
internal fun JSONObject.quickSettings(requireProfile:Boolean=true)=QuickSettings(getString("description"),getString("icon"),getString("mode"),
    getString("scope"),if(isNull("profile"))null else getString("profile")).validate(requireProfile)
internal fun QuickEditorDraft.json()=JSONObject().put("open",open).put("title",title).put("steps",JSONArray(steps))
    .put("settings",settings.json()).put("editing_id",editingId?:JSONObject.NULL).put("revision",revision?:JSONObject.NULL)
internal fun JSONObject.quickEditor()=QuickEditorDraft(getBoolean("open"),getString("title"),
    getJSONArray("steps").let{a->List(a.length()){a.getString(it)}},getJSONObject("settings").quickSettings(false),
    if(isNull("editing_id"))null else getString("editing_id"),if(isNull("revision"))null else getLong("revision"))

internal fun QuickCatalog.json()=JSONObject().put("instance_id",instanceId).put("schema_version",version)
    .put("builtins",JSONArray(builtins.map{it.json()}))
    .put("edit_supported",canEdit).put("steps",JSONArray(available.map{JSONObject().put("id",it).put("title",quickStepNames.getValue(it))}))
    .put("actions",JSONArray(actions.map { action ->
        JSONObject().put("id",action.id).put("title",action.title).put("steps",JSONArray(action.steps))
            .apply {
                action.revision?.let { put("revision",it) }
                action.settings?.let { put("settings",it.json()) }
            }
    }))
    .put("limits",JSONObject().put("actions",maxActions).put("steps",maxSteps))
    .put("order",JSONArray(order)).put("layout_revision",layoutRevision?:JSONObject.NULL)
    .put("analysis_profiles",JSONArray(analysisProfiles)).put("scopes",JSONObject().apply{scopes.forEach{(name,steps)->put(name,JSONArray(steps.toList()))}})
internal fun List<QuickRunHistory>.quickJson(instance:String)=JSONObject().put("instance_id",instance)
    .put("runs",JSONArray(map{run->JSONObject().put("id",run.id).put("action_id",run.actionId).put("state",run.state)
        .put("analysis",run.analysis?.let{JSONObject().put("id",it.id).put("state",it.state).put("result",it.result)}?:JSONObject.NULL)}))
internal fun QuickRunResult.offlineJson()=JSONObject().put("id",id).put("state",state).put("replayed",replayed)
    .put("reports",JSONArray(reports.map{JSONObject().put("step",it.step).put("state",it.state).put("description",it.description)}))
    .put("analysis_status",analysisStatus).put("analysis",analysis?.let{JSONObject().put("id",it.id).put("state",it.state).put("result",it.result)}?:JSONObject.NULL)
internal fun JSONObject.cachedQuickResult():QuickRunResult {
    val reports=getJSONArray("reports").let{a->List(a.length()){i->a.getJSONObject(i).let{
        QuickReport(it.getString("step"),it.getString("state"),it.getString("description"))
    }}}
    require(reports.size<=quickStepNames.size && reports.distinctBy{it.step}.size==reports.size && reports.all{
        it.step in quickStepNames && it.state in setOf("succeeded","needs_review") && it.description.length<=12000
    })
    return QuickRunResult(canonicalQuickId(getString("id")),getString("state"),getBoolean("replayed"),reports,
        optJSONObject("analysis")?.quickAnalysis(),optString("analysis_status","not_requested")).also{require(it.state in quickRunStates)}
}

private fun objects(array: JSONArray): List<JSONObject> =
    (0 until array.length()).map { array.getJSONObject(it) }

internal fun JSONObject.quickCatalog(expectedInstance: String): QuickCatalog {
    require(canonicalQuickId(getString("instance_id")) == expectedInstance)
    val version=optInt("schema_version",2);require(version in 2..4)
    val maxActions=if(version>=3)getJSONObject("limits").getInt("actions").also{require(it in 1..64)} else 12
    val maxSteps=if(version>=3)getJSONObject("limits").getInt("steps").also{require(it in 1..quickStepNames.size)} else 4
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
        require(entries.isNotEmpty() && entries.size <= maxSteps && entries.distinct().size == entries.size &&
                entries.all { s -> s in (if(version>=3)quickStepNames.keys else steps) })
        val revision = if (it.has("revision")) it.getLong("revision").also { value -> require(value >= 0) } else null
        QuickDefinition(id, title, entries, revision,if(version>=3)it.getJSONObject("settings").quickSettings() else null)
    }
    require(actions.size <= maxActions && actions.distinctBy { it.id }.size == actions.size)
    val order=if(version>=3)getJSONArray("order").let { a -> List(a.length()){canonicalQuickId(a.getString(it))} } else emptyList()
    val revision=if(version>=3)getLong("layout_revision").also{require(it>=0)} else null
    val profiles=if(version>=3)getJSONArray("analysis_profiles").let { a -> List(a.length()){a.getString(it)} } else emptyList()
    val scopes=if(version>=3)getJSONObject("scopes").let { obj -> obj.keys().asSequence().associate { name ->
        require(name in quickScopes)
        name to obj.getJSONArray(name).let { a -> List(a.length()){a.getString(it)}.toSet().also{keys->require(keys.all{it in quickStepNames})} }
    } } else emptyMap()
    require(order.distinct().size==order.size && (version<3 || order.toSet()==actions.map{it.id}.toSet()))
    require(profiles.size<=200 && profiles.distinct().size==profiles.size && profiles.all{it.startsWith("codex:") && it.length<=200})
    val builtins=optJSONArray("builtins")?.let { array ->
        require(array.length()<=quickBuiltinNames.size)
        objects(array).map { item ->
            val key=item.getString("key");val entries=item.getJSONArray("steps").let{a->
                require(a.length()<=1);List(a.length()){a.getString(it)}}
            val enabled=item.getBoolean("available")
            val reason=if(item.isNull("reason"))null else item.getString("reason")
            require(key in quickBuiltinNames && item.getInt("version")==1 && item.getString("title")==quickBuiltinNames[key])
            QuickBuiltin(item.getString("id"),key,entries,enabled,reason).validate(steps)
        }.also { values ->
            require(values.isEmpty() || version>=4 && values.map{it.key}.toSet()==quickBuiltinNames.keys &&
                values.distinctBy{it.key}.size==values.size && values.distinctBy{it.id}.size==values.size &&
                values.none{builtin->actions.any{it.id==builtin.id}})
        }
    }.orEmpty()
    return QuickCatalog(expectedInstance, steps, actions, optBoolean("edit_supported", false),version,maxActions,maxSteps,order,revision,profiles,scopes,builtins)
}

internal fun negotiatedQuickVersion(features:Set<String>):Int = when {
    "quick_actions_v4" in features -> 4
    "quick_actions_v3" in features -> 3
    else -> 2
}

internal fun nativeProbeSummary(total:Int,ok:Int,fresh:Boolean,transfer:String):String {
    require(total in 1..128 && ok in 0..total && transfer in setOf("verified","partial"))
    require(transfer!="verified" || ok==total)
    return "По отчёту PROBE: HTTPS $ok/$total; передача данных " +
        (if(transfer=="verified")"подтверждена" else "подтверждена не полностью") +
        (if(fresh)". Цикл актуален." else ". Цикл устарел.") +
        " Точки выхода, DNS, смена сети, регионы и сессии пользователей не подтверждены."
}

private fun JSONObject.nativeProbeDescription():String {
    val probe=optJSONObject("native_probe")?:return ""
    return runCatching {
        require(probe.get("version")==1 && probe.getString("scope")=="native_test_account_client_cycle")
        val total=probe.get("profiles_total");val ok=probe.get("profiles_ok");val fresh=probe.get("fresh")
        require(total is Int && ok is Int && fresh is Boolean)
        " "+nativeProbeSummary(total,ok,fresh,probe.getString("transfer"))
    }.getOrDefault(" Данные PROBE не подтверждены.")
}

private fun JSONObject.summary(step: String): String = when (step) {
    "panel" -> {
        val c=getJSONObject("counts")
        fun count(key:String)=if(c.has(key))c.getInt(key).toString() else "неизвестно"
        val coverage=getJSONObject("coverage")
        val freshness=if(getBoolean("fresh"))"Снимок актуален" else "Снимок устарел"
        val state=when(getString("state")) {
            "no_confirmed_faults" -> "В проверенных источниках отказы не обнаружены"
            "degraded_observations" -> "Есть несоответствия"
            else -> "Недостаточно подтверждений"
        }
        val changes=when(getJSONObject("config_changes").getString("state")) {
            "matches_reviewed_baseline" -> "Профили совпадают с проверенной базой."
            "changed_since_review" -> "Конфигурация профилей изменилась после проверки."
            else -> "Нет утверждённой базы для сравнения конфигурации."
        }
        val refs=optJSONObject("profile_references")
        fun referenceCount(key:String)=refs?.optJSONObject("counts")?.let { if(it.has(key))it.getInt(key).toString() else "неизвестно" }?:"неизвестно"
        val referenceSummary=if(refs?.optString("state")=="verified")
            "Ссылки профилей проверены: выходов ${referenceCount("outbounds")}, правил ${referenceCount("routing_rules")}, каскадных связей ${referenceCount("dialer_edges")}. "
            else "Связи выходов и маршрутов подтверждены не полностью. "
        val observations=getJSONArray("findings")
        val details=List(observations.length()){index->observations.getJSONObject(index).let {
            (panelFindingNames[it.optString("code")]?:"Дополнительное замечание")+": "+it.optInt("count",0).coerceIn(0,1048576)
        }}.joinToString("; ")
        val verified=listOf("metadata","health","nodes","hosts","profiles").count{coverage.optString(it)=="verified"}
        "Remnawave ${optString("version","неизвестна")}. $freshness. $state. " +
            "Источников: $verified/5. Нод: ${count("nodes")}, подключено к панели: ${count("connected_nodes")}; " +
            "хостов: ${count("hosts")}, профилей: ${count("profiles")}, входов: ${count("inbounds")}. " +
            "Групп замечаний: ${observations.length()}. "+(if(details.isBlank())"" else "$details. ")+referenceSummary+changes+" " +
            "Чтения последовательные. Клиентский VPN-трафик, региональные пути, журналы и действующая конфигурация нод не проверены."
    }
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
        (if (step == "health") summary else "$summary Без подтверждения: $unknown.") +
            (if(step=="vpn")nativeProbeDescription() else "")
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
    require(state in quickRunStates)
    val reports = objects(getJSONArray("report")).map {
        val step = it.getString("step")
        val outcome = it.getString("state")
        require(step in quickStepNames && outcome in setOf("succeeded", "needs_review"))
        QuickReport(step, outcome, if (outcome == "succeeded") {
            it.getJSONObject("data").summary(step)
        } else "Не удалось получить подтверждённые данные. Изменения не выполнялись.")
    }
    require(reports.size <= quickStepNames.size && reports.distinctBy { it.step }.size == reports.size)
    return QuickRunResult(expectedId, state, getBoolean("replayed"), reports,optJSONObject("analysis")?.quickAnalysis(),
        optString("analysis_status","not_requested").also{require(it in setOf("not_requested","not_needed","unavailable","requested","unconfirmed"))})
}

private val quickRunStates=setOf("succeeded","needs_review","failed","queued","running","paused","cancelled")
private fun JSONObject.quickAnalysis()=QuickAnalysis(canonicalQuickId(getString("id")),getString("state"),getString("result")).also{
    require(it.state in quickRunStates && it.result.length<=MAX_CHAT_ANSWER_CHARS)
}

internal fun JSONObject.quickHistory(expectedInstance: String): List<QuickRunHistory> {
    require(canonicalQuickId(getString("instance_id")) == expectedInstance)
    val runs = objects(getJSONArray("runs")).map {
        val state = it.getString("state")
        require(state in quickRunStates)
        QuickRunHistory(canonicalQuickId(it.getString("id")), canonicalQuickId(it.getString("action_id")), state,it.optJSONObject("analysis")?.quickAnalysis())
    }
    require(runs.size <= 40 && runs.distinctBy { it.id }.size == runs.size)
    return runs
}
