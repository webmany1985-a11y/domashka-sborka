package by.semya.domashka.ui.navigation

/**
 * Маршруты приложения. Строки, а не типобезопасные маршруты navigation 2.8:
 * аргументов нет, данные между экранами идут через ViewModel.
 */
object Routes {
    const val HOME = "home"
    /** Фото → текст (правка, язык) → «Читаю» → результат → вопросы. */
    const val READING = "reading?check={check}"
    /** «Домашнее задание»: предмет → страница учебника → задание по шагам. Без аргументов — обычный вход. */
    const val HOMEWORK = "homework"
    /** То же с необязательным аргументом: id записи дневника (ключ SavedStateHandle — [HomeworkArgs.DIARY_ID]). */
    const val HOMEWORK_PATTERN = "homework?diaryId={diaryId}"
    /** Дневник домашних заданий; noChecks — показать «Непроверенных заданий нет» (ключ SavedStateHandle — [DiaryViewModel.ARG_NO_CHECKS]). */
    const val DIARY_PATTERN = "diary?noChecks={noChecks}"
    /** «Спросить» — беседа голосом. */
    const val CHAT = "chat"
    /** Ввод ПИН; после верного — PARENT. */
    const val PARENT_PIN = "parent_pin"
    /** Раздел родителя: история и настройки. */
    const val PARENT = "parent"
    /** Экран чтения, открытый из «Моих книг» с адресом отрывка; имена аргументов — ключи SavedStateHandle ReadingViewModel. */
    const val READING_BOOK = "reading_book/{bookId}/{chapter}/{fragment}?lastChapter={lastChapter}&lastFragment={lastFragment}&check={check}"
    /** «Мои книги»: список загруженных книг. */
    const val LIBRARY = "library"
    /** «Найти учебник»: поиск и скачивание с портала. */
    const val TEXTBOOKS = "textbooks"
    /** Одна книга: оглавление, главы, отрывки. */
    const val BOOK = "book/{id}"
    /** Просмотр PDF-книги страницами; [page] — страница в файле с 0, -1 — где остановились. Имена — ключи SavedStateHandle. */
    const val PAGES = "pages/{id}?page={page}&diaryId={diaryId}&zadano={zadano}"
    /** Расписание выбранного ученика: «Сегодня», «Неделя», «Звонки». */
    const val SCHEDULE = "schedule"

    /** «Домой»: маршрут до дома внутри приложения. */
    const val HOME_ROUTE = "home_route"
    const val HOME_ROAD = "home_road"
    const val MESTO = "mesto"
    const val KIDS = "kids"
    const val QWEN = "qwen"
    const val READING_NORM = "reading_norm"
    /** Раздел e-schools: имя [by.semya.domashka.core.eschools.EschoolsSections.Kind]. */
    const val SCHOOL_SECTION = "school_section/{kind}"
    fun schoolSection(kind: by.semya.domashka.core.eschools.EschoolsSections.Kind) = "school_section/${kind.name}"
    /** Оценки выбранного ученика: по четвертям и за год. */
    const val GRADES = "grades"
    /** Запись обмена с e-schools (раздел родителя). */
    const val RECORDER = "eschools_recorder"
    /** Журнал запросов и разговоров (раздел родителя). */
    const val JOURNAL = "journal"
    const val HISTORY = "history"
    const val SETTINGS = "settings"
    /** Ученики: имя, класс, логин и пароль schools.by (раздел родителя). */
    const val PUPILS = "pupils"
    const val ABOUT = "about"

    /** «Проверить» из дневника: режим сразу с предметом, учебником и страницей записи. */
    fun homework(diaryId: String? = null) =
        if (diaryId.isNullOrBlank()) HOMEWORK else "homework?diaryId=${android.net.Uri.encode(diaryId)}"

    /** «Проверить» из дневника (сборка 74): режим по предмету — проверка чтения или фото тетради. */
    const val DIARY_CHECK = "diary_check/{diaryId}"

    /** «Стихотворение наизусть» по записи дневника (сборка 75). */
    const val POEM = "poem/{diaryId}"

    fun poem(diaryId: String) = "poem/${android.net.Uri.encode(diaryId)}"

    fun diaryCheck(diaryId: String) = "diary_check/${android.net.Uri.encode(diaryId)}"

    fun diary(noChecks: Boolean = false) = "diary?noChecks=$noChecks"

    /** [diaryId], [zadano] — страница открыта из дневника: подпись «Задано» и кнопка «Проверить задание». */
    fun pages(id: String, page: Int = -1, diaryId: String? = null, zadano: String? = null) = buildString {
        append("pages/${android.net.Uri.encode(id)}?page=$page")
        if (!diaryId.isNullOrBlank()) append("&diaryId=${android.net.Uri.encode(diaryId)}")
        if (!zadano.isNullOrBlank()) append("&zadano=${android.net.Uri.encode(zadano)}")
    }

    fun book(id: String) = "book/${android.net.Uri.encode(id)}"

    /** [lastChapter], [lastFragment] — конец диапазона страниц учебника; -1 — один отрывок. */
    fun readingBook(id: String, chapter: Int, fragment: Int, lastChapter: Int = -1, lastFragment: Int = -1, check: Boolean = false) =
        "reading_book/${android.net.Uri.encode(id)}/$chapter/$fragment?lastChapter=$lastChapter&lastFragment=$lastFragment&check=$check"

    /** Чтение по фото; [check] — «Проверка чтения» (скорость и норма). */
    fun reading(check: Boolean = false) = "reading?check=$check"
}
