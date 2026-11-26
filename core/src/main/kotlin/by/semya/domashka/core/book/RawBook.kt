package by.semya.domashka.core.book

/** Результат разбора формата до деления на отрывки. */
internal class RawChapter(val title: String, val paragraphs: List<String>)

internal class RawBook(
    val title: String?,
    val author: String?,
    /** Язык из метаданных как есть («ru», «be-BY», …); null — не указан. */
    val languageTag: String?,
    val chapters: List<RawChapter>,
)
