package by.semya.domashka.ui.screens

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import by.semya.domashka.BuildConfig
import by.semya.domashka.ui.UpdateCard
import by.semya.domashka.ui.navigation.LocalAppContainer
import by.semya.domashka.update.AppUpdater
import by.semya.domashka.update.UpdateRunner
import by.semya.domashka.update.UpdateStatus
import java.io.File

/**
 * «О приложении» (критерий 12): номер сборки и «Обновить приложение».
 * Подключено архитектором, потому что это путь доставки всех следующих
 * сборок; оформление — на усмотрение interfeys.
 */
@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val container = LocalAppContainer.current
    val status by UpdateRunner.status.collectAsStateWithLifecycle()
    ScreenFrame(title = "О приложении", onBack = onBack) {
        Text("Домашка — помощник с домашним заданием по чтению.")
        Spacer(Modifier.height(16.dp))
        UpdateCard(
            build = BuildConfig.VERSION_CODE,
            status = status,
            onUpdate = { UpdateRunner.start(context, container.secureStore) },
            onInstall = {
                (status as? UpdateStatus.Downloaded)?.let {
                    AppUpdater(context, container.secureStore).openInstaller(File(it.path))
                }
            },
        )
    }
}
