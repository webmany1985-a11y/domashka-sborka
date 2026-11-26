package by.semya.domashka.ui.screens

import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.TextButton
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Create
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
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
import by.semya.domashka.core.diary.CalendarPeriod
import by.semya.domashka.core.diary.SchoolCalendar
import by.semya.domashka.core.diary.TimetableBell
import by.semya.domashka.core.diary.TimetableDay
import by.semya.domashka.core.diary.TimetableLesson
import by.semya.domashka.ui.asString
import by.semya.domashka.ui.navigation.LocalAppContainer
import by.semya.domashka.ui.theme.DomashkaTheme
import by.semya.domashka.ui.viewmodel.ScheduleSection
import by.semya.domashka.ui.viewmodel.ScheduleUiState
import by.semya.domashka.ui.viewmodel.ScheduleViewModel
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

data class ScheduleActions(
    val onOpen: (ScheduleSection) -> Unit = {},
    val onSelectPupil: (String) -> Unit = {},
    val onSync: () -> Unit = {},
    val onRetry: () -> Unit = {},
    /** Разделы e-schools сверх расписания (сборка 38). */
    val onSection: (by.semya.domashka.core.eschools.EschoolsSections.Kind) -> Unit = {},
)

/** «Расписание»: как в e-schools — звонки, четверти и каникулы, уроки, список предметов. */
@Composable
fun ScheduleScreen(onBack: () -> Unit, onSection: (by.semya.domashka.core.eschools.EschoolsSections.Kind) -> Unit = {}) {
    val container = LocalAppContainer.current
    val vm: ScheduleViewModel = viewModel {
        ScheduleViewModel(container.pupilStore, { id -> container.pupilData.diary(id) }, container.schoolsSync)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.reload() }
    BackHandler { if (!vm.onBack()) onBack() }
    ScheduleContent(
        state,
        ScheduleActions(vm::open, vm::selectPupil, vm::refreshFromSchools, vm::reload, onSection),
        onBack = { if (!vm.onBack()) onBack() },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScheduleContent(state: ScheduleUiState, actions: ScheduleActions, onBack: () -> Unit) {
    val title = when (state.section) {
        ScheduleSection.MENU -> state.pupilName?.let { stringResource(R.string.schedule_title_pupil, it) } ?: stringResource(R.string.schedule_title)
        ScheduleSection.BELLS -> stringResource(R.string.schedule_bells)
        ScheduleSection.CALENDAR -> stringResource(R.string.schedule_calendar)
        ScheduleSection.LESSONS -> stringResource(R.string.schedule_lessons)
        ScheduleSection.SUBJECTS -> stringResource(R.string.schedule_subjects)
    }
    ScreenFrame(title = title, onBack = onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.section == ScheduleSection.MENU) {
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
                MenuCard(Icons.Filled.Notifications, stringResource(R.string.schedule_bells)) { actions.onOpen(ScheduleSection.BELLS) }
                MenuCard(Icons.Filled.DateRange, stringResource(R.string.schedule_calendar)) { actions.onOpen(ScheduleSection.CALENDAR) }
                MenuCard(Icons.Filled.Create, stringResource(R.string.schedule_lessons)) { actions.onOpen(ScheduleSection.LESSONS) }
                MenuCard(Icons.AutoMirrored.Filled.List, stringResource(R.string.schedule_subjects)) { actions.onOpen(ScheduleSection.SUBJECTS) }
                // Остальное меню e-schools (сборка 38): учителя с подгруппами, доп. образование, питание, задолженность
                Text("Ещё из e-schools", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                MenuCard(Icons.Filled.Person, "Предметы и учителя") { actions.onSection(by.semya.domashka.core.eschools.EschoolsSections.Kind.SUBJECTS) }
                MenuCard(Icons.Filled.Star, "Доп. образование (факультативы, кружки)") { actions.onSection(by.semya.domashka.core.eschools.EschoolsSections.Kind.SUPPLEMENTARY) }
                MenuCard(Icons.Filled.ShoppingCart, "Питание") { actions.onSection(by.semya.domashka.core.eschools.EschoolsSections.Kind.MEALS) }
                MenuCard(Icons.Filled.Info, "Задолженность") { actions.onSection(by.semya.domashka.core.eschools.EschoolsSections.Kind.PAYMENTS) }
            }
            if (state.section != ScheduleSection.MENU && state.section != ScheduleSection.CALENDAR && state.canSync) {
                OutlinedButton(actions.onSync, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !state.syncing) {
                    Text(stringResource(if (state.syncing) R.string.schedule_syncing else R.string.diary_sync), fontSize = 18.sp)
                }
            }
            state.message?.let { Text(it.asString(), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary) }
            state.error?.let { ErrorCard(it, actions.onRetry) }
            when (state.section) {
                ScheduleSection.MENU -> Unit
                ScheduleSection.CALENDAR -> CalendarSection(state)
                else -> when {
                    state.loading -> LoadingLine(stringResource(R.string.schedule_loading))
                    state.nothingLoaded -> Text(
                        stringResource(if (state.canSync) R.string.schedule_empty_sync else R.string.schedule_empty),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    state.section == ScheduleSection.BELLS -> BellsSection(state.bells)
                    state.section == ScheduleSection.LESSONS -> LessonsSection(state)
                    else -> SubjectsSection(state.subjects)
                }
            }
        }
    }
}

@Composable
private fun MenuCard(icon: ImageVector, text: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().heightIn(min = 88.dp).clickable(onClick = onClick)) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
            Text(text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 20.dp))
        }
    }
}

