package pro.veor.phantomcontrol

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun QuickActionsSection(state: ControlState) {
    val catalog=state.quickCatalog
    val enabled=state.connected && !state.stale && !state.busy &&
        !state.storageDamaged && !state.cacheLocked
    var creating by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var title by remember { mutableStateOf("") }
    var deleteId by remember { mutableStateOf<String?>(null) }
    var saveAttempted by remember { mutableStateOf(false) }
    var seenConfirmedSaves by remember { mutableIntStateOf(state.quickSavesConfirmed) }
    LaunchedEffect(state.quickSavesConfirmed) {
        if (state.quickSavesConfirmed != seenConfirmedSaves) {
            seenConfirmedSaves=state.quickSavesConfirmed
            creating=false;title="";selected=emptySet();saveAttempted=false
        }
    }

    Text("Составьте проверку из готовых действий. Никаких изменений на серверах, оплаты или ремонта этот раздел не выполняет.",
        style=MaterialTheme.typography.bodyMedium)
    if (!state.connected || state.stale) {
        Text("Для запуска требуется актуальное защищённое подключение.",
            color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Button(onClick=state::loadQuickActions, enabled=enabled) { Text("Обновить список") }
        OutlinedButton(onClick={creating=true;saveAttempted=false},enabled=enabled && catalog!=null &&
            catalog.actions.size<12 && catalog.available.isNotEmpty()) { Text("Создать") }
    }
    if (catalog==null) {
        Text(if(state.busy) "Получение списка…" else "Действия пока не загружены.")
    } else {
        if(catalog.actions.isEmpty())Text("Пока нет сохранённых действий. Нажмите «Создать».")
        catalog.actions.forEach { action ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(action.title,style=MaterialTheme.typography.titleMedium,
                        maxLines=2,overflow=TextOverflow.Ellipsis)
                    Text(action.steps.joinToString(" · ") { quickStepNames[it] ?: it },
                        style=MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                        Button(onClick={state.runQuickAction(action.id)},enabled=enabled) {
                            Text("Выполнить")
                        }
                        TextButton(onClick={deleteId=action.id},enabled=enabled) {
                            Text("Удалить")
                        }
                    }
                }
            }
        }
        state.quickResult?.let { result ->
            HorizontalDivider()
            Text(if(result.state=="succeeded") "Результат проверки" else "Требуется проверка",
                style=MaterialTheme.typography.titleLarge)
            if(result.replayed)Text("Показан сохранённый результат запроса, повторного запуска не было.",
                style=MaterialTheme.typography.bodySmall)
            result.reports.forEach { report ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        Text(quickStepNames[report.step]?:report.step,
                            style=MaterialTheme.typography.titleMedium)
                        Text(report.description)
                    }
                }
            }
        }
        if(state.quickHistory.isNotEmpty()) {
            Text("Последние запуски",style=MaterialTheme.typography.titleMedium)
            state.quickHistory.take(5).forEach { run ->
                val label=catalog.actions.firstOrNull{it.id==run.actionId}?.title ?: "Удалённое действие"
                Text(label+" — "+when(run.state){
                    "succeeded"->"завершено"
                    "needs_review"->"требуется проверка"
                    else->"ошибка"
                },style=MaterialTheme.typography.bodySmall)
            }
        }
    }

    if(creating && catalog!=null) {
        AlertDialog(
            onDismissRequest={creating=false},
            title={Text("Новое быстрое действие")},
            text={
                Column(Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title,{if(it.length<=80)title=it},
                        label={Text("Название")},singleLine=true)
                    catalog.available.forEach { step ->
                        Row(
                            Modifier.fillMaxWidth().toggleable(
                                value=step in selected,
                                onValueChange={checked ->
                                    selected=if(checked && selected.size<4) selected+step else selected-step
                                }),
                            verticalAlignment=Alignment.CenterVertically
                        ) {
                            Checkbox(checked=step in selected, onCheckedChange=null)
                            Text(quickStepNames[step]?:step)
                        }
                    }
                    Text("Только чтение. Максимум четыре проверки.",
                        style=MaterialTheme.typography.bodySmall)
                    if (saveAttempted && !state.busy && state.error!=null)
                        Text("Сохранение не подтверждено. Повторите попытку без создания дубликата.",
                            color=MaterialTheme.colorScheme.error)
                }
            },
            confirmButton={
                TextButton(onClick={
                    saveAttempted=true
                    state.saveQuickAction(title, catalog.available.filter{it in selected})
                },enabled=enabled && title.isNotBlank() && selected.isNotEmpty()) {
                    Text("Сохранить")
                }
            },
            dismissButton={TextButton(onClick={creating=false}){Text("Отмена")}}
        )
    }

    deleteId?.let { id ->
        AlertDialog(onDismissRequest={deleteId=null},
            title={Text("Удалить действие?")},
            text={Text("История уже выполненных проверок сохранится на сервере.")},
            confirmButton={TextButton(onClick={state.deleteQuickAction(id);deleteId=null},
                enabled=enabled){Text("Удалить")}},
            dismissButton={TextButton(onClick={deleteId=null}){Text("Отмена")}})
    }
}
