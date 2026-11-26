package by.semya.domashka.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.CompositionLocalProvider
import android.widget.Toast
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import by.semya.domashka.R
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import by.semya.domashka.AppContainer
import by.semya.domashka.ui.screens.AboutScreen
import by.semya.domashka.ui.screens.BookScreen
import by.semya.domashka.ui.screens.ChatScreen
import by.semya.domashka.ui.screens.DiaryScreen
import by.semya.domashka.ui.screens.HistoryScreen
import by.semya.domashka.ui.screens.HomeScreen
import by.semya.domashka.ui.screens.EschoolsRecorderScreen
import by.semya.domashka.ui.screens.GradesScreen
import by.semya.domashka.ui.screens.HomeworkScreen
import by.semya.domashka.ui.screens.ScheduleScreen
import by.semya.domashka.ui.screens.JournalScreen
import by.semya.domashka.ui.screens.LibraryScreen
import by.semya.domashka.ui.screens.PagesScreen
import by.semya.domashka.ui.screens.ParentPinScreen
import by.semya.domashka.ui.screens.ParentScreen
import by.semya.domashka.ui.screens.PupilsScreen
import by.semya.domashka.ui.screens.ReadingScreen
import by.semya.domashka.ui.screens.SettingsScreen
import by.semya.domashka.ui.screens.TextbookSearchScreen
import by.semya.domashka.ui.viewmodel.ActiveTask
import by.semya.domashka.ui.viewmodel.DiaryLaunch
import java.time.LocalDate

/**
 * Зависимости для экранов. ViewModel создаётся так:
 * `viewModel { ReadingViewModel(LocalAppContainer.current.assistant, ...) }`
 * (lifecycle-viewmodel-compose: перегрузка viewModel с initializer).
 */
val LocalAppContainer = staticCompositionLocalOf<AppContainer> {
    error("AppContainer не передан — DomashkaNavHost создаётся в MainActivity")
}

