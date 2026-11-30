package pro.veor.phantomcontrol

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp

private val repositoryPath = Regex("[a-zA-Z0-9-]{1,39}/[a-zA-Z0-9_.-]{1,100}")

@Composable
internal fun ProjectsScreen(state: ControlState, wide: Boolean) {
    val canRequest = state.connected && !state.stale && !state.busy
    val selected = state.selectedProject
    var editing by rememberSaveable(selected?.id) { mutableStateOf(false) }
    ControlColumns(wide, start = {
        ControlCard("Репозитории") {
            if (state.projects.isEmpty()) {
                Text(if (!state.connected || state.stale) "Для загрузки подключите CONTROL."
                     else if (state.busy) "Загрузка проектов…" else "Проекты пока не загружены.")
                Button(onClick = state::loadProjects, enabled = canRequest) { Text("Загрузить проекты") }
            }
            state.projects.forEach { project ->
                if (project.id == selected?.id) {
                    FilledTonalButton(onClick = { state.openProject(project) }, enabled = canRequest,
                        modifier = Modifier.fillMaxWidth()) { Text(project.name) }
                } else {
                    OutlinedButton(onClick = { state.openProject(project) }, enabled = canRequest,
                        modifier = Modifier.fillMaxWidth()) { Text(project.name) }
                }
            }
        }
        if (selected != null) RepositoryLinks(selected)
    }, end = {
        if (selected != null) {
            if (state.snapshot?.features?.contains("project_development_v1") == true)
                DevelopmentSection(state, selected, canRequest)
            DecisionHistory(state, canRequest) { editing = true }
        }
    })
    if (editing && selected != null) DecisionEditor(state, selected, canRequest) { editing = false }
}

@Composable
private fun RepositoryLinks(project: Project) {
    val browser = LocalUriHandler.current
    var linkFailed by rememberSaveable(project.id) { mutableStateOf(false) }
    val targets = listOf("Открыть репозиторий" to "", "Задачи GitHub" to "/issues",
        "Изменения" to "/pulls", "Сборки" to "/actions", "Релизы" to "/releases")
    ControlCard(project.name, project.repository) {
        if (repositoryPath.matches(project.repository)) {
            targets.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { (label, path) ->
                        TextButton(modifier = Modifier.weight(1f), onClick = {
                            linkFailed = runCatching {
                                browser.openUri("https://github.com/" + project.repository + path)
                            }.isFailure
                        }) { Text(label) }
                    }
                }
            }
        }
        if (linkFailed) Text("Не удалось открыть GitHub.", color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun DecisionHistory(state: ControlState, canRequest: Boolean, onCreate: () -> Unit) {
    val page = state.projectPage
    ControlCard("История решений") {
        FilledTonalButton(onClick = onCreate, enabled = canRequest) { Text("Новое решение") }
        if(page==null)Text("История ещё не загружена.")
        else if (page.decisions.isEmpty()) Text("Записей пока нет.")
        page?.decisions.orEmpty().forEach { decision ->
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(decision.title, style = MaterialTheme.typography.titleMedium)
                    Text(decision.detail)
                    decision.revision?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Text(formatQuotaTime(decision.createdAt), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { state.loadProjectPage(null) }, enabled = canRequest) { Text("Последние записи") }
            page?.nextBefore?.let { cursor ->
                TextButton(onClick = { state.loadProjectPage(cursor) }, enabled = canRequest) { Text("Более ранние") }
            }
        }
    }
}

@Composable
private fun DecisionEditor(state: ControlState, project: Project, canRequest: Boolean, onClose: () -> Unit) {
    var title by rememberSaveable(project.id) { mutableStateOf("") }
    var detail by rememberSaveable(project.id) { mutableStateOf("") }
    var revision by rememberSaveable(project.id) { mutableStateOf("") }
    var attempted by rememberSaveable(project.id) { mutableStateOf(false) }
    val initialSaves = rememberSaveable(project.id) { state.projectDecisionSaved }
    LaunchedEffect(state.projectDecisionSaved) {
        if (state.projectDecisionSaved > initialSaves) onClose()
    }
    AlertDialog(
        onDismissRequest = { if (!state.busy) onClose() },
        title = { Text("Новое решение") },
        text = {
            Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { if (it.length <= 160) title = it }, Modifier.fillMaxWidth(),
                    singleLine = true, label = { Text("Решение") }, enabled = canRequest)
                OutlinedTextField(detail, { if (it.length <= 4000) detail = it }, Modifier.fillMaxWidth(),
                    maxLines = 4, label = { Text("Обоснование") }, enabled = canRequest)
                OutlinedTextField(revision, { if (it.length <= 40) revision = it }, Modifier.fillMaxWidth(),
                    singleLine = true, label = { Text("SHA коммита (необязательно)") }, enabled = canRequest)
                if (attempted) state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(onClick = {
                attempted = true
                state.writeProjectDecision(DecisionDraft(project.id, title.trim(), detail.trim(), revision.ifBlank { null }))
            }, enabled = canRequest && title.isNotBlank() && detail.isNotBlank() &&
                (revision.isEmpty() || revisionPattern.matches(revision))) { Text("Записать решение") }
        },
        dismissButton = { TextButton(onClick = onClose, enabled = !state.busy) { Text("Отмена") } },
    )
}


