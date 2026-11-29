package pro.veor.phantomcontrol

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow

@Composable
internal fun QuickActionsSection(state: ControlState, wide: Boolean) {
    val catalog=state.quickCatalog
    val enabled=state.connected && !state.stale && !state.busy &&
        !state.storageDamaged && !state.cacheLocked
    var creating by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var title by rememberSaveable { mutableStateOf("") }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var saveAttempted by rememberSaveable { mutableStateOf(false) }
    var seenConfirmedSaves by remember { mutableIntStateOf(state.quickSavesConfirmed) }
    LaunchedEffect(state.quickSavesConfirmed) {
        if (state.quickSavesConfirmed != seenConfirmedSaves) {
            seenConfirmedSaves=state.quickSavesConfirmed
            creating=false;title="";selected=arrayListOf();saveAttempted=false
        }
    }

    ControlColumns(wide, start = {
        ControlCard("Ваши проверки", "Соберите несколько проверок и запускайте их одним нажатием.") {
            if (!state.connected || state.stale) Text("Подключите CONTROL, чтобы запустить проверку.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Button(onClick={creating=true;saveAttempted=false},
                    enabled=enabled && catalog!=null && catalog.actions.size<12 &&
                        catalog.available.isNotEmpty()) { Text("Создать") }
                TextButton(onClick=state::loadQuickActions, enabled=enabled) { Text("Обновить список") }
            }
            if (catalog==null) Text(if(state.busy) "Загрузка…" else "Действия пока не загружены.")
            else if (catalog.actions.isEmpty()) Text("Сохранённых действий пока нет.")
        }
        catalog?.actions.orEmpty().forEach { action ->
            ControlCard(action.title) {
                Text(action.steps.joinToString(" · ") { quickStepNames.getValue(it) },
                    style=MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Button(onClick={state.runQuickAction(action.id)},enabled=enabled) { Text("Выполнить") }
                    TextButton(onClick={deleteId=action.id},enabled=enabled) { Text("Удалить") }
                }
            }
        }
    }, end = {
        state.quickResult?.let { result ->
            ControlCard(if(result.state=="succeeded") "Результат проверки" else "Требуется проверка") {
                if(result.replayed) Text("Показан сохранённый результат.", style=MaterialTheme.typography.bodySmall)
                result.reports.forEach { report ->
                    Surface(shape=MaterialTheme.shapes.medium,
                        color=MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Column(Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement=Arrangement.spacedBy(5.dp)) {
                            Text(quickStepNames.getValue(report.step),style=MaterialTheme.typography.titleSmall)
                            Text(report.description)
                        }
                    }
                }
            }
        }
        if (state.quickHistory.isNotEmpty()) ControlCard("Последние запуски") {
            state.quickHistory.take(5).forEach { run ->
                val label=catalog?.actions?.firstOrNull{it.id==run.actionId}?.title ?: "Удалённое действие"
                Text(label+" — "+when(run.state){
                    "succeeded"->"завершено"
                    "needs_review"->"требуется проверка"
                    else->"ошибка"
                },style=MaterialTheme.typography.bodyMedium)
            }
        }
    })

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
                                    selected=ArrayList(if(checked && selected.size<4) selected+step else selected-step)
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


/** Home shortcuts execute saved, server-advertised read-only actions, not navigation placeholders. */
@Composable
internal fun HomeQuickActions(state: ControlState, showActions: () -> Unit) {
    val catalog = state.quickCatalog
    val enabled = state.connected && !state.stale && !state.busy &&
        !state.storageDamaged && !state.cacheLocked
    ControlCard("Мои действия", "Готовые проверки без расходования квот ИИ") {
        val actions = catalog?.actions.orEmpty()
        if (actions.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                actions.chunked((actions.size + 1) / 2).forEach { entries ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        entries.forEach { action ->
                            OutlinedButton(
                                onClick = {
                                    state.runQuickAction(action.id)
                                    showActions()
                                },
                                enabled = enabled,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.widthIn(min = 132.dp, max = 224.dp)
                            ) {
                                Text(action.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        } else {
            Text(if (catalog == null) "Список действий недоступен." else "Создайте свои проверки.")
        }
        TextButton(onClick = showActions) { Text("Настроить действия") }
    }
}