@Composable
fun DomashkaNavHost(
    container: AppContainer,
    /** Глубокая ссылка `domashka://dnevnik…`, принятая Activity; null — обычный запуск. */
    launch: DiaryLaunch? = null,
    onLaunchHandled: () -> Unit = {},
) {
    val nav = rememberNavController()
    val context = LocalContext.current
    // экран — в запись памяти (сборка 48)
    androidx.compose.runtime.DisposableEffect(nav) {
        val l = androidx.navigation.NavController.OnDestinationChangedListener { _, d, _ -> by.semya.domashka.MemoryRecorder.screen = d.route ?: "?" }
        nav.addOnDestinationChangedListener(l)
        onDispose { nav.removeOnDestinationChangedListener(l) }
    }
    // Ссылка JARVIS: см. handleDiaryLaunch
    LaunchedEffect(launch) {
        val request = launch?.request ?: return@LaunchedEffect
        handleDiaryLaunch(
            nav, request, load = { container.diaryStore.load() }, today = LocalDate.now().toString(),
            taskInProgress = { container.activeTask.inProgress },
            onBusy = { Toast.makeText(context, R.string.diary_finish_task_first, Toast.LENGTH_LONG).show() },
        )
        onLaunchHandled()
    }
    val lightView by container.settingsStore.settings.collectAsState()
    CompositionLocalProvider(LocalAppContainer provides container, by.semya.domashka.ui.visual.LocalLightView provides lightView.lightView) {
        NavHost(navController = nav, startDestination = Routes.HOME) {
            composable(Routes.HOME) {
                HomeScreen(
                    onRead = { nav.navigate(Routes.LIBRARY) },
                    onAsk = { nav.navigate(Routes.CHAT) },
                    onHomework = { nav.navigate(Routes.homework()) },
                    onDiary = { nav.navigate(Routes.diary()) },
                    onSchedule = { nav.navigate(Routes.SCHEDULE) },
                    onGoHome = { nav.navigate(Routes.HOME_ROUTE) },
                    onKids = { nav.navigate(Routes.KIDS) },
                    onGrades = { nav.navigate(Routes.GRADES) },
                    onParent = { nav.navigate(Routes.PARENT_PIN) },
                    onAbout = { nav.navigate(Routes.ABOUT) },
                )
            }
            composable(Routes.READING, arguments = listOf(navArgument("check") { type = NavType.BoolType; defaultValue = false })) {
                ReadingScreen(onBack = { nav.popBackStack() }, onLibrary = { nav.navigate(Routes.LIBRARY) })
            }
            composable(
                Routes.READING_BOOK,
                arguments = listOf(
                    navArgument("bookId") { type = NavType.StringType },
                    navArgument("chapter") { type = NavType.IntType },
                    navArgument("fragment") { type = NavType.IntType },
                    navArgument("lastChapter") { type = NavType.IntType; defaultValue = -1 },
                    navArgument("lastFragment") { type = NavType.IntType; defaultValue = -1 },
                    navArgument("check") { type = NavType.BoolType; defaultValue = false },
                ),
            ) {
                // Аргументы попадают в SavedStateHandle ReadingViewModel
                ReadingScreen(onBack = { nav.popBackStack() }, onLibrary = { nav.navigate(Routes.LIBRARY) })
            }
            composable(Routes.LIBRARY) {
                LibraryScreen(
                    onBack = { nav.popBackStack() },
                    onOpenBook = { id -> nav.navigate(Routes.book(id)) },
                    onFindTextbook = { nav.navigate(Routes.TEXTBOOKS) },
                )
            }
            composable(Routes.TEXTBOOKS) {
                TextbookSearchScreen(
                    onBack = { nav.popBackStack() },
                    onOpenBook = { id -> nav.navigate(Routes.book(id)) },
                )
            }
            composable(Routes.BOOK, arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
                BookScreen(
                    bookId = entry.arguments?.getString("id").orEmpty(),
                    onBack = { nav.popBackStack() },
                    onRead = { id, t -> nav.navigate(Routes.readingBook(id, t.chapter, t.fragment, t.lastChapter, t.lastFragment)) },
                    onView = { id -> nav.navigate(Routes.pages(id)) },
                )
            }
            composable(
                Routes.PAGES,
                arguments = listOf(
                    navArgument("id") { type = NavType.StringType },
                    navArgument("page") { type = NavType.IntType; defaultValue = -1 },
                    navArgument("diaryId") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("zadano") { type = NavType.StringType; nullable = true; defaultValue = null },
                ),
            ) { entry ->
                // Аргументы id и page попадают в SavedStateHandle PagesViewModel
                val diaryId = entry.arguments?.getString("diaryId")
                PagesScreen(
                    bookId = entry.arguments?.getString("id").orEmpty(),
                    onBack = { nav.popBackStack() },
                    onRead = { id, t -> nav.navigate(Routes.readingBook(id, t.chapter, t.fragment)) },
                    taskNote = entry.arguments?.getString("zadano"),
                    onCheckTask = diaryId?.let { id -> { nav.navigate(Routes.diaryCheck(id)) } },
                    // «Наизусть» — не проверка чтения: «Проверить задание» откроет режим стихотворения (сборка 75)
                    readingCheck = diaryId?.let { readingCheckAllowed(container, it) } == true &&
                        !by.semya.domashka.core.homework.DiaryCheck.isByHeart(entry.arguments?.getString("zadano")),
                    onReadingCheck = { t ->
                        nav.navigate(
                            if (t != null) Routes.readingBook(entry.arguments?.getString("id").orEmpty(), t.chapter, t.fragment, check = true)
                            else Routes.reading(check = true),
                        )
                    },
                )
            }
            composable(Routes.SCHEDULE) {
                ScheduleScreen(onBack = { nav.popBackStack() }, onSection = { k -> nav.navigate(Routes.schoolSection(k)) })
            }
            composable(Routes.HOME_ROUTE) { by.semya.domashka.ui.screens.HomeRouteScreen(onBack = { nav.popBackStack() }) }
            composable(Routes.GRADES) {
                GradesScreen(onBack = { nav.popBackStack() }, onFinal = { nav.navigate(Routes.schoolSection(by.semya.domashka.core.eschools.EschoolsSections.Kind.FINAL)) })
            }
            composable(Routes.JOURNAL) { JournalScreen(onBack = { nav.popBackStack() }) }
            composable(Routes.CHAT) { ChatScreen(onBack = { nav.popBackStack() }) }
            composable(
                Routes.DIARY_PATTERN,
                arguments = listOf(navArgument("noChecks") { type = NavType.BoolType; defaultValue = false }),
            ) {
                // Аргумент noChecks попадает в SavedStateHandle DiaryViewModel
                DiaryScreen(
                    onBack = { nav.popBackStack() },
                    onCheck = { id -> nav.navigate(Routes.diaryCheck(id)) },
                    onPoem = { id -> nav.navigate(Routes.poem(id)) },
                    onOpenPage = { bookId, page, id, note -> nav.navigate(Routes.pages(bookId, page, id, note)) },
                    onSchedule = { nav.navigate(Routes.SCHEDULE) },
                    onGrades = { nav.navigate(Routes.GRADES) },
                )
            }
            composable(Routes.DIARY_CHECK, arguments = listOf(navArgument("diaryId") { type = NavType.StringType })) {
                // Аргумент diaryId попадает в SavedStateHandle DiaryCheckViewModel
                by.semya.domashka.ui.screens.DiaryCheckScreen(
                    onBack = { nav.popBackStack() },
                    // Экран проверки уходит из стека: «Назад» из чтения — сразу в дневник, без лишнего перехода
                    onReading = { id, t ->
                        nav.navigate(Routes.readingBook(id, t.chapter, t.fragment, check = true)) { popUpTo(Routes.DIARY_CHECK) { inclusive = true } }
                    },
                    onReadingByPhoto = { nav.navigate(Routes.reading(check = true)) { popUpTo(Routes.DIARY_CHECK) { inclusive = true } } },
                    onPoem = { id -> nav.navigate(Routes.poem(id)) { popUpTo(Routes.DIARY_CHECK) { inclusive = true } } },
                )
            }
            composable(Routes.POEM, arguments = listOf(navArgument("diaryId") { type = NavType.StringType })) {
                by.semya.domashka.ui.screens.PoemScreen(onBack = { nav.popBackStack() })
            }
            composable(
                Routes.HOMEWORK_PATTERN,
                arguments = listOf(navArgument("diaryId") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { entry ->
                // Аргумент diaryId попадает в SavedStateHandle HomeworkViewModel
                HomeworkScreen(
                    onBack = { nav.popBackStack() },
                    onFindTextbook = { nav.navigate(Routes.TEXTBOOKS) },
                    onViewPdfPage = { id, page -> nav.navigate(Routes.pages(id, page)) },
                    // отметка в записи стека переживает выгрузку процесса (см. homeworkTaskMarked)
                    onTaskInProgress = { entry.savedStateHandle[ActiveTask.KEY_IN_PROGRESS] = it },
                )
            }
            composable(Routes.PARENT_PIN) {
                ParentPinScreen(
                    onBack = { nav.popBackStack() },
                    // ПИН не остаётся в стеке: «Назад» из раздела родителя — на главную
                    onUnlocked = {
                        nav.navigate(Routes.PARENT) { popUpTo(Routes.PARENT_PIN) { inclusive = true } }
                    },
                )
            }
            composable(Routes.PARENT) {
                ParentScreen(
                    onBack = { nav.popBackStack() },
                    onHistory = { nav.navigate(Routes.HISTORY) },
                    onSettings = { nav.navigate(Routes.SETTINGS) },
                    onJournal = { nav.navigate(Routes.JOURNAL) },
                    onPupils = { nav.navigate(Routes.PUPILS) },
                    onRecorder = { nav.navigate(Routes.RECORDER) },
                    onHomeRoad = { nav.navigate(Routes.HOME_ROAD) },
                    onMesto = { nav.navigate(Routes.MESTO) },
                    onKids = { nav.navigate(Routes.KIDS) },
                    onQwen = { nav.navigate(Routes.QWEN) },
                    onReadingNorm = { nav.navigate(Routes.READING_NORM) },
                )
            }
            composable(Routes.HISTORY) { HistoryScreen(onBack = { nav.popBackStack() }) }
            composable(Routes.PUPILS) { PupilsScreen(onBack = { nav.popBackStack() }) }
            composable(Routes.MESTO) { by.semya.domashka.ui.screens.MestoScreen(onBack = { nav.popBackStack() }) }
            composable(Routes.SCHOOL_SECTION, arguments = listOf(navArgument("kind") { type = NavType.StringType })) { e ->
                val kind = runCatching { by.semya.domashka.core.eschools.EschoolsSections.Kind.valueOf(e.arguments?.getString("kind").orEmpty()) }
                    .getOrDefault(by.semya.domashka.core.eschools.EschoolsSections.Kind.FINAL)
                by.semya.domashka.ui.screens.SchoolSectionScreen(kind, onBack = { nav.popBackStack() })
            }
            composable(Routes.READING_NORM) { by.semya.domashka.ui.screens.ReadingNormScreen(onBack = { nav.popBackStack() }) }
            composable(Routes.QWEN) { by.semya.domashka.ui.screens.QwenScreen(onBack = { nav.popBackStack() }) }
            composable(Routes.KIDS) { by.semya.domashka.ui.screens.KidsScreen(onBack = { nav.popBackStack() }) }
            composable(Routes.HOME_ROAD) { by.semya.domashka.ui.screens.HomeRoadScreen(onBack = { nav.popBackStack() }) }
            composable(Routes.RECORDER) { EschoolsRecorderScreen(onBack = { nav.popBackStack() }) }
            composable(Routes.SETTINGS) { SettingsScreen(onBack = { nav.popBackStack() }) }
            composable(Routes.ABOUT) { AboutScreen(onBack = { nav.popBackStack() }) }
        }
    }
}

/**
 * «Проверка чтения» у страницы из дневника (задача 2026-10-29-domashka-novyj-vid): запись дневника — литература
 * (русская или белорусская), выбранный ученик — 2 класс. Класс неизвестен или выше — кнопки нет.
 */
@Composable
private fun readingCheckAllowed(container: by.semya.domashka.AppContainer, diaryId: String): Boolean {
    val grade = container.pupilStore.selected.collectAsState().value.className
        .let(by.semya.domashka.core.book.TextbookMatch::pupilGrade)
    val subject by produceState<String?>(null, diaryId) {
        value = runCatching { container.diaryStore.load().firstOrNull { it.id == diaryId }?.subjectName }.getOrNull()
    }
    return subject?.let { by.semya.domashka.core.reading.ReadingNorm.applies(it, grade) } == true
}
