package by.semya.domashka.ui.screens

import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import by.semya.domashka.R
import by.semya.domashka.core.diary.GradeBook
import by.semya.domashka.core.diary.GradeMark
import by.semya.domashka.core.diary.GradePeriod
import by.semya.domashka.core.diary.SubjectGrades
import by.semya.domashka.ui.asString
import by.semya.domashka.ui.navigation.LocalAppContainer
import by.semya.domashka.ui.theme.DomashkaTheme
import by.semya.domashka.ui.viewmodel.GradesSyncProgress
import by.semya.domashka.ui.viewmodel.GradesUiState
import by.semya.domashka.ui.viewmodel.GradesViewModel
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

data class GradesActions(
    val onQuarter: (Int?) -> Unit = {},
    val onSelectPupil: (String) -> Unit = {},
    val onSync: () -> Unit = {},
    val onRetry: () -> Unit = {},
)

/** «Оценки» выбранного ученика: по четвертям и за год, по предметам, со средними. */
@Composable
fun GradesScreen(onBack: () -> Unit, onFinal: () -> Unit = {}) {
    val container = LocalAppContainer.current
    val vm: GradesViewModel = viewModel {
        GradesViewModel(container.pupilStore, { id -> container.pupilData.diary(id) }, container.schoolsSync)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.reload() }
    // Четвертные и годовые, выставленные учителем в e-schools (сборка 43): прямо в «Оценках»
    val finals by androidx.compose.runtime.produceState(emptyList<by.semya.domashka.core.eschools.EschoolsSections.FinalRow>(), state.pupilId, state.loading) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val id = state.pupilId ?: return@withContext emptyList()
            val f = container.pupilData.sectionsFile(id)
            val saved = by.semya.domashka.core.eschools.EschoolsSections.decode(if (f.exists()) f.readText() else null)
            val parts = saved?.parts.orEmpty()
            by.semya.domashka.core.eschools.EschoolsSections.finalRows(
                parts.firstOrNull { it.kind == by.semya.domashka.core.eschools.EschoolsSections.Kind.FINAL }?.body,
                parts.firstOrNull { it.kind == by.semya.domashka.core.eschools.EschoolsSections.Kind.SUBJECTS }?.body,
            )
        }
    }
    GradesContent(state, GradesActions(vm::selectQuarter, vm::selectPupil, vm::syncPeriod, vm::reload), onBack, onFinal, finals)
}

