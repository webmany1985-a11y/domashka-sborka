package by.semya.domashka.core.homework

import by.semya.domashka.core.reading.ReadingNorm

/**
 * «Проверить» из дневника (задача 2026-11-13-domashka-bagi-i-proverka-dz, сборка 74): режим выбирается по
 * предмету записи, без выбора учебника и промежуточных экранов.
 *
 * - [READING] — литература (литературное чтение, русская или белорусская) у ученика 2 класса: существующая
 *   «Проверка чтения» (скорость и норма 2 класса — [ReadingNorm.applies]).
 * - [NOTEBOOK] — все остальные предметы, а также литература старших классов (там задание письменное, а норма
 *   скорости чтения 2 класса к ним не относится): фото тетради → ИИ ставит три оценки ([NotebookReview]).
 * - [POEM] (сборка 75) — литература любого класса, в задании «наизусть» («напамяць», «выучить стихотворение»):
 *   режим «Стихотворение наизусть».
 */
enum class DiaryCheckMode { READING, NOTEBOOK, POEM }

object DiaryCheck {
    private val BY_HEART = Regex("наизуст|напамя[тц]|выучи\\p{L}* стих|вывучы\\p{L}* верш|выучы\\p{L}* верш|стих\\p{L}* учить|верш\\p{L}* вучыць", RegexOption.IGNORE_CASE)

    /** В задании — выучить наизусть. */
    fun isByHeart(task: String?): Boolean = task != null && BY_HEART.containsMatchIn(task.replace('ё', 'е'))

    fun modeFor(subjectName: String, grade: Int?, task: String = ""): DiaryCheckMode = when {
        ReadingNorm.isLiterature(subjectName) && isByHeart(task) -> DiaryCheckMode.POEM
        ReadingNorm.applies(subjectName, grade) -> DiaryCheckMode.READING
        else -> DiaryCheckMode.NOTEBOOK
    }
}

/**
 * Оценка тетради по фото. Оценки — от 1 до [MAX_SCORE] звёзд; null — модель оценку не дала (на экране «—»).
 *
 * - [correctness] «Правильность» — задание выполнено верно и полностью (ответы, вычисления, всё ли сделано).
 * - [neatness] «Аккуратность» — почерк, помарки, зачёркивания, поля, ровность записи.
 * - [literacy] «Корректность» — грамотность и оформление по правилам: орфография и пунктуация, заглавная буква,
 *   запись задачи («Ответ:», единицы), дата и номер упражнения.
 */
data class NotebookReview(
    /** Фото удалось прочитать. false — оценок нет, [reply] просит переснять. */
    val legible: Boolean,
    val correctness: Int?,
    val neatness: Int?,
    val literacy: Int?,
    /** Итог ребёнку, 1–3 предложения (звучит вслух). */
    val reply: String,
    /** Разбор ошибок по местам, без готовых ответов. */
    val mistakes: List<String>,
) {
    /** Ошибок нет: правильность высшая и замечаний нет. */
    val allRight: Boolean get() = legible && mistakes.isEmpty() && correctness == MAX_SCORE

    /** Итог для отметки в дневнике. Нечитаемое фото — не итог (null). */
    val outcome: TaskOutcome? get() = when {
        !legible -> null
        allRight -> TaskOutcome.DONE
        else -> TaskOutcome.DONE_WITH_MISTAKES
    }

    companion object {
        const val MAX_SCORE = 5
    }
}
