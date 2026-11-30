package pro.veor.phantomcontrol

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.List
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QuickActionsSection(state: ControlState, wide: Boolean) {
    val catalog=state.quickCatalog
    val enabled=state.connected && !state.stale && !state.busy && !state.storageDamaged && !state.cacheLocked
    val draft=state.composerInput.quickEditor
    val advanced=(catalog?.version?:2)>=3
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var iconId by rememberSaveable { mutableStateOf<String?>(null) }
    var saveAttempted by rememberSaveable { mutableStateOf(false) }
    ControlColumns(wide,start={
        if(catalog?.builtins?.isNotEmpty()==true)ControlCard("Штатные действия","Проверенные источники · без вызова модели") {
            catalog.builtins.forEach { builtin ->
                OutlinedButton(onClick={state.runQuickAction(builtin.id)},enabled=enabled && state.canRunQuickAction(builtin.definition()),
                    modifier=Modifier.fillMaxWidth()) {Text(builtin.title)}
                if(!builtin.available)Text(if(builtin.key=="fix_all")
                    "Исполнение недоступно: безопасный ремонт ещё не принят. Изменения не выполняются."
                    else "Источник ещё не подключён к CONTROL.",style=MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick={state.editQuickDraft(QuickEditorDraft(open=true));saveAttempted=false},
                enabled=enabled && catalog.actions.size<catalog.maxActions) {Text("Добавить действие")}
        }
        ControlCard("Ваши проверки", "Соберите несколько проверок и запускайте их одним нажатием.") {
            if(!state.connected || state.stale)Text("Подключите CONTROL, чтобы запустить проверку.")
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Button(onClick={
                    state.editQuickDraft(if(draft.editingId==null)draft.copy(open=true) else QuickEditorDraft(open=true))
                    saveAttempted=false
                },enabled=enabled && catalog!=null && catalog.actions.size<catalog.maxActions && catalog.available.isNotEmpty()) {
                    Text("Создать")
                }
            TextButton(onClick=state::loadQuickActions,enabled=enabled) { Text("Обновить список") }
            }
            if(catalog==null)Text(if(state.busy)"Загрузка…" else "Действия пока не загружены.")
            else if(catalog.actions.isEmpty())Text("Сохранённых действий пока нет.")
        }
        val actions=orderedQuickDefinitions(catalog?.actions.orEmpty(),state.quickOrder)
        actions.forEachIndexed { index,action -> key(action.id) {
            ControlCard(action.title) {
                Text(action.steps.joinToString(" · "){quickStepNames.getValue(it)})
                action.settings?.let { settings ->
                    if(settings.description.isNotBlank())Text(settings.description)
                    Text(quickModes.getValue(settings.mode)+" · "+quickScopes.getValue(settings.scope),style=MaterialTheme.typography.bodySmall)
                    settings.profile?.let { Text(it,style=MaterialTheme.typography.bodySmall) }
                }
                if(action.steps.any{it !in catalog!!.available})Text("Часть операций сейчас недоступна.")
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                    Button(onClick={state.runQuickAction(action.id)},enabled=enabled && state.canRunQuickAction(action)) { Text("Выполнить") }
                    if(catalog?.canEdit==true && action.revision!=null)TextButton(onClick={
                        state.editQuickDraft(QuickEditorDraft(true,action.title,action.steps,action.settings?:QuickSettings(),action.id,action.revision))
                        saveAttempted=false
                    },enabled=enabled) {Text("Изменить")}
                    TextButton(onClick={deleteId=action.id},enabled=enabled){Text("Удалить")}
                }
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick={iconId=action.id},enabled=enabled) {
                        Icon(shortcutIcon(state.quickIcons[action.id]),null,Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp));Text("Значок")
                    }
                    if(index>0)TextButton(onClick={state.moveQuickActionUp(action.id)},enabled=enabled){Text("Выше на главной")}
                }
            }
        } }
    },end={
        state.quickResult?.let { QuickResultCard(it) }
        if(state.quickHistory.isNotEmpty())ControlCard("Последние запуски") {
            state.quickHistory.take(5).forEach { run ->
                val label=catalog?.allDefinitions()?.firstOrNull{it.id==run.actionId}?.title?:"Удалённое действие"
                Text(label+" — "+statusLabel(run.state).replaceFirstChar{it.lowercase()},style=MaterialTheme.typography.bodyMedium)
                TextButton(onClick={state.openQuickResult(run.id)},enabled=state.canOpenQuickResult(run.id)){Text("Открыть результат")}
            }
        }
    })
    if(draft.open && catalog!=null) {
        val scopeSteps=catalog.scopes[draft.settings.scope]?:catalog.available.toSet()
        val editable=enabled
        val valid=runCatching {
            if(advanced)draft.settings.validate()
            require(draft.title.isNotBlank() && draft.steps.isNotEmpty() && draft.steps.size<=catalog.maxSteps)
            require(draft.steps.all{it in catalog.available && it in scopeSteps})
            require(draft.settings.mode=="no_ai" || draft.settings.profile==null || !advanced || draft.settings.profile in catalog.analysisProfiles)
        }.isSuccess
        AlertDialog(onDismissRequest={state.editQuickDraft(draft.copy(open=false))},
            title={Text(if(draft.editingId==null)"Новое быстрое действие" else "Изменить действие")},
            text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(draft.title,{if(it.length<=80)state.editQuickDraft(draft.copy(title=it))},
                    label={Text("Название")},singleLine=true,enabled=editable)
                if(advanced) {
                    OutlinedTextField(draft.settings.description,{text->
                        if(text.length<=4000 && text.toByteArray(Charsets.UTF_8).size<=8192 && text.none{it.isISOControl() && it !in "\n\r\t"})
                            state.editQuickDraft(draft.copy(settings=draft.settings.copy(description=text)))
                    },label={Text("Что нужно сделать")},enabled=editable,minLines=2,maxLines=5)
                    Text("Область",style=MaterialTheme.typography.titleSmall)
                    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        catalog.scopes.keys.forEach { scope -> FilterChip(draft.settings.scope==scope,
                            {state.editQuickDraft(draft.copy(settings=draft.settings.copy(scope=scope)))},
                            {Text(quickScopes.getValue(scope))},enabled=editable) }
                    }
                    Text("Режим",style=MaterialTheme.typography.titleSmall)
                    quickModes.forEach { (mode,label) -> FilterChip(draft.settings.mode==mode,
                        {state.editQuickDraft(draft.copy(settings=draft.settings.copy(mode=mode)))},{Text(label)},enabled=editable) }
                    if(draft.settings.mode!="no_ai") {
                        Text("Профиль анализа",style=MaterialTheme.typography.titleSmall)
                        FilterChip(draft.settings.profile==null,{state.editQuickDraft(draft.copy(settings=draft.settings.copy(profile=null)))},
                            {Text("Без вызова модели")},enabled=editable && draft.settings.mode!="analysis")
                        ProfilePicker(catalog.analysisProfiles,draft.settings.profile,editable) { profile ->
                            state.editQuickDraft(draft.copy(settings=draft.settings.copy(profile=profile)))
                        }
                        if(draft.settings.profile!=null && draft.settings.profile !in catalog.analysisProfiles)
                            Text("Выбранный профиль сейчас недоступен. Выбор сохранён.",color=MaterialTheme.colorScheme.error)
                        if(catalog.analysisProfiles.isEmpty())Text("Подключённый профиль Codex для анализа не объявлен.")
                    }
                    Text("Полномочия: чтение выбранных источников. Ремонт и изменение инфраструктуры не разрешены этим каталогом.",
                        style=MaterialTheme.typography.bodySmall)
                }
                catalog.available.forEach { step -> key(step) {
                    Row(Modifier.fillMaxWidth().toggleable(value=step in draft.steps,
                        enabled=editable && (step in scopeSteps || step in draft.steps),onValueChange={checked->
                            val selected=if(checked && draft.steps.size<catalog.maxSteps)draft.steps+step else draft.steps-step
                            state.editQuickDraft(draft.copy(steps=selected))
                        }),verticalAlignment=Alignment.CenterVertically) {
                        Checkbox(step in draft.steps,onCheckedChange=null);Text(quickStepNames.getValue(step))
                    }
                } }
                if(draft.steps.size>1) {
                    Text("Порядок проверок",style=MaterialTheme.typography.titleSmall)
                    draft.steps.forEachIndexed { index,step -> Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                        Text(quickStepNames.getValue(step),Modifier.weight(1f))
                        TextButton(onClick={state.editQuickDraft(draft.copy(steps=draft.steps.toMutableList().apply {
                            java.util.Collections.swap(this,index,index-1)
                        }))},enabled=editable && index>0){Text("Выше")}
                    } }
                }
                Text(if(advanced)"Операций в одном действии: до ${catalog.maxSteps}." else "Только чтение. Максимум четыре проверки.",
                    style=MaterialTheme.typography.bodySmall)
                if(saveAttempted && !state.busy && state.error!=null)Text(
                    "Сохранение не подтверждено. Повторите попытку без создания дубликата.",color=MaterialTheme.colorScheme.error)
            }},confirmButton={TextButton(onClick={
                saveAttempted=true
                val previous=draft.editingId?.let{QuickDefinition(it,draft.title,draft.steps,draft.revision,if(advanced)draft.settings else null)}
                state.saveQuickAction(draft.title,draft.steps,previous,if(advanced)draft.settings else null)
            },enabled=editable && valid){Text("Сохранить")}},
            dismissButton={TextButton(onClick={state.editQuickDraft(draft.copy(open=false))}){Text("Отмена")}})
    }
    deleteId?.let { id -> AlertDialog(onDismissRequest={deleteId=null},title={Text("Удалить действие?")},
        text={Text("История уже выполненных проверок сохранится на сервере.")},
        confirmButton={TextButton(onClick={state.deleteQuickAction(id);deleteId=null},enabled=enabled){Text("Удалить")}},
        dismissButton={TextButton(onClick={deleteId=null}){Text("Отмена")}}) }
    iconId?.let { id -> AlertDialog(onDismissRequest={iconId=null},title={Text("Значок действия")},text={Column {
        quickShortcutIcons.forEach { (icon,label) -> TextButton(onClick={state.chooseQuickIcon(id,icon);iconId=null},enabled=enabled) {
            Icon(shortcutIcon(icon),null,Modifier.size(20.dp));Spacer(Modifier.width(8.dp));Text(label)
        } }
    }},confirmButton={TextButton(onClick={iconId=null}){Text("Закрыть")}}) }
}

