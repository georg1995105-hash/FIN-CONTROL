package pro.veor.phantomcontrol

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Native report reads the persisted result only; opening it never reruns an action or analysis. */
@Composable internal fun QuickReportScreen(state:ControlState,onClose:()->Unit) {
    val result=state.quickResult
    ControlCard("Отчёт действия") {
        TextButton(onClick=onClose){Text("Закрыть отчёт")}
        if(result==null)Text("Сохранённый отчёт недоступен. Откройте результат из истории запусков.")
        else {
            Text(statusLabel(result.state),style=MaterialTheme.typography.titleMedium)
            Text("Свежесть наблюдений указана на момент запуска.",style=MaterialTheme.typography.bodySmall)
            if(state.stale)Text("Сохранённый отчёт · актуальность источников не подтверждена.")
            if(result.analysisStatus=="unavailable")Text("Для дополнительного анализа профиль Codex не был доступен.")
            if(result.analysisStatus=="unconfirmed")Text("Приём анализа не подтверждён. Повтор остановлен.")
        }
    }
    result?.reports?.forEach { report ->
        ControlCard(quickStepNames.getValue(report.step)) {
            Text(report.description)
            Text(statusLabel(report.state),style=MaterialTheme.typography.labelSmall)
        }
    }
    result?.analysis?.let { analysis ->
        ControlCard("Анализ Codex") {
            Text("Codex · анализ: "+statusLabel(analysis.state),style=MaterialTheme.typography.titleSmall)
            if(analysis.result.isNotBlank())ChatMarkdown(analysis.result)
            if(analysis.state in setOf("queued","running","paused"))Text("Поручение продолжает выполняться на CONTROL.")
        }
    }
    if(result!=null)ControlCard("Полномочия и проверка") {
        Text("Этот запуск читает выбранные источники. Анализ модели не подтверждает изменение инфраструктуры.")
        Text("Вызовы модели и расход по этому поручению не предоставлены провайдером.",style=MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick=onClose){Text("Вернуться")}
        }
    }
}
