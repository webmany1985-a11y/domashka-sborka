package by.semya.domashka.core.book

import by.semya.domashka.core.Language
import kotlinx.serialization.Serializable

// Контракт задан координатором (задача 2026-10-06-domashka-v2). Разбор
// форматов и хранилище — зона dannye; экраны — interfeys.

@Serializable
enum class BookFormat { TXT, FB2, EPUB, DOCX, PDF }

/** Книга в «Моих книгах» — то, что показывается списком. */
@Serializable
data class BookInfo(
    val id: String,
    val title: String,
    val author: String? = null,
    val format: BookFormat,
    val language: Language,
    val addedAt: Long,
    val chapterCount: Int,
    /** Отрывок, на котором остановились: глава и номер отрывка в ней. */
    val lastChapter: Int = 0,
    val lastFragment: Int = 0,
    /**
     * Откуда книга: id учебника на портале e-padruchnik.adu.by («977»). По нему
     * повторное скачивание находит уже скачанную книгу, а не делает копию.
     * null — книга загружена из файла.
     */
    val sourceId: String? = null,
    /**
     * PDF не удалось разобрать на текст (не хватило памяти телефона): все отрывки — страницы-картинки,
     * текст с них получает модель, как со сканов. Экрану — повод показать пометку
     * «Большой PDF: читается по картинкам страниц».
     */
    val textless: Boolean = false,
    /**
     * Страница PDF (с 0), на которой остановились при просмотре страницами. Отдельно от места занятия
     * ([lastChapter], [lastFragment]): родитель листает учебник, а «Продолжить» у ребёнка не меняется.
     * null — просмотр ещё не начинали.
     */
    val viewPage: Int? = null,
    /**
     * Класс, для которого учебник (1–11): с портала — из каталога при скачивании, либо исправлен
     * вручную в карточке книги. null — не задан; тогда класс угадывается по названию
     * ([TextbookMatch.gradeOf]).
     */
    val grade: Int? = null,
)

/**
 * Отрывок для одного занятия — кусок, который второклассник прочитает за
 * раз (порядка 80–200 слов, по границам абзацев/предложений).
 * [text] пуст и [pdfPage] задан — страница сканированного PDF: её текст
 * получают моделью по картинке страницы.
 */
@Serializable
data class BookFragment(
    val text: String,
    val pdfPage: Int? = null,
    /**
     * Печатный номер страницы учебника («12»), если известен (учебник с
     * портала: задание дают страницами). null — книга без печатных номеров.
     */
    val pageLabel: String? = null,
    /**
     * Вопросы и задания учебника, стоявшие после текста на этой странице
     * («1. Прочитайте…»). В [text] их нет; на занятии они идут вопросами.
     */
    val questions: List<String> = emptyList(),
    /**
     * Словарные пояснения учебника под текстом («Вся худоба́ — все болезни.»).
     * В [text] их нет и в сверку чтения они не входят; ребёнку показываются
     * отдельно (решение пользователя 07.10.2026).
     */
    val glossary: List<String> = emptyList(),
)

@Serializable
data class BookChapter(
    val title: String,
    val fragments: List<BookFragment>,
)

data class Book(
    val info: BookInfo,
    val chapters: List<BookChapter>,
)
