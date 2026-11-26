package by.semya.domashka.core.diary

import java.time.DayOfWeek
import java.time.LocalDate

object SchoolDays {
    /**
     * Следующий учебный день после [todayIso] (ISO). Допущение: учебные дни пн–пт,
     * суббота и воскресенье пропускаются.
     * @throws java.time.format.DateTimeParseException дата не в формате ГГГГ-ММ-ДД.
     */
    fun nextSchoolDay(todayIso: String): String {
        var d = LocalDate.parse(todayIso).plusDays(1)
        while (d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY) d = d.plusDays(1)
        return d.toString()
    }
}