@Composable private fun QuickResultCard(result:QuickRunResult) {
    ControlCard(if(result.state=="succeeded")"Результат проверки" else statusLabel(result.state)) {
        if(result.replayed)Text("Сохранённый отчёт · свежесть на момент запуска.",style=MaterialTheme.typography.bodySmall)
        if(result.analysisStatus=="unavailable")Text("Для дополнительного анализа выберите профиль Codex.")
        if(result.analysisStatus=="unconfirmed")Text("Приём анализа не подтверждён. Повтор остановлен.")
        result.reports.forEach { report ->
            Text(quickStepNames.getValue(report.step),style=MaterialTheme.typography.titleSmall);Text(report.description)
        }
        result.analysis?.let { analysis ->
            Text("Codex · анализ: "+statusLabel(analysis.state),style=MaterialTheme.typography.titleSmall)
            if(analysis.result.isNotBlank())ChatMarkdown(analysis.result)
        }
    }
}

private fun shortcutIcon(key:String?)=when(key) {
    "project"->Icons.Filled.Build
    "list"->Icons.Filled.List
    else->Icons.Filled.Check
}

/** Home shortcuts execute server-advertised native and saved read-only actions. */
@Composable
internal fun HomeQuickActions(state: ControlState, showActions: () -> Unit) {
    val catalog = state.quickCatalog
    val enabled = state.connected && !state.stale && !state.busy &&
        !state.storageDamaged && !state.cacheLocked
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Text("Быстрые действия",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
            TextButton(onClick = showActions) { Text("Изменить") }
        }
        val actions = catalog?.builtins.orEmpty().map{it.definition()}+orderedQuickDefinitions(catalog?.actions.orEmpty(),state.quickOrder)
        if (actions.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                actions.chunked((actions.size + 1) / 2).forEach { entries ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        entries.forEach { action ->
                            OutlinedButton(
                                onClick = {
                                    state.runQuickAction(action.id)
                                },
                                enabled = enabled && state.canRunQuickAction(action),
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.widthIn(min = 132.dp, max = 224.dp)
                            ) {
                                val builtin=catalog?.builtins?.firstOrNull{it.id==action.id}?.key
                                val icon=when(builtin) {
                                    "monitor","vpn"->ControlIcons.Pulse
                                    "fix_all"->Icons.Filled.Build
                                    "panel"->ControlIcons.Layers
                                    "store"->ControlIcons.Store
                                    "backups"->ControlIcons.Database
                                    else->shortcutIcon(state.quickIcons[action.id] ?: action.settings?.icon)
                                }
                                Icon(icon,contentDescription=null,
                                    modifier=Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(action.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        } else {
            Text(if (catalog == null) "Список действий недоступен." else "Создайте свои проверки.")
        }
        if(catalog?.builtins?.isNotEmpty()==true)TextButton(onClick={
            state.editQuickDraft(QuickEditorDraft(open=true));showActions()
        },enabled=enabled && catalog.actions.size<catalog.maxActions) {Text("Добавить действие")}
        state.quickResult?.let { result ->
          ControlCard("Последний результат") {
            Text(if (result.state == "succeeded") "Результат проверки" else statusLabel(result.state),
                style = MaterialTheme.typography.titleSmall)
            if (result.replayed) Text("Сохранённый результат", style = MaterialTheme.typography.labelSmall)
            result.reports.take(1).forEach { report ->
                Text(quickStepNames.getValue(report.step), style = MaterialTheme.typography.titleSmall)
                Text(report.description, style = MaterialTheme.typography.bodySmall,
                    maxLines=3,overflow=TextOverflow.Ellipsis)
            }
            result.analysis?.let { analysis ->
                Text("Codex · анализ: "+statusLabel(analysis.state),style=MaterialTheme.typography.titleSmall)
                if(analysis.result.isNotBlank())Text("Результат анализа готов")
            }
            if(result.analysisStatus=="unavailable")Text("Для дополнительного анализа выберите профиль Codex.")
            TextButton(onClick={state.openQuickResult(result.id)},enabled=state.canOpenQuickResult(result.id)){Text("Открыть отчёт")}
            TextButton(onClick=state::loadQuickActions,enabled=enabled) { Text("Обновить список") }
          }
        }
        if(state.quickHistory.isNotEmpty()) {
          ControlCard(null) {
            Text("Последние запуски",style=MaterialTheme.typography.titleSmall)
            state.quickHistory.take(1).forEach { run ->
                val title=catalog?.allDefinitions()?.firstOrNull{it.id==run.actionId}?.title ?: "Удалённое действие"
                Text(title+" — "+statusLabel(run.state).replaceFirstChar{it.lowercase()},
                    style=MaterialTheme.typography.bodySmall)
            }
          }
        }
    }
}
