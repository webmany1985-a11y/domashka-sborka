package by.semya.domashka.ui.navigation

import androidx.navigation.NavController
import by.semya.domashka.core.diary.DiaryEntry
import by.semya.domashka.core.diary.DiaryRequest
import by.semya.domashka.ui.viewmodel.ActiveTask
import by.semya.domashka.ui.viewmodel.DiaryLaunchPlan
import by.semya.domashka.ui.viewmodel.DiaryLaunchTarget
import kotlin.coroutines.cancellation.CancellationException

/**
 * Ссылка JARVIS: дневник, а при «проверь» — сразу «Проверить» на первом непроверенном задании.
 * Стек пересобирается как Главная → Дневник [→ Проверка задания (сборка 74)].
 *
 * Если ребёнок посреди задания ([taskInProgress] либо отметка в стеке — [homeworkTaskMarked]:
 * она переживает выгрузку процесса, пока поверх задания открыта страница учебника), стек не трогается: пересборка сняла бы экран
 * задания без `HomeworkViewModel.leave()`, и незаконченное задание не попало бы в историю.
 * Ссылка тогда игнорируется, а ребёнку коротко говорят [onBusy] («Сначала закончи текущее задание»):
 * это лучше, чем молча ничего не сделать, и безопаснее, чем отложить ссылку на потом — через
 * несколько минут она открыла бы дневник неожиданно.
 * @return true — переход выполнен, false — ссылка проигнорирована.
 */
internal suspend fun handleDiaryLaunch(
    nav: NavController,
    request: DiaryRequest,
    load: suspend () -> List<DiaryEntry>,
    today: String,
    taskInProgress: () -> Boolean,
    onBusy: () -> Unit,
): Boolean {
    val busy = { taskInProgress() || nav.homeworkTaskMarked() }
    if (busy()) {
        onBusy()
        return false
    }
    val entries = try {
        load()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyList()
    }
    // Пока читался дневник, ребёнок мог начать задание
    if (busy()) {
        onBusy()
        return false
    }
    val target = DiaryLaunchPlan.resolve(request, entries, today)
    nav.navigate(Routes.diary(noChecks = target == DiaryLaunchTarget.NothingToCheck)) { popUpTo(Routes.HOME) }
    if (target is DiaryLaunchTarget.Check) nav.navigate(Routes.diaryCheck(target.entryId))
    return true
}

/**
 * Есть ли в стеке экран задания с отметкой [ActiveTask.KEY_IN_PROGRESS] = true. Отметку ставит
 * экран задания в SavedStateHandle своей записи стека; запись и её состояние восстанавливаются
 * после выгрузки процесса раньше, чем снова создаётся ViewModel задания.
 */
internal fun NavController.homeworkTaskMarked(): Boolean = currentBackStack.value.any { e ->
    e.destination.route == Routes.HOMEWORK_PATTERN &&
        // запись могла уже уйти из стека (DESTROYED) — тогда отметки нет
        runCatching { e.savedStateHandle.get<Boolean>(ActiveTask.KEY_IN_PROGRESS) == true }.getOrDefault(false)
}