private val RuLocale: Locale = Locale.forLanguageTag("ru")
private val DayMonth: DateTimeFormatter = DateTimeFormatter.ofPattern("d.MM", RuLocale)
private val QuarterNames = listOf("I", "II", "III", "IV")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GradesContent(
    state: GradesUiState,
    actions: GradesActions,
    onBack: () -> Unit,
    onFinal: (() -> Unit)? = null,
    finals: List<by.semya.domashka.core.eschools.EschoolsSections.FinalRow> = emptyList(),
) {
    val finalBySubject = remember(finals) { finals.associate { it.subject.trim().lowercase() to it.marks } }
    val title = state.pupilName?.let { stringResource(R.string.grades_title_pupil, it) } ?: stringResource(R.string.grades_title)
    ScreenFrame(title = title, onBack = onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.pupils.size > 1) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.pupils.forEach { p ->
                        FilterChip(
                            selected = p.id == state.pupilId,
                            onClick = { actions.onSelectPupil(p.id) },
                            label = { Text(p.name, fontSize = 18.sp) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (1..4).forEach { q ->
                    FilterChip(
                        selected = state.quarter == q,
                        onClick = { actions.onQuarter(q) },
                        label = { Text(stringResource(R.string.grades_quarter, QuarterNames[q - 1]), fontSize = 16.sp) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
                FilterChip(
                    selected = state.quarter == null,
                    onClick = { actions.onQuarter(null) },
                    label = { Text(stringResource(R.string.grades_year), fontSize = 16.sp) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
            AverageCard(state)
            // «Год»: четвертные и годовые из e-schools таблицей
            if (state.quarter == null && finals.any { it.marks.isNotEmpty() }) {
                Text("Четвертные и годовые отметки", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                FinalTable(finals)
            }
            if (state.canSync) {
                val progress = state.progress
                if (progress != null) SyncProgress(progress)
                else OutlinedButton(actions.onSync, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(
                        stringResource(if (state.quarter == null) R.string.grades_sync_year else R.string.grades_sync_quarter),
                        fontSize = 18.sp,
                    )
                }
            }
            state.message?.let { Text(it.asString(), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary) }
            state.error?.let { ErrorCard(it, actions.onRetry) }
            when {
                state.loading -> LoadingLine(stringResource(R.string.grades_loading))
                state.period.isEmpty -> Text(
                    stringResource(if (state.canSync) R.string.grades_empty_sync else R.string.grades_empty),
                    style = MaterialTheme.typography.titleMedium,
                )
                else -> state.period.subjects.forEach { s ->
                    val q = state.quarter?.let { by.semya.domashka.core.eschools.EschoolsSections.PERIODS.getOrNull(it - 1) }
                    SubjectCard(s, q?.let { finalBySubject[s.subject.trim().lowercase()]?.get(it) })
                }
            }
            Text(stringResource(R.string.grades_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            onFinal?.let { SmallTextButton("Все четвертные таблицей", it) }
        }
    }
}

@Composable
private fun AverageCard(state: GradesUiState) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val label = if (state.quarter == null) stringResource(R.string.grades_avg_year)
            else stringResource(R.string.grades_avg_quarter, QuarterNames[state.quarter - 1])
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(
                    state.period.average?.let(GradeBook::format) ?: "—",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (state.quarter == null) {
                state.quarterAverages.forEachIndexed { i, avg ->
                    Row {
                        Text(stringResource(R.string.grades_quarter, QuarterNames[i]), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text(avg?.let(GradeBook::format) ?: "—", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                    }
                }
                state.averageOfQuarters?.let {
                    Row {
                        Text(stringResource(R.string.grades_avg_of_quarters), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text(GradeBook.format(it), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun SyncProgress(p: GradesSyncProgress) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.grades_sync_progress, p.done, p.total), style = MaterialTheme.typography.bodyLarge)
        LinearProgressIndicator(progress = { if (p.total == 0) 0f else p.done.toFloat() / p.total }, modifier = Modifier.fillMaxWidth())
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubjectCard(s: SubjectGrades, quarterMark: String? = null) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.subject, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                // Четвертная из e-schools — крупно, рядом со средним
                quarterMark?.let {
                    Surface(color = MaterialTheme.colorScheme.primary, shape = MaterialTheme.shapes.medium, modifier = Modifier.padding(end = 8.dp)) {
                        Column(Modifier.padding(horizontal = 10.dp, vertical = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(it, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onPrimary)
                            Text("четверть", fontSize = 10.sp, color = MaterialTheme.colorScheme.onPrimary)
                        }
                    }
                }
                Text(
                    s.average?.let { stringResource(R.string.grades_avg_short, GradeBook.format(it)) } ?: stringResource(R.string.grades_no_numeric),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                s.marks.forEach { MarkChip(it) }
            }
        }
    }
}

@Composable
private fun MarkChip(m: GradeMark) {
    Surface(
        color = if (m.value != null) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.small,
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(m.mark, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(runCatching { LocalDate.parse(m.date).format(DayMonth) }.getOrDefault(m.date), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Preview(name = "Оценки, четверть, светлая", showBackground = true, heightDp = 800)
@Composable
private fun GradesLight() = DomashkaTheme(darkTheme = false) {
    GradesContent(
        GradesUiState(
            loading = false, schoolYear = 2026, quarter = 1, canSync = true,
            period = GradePeriod(
                listOf(
                    SubjectGrades("Математика", listOf(GradeMark("2026-09-10", "9"), GradeMark("2026-10-01", "7"))),
                    SubjectGrades("Русский язык", listOf(GradeMark("2026-10-02", "8"), GradeMark("2026-10-03", "зач"))),
                ),
            ),
        ),
        GradesActions(), {},
    )
}
