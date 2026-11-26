package by.semya.domashka.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import by.semya.domashka.core.reading.ReadingNorm
import by.semya.domashka.ui.navigation.LocalAppContainer

/**
 * Норма скорости чтения для «Проверки чтения» (раздел родителя, сборка 35). По умолчанию 40–50 и 50–60 слов в минуту;
 * в программах 2 класса числа нет, поэтому норму можно поправить. Сохраняется сразу; неверная запись не сохраняется.
 */
@Composable
fun ReadingNormScreen(onBack: () -> Unit) {
    val store = LocalAppContainer.current.settingsStore
    val settings by store.settings.collectAsState()
    var h1 by rememberSaveable { mutableStateOf(settings.readingNormH1) }
    var h2 by rememberSaveable { mutableStateOf(settings.readingNormH2) }
    ScreenFrame(title = "Норма чтения", onBack = onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                "Сколько слов в минуту должен читать ученик 2 класса. Проверка чтения сравнивает с этим числом " +
                    "скорость ребёнка: сентябрь–декабрь — 1 полугодие, январь–август — 2.",
                style = MaterialTheme.typography.bodyLarge,
            )
            NormField("1 полугодие", h1) { h1 = it; ReadingNorm.parse(it)?.let { r -> store.update { s -> s.copy(readingNormH1 = r.toString()) } } }
            NormField("2 полугодие", h2) { h2 = it; ReadingNorm.parse(it)?.let { r -> store.update { s -> s.copy(readingNormH2 = r.toString()) } } }
        }
    }
}

@Composable
private fun NormField(label: String, value: String, onChange: (String) -> Unit) {
    val ok = ReadingNorm.parse(value) != null
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        isError = !ok,
        label = { Text(label) },
        supportingText = { Text(if (ok) "слов в минуту, «от–до»" else "Впишите два числа, например 40–50") },
    )
}
