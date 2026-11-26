package by.semya.domashka.ui.viewmodel

import by.semya.domashka.core.book.BookFormat
import by.semya.domashka.core.book.PdfPageMap
import by.semya.domashka.core.book.TaskInBook
import by.semya.domashka.core.book.TextbookMatch
import by.semya.domashka.core.diary.DiaryEntry
import by.semya.domashka.core.history.HistoryStore

/** Страница учебника с заданием: книга и страница PDF (с 0). */
data class TaskPage(val bookId: String, val pdfPage: Int)

/**
 * Где в скачанных учебниках задание из дневника (задача 2026-10-22-domashka-raspisanie-uchebniki,
 * критерий 6): учебники предмета и класса ученика ([TextbookMatch.candidates]; первым — тот, по которому
 * уже делали задания), в каждом по порядку ищется печатный номер страницы из записи. Номера страницы
 * в записи нет, учебника нет или такой страницы в нём нет — null (дневник откроет обычную проверку).
 */
class TaskPageLocator(
    private val shelf: BookShelf,
    /** История заданий ученика — для учебника, по которому уже занимались; null — без неё. */
    private val history: (pupilId: String) -> HistoryStore?,
    /** Задание не нашлось в учебнике: что искали и как в учебнике выглядят параграфы — в журнал. */
    private val onMiss: (String) -> Unit = {},
) {
    suspend fun locate(entry: DiaryEntry, pupilId: String?, pupilClass: String?): TaskPage? =
        find(entry, pupilId, pupilClass).page

    /**
     * Страница задания: по печатному номеру страницы, а если его нет или такой страницы нет — по тексту
     * учебника ([TaskInBook]: упражнение, параграф). Не нашлось — [TaskLookup.miss] с причиной.
     */
    suspend fun find(entry: DiaryEntry, pupilId: String?, pupilClass: String?, onPreparing: () -> Unit = {}): TaskLookup {
        val number = entry.page?.let { DIGITS.find(it)?.value?.toIntOrNull() }
        val refs = TaskInBook.refs(entry.text).let { r ->
            // Номер упражнения из разбора дневника, если в тексте его не узнали
            val n = entry.number
            if (r.exercise == null && n != null) r.copy(exercise = DIGITS_DOT.find(n)?.value) else r
        }
        if (number == null && refs.isEmpty) return TaskLookup(miss = TaskMiss.NO_REF)
        val grade = pupilClass?.let(TextbookMatch::pupilGrade)
        val preferred = pupilId?.let { id ->
            try {
                history(id)?.loadTasks()?.firstOrNull { it.subject == entry.subject && it.bookTitle != null }?.bookTitle
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                null
            }
        }
        val books = shelf.list().filter { it.format == BookFormat.PDF }
        val candidates = TextbookMatch.candidates(books, entry.subject, entry.subjectName, grade, preferred)
        if (candidates.isEmpty()) return TaskLookup(miss = TaskMiss.NO_BOOK, grade = grade)
        val opened = candidates.mapNotNull { b ->
            try {
                // Учебник разобран без печатных номеров (старшие классы до сборки 19) — разовый разбор заново
                if (shelf.pagesNeedPreparing(b.id)) {
                    onPreparing()
                    shelf.preparePages(b.id)
                }
                b to shelf.open(b.id)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                null
            }
        }
        val firstTitle = opened.firstOrNull()?.first?.title
        // Текст страниц — из самого PDF ([BookShelf.pageTexts]): тяжёлый учебник при скачивании открывался
        // страницами-картинками, и в его отрывках текста нет. Не извлёкся — текст отрывков
        val texts = opened.associate { (b, book) ->
            val fromPdf = try {
                if (!shelf.hasPageTexts(b.id)) onPreparing()
                shelf.pageTexts(b.id)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                null
            }
            b.id to (fromPdf?.takeIf { it.isNotEmpty() } ?: TaskInBook.pageTexts(book.chapters))
        }
        // Несколько учебников предмета («Математика» — алгебра и геометрия): сначала тот, где нашлось
        // само упражнение — номер страницы и параграф есть в обоих
        val exercise = refs.exercise
        // Параграф указан — сборник задач последним: «§1-11 (повторить)» по химии открывал «Сборник задач», а не
        // учебник (сборка 66, проверка по всем заданиям)
        val ordered = if (refs.paragraph != null) opened.sortedBy { if (it.first.title.contains("сборник", ignoreCase = true)) 1 else 0 } else opened
        if (opened.size > 1 && exercise != null) {
            // Страница указана («С.74, №1-5»): учебник, где на этой печатной странице есть само упражнение. Без этого
            // «№1» находилось в начале алгебры на стр. 203, а не на стр. 74 (сборка 66, проверка по всем заданиям)
            if (number != null) {
                for ((b, book) in opened) {
                    val t = texts.getValue(b.id)
                    val p = PdfPageMap(book.chapters).pageOfLabel(number) ?: TaskInBook.pageByPrintedNumber(t, number) ?: continue
                    if (TaskInBook.hasNumberedItem(t[p].orEmpty(), exercise)) {
                        return TaskLookup(TaskPage(b.id, p))
                    }
                }
            }
            // «§ 12 Задания 3, 7» по химии: «Задание 3» есть и в сборнике задач — берётся книга, где есть сам параграф
            if (number == null) for ((b, _) in ordered) {
                val t = texts.getValue(b.id)
                if (refs.paragraph != null && TaskInBook.find(t, TaskInBook.Refs(refs.paragraph, null)) == null) continue
                TaskInBook.find(t, refs, requireExercise = true)?.let { return TaskLookup(TaskPage(b.id, it)) }
            }
        }
        for ((b, book) in ordered) {
            if (number != null) {
                (PdfPageMap(book.chapters).pageOfLabel(number) ?: TaskInBook.pageByPrintedNumber(texts.getValue(b.id), number))
                    ?.let { return TaskLookup(TaskPage(b.id, it)) }
            }
            if (!refs.isEmpty) TaskInBook.find(texts.getValue(b.id), refs)?.let { return TaskLookup(TaskPage(b.id, it)) }
        }
        val what = listOfNotNull(number?.let { "стр. $it" }, refs.describe().ifEmpty { null }).joinToString(", ")
        runCatching {
            onMiss(
                "Задание: «${entry.text.trim()}» (${entry.subjectName}); искали: $what\n" + opened.joinToString("\n") { (b, _) ->
                    val t = texts.getValue(b.id)
                    "«${b.title}»: страниц с текстом ${t.size}; строки с «§»: " +
                        TaskInBook.sampleLines(t, "§").ifEmpty { listOf("нет") }.joinToString(" | ")
                },
            )
        }
        return TaskLookup(miss = TaskMiss.NOT_FOUND, bookTitle = firstTitle, what = what)
    }

    private companion object {
        val DIGITS = Regex("\\d+")
        val DIGITS_DOT = Regex("\\d+(?:\\.\\d+)?")
    }
}

/** Почему задание не нашлось в учебнике. */
enum class TaskMiss { NO_REF, NO_BOOK, NOT_FOUND }

/** Итог поиска: страница либо причина ([grade], [bookTitle], [what] — для текста сообщения). */
data class TaskLookup(
    val page: TaskPage? = null,
    val miss: TaskMiss? = null,
    val grade: Int? = null,
    val bookTitle: String? = null,
    val what: String = "",
)
