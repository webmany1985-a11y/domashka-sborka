package by.semya.domashka.core.reading

import kotlinx.serialization.Serializable

// Зона dannye. Контракт задан архитектором; ReadingResult входит в формат
// файла истории (LessonRecord) — поля не переименовывать и не удалять,
// новые добавлять только со значением по умолчанию.

@Serializable
enum class WordStatus { READ, SKIPPED, MISREAD }

/**
 * Слово эталонного текста с отметкой.
 * @param text слово как в тексте (с исходным регистром, без пунктуации вокруг).
 * @param heard что распознано вместо него — только для MISREAD.
 */
@Serializable
data class WordMark(
    val text: String,
    val status: WordStatus,
    val heard: String? = null,
)

/**
 * Итог сверки чтения (критерий 3). Статистика вычисляется из [words] и
 * в файл не пишется — источник один.
 */
@Serializable
data class ReadingResult(
    val words: List<WordMark>,
    val durationMs: Long,
    /**
     * Сколько слов В КОНЦЕ [words] (все со статусом SKIPPED) ребёнок не
     * дочитал: после последнего распознанного слова текст кончился. Это не
     * «пропуск внутри» — на экране «не дочитано», а не «пропустил».
     * Добавлено позже первого контракта, значение по умолчанию 0: старые
     * записи истории читаются.
     */
    val notReachedCount: Int = 0,
) {
    val readCount: Int get() = words.count { it.status == WordStatus.READ }
    val skippedCount: Int get() = words.count { it.status == WordStatus.SKIPPED }
    val misreadCount: Int get() = words.count { it.status == WordStatus.MISREAD }

    /** Пропущено внутри прочитанного (без недочитанного хвоста). */
    val skippedInsideCount: Int get() = (skippedCount - notReachedCount).coerceAtLeast(0)

    /** Слов в минуту по прочитанным (READ + MISREAD); 0 при нулевом времени. */
    val wordsPerMinute: Int
        get() = if (durationMs <= 0) 0 else ((readCount + misreadCount) * 60_000L / durationMs).toInt()
}
