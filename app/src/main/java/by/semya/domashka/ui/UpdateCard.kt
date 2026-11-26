package by.semya.domashka.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import by.semya.domashka.update.UpdateStatus

/**
 * Карточка «Обновить приложение» (критерий 12). Перенесена из JARVIS
 * (ui/UpdateCard.kt) без поля токена: токен GitHub вводится в настройках
 * для родителя под ПИН, чтобы ребёнок его не стёр. Нет токена — после
 * нажатия приходит UpdateLogic.NO_TOKEN с подсказкой, где его ввести.
 */
@Composable
fun UpdateCard(
    build: Int,
    status: UpdateStatus,
    onUpdate: () -> Unit,
    onInstall: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val busy = status is UpdateStatus.Checking || status is UpdateStatus.Downloading
    Card(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Обновление", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text("Номер сборки: $build", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            Button(onClick = onUpdate, enabled = !busy) { Text("Обновить приложение") }

            when (status) {
                UpdateStatus.Idle -> Unit
                UpdateStatus.Checking -> {
                    Spacer(Modifier.height(8.dp))
                    Text("Проверяю выпуски…", style = MaterialTheme.typography.bodySmall)
                }
                is UpdateStatus.Downloading -> {
                    Spacer(Modifier.height(8.dp))
                    Text("Скачиваю: ${status.percent}%", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { status.percent / 100f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                is UpdateStatus.Downloaded -> {
                    Spacer(Modifier.height(8.dp))
                    Text("Сборка ${status.number} скачана.", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(4.dp))
                    Button(onClick = onInstall) { Text("Установить") }
                }
                is UpdateStatus.Done -> {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        status.text,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (status.isError) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
