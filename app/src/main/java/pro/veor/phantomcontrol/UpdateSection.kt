package pro.veor.phantomcontrol

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.File

@Composable
internal fun UpdateSection(state: ControlState) {
    val context = LocalContext.current
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun install(apk: File) {
        try {
            val uri = FileProvider.getUriForFile(context, context.packageName + ".updates", apk)
            context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, APK_TYPE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (_: ActivityNotFoundException) {
            error = "Системный установщик недоступен."
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val name = pending
        pending = null
        if (name != null) {
            if (context.packageManager.canRequestPackageInstalls()) {
                try {
                    install(verifiedStagedUpdate(context, name))
                } catch (_: Exception) {
                    error = "Сохранённое обновление повреждено или устарело. Загрузите APK заново."
                }
            } else {
                error = "Установка обновления не разрешена."
            }
        }
    }

    val canRequest = state.connected && !state.stale && !state.busy
    TextButton(onClick = { error = null; state.checkForUpdate() }, enabled = canRequest) {
        Text("Проверить обновления")
    }
    error?.let { Text(it, color=MaterialTheme.colorScheme.error) }
    val update = state.updateCandidate
    if (update == null) {
        if (state.updateChecked) Text("Подходящих обновлений нет.")
    } else {
        Text("Доступен кандидат " + update.versionName)
        Button(enabled = canRequest, onClick = {
            error = null
            state.stageUpdate { apk ->
                if (context.packageManager.canRequestPackageInstalls()) {
                    install(apk)
                } else {
                    pending = apk.name
                    try {
                        permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + context.packageName)))
                    } catch (_: ActivityNotFoundException) {
                        pending = null
                        error = "Системные настройки установки недоступны."
                    }
                }
            }
        }) { Text("Загрузить и установить") }
    }
}
