package by.semya.domashka.ui.viewmodel

import by.semya.domashka.core.diary.DiaryEntry
import by.semya.domashka.core.diary.DiaryRequest
import by.semya.domashka.core.diary.DiaryWeeks
import by.semya.domashka.core.diary.hasHomework
import by.semya.domashka.core.homework.Subject
import java.time.LocalDate
import java.time.format.DateTimeParseException

// Чистая логика дневника без Android: группировка по дням и выбор задания
// для глубокой ссылки. Проверяется обычными тестами.

/** К какому разделу экрана относится день. */
enum class DiaryBucket { TODAY, TOMORROW, LATER, PAST }

data class DiaryDay(val date: String, val bucket: DiaryBucket, val entries: List<DiaryEntry>)

object DiaryDays {
    fun parse(iso: String): LocalDate? = try {
        LocalDate.parse(iso)
    } catch (e: DateTimeParseException) {
        null
    }

    fun bucket(date: String, today: String): DiaryBucket {
        val d = parse(date)
        val t = parse(today)
        if (d == null || t == null) return if (date < today) DiaryBucket.PAST else DiaryBucket.LATER
        return when {
            d.isBefore(t) -> DiaryBucket.PAST
            d == t -> DiaryBucket.TODAY
            d == t.plusDays(1) -> DiaryBucket.TOMORROW
            else -> DiaryBucket.LATER
        }
    }

    fun plusDays(iso: String, days: Long): String = parse(iso)?.plusDays(days)?.toString() ?: iso

    /**
     * Дни для экрана: сегодня, завтра и дальше — по возрастанию; прошедшие — в конце,
     * от недавних к давним. Порядок записей внутри дня сохраняется.
     */
    fun group(entries: List<DiaryEntry>, today: String): List<DiaryDay> {
        val days = entries.groupBy { it.date }.map { (date, list) -> DiaryDay(date, bucket(date, today), list) }
        val upcoming = days.filter { it.bucket != DiaryBucket.PAST }.sortedBy { it.date }
        val past = days.filter { it.bucket == DiaryBucket.PAST }.sortedByDescending { it.date }
        return upcoming + past
    }
}

object DiaryLogic {
    /** Понедельник недели дня [iso]; не дата — понедельник текущей недели. */
    fun mondayOrNow(iso: String): String = try {
        DiaryWeeks.mondayOf(iso)
    } catch (e: DateTimeParseException) {
        DiaryWeeks.mondayOf(LocalDate.now().toString())
    }
}

/** Поля строки урока из формы «Вписать». */
object LessonFields {
    /** «3» → 3; пусто или не число от 1 до 15 → null. */
    fun number(raw: String): Int? = raw.trim().toIntOrNull()?.takeIf { it in 1..15 }

    /** «8:30» / «08:30» / «0830» / «830» → «08:30»; пусто или не время → null. */
    fun time(raw: String): String? = by.semya.domashka.core.diary.TimeInput.normalize(raw)
}

/** Что делать на глубокую ссылку `domashka://dnevnik…`. */
sealed interface DiaryLaunchTarget {
    /** Открыть дневник. */
    data object OpenDiary : DiaryLaunchTarget

    /** Просили проверку, но непроверенных заданий нет: дневник с сообщением. */
    data object NothingToCheck : DiaryLaunchTarget

    /** Сразу открыть «Проверить» на этом задании. */
    data class Check(val entryId: String) : DiaryLaunchTarget
}

object DiaryLaunchPlan {
    /**
     * Первое непроверенное задание на ближайший день от [today] включительно;
     * [subject] = null — по любому предмету. Внутри дня — в порядке записей.
     */
    fun pick(entries: List<DiaryEntry>, subject: Subject?, today: String): DiaryEntry? {
        val candidates = entries.filter { !it.checked && it.hasHomework && it.date >= today && (subject == null || it.subject == subject) }
        val day = candidates.minOfOrNull { it.date } ?: return null
        return candidates.first { it.date == day }
    }

    fun resolve(request: DiaryRequest, entries: List<DiaryEntry>, today: String): DiaryLaunchTarget {
        if (!request.check) return DiaryLaunchTarget.OpenDiary
        val entry = pick(entries, request.subject, today)
        return if (entry == null) DiaryLaunchTarget.NothingToCheck else DiaryLaunchTarget.Check(entry.id)
    }
}

/** Глубокая ссылка, принятая Activity; [nonce] отличает повторную такую же ссылку. */
data class DiaryLaunch(val request: DiaryRequest, val nonce: Long)
