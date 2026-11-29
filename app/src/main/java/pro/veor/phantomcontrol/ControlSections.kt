package pro.veor.phantomcontrol

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp

@Composable internal fun CodexScreen(state: ControlState, wide: Boolean) {
    val canRequest = state.connected && !state.stale && !state.busy
    LaunchedEffect(state.selectedProject?.id,state.composerInput.codexHandoff,state.busy) {
        state.selectedProject?.let{state.acceptDevelopmentHandoff(it.id)}
    }
    ControlCard("Проект", "Самостоятельная разработка на CONTROL") {
        if (state.projects.isEmpty()) Text("Зарегистрированные проекты ещё не получены.")
        state.projects.forEach { project ->
            FilterChip(state.selectedProject?.id == project.id, { state.openProject(project) },
                { Text(project.name) }, enabled = canRequest)
        }
        if (state.projects.isEmpty()) TextButton(onClick=state::loadProjects, enabled=canRequest) {
            Text("Загрузить проекты")
        }
    }
    state.selectedProject?.let { project ->
        DevelopmentSection(state, project, canRequest)
    }
    if (state.selectedProject == null && state.developmentJobs.isNotEmpty()) {
        ControlCard("Активные поручения") {
            state.developmentJobs.forEach { job ->
                Text(job.progressLabel(), style=MaterialTheme.typography.titleSmall)
                Text(job.id.take(8), style=MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable internal fun TaskArchiveScreen(state: ControlState) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("all") }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        listOf("all" to "Все", "active" to "В работе", "results" to "Результаты").forEach { (id,label) ->
            FilterChip(filter==id, { filter=id }, { Text(label) })
        }
    }
    OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),label={Text("Поиск поручений")},singleLine=true)
    state.snapshot?.work?.let { work ->
        if(state.stale) Text("Сохранённые состояния · актуальность не подтверждена")
        work.tasks.filter { it.title.contains(query,ignoreCase=true) &&
            (filter=="all" || it.active==(filter=="active")) }.forEach { item ->
            key(item.key) { WorkResultCard(state,item) }
        }
        if(work.hasMore) Text("Показана ограниченная страница. Более ранние результаты доступны в серверной истории.")
        TextButton(onClick={state.openHistory("diagnose")},enabled=!state.busy) { Text("Более ранние результаты") }
        return
    }
    if (state.stale || !state.developmentJobsFresh)
        Text("Последние известные состояния. Полнота и актуальность не подтверждены.")
    val active = setOf("queued","running","paused","waiting_connection","sent_waiting")
    val tasks = state.snapshot?.tasks.orEmpty().filter { it.kind!="chat" &&
        it.title.contains(query,ignoreCase=true) && (filter=="all" || (it.state in active)==(filter=="active")) }
    tasks.forEach { task -> key(task.id) { TaskResultCard(task,state,false) {} } }
    state.developmentJobs.filter { (query.isBlank() || it.id.contains(query,ignoreCase=true)) &&
        (filter=="all" || it.needsProgressPolling()==(filter=="active")) }.forEach { job ->
        key(job.id) { ControlCard("Разработка · "+job.id.take(8)) {
            Text(job.progressLabel())
            job.commit?.let { Text("Git · "+it.take(12),style=MaterialTheme.typography.bodySmall) }
        } }
    }
    TextButton(onClick={state.openHistory("diagnose")},enabled=!state.busy) { Text("Более ранние результаты") }
}

