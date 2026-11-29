package pro.veor.phantomcontrol

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

@Composable internal fun AutopilotControls(state:ControlState) {
    val auto=state.snapshot?.automation?:return
    val current=state.connected && !state.stale
    val canRequest=current && !state.busy
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
        if(current && auto.state!="unknown") Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Text(if(auto.state=="on")"Автопилот включён" else "Автопилот выключен",Modifier.weight(1f))
            Switch(checked=auto.state=="on",onCheckedChange=state::switchAutopilot,
                modifier=Modifier.semantics{contentDescription="Переключить автопилот"},
                enabled=canRequest && (auto.enabled || auto.canEnable))
        } else Text("Автопилот: состояние не подтверждено",style=MaterialTheme.typography.titleSmall)
        if(!auto.canEnable && !auto.enabled)Text("Включение недоступно: проверенная политика или исполнитель не готовы.",
            style=MaterialTheme.typography.bodySmall)
        state.autopilotIntent?.let { pending ->
            Text("Запрос «"+(if(pending.enabled)"Включить" else "Выключить")+"» не подтверждён. Состояние показано по последним данным сервера.",
                style=MaterialTheme.typography.bodySmall)
            TextButton(onClick={state.switchAutopilot(pending.enabled)},enabled=canRequest) {Text("Повторить запрос автопилота")}
        }
        if(current && (auto.state=="unknown" && auto.enabled || state.autopilotIntent?.enabled==true))
            OutlinedButton(onClick={state.switchAutopilot(false)},enabled=canRequest) {Text("Выключить автопилот")}
    }
}

@Composable internal fun AutopilotScreen(state:ControlState) {
    val auto=state.snapshot?.automation
    val canRequest=state.connected && !state.stale && !state.busy
    var attempted by remember(state.snapshot?.instanceId) { mutableStateOf(false) }
    LaunchedEffect(canRequest,auto?.instance) {
        if(canRequest && auto!=null && state.autopilotPage==null && !attempted) {
            attempted=true;state.loadAutopilotEvents()
        }
    }
    ControlCard("Автопилот") {
        if(auto==null) Text("Сервер не объявил возможность управления автоматическим ремонтом.")
        else {
            AutopilotControls(state)
            Text("Наблюдение: "+formatQuotaTime(auto.observedAt.toLong()),style=MaterialTheme.typography.bodySmall)
            TextButton(onClick=state::refresh,enabled=state.connected && !state.busy) {Text("Обновить автопилот")}
        }
        Text("Существующий MONITOR работает независимо от автопилота.")
    }
    ControlCard("Политика и полномочия") {
        if(auto?.policy==null)Text("Политика автономного ремонта не зарегистрирована.")
        else {
            Text(auto.policy.id,style=MaterialTheme.typography.titleSmall)
            Text("Область: API CONTROL. Разрешён только перезапуск phantom-control-api.service.")
            Text("Не более одного подтверждённого ремонта за 6 часов. Неопределённый результат блокирует повтор.")
            Text("Версия: "+auto.policy.source.take(12),style=MaterialTheme.typography.bodySmall)
        }
        Text("Перед ремонтом обязательны независимые наблюдения, проверенные резервная копия и откат.")
        Text("Выключение останавливает новые автоматические действия. Начатый шаг и необходимый откат завершаются безопасно.")
        Text("Переключение и чтение журнала не вызывают модель.",style=MaterialTheme.typography.bodySmall)
    }
    if(auto!=null)ControlCard("Журнал автопилота") {
        if(state.stale)Text("Сохранённая страница · актуальность не подтверждена")
        val page=state.autopilotPage
        if(page==null)Text(if(state.busy)"Загрузка…" else "Страница ещё не получена.")
        else {
            if(page.events.isEmpty())Text("На этой странице событий нет.")
            page.events.forEach { event ->
                Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    Text(when(event.phase) {
                        "enabled"->"Включён владельцем";"disabled"->"Выключен"
                        "signal"->"Обнаружен сигнал";"verify"->"Независимая проверка";"reserved"->"Ремонт зарезервирован"
                        "running"->"Выполняется";"succeeded"->"Результат подтверждён";"needs_review"->"Требуется проверка"
                        "rollback"->"Выполняется откат";"rollback_verified"->"Откат подтверждён"
                        else->event.phase
                    },style=MaterialTheme.typography.titleSmall)
                    Text(formatQuotaTime(event.at.toLong()),style=MaterialTheme.typography.bodySmall)
                    if(event.detail=="restored_quarantine")Text("Восстановлен журнал: автоматические действия остановлены.")
                    Text("Запрос · "+event.request.take(8),style=MaterialTheme.typography.labelSmall)
                }
                HorizontalDivider()
            }
        }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            TextButton(onClick={state.loadAutopilotEvents(0)},enabled=canRequest) {Text("Начало журнала")}
            if(page?.more==true)TextButton(onClick={state.loadAutopilotEvents(page.next)},enabled=canRequest) {Text("Следующая страница")}
        }
    }
}
