package by.semya.domashka.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import by.semya.domashka.core.eschools.EschoolsSections
import by.semya.domashka.core.eschools.JsonRows
import by.semya.domashka.ui.navigation.LocalAppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Раздел e-schools, которого не было в приложении (сборка 38): итоговые отметки, предметы и учителя,
 * доп. образование, питание, задолженность — что пришло с сайта для выбранного ученика. Данные обновляются вместе
 * с дневником (не чаще раза в 6 часов) и кнопкой «Обновить из e-schools».
 */
@Composable
fun SchoolSectionScreen(kind: EschoolsSections.Kind, onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val pupil by container.pupilStore.selected.collectAsState()
    var reload by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val saved by produceState<EschoolsSections.Saved?>(null, pupil.id, reload) {
        value = withContext(Dispatchers.IO) {
            val f = container.pupilData.sectionsFile(pupil.id)
            EschoolsSections.decode(if (f.exists()) f.readText() else null)
        }
    }
    ScreenFrame(title = kind.title + " · " + pupil.name, onBack = onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val parts = saved?.parts.orEmpty().filter { it.kind == kind }
            val shown = parts.filter { EschoolsSections.meaningful(it.body) }
            val all = saved?.parts.orEmpty()
            val subjectsBody = all.firstOrNull { it.kind == EschoolsSections.Kind.SUBJECTS }?.body
            when {
                saved != null && kind == EschoolsSections.Kind.FINAL && subjectsBody != null ->
                    FinalTable(EschoolsSections.finalRows(parts.firstOrNull()?.body, subjectsBody))
                saved != null && kind == EschoolsSections.Kind.SUBJECTS && subjectsBody != null ->
                    SubjectList(EschoolsSections.subjects(subjectsBody))
                saved == null -> Text("Раздел ещё не загружался. Нажмите «Обновить из e-schools».", style = MaterialTheme.typography.bodyLarge)
                shown.isEmpty() -> Text("В e-schools в этом разделе у ${pupil.name} пусто" +
                    (if (parts.isEmpty()) " (сайт не отдал данных)." else "."), style = MaterialTheme.typography.bodyLarge)
                else -> shown.forEach { p -> Section(p) }
            }
            saved?.let { Text("Обновлено: " + java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.ROOT).format(java.util.Date(it.at)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            OutlinedButton({
                if (busy) return@OutlinedButton
                busy = true; note = "Загружаю из e-schools…"
                scope.launch {
                    note = try {
                        // Неделя дневника даёт вход и номера ученика; разделы — сразу, без ожидания 6 часов
                        val f = container.pupilData.sectionsFile(pupil.id)
                        withContext(Dispatchers.IO) { f.delete() }
                        container.schoolsSync.syncWeek(pupil.id, java.time.LocalDate.now().toString())
                        // Разделы грузятся в фоне после недели — ждём файл до минуты
                        var waited = 0
                        while (waited < 60_000 && !withContext(Dispatchers.IO) { f.exists() }) { kotlinx.coroutines.delay(1_000); waited += 1_000 }
                        reload++
                        if (withContext(Dispatchers.IO) { f.exists() }) null else "e-schools не отдал разделы за минуту — попробуйте позже."
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        e.message ?: "Не удалось загрузить."
                    }
                    busy = false
                }
            }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = !busy) { Text(if (busy) "Загружаю…" else "Обновить из e-schools", fontSize = 17.sp) }
            note?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        }
    }
}

@Composable
private fun Section(p: EschoolsSections.Part) {
    val rows = remember(p.body) { JsonRows.rows(p.body) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            rows.forEach { r ->
                val pad = Modifier.padding(start = (r.depth * 14).dp)
                if (r.value == null) Text(r.label, fontSize = if (r.depth == 0) 19.sp else 16.sp, fontWeight = FontWeight.Bold,
                    color = if (r.depth == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, modifier = pad.padding(top = if (r.depth == 0) 8.dp else 2.dp))
                else Text("${r.label}: ${r.value}", fontSize = 16.sp, modifier = pad)
            }
        }
    }
}

/** Четвертные и годовые: предмет — I, II, III, IV, Год; пустая клетка — отметки ещё нет. */
@Composable
internal fun FinalTable(rows: List<EschoolsSections.FinalRow>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp)) {
            androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                Text("Предмет", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                EschoolsSections.PERIODS.forEach { p ->
                    Text(EschoolsSections.PERIOD_SHORT[p].orEmpty(), Modifier.width(38.dp), fontWeight = FontWeight.Bold, fontSize = 15.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
            rows.forEach { r ->
                androidx.compose.material3.HorizontalDivider()
                androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(r.subject, Modifier.weight(1f).padding(end = 4.dp), fontSize = 16.sp)
                    EschoolsSections.PERIODS.forEach { p ->
                        Text(r.marks[p].orEmpty(), Modifier.width(38.dp), fontSize = 19.sp, fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
            }
            if (rows.none { it.marks.isNotEmpty() }) Text("Итоговых отметок пока нет.", Modifier.padding(top = 8.dp))
        }
    }
}

/** Предметы как в e-schools: название, учитель, подгруппа, уровень. Подгруппы одного предмета — под одним названием. */
@Composable
private fun SubjectList(list: List<EschoolsSections.Subject>) {
    list.groupBy { it.title }.toSortedMap(compareBy { it.lowercase() }).forEach { (title, items) ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                items.forEach { s ->
                    Text((s.group?.let { "$it: " } ?: "") + (s.teacher ?: "учитель не указан"), fontSize = 16.sp)
                }
                items.firstNotNullOfOrNull { it.level }?.let { Text("Уровень: $it", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}
