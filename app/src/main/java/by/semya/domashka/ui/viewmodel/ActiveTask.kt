package by.semya.domashka.ui.viewmodel

/**
 * Идёт ли у ребёнка незаконченное задание в режиме «Домашнее задание». Живёт вне экрана:
 * ставит и снимает его HomeworkViewModel, поэтому признак держится, пока ребёнок смотрит
 * страницу учебника, а экран задания временно ушёл из композиции.
 *
 * Сам по себе признак живёт в памяти и после выгрузки процесса пропадает (ViewModel задания не
 * создаётся, пока поверх открыта страница учебника). Поэтому экран задания дублирует его в
 * SavedStateHandle своей записи стека по ключу [KEY_IN_PROGRESS]: она сохраняется и
 * восстанавливается вместе со стеком (см. handleDiaryLaunch / homeworkTaskMarked).
 */
class ActiveTask {
    @Volatile
    var inProgress: Boolean = false

    companion object {
        /** Ключ отметки «задание не закончено» в SavedStateHandle записи стека экрана задания. */
        const val KEY_IN_PROGRESS = "hw_task_in_progress"
    }
}