@Composable
internal fun DevelopmentSection(state: ControlState, project: Project, canRequest: Boolean) {
    val registered = state.developmentCatalog?.projects?.firstOrNull { it.id == project.id }
    val profiles = state.snapshot?.capabilities.orEmpty()
        .filter { it.kind == "chat" }.flatMap { it.models }
        .filter { it.startsWith("codex:") }.distinct()
    val saved=state.composerInput.development[project.id] ?: DevelopmentDraft()
    var request by rememberSaveable(project.id) { mutableStateOf(saved.text) }
    val limits=state.developmentCatalog?.limits ?: DevelopmentLimits()
    LaunchedEffect(saved.text) { if(request!=saved.text) request=saved.text }
    var selectedPaths by rememberSaveable(project.id) {
        mutableStateOf<List<String>>(saved.paths)
    }
    var fileSearch by rememberSaveable(project.id) { mutableStateOf("") }
    var advanced by rememberSaveable(project.id) { mutableStateOf(false) }
    var profile by rememberSaveable(project.id) { mutableStateOf(saved.profile.orEmpty()) }
    LaunchedEffect(registered?.base,registered?.paths,limits.sourcePaths,state.busy) {
        if(registered==null || state.busy)return@LaunchedEffect
        val chosen=saved.copy(text=request,profile=profile.takeIf{it.isNotBlank()})
            .withRegisteredPaths(registered.paths,limits.sourcePaths)
        selectedPaths=chosen.paths
        if(chosen!=saved)state.editDevelopmentDraft(project.id,chosen)
    }
    LaunchedEffect(profiles) {
        if (profile.isBlank()) profile=profiles.firstOrNull().orEmpty()
    }
    val browser=LocalUriHandler.current
    ControlCard("Самостоятельная разработка", "Поручение выполняется сервером независимо от открытого приложения") {
        TextButton(onClick = state::refreshDevelopment, enabled = canRequest) {
            Text("Обновить ход разработки")
        }
        if (state.developmentCatalog == null) {
            Text("Каталог исполнителей ещё не получен. Обновите ход разработки.")
        } else if (registered == null) {
            Text("Для этого проекта исполнитель пока не зарегистрирован.")
        } else if (registered.base == null) {
            Text("Исполнитель зарегистрирован, но актуальная база проекта недоступна.")
        } else {
            OutlinedTextField(request, { if (developmentInputFits(it)) { request = it; state.editDevelopmentDraft(project.id,DevelopmentDraft(it,profile,selectedPaths,scopeChosen=true)) } }, Modifier.fillMaxWidth(),
                label = { Text("Что необходимо разработать или исправить") }, minLines = 3, maxLines = 5,
                isError = !developmentInputFits(request,limits.requestChars),
                supportingText = if(!developmentInputFits(request,limits.requestChars)) ({
                    Text("Этот сервер принимает до "+limits.requestChars+" символов и 32 КиБ. Полный черновик сохранён.")
                }) else null)
            ChatTextFile(canRequest,request) { imported ->
                request=imported
                state.editDevelopmentDraft(project.id,DevelopmentDraft(imported,profile,selectedPaths,scopeChosen=true))
            }
            ProfilePicker(profiles,profile,canRequest && profiles.isNotEmpty()) { choice ->
                profile=choice
                state.editDevelopmentDraft(project.id,DevelopmentDraft(request,choice,selectedPaths,scopeChosen=true))
            }
            TextButton(onClick = { advanced = !advanced }, enabled = canRequest) {
                Text(if (advanced) "Скрыть файлы" else "Область изменений")
            }
            if (advanced) {
                Text("Разрешённые файлы · выбрано ${selectedPaths.size} из ${limits.sourcePaths}",
                    style=MaterialTheme.typography.labelMedium)
                if(registered.totalPaths>registered.paths.size)Text(
                    "Сервер показал ${registered.paths.size} из ${registered.totalPaths} файлов. Нужен расширенный каталог.",
                    style=MaterialTheme.typography.bodySmall)
                OutlinedTextField(fileSearch,{fileSearch=it},Modifier.fillMaxWidth(),
                    label={Text("Найти файл по пути")},singleLine=true,enabled=canRequest)
                val matches=registered.paths.filter{it.contains(fileSearch.trim(),ignoreCase=true)}
                if(matches.isEmpty())Text("Файлы не найдены.")
                matches.forEach { path ->
                    val selected = path in selectedPaths
                    FilterChip(selected = selected,
                        onClick = {
                            selectedPaths = if (selected) selectedPaths - path
                                else if (selectedPaths.size < limits.sourcePaths) selectedPaths + path else selectedPaths
                            state.editDevelopmentDraft(project.id,DevelopmentDraft(request,profile,selectedPaths,scopeChosen=true))
                        }, label = { Text(path) }, enabled = canRequest && (selected || selectedPaths.size<limits.sourcePaths))
                }
            }
            if (state.developmentNeedsReview) {
                Text("Предыдущее поручение отклонено сервером. Новый вызов Codex остановлен до проверки.",
                    color = MaterialTheme.colorScheme.error)
            } else if (state.hasPendingDevelopment(project.id)) {
                Text("Отправка предыдущего поручения не подтверждена. Исходный ID сохранён.")
                OutlinedButton(onClick = state::retryPendingDevelopment, enabled = canRequest) {
                    Text("Повторить безопасно с тем же ID")
                }
            }
            Button(onClick = { state.submitDevelopment(project.id, profile, request, selectedPaths) },
                enabled = canRequest && !state.developmentNeedsReview &&
                    !state.hasPendingDevelopment(project.id) && profile in profiles && request.isNotBlank() && developmentInputFits(request,limits.requestChars) &&
                    selectedPaths.isNotEmpty() && selectedPaths.size <= limits.sourcePaths) {
                Text("Поручить разработку")
            }
            state.developmentReceipt?.let { receipt ->
                if (state.developmentJobs.any { it.id == receipt.id }) {
                    Text("Поручение зарегистрировано: " + developmentLabel(receipt.state),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (!state.developmentJobsFresh || state.stale)
            Text("Состояния разработки ещё не подтверждены.", style=MaterialTheme.typography.bodySmall)
        state.developmentJobs.take(6).forEach { job ->
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.fillMaxWidth().padding(10.dp)) {
                    Text(job.progressLabel(), style=MaterialTheme.typography.titleSmall)
                    if(state.snapshot?.features?.contains("development_cancel_v1")==true && job.canCancel()) {
                        TextButton(onClick={state.cancelDevelopment(job)},enabled=canRequest && state.developmentJobsFresh) {
                            Text("Отменить поручение Codex")
                        }
                    }
                    if(state.snapshot?.features?.contains("development_ci_repair_v1")==true && job.canStopCiRepair()) {
                        TextButton(onClick={state.cancelDevelopment(job)},enabled=canRequest && state.developmentJobsFresh) {
                            Text("Остановить автодоработку")
                        }
                    }
                    if(job.state=="prepared" && job.cancelRequested)
                        Text("Автодоработка остановлена; существующий PR сохранён.",style=MaterialTheme.typography.bodySmall)
                    job.commit?.let { Text("Git: " + it.take(12), style=MaterialTheme.typography.bodySmall) }
                    job.pullRequestUrl?.let { url ->
                        TextButton(onClick = { browser.openUri(url) }, enabled = canRequest) {
                            Text("Открыть черновой PR")
                        }
                    }
                    Text(job.id.take(8), color=MaterialTheme.colorScheme.onSurfaceVariant,
                        style=MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

