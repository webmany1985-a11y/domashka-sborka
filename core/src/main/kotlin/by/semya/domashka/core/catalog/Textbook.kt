package by.semya.domashka.core.catalog

import by.semya.domashka.core.Language

// Контракт задан координатором (задача 2026-10-06-domashka-uchebniki).
// Разбор ответов портала — :core (dannye); сеть и скачивание — :app storage/
// (dannye); экраны — interfeys. Устройство портала — в карточке задачи.

/** Язык обучения на портале e-padruchnik.adu.by (поле формы `lang`). */
enum class TeachingLanguage(val formValue: String) {
    RU("1"), BE("2"), ALL("3"),
}

/** Учебник в списке портала. */
data class TextbookEntry(
    /** book-id портала — по нему скачивается файл. */
    val id: String,
    val title: String,
    val authors: String,
    val year: Int?,
    val grade: Int?,
    /** Как написано на портале: «Русский», «Белорусский». */
    val teachingLanguage: String,
    /** Язык текста учебника по названию (і/ў → BE), для открытия книги. */
    val language: Language,
)

/** Страница списка портала. */
data class TextbookPage(
    val items: List<TextbookEntry>,
    /** Номер этой страницы списка, с 0. */
    val page: Int,
    /** Номер последней страницы списка (data-page у «В конец списка»); 0 — одна. */
    val lastPage: Int,
)

/** Запрос списка. */
data class TextbookQuery(
    val grade: Int = 2,
    val language: TeachingLanguage = TeachingLanguage.ALL,
    /** Пусто — без поиска по названию. */
    val text: String = "",
    val page: Int = 0,
)

/** Сбой портала, текст — для экрана. */
class TextbookSourceException(message: String, cause: Throwable? = null) : java.io.IOException(message, cause)