@Composable internal fun WorkQueueCard(state: ControlState, work:WorkSnapshot, active:Boolean) {
    val tasks=work.tasks.filter{it.active==active}
    var order by remember(work.instance) { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(tasks.map{it.key}) { order=order+tasks.map{it.key}.filter{it !in order} }
    ControlCard(if(active) "Активные поручения" else "Последние результаты") {
        if(state.stale) Text("Последние известные состояния · нет актуальной связи")
        if(work.restorePending) Text("Журнал восстановлен. Работа остановлена до независимой сверки.")
        if(tasks.isEmpty()) Text(if(state.stale) "Наличие поручений не подтверждено." else
            if(active) "Сейчас нет выполняемых поручений." else "Результатов пока нет.")
        tasks.sortedBy{order.indexOf(it.key).takeIf{index->index>=0} ?: Int.MAX_VALUE}.take(5).forEach { task ->
            key(task.key) { WorkResultCard(state,task) }
        }
    }
}

@Composable private fun WorkResultCard(state:ControlState,task:WorkTask) {
    val browser=androidx.compose.ui.platform.LocalUriHandler.current
    var expanded by rememberSaveable(task.key) { mutableStateOf(false) }
    var linkFailed by rememberSaveable(task.key) { mutableStateOf(false) }
    Surface(shape=MaterialTheme.shapes.large,color=MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Text(task.title,style=MaterialTheme.typography.titleSmall,maxLines=if(expanded) 12 else 2)
            Text(if(task.kind=="development" && task.state=="prepared" && task.phase=="running")
                "GitHub Actions: проверка выполняется" else task.phaseLabel(),style=MaterialTheme.typography.bodyMedium)
            task.updatedAt?.let{Text(formatQuotaTime(it.toLong()),style=MaterialTheme.typography.labelSmall)}
            TextButton(onClick={expanded=!expanded}) { Text(if(expanded) "Свернуть" else "Результат и доказательства") }
            if(expanded) {
                task.profile?.let{Text(it,style=MaterialTheme.typography.bodySmall)}
                Text(if(task.origin=="autopilot") "Источник: автопилот" else "Источник: поручение владельца",
                    style=MaterialTheme.typography.bodySmall)
                state.snapshot?.tasks?.firstOrNull{it.id==task.id && it.kind==task.kind}?.let { original ->
                    if(original.result.isNotBlank()) Text(original.result)
                    if(state.canOpenEvents(original)) TextButton(onClick={state.openEvents(original)}) {Text("Этапы")}
                }
                task.evidence.forEach { evidence ->
                    evidence.sha?.let{Text("Git-кандидат · "+it.take(12),style=MaterialTheme.typography.bodySmall)}
                    evidence.url?.let{url -> TextButton(onClick={linkFailed=runCatching{browser.openUri(url)}.isFailure}) {
                        Text("Открыть черновой PR")
                    } }
                }
                Text("Расход модели по поручению не предоставлен провайдером.",style=MaterialTheme.typography.bodySmall)
                if(linkFailed) Text("Не удалось открыть GitHub.",color=MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable internal fun AutopilotScreen(state: ControlState) {
    val status = state.snapshot?.autopilot
    ControlCard("Автопилот") {
        Text(when {
            state.stale || status == null -> "Состояние не подтверждено"
            status == "disabled" -> "Выключен на CONTROL"
            else -> "Состояние CONTROL: $status"
        },style=MaterialTheme.typography.titleMedium)
        Text("Существующий MONITOR работает независимо от автопилота.")
        Text("Сервер не объявил возможность управления автоматическим ремонтом.",
            style=MaterialTheme.typography.bodyMedium)
    }
    ControlCard("Полномочия") {
        Text("Изменения разрешаются серверной политикой. Включение интерфейса не предоставляет прав.")
        Text("Управляемый ремонт требует проверенных независимых наблюдений, резервной копии, отката и приёмки.")
    }
}

@Composable internal fun DialogHistoryScreen(state: ControlState, onSelected: () -> Unit = {}) {
    if(state.snapshot?.features?.contains("conversation_index_v1")==true) {
        IndexedDialogHistory(state,onSelected)
        return
    }
    var query by rememberSaveable { mutableStateOf("") }
    Button(onClick={state.selectConversation(null);onSelected()},enabled=!state.busy,modifier=Modifier.fillMaxWidth()) {
        Text("Новый диалог")
    }
    OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),label={Text("Поиск по диалогам")},singleLine=true)
    val tasks=state.snapshot?.tasks.orEmpty().filter { it.kind=="chat" && it.title.contains(query,ignoreCase=true) }
    if(state.stale) Text("Сохранённая история · нет свежего подтверждения CONTROL")
    tasks.forEach { task -> key(task.id) {
        ControlCard(task.title) {
            task.model?.let { Text(it,style=MaterialTheme.typography.bodySmall) }
            TextButton(onClick={state.selectConversation(task);onSelected()},
                enabled=!state.busy && task.state=="succeeded") { Text("Открыть диалог") }
        }
    } }
    TextButton(onClick={state.openHistory("chat")},enabled=!state.busy) { Text("Более ранние диалоги") }
}

@Composable private fun IndexedDialogHistory(state:ControlState,onSelected:()->Unit) {
    var query by rememberSaveable { mutableStateOf(state.dialogPage?.query.orEmpty()) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var rename by remember { mutableStateOf<DialogSummary?>(null) }
    var archive by remember { mutableStateOf<DialogSummary?>(null) }
    var title by rememberSaveable { mutableStateOf("") }
    var requested by rememberSaveable(state.snapshot?.instanceId) { mutableStateOf(false) }
    val canRead=state.connected && !state.stale && !state.busy
    LaunchedEffect(canRead) {
        if(canRead && !requested) { requested=true;state.loadDialogs(query) }
    }
    Button(onClick={state.selectConversation(null);onSelected()},enabled=!state.busy,
        modifier=Modifier.fillMaxWidth()) { Text("Новый диалог") }
    OutlinedTextField(query,{if(it.length<=160)query=it},Modifier.fillMaxWidth(),
        label={Text("Поиск по диалогам")},singleLine=true)
    TextButton(onClick={expanded=null;state.loadDialogs(query)},enabled=canRead) { Text("Найти диалоги") }
    if(state.stale)Text("Сохранённая история · нет свежего подтверждения CONTROL")
    val page=state.dialogPage
    if(page!=null && page.query!=query)Text("Показаны результаты предыдущего поиска")
    if(page?.dialogs?.isEmpty()==true)Text("Диалогов по этому запросу нет")
    page?.dialogs?.forEach { dialog -> key(dialog.rootId) {
        ControlCard(dialog.title) {
            Text("Сообщений: ${dialog.messageCount} · ${statusLabel(dialog.state)}",
                style=MaterialTheme.typography.bodySmall)
            TextButton(onClick={
                if(expanded==dialog.rootId)expanded=null else {
                    expanded=dialog.rootId
                    if(canRead)state.loadDialogMessages(dialog.rootId)
                }
            },enabled=!state.busy) { Text(if(expanded==dialog.rootId)"Свернуть диалог" else "Сообщения диалога") }
            Row {
                TextButton(onClick={title=dialog.title;rename=dialog},enabled=canRead) { Text("Переименовать") }
                TextButton(onClick={archive=dialog},enabled=canRead) { Text("Удалить из списка") }
            }
            if(expanded==dialog.rootId) {
                val messages=state.dialogMessages.firstOrNull{it.rootId==dialog.rootId}
                if(messages==null)Text("Сообщения ещё не загружены")
                else {
                    if(messages.before!=null)TextButton(onClick={state.loadDialogMessages(dialog.rootId)},enabled=canRead) {
                        Text("Последние сообщения")
                    }
                    messages.tasks.reversed().forEach { task -> key(task.id) {
                        TaskResultCard(task,state,true) { selected -> state.selectConversation(selected);onSelected() }
                    } }
                    if(messages.hasMore)TextButton(onClick={state.loadDialogMessages(dialog.rootId,messages.nextBefore)},
                        enabled=canRead) { Text("Предыдущие сообщения") }
                }
            }
        }
    } }
    if(page?.before!=null)TextButton(onClick={expanded=null;state.loadDialogs(page.query)},enabled=canRead) {
        Text("К началу списка")
    }
    if(page?.hasMore==true)TextButton(onClick={expanded=null;state.loadDialogs(page.query,page.nextBefore)},enabled=canRead) {
        Text("Ещё диалоги")
    }
    rename?.let { dialog -> AlertDialog(onDismissRequest={rename=null},title={Text("Название диалога")},
        text={OutlinedTextField(title,{if(it.length<=160)title=it},label={Text("Новое название")},singleLine=true)},
        confirmButton={TextButton(onClick={state.changeDialog(dialog,"rename",title);rename=null},
            enabled=canRead && title.isNotBlank() && title.all{!it.isISOControl()}) { Text("Сохранить название") }},
        dismissButton={TextButton(onClick={rename=null}) { Text("Отмена") }}) }
    archive?.let { dialog -> AlertDialog(onDismissRequest={archive=null},title={Text("Удалить из списка?")},
        text={Text("«${dialog.title}» исчезнет из списка диалогов. Сообщения и аудит поручений сохранятся.")},
        confirmButton={TextButton(onClick={state.changeDialog(dialog,"archive");archive=null},enabled=canRead) {Text("Удалить из списка")}},
        dismissButton={TextButton(onClick={archive=null}) {Text("Отмена")}}) }
}

@Composable internal fun ChatScreen(state: ControlState, modifier: Modifier,
    onHistory: () -> Unit, onCodex: () -> Unit, onDiagnosis: () -> Unit) {
    val snapshot=state.snapshot
    val profiles=snapshot?.capabilities?.firstOrNull{it.kind=="chat"}?.models.orEmpty()
    val model=state.composerInput.modelFor("chat",profiles)
    val editable=!state.busy && !state.storageDamaged && !state.cacheLocked
    var editor by rememberSaveable(stateSaver=TextFieldValue.Saver) { mutableStateOf(TextFieldValue(state.chatDraft)) }
    LaunchedEffect(state.chatDraft) {
        if(editor.text!=state.chatDraft) editor=TextFieldValue(state.chatDraft)
    }
    val known=(snapshot?.tasks.orEmpty()+state.historyPages.flatMap{it.tasks}+state.dialogMessages.flatMap{it.tasks}).distinctBy{it.id}.associateBy{it.id}
    var lastAttempt by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(state.pendingChat) { state.pendingChat?.let{lastAttempt=it} }
    val chain=remember(state.chatParent?.id,state.pendingChat,lastAttempt,known) {
        val result=mutableListOf<Task>()
        var next=state.pendingChat ?: lastAttempt?.takeIf{
            known[it]?.parentId==state.chatParent?.id && known[it]?.state in setOf("failed","cancelled","needs_review")
        } ?: state.chatParent?.id
        val visited=mutableSetOf<String>()
        while(next!=null && visited.add(next) && result.size<100) {
            val task=known[next] ?: break
            result.add(task); next=task.parentId
        }
        result.reversed()
    }
    Column(modifier.fillMaxSize().imePadding().padding(horizontal=16.dp),
        verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.SpaceBetween) {
            TextButton(onClick=onHistory) { Text("История") }
            TextButton(onClick={state.openHistory("chat")},enabled=editable) { Text("Вся история") }
            IconButton(onClick=state::refresh,enabled=!state.busy && !state.refreshing && state.connected) {
                Icon(Icons.Filled.Refresh,"Обновить")
            }
            TextButton(onClick={lastAttempt=null;state.selectConversation(null)},enabled=editable && state.pendingChat==null) { Text("Новый диалог") }
        }
        Text("Чат",style=MaterialTheme.typography.headlineMedium)
        Text(if(model?.startsWith("codex:")==true) "Codex · разговорный режим" else "Исполнитель: "+(model ?: "не получен"),
            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        if(state.stale) Text("Нет актуальных данных сервера",style=MaterialTheme.typography.labelMedium)
        state.error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
        Text(if(state.chatParent==null) "Без предыдущего контекста" else "Продолжение: "+state.chatParent!!.title,
            style=MaterialTheme.typography.labelMedium,maxLines=1)
        val deferred=snapshot?.features?.contains("codex_usage_v1")==true &&
            codexQuotaDeferred(model,snapshot.codexUsage,state.stale,System.currentTimeMillis()/1000)
        if(deferred) Text(if(!state.stale && snapshot?.codexUsage?.ordinaryUsageAllowed==false)
            "Квота Codex приостановлена" else "Квота Codex не подтверждена",style=MaterialTheme.typography.labelMedium)
        if(deferred) Text(if(profiles.any{!it.startsWith("codex:")})
            "Можно выбрать другого подключённого исполнителя." else "Другой исполнитель чата не подключён.",
            style=MaterialTheme.typography.bodySmall)
        if(model?.startsWith("gpt-")==true) Text("Отдельный API: возможна отдельная оплата.",
            style=MaterialTheme.typography.bodySmall)
        if(state.pendingChat!=null) Text(if(deferred) "Ожидает квоту Codex" else "Ответ готовится",
            style=MaterialTheme.typography.labelMedium)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            if(chain.isEmpty()) item("empty") { Text("Спросите или опишите задачу. История хранится на CONTROL.") }
            items(chain,key={it.id}) { task -> TaskResultCard(task,state,true) {state.selectConversation(it)} }
        }
        Surface(shape=MaterialTheme.shapes.large,color=MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                ProfilePicker(quotaAwareProfiles(profiles,deferred),model,editable) { state.chooseExecutor("chat",it) }
                OutlinedTextField(editor,{
                    if(it.text.length<=4000) { editor=it;state.editDraft(true,it.text,"chat",model) }
                },Modifier.fillMaxWidth(),label={Text("Сообщение")},minLines=1,maxLines=4,enabled=editable)
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.SpaceBetween) {
                    ChatTextFile(editable,state.chatDraft) { state.editDraft(true,it,"chat",model) }
                    Button(onClick={model?.let{state.submit("chat",it)}},enabled=editable && model!=null &&
                        state.chatDraft.isNotBlank() && state.pendingChat==null && state.canQueue("chat",model)) {
                        Text(if(state.stale || !state.connected) "Сохранить поручение" else if(deferred) "Сохранить в очередь" else "Отправить")
                    }
                }
                if(state.draftSaveFailed) Text("Черновик не сохранён",color=MaterialTheme.colorScheme.error)
                else if(state.chatDraft.isNotBlank()) Text(if(state.draftSaving || state.chatDraft!=state.savedDrafts.chat)
                    "Сохранение черновика…" else "Черновик сохранён",style=MaterialTheme.typography.labelSmall)
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            TextButton(onClick={
                val handoff=chatHandoffText(state.chatDraft,state.chatParent?.title,state.chatParent?.result,true)
                if(handoff.length<=4000) { state.handoffToDevelopment(handoff);onCodex() }
            },enabled=editable && chatHandoffText(state.chatDraft,state.chatParent?.title,state.chatParent?.result,true).length in 1..4000) {
                Text("Передать в Codex")
            }
            TextButton(onClick={state.chooseExecutor("diagnose","local-readonly");onDiagnosis()},enabled=editable &&
                snapshot?.capabilities?.any{it.kind=="diagnose" && "local-readonly" in it.models}==true) {
                Text("Диагностика без ИИ")
            }
            OfficialChatHandoff(state)
        }
    }
}
