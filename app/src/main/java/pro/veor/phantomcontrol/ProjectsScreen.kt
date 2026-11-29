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
        if (page?.decisions?.isEmpty() == true) Text("Записей пока нет.")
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