/** Заголовок таблицы — как синяя шапка в e-schools. */
@Composable
private fun TableHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    )
}

private val Ru: Locale = Locale.forLanguageTag("ru")
private val Dmy: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy", Ru)
private val DayMonth: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM", Ru)

/** «1-ый», «2-ой», «3-ий» — как в e-schools. */
private fun ordinal(n: Int): String = "$n-" + when (n) {
    2, 6, 7, 8 -> "ой"
    3 -> "ий"
    else -> "ый"
}

@Composable
private fun BellsSection(bells: List<TimetableBell>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row {
                Text(stringResource(R.string.schedule_col_lesson), fontWeight = FontWeight.Bold, modifier = Modifier.width(96.dp))
                Text(stringResource(R.string.schedule_col_start), fontWeight = FontWeight.Bold)
            }
            HorizontalDivider()
            if (bells.isEmpty()) Text(stringResource(R.string.schedule_bells_empty))
            bells.forEach { b ->
                Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(ordinal(b.number), style = MaterialTheme.typography.titleMedium, modifier = Modifier.width(96.dp))
                    Text(b.startTime + (b.endTime?.let { "–$it" } ?: ""), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    Text(stringResource(R.string.schedule_bells_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun PeriodTable(title: String, periods: List<CalendarPeriod>, withDays: Boolean) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TableHeader(title)
            HorizontalDivider()
            periods.forEach { p ->
                Column(Modifier.padding(vertical = 4.dp)) {
                    Text(p.name + (if (p.note != null) " *" else ""), style = MaterialTheme.typography.titleMedium)
                    Text(
                        (if (withDays) stringResource(R.string.schedule_days, p.days) + " · " else "") +
                            stringResource(R.string.schedule_from_to, p.from.format(Dmy), p.to.format(Dmy)),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun CalendarSection(state: ScheduleUiState) {
    val cal = state.calendar
    if (cal == null) {
        Text(stringResource(R.string.schedule_calendar_unknown), style = MaterialTheme.typography.titleMedium)
        return
    }
    val years = "${cal.schoolYear}-${cal.schoolYear + 1}"
    PeriodTable(stringResource(R.string.schedule_quarters_title, years), cal.quarters, withDays = false)
    PeriodTable(stringResource(R.string.schedule_holidays_title, years), cal.holidays, withDays = true)
    cal.notes.forEach { Text("* $it", style = MaterialTheme.typography.bodyMedium) }
    Text(stringResource(R.string.schedule_source, cal.source), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun dayName(d: DayOfWeek): String = d.getDisplayName(TextStyle.FULL_STANDALONE, Ru).replaceFirstChar { it.uppercase(Ru) }

/**
 * «Расписание уроков» листами перекидного календаря (сборка 35): палец влево — лист уходит вверх, открывается
 * следующий день; вправо — прошлый лист возвращается. На листе — уроки с временем (нажать на время — поправить),
 * свои уроки, отмены и замены, «Добавить урок». Лист растягивается под число уроков.
 */
@Composable
private fun LessonsSection(state: ScheduleUiState) {
    val plan = rememberPlan()
    var day by rememberSaveable { mutableStateOf(DiaryPaging.startDay(state.today)) }
    var edit by remember { mutableStateOf<LessonEdit?>(null) }
    val turn = remember { by.semya.domashka.ui.visual.PageTurnState() }
    val scope = rememberCoroutineScope()
    val p = plan.plan.value ?: by.semya.domashka.core.diary.LessonPlan()
    val rowsOf: (String) -> List<by.semya.domashka.core.diary.DayLesson> = { d ->
        by.semya.domashka.core.diary.DayLessons.build(d, by.semya.domashka.core.diary.DayLessons.withTemplate(d, state.entries, state.classWeek), p)
    }
    val prev = DiaryPaging.step(day, -1, emptySet())
    val next = DiaryPaging.step(day, 1, emptySet())
    state.className?.let { Text(it, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ if (prev != null) scope.launch { turn.turn(false) { day = prev } } }, Modifier.size(52.dp)) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Прошлый день")
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            if (day != DiaryPaging.startDay(state.today)) TextButton({ day = DiaryPaging.startDay(state.today) }) { Text("К сегодняшнему дню") }
            else Text("Сегодня", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        IconButton({ if (next != null) scope.launch { turn.turn(true) { day = next } } }, Modifier.size(52.dp)) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Следующий день")
        }
    }
    val count = rowsOf(day).size
    by.semya.domashka.ui.visual.PageTurn(
        current = day, prev = prev, next = next, onTurned = { day = it }, vertical = true, state = turn,
        modifier = Modifier.fillMaxWidth().height((190 + 64 * maxOf(count, 3)).dp),
    ) { d -> CalendarSheet(d, rowsOf(d), onAdd = { edit = LessonEdit.Add(d) }, onTime = { r -> edit = LessonEdit.Time(d, r) }) }
    OwnLessonDialogs(plan, edit) { edit = null }
}

private val SheetDay = DateTimeFormatter.ofPattern("d", Ru)
private val SheetMonth = DateTimeFormatter.ofPattern("LLLL", Ru)

/** Лист календаря: кольца сверху, крупно число и день недели, ниже уроки. */
@Composable
private fun CalendarSheet(date: String, rows: List<by.semya.domashka.core.diary.DayLesson>, onAdd: () -> Unit, onTime: (by.semya.domashka.core.diary.DayLesson) -> Unit) {
    val d = runCatching { LocalDate.parse(date) }.getOrNull()
    by.semya.domashka.ui.visual.Glass(
        Modifier.fillMaxSize().background(by.semya.domashka.ui.visual.Orbit.Paper.copy(alpha = 0.95f), androidx.compose.foundation.shape.RoundedCornerShape(22.dp)),
        corner = 22.dp,
    ) {
        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // кольца перекидного календаря
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                repeat(6) { androidx.compose.foundation.Canvas(Modifier.size(14.dp)) { drawCircle(by.semya.domashka.ui.visual.Orbit.Muted, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx())) } }
            }
            if (d != null) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(d.format(SheetDay), fontSize = 46.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary)
                    Column(Modifier.padding(bottom = 8.dp)) {
                        Text(dayName(d.dayOfWeek), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(d.format(SheetMonth), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            HorizontalDivider()
            if (rows.isEmpty()) Text(stringResource(R.string.schedule_no_lessons), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 8.dp))
            rows.forEach { r ->
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.width(104.dp).clickable(enabled = r.start != null) { onTime(r) }.padding(vertical = 6.dp)) {
                        Text(r.timeLabel() ?: "—", style = MaterialTheme.typography.bodyLarge, color = if (r.timeFixed || r.isExtra) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            (r.number?.let { "$it. " } ?: "") + r.subjectName,
                            style = MaterialTheme.typography.titleMedium,
                            textDecoration = if (r.cancelled) androidx.compose.ui.text.style.TextDecoration.LineThrough else null,
                        )
                        if (r.cancelled) Text("урок отменён", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.error)
                        r.substitution?.let { Text("замена: $it", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.tertiary) }
                        if (r.isExtra) Text("свой урок" + (r.extra?.weekday?.let { " · " + by.semya.domashka.core.diary.DayLessons.every(it) } ?: " · один раз"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        r.room?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
                HorizontalDivider()
            }
            OutlinedButton(onAdd, Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 4.dp)) { Text("＋ Добавить урок", fontSize = 16.sp) }
        }
    }
}

@Composable
private fun ClassDay(day: TimetableDay) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TableHeader(dayName(day.dayOfWeek))
            Row {
                Text(stringResource(R.string.schedule_col_time), fontWeight = FontWeight.Bold, modifier = Modifier.width(112.dp))
                Text(stringResource(R.string.schedule_col_subject), fontWeight = FontWeight.Bold)
            }
            HorizontalDivider()
            if (day.lessons.isEmpty()) Text(stringResource(R.string.schedule_no_lessons))
            day.lessons.forEach { l: TimetableLesson ->
                Row(Modifier.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        l.startTime.orEmpty() + (l.endTime?.let { "–$it" } ?: ""),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.width(112.dp),
                    )
                    Column {
                        Text((l.number?.let { "$it. " } ?: "") + l.subject, style = MaterialTheme.typography.titleMedium)
                        l.room?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun SubjectsSection(subjects: List<String>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TableHeader(stringResource(R.string.schedule_subjects_header))
            HorizontalDivider()
            subjects.forEachIndexed { i, s ->
                Text("${i + 1}. $s", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 6.dp))
                HorizontalDivider()
            }
        }
    }
    Text(stringResource(R.string.schedule_subjects_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Preview(name = "Расписание, меню", showBackground = true, heightDp = 700)
@Composable
private fun ScheduleMenuLight() = DomashkaTheme(darkTheme = false) {
    ScheduleContent(ScheduleUiState(loading = false, today = "2026-10-22"), ScheduleActions(), {})
}

@Preview(name = "Расписание, четверти и каникулы", showBackground = true, heightDp = 1200)
@Composable
private fun ScheduleCalendarLight() = DomashkaTheme(darkTheme = false) {
    ScheduleContent(
        ScheduleUiState(loading = false, section = ScheduleSection.CALENDAR, today = "2026-10-22", calendar = SchoolCalendar.Y2026),
        ScheduleActions(), {},
    )
}
