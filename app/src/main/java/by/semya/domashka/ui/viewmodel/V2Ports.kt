package by.semya.domashka.ui.viewmodel

import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.book.Book
import by.semya.domashka.core.book.BookInfo
import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalSink
import java.io.File

// Узкие интерфейсы для экранов задачи v2 (книги, журнал). Настоящие классы —
// storage/BookLibrary, JournalStore, JournalUploader (зона dannye); ViewModel
// о них не знает, в тестах подставляются подделки. Адаптеры к настоящим
// классам — в AppContainer.

/**
 * «Мои книги». Сбой разбора — IOException с текстом для человека
 * (как у чтения фото: [ReadingViewModel] показывает его как есть).
 */
interface BookShelf {
    /** [uri] — адрес выбранного файла (Uri.toString()). */
    suspend fun import(uri: String): BookInfo
    suspend fun list(): List<BookInfo>
    suspend fun open(id: String): Book

    /** Только карточка (название, место) — без чтения текста; для частых обновлений. */
    suspend fun info(id: String): BookInfo = open(id).info
    suspend fun delete(id: String)
    suspend fun setPosition(id: String, chapter: Int, fragment: Int)

    /** Страница сканированного PDF картинкой — для распознавания моделью. */
    suspend fun pdfPageImage(id: String, page: Int): PageImage

    /** Файл PDF книги для просмотра страниц; null — книга не PDF или файла нет. */
    suspend fun pdfFile(id: String): File? = null

    /** Запомнить страницу просмотра (с 0), отдельно от места занятия. */
    suspend fun setViewPage(id: String, page: Int) {}

    /** Класс учебника, исправленный вручную (1–11); null — угадывать по названию. */
    suspend fun setGrade(id: String, grade: Int?) {}

    /** Старый учебник: страницы PDF не связаны с отрывками, нужен разовый разбор ([preparePages]). */
    suspend fun pagesNeedPreparing(id: String): Boolean = false

    /** Разовый разбор старого учебника; true — печатные номера теперь связаны со страницами файла. */
    suspend fun preparePages(id: String): Boolean = false

    /**
     * Текст страниц PDF по номеру страницы файла (с 0) — для поиска задания из дневника; читается из файла
     * один раз и сохраняется. null — не PDF или текст не извлёкся.
     */
    suspend fun pageTexts(id: String): Map<Int, String>? = null

    /** Текст страниц уже сохранён — [pageTexts] ответит сразу. */
    suspend fun hasPageTexts(id: String): Boolean = false
}

/** Журнал: запись ([JournalSink]) и всё, что нужно экрану журнала. */
interface JournalBook : JournalSink {
    suspend fun load(): List<JournalEntry>
    suspend fun clear()

    /** Файл для «Поделиться»: весь журнал текстом. */
    suspend fun exportFile(): File
}

/** «Выгрузить в репозиторий»: возвращает строку-итог для родителя. */
interface JournalUpload {
    suspend fun upload(): String
}
