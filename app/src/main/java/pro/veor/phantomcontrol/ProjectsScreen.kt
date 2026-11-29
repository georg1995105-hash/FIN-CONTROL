package pro.veor.phantomcontrol

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun ProjectsScreen(state: ControlState) {
    val canRequest = state.connected && !state.stale && !state.busy
    if (state.projects.isEmpty()) {
        TextButton(onClick = state::loadProjects, enabled = canRequest) { Text("Загрузить проекты") }
    }
    state.projects.forEach { project ->
        TextButton(onClick = { state.openProject(project) }, enabled = canRequest) { Text(project.name) }
    }
    val project = state.selectedProject ?: return
    Text(project.repository, style = MaterialTheme.typography.labelLarge)
    Text("История решений", style = MaterialTheme.typography.titleLarge)
    val page = state.projectPage
    if (page?.decisions?.isEmpty() == true) Text("Записей пока нет.")
    page?.decisions.orEmpty().forEach { decision ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(decision.title, style = MaterialTheme.typography.titleMedium)
                Text(decision.detail)
                decision.revision?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                val time = java.time.Instant.ofEpochSecond(decision.createdAt)
                    .atZone(java.time.ZoneId.systemDefault())
                    .format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))
                Text(time, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    Row {
        TextButton(onClick = { state.loadProjectPage(null) }, enabled = canRequest) { Text("Последние записи") }
        page?.nextBefore?.let { cursor ->
            TextButton(onClick = { state.loadProjectPage(cursor) }, enabled = canRequest) { Text("Более ранние") }
        }
    }
    var title by remember(project.id, state.projectDecisionSaved) { mutableStateOf("") }
    var detail by remember(project.id, state.projectDecisionSaved) { mutableStateOf("") }
    var revision by remember(project.id, state.projectDecisionSaved) { mutableStateOf("") }
    OutlinedTextField(title, { if (it.length <= 160) title = it }, Modifier.fillMaxWidth(),
        singleLine = true, label = { Text("Решение") }, enabled = canRequest)
    OutlinedTextField(detail, { if (it.length <= 4000) detail = it }, Modifier.fillMaxWidth(),
        label = { Text("Обоснование") }, enabled = canRequest)
    OutlinedTextField(revision, { if (it.length <= 40) revision = it }, Modifier.fillMaxWidth(),
        singleLine = true, label = { Text("SHA коммита (необязательно)") }, enabled = canRequest)
    Button(onClick = {
        state.writeProjectDecision(DecisionDraft(project.id, title.trim(), detail.trim(), revision.ifBlank { null }))
    }, enabled = canRequest && title.isNotBlank() && detail.isNotBlank() &&
        (revision.isEmpty() || revisionPattern.matches(revision))) {
        Text("Записать решение")
    }
}
