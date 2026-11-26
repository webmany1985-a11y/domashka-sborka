package by.semya.domashka.core.book

import by.semya.domashka.core.diary.CourseNames
import by.semya.domashka.core.diary.SubjectNames
import by.semya.domashka.core.homework.Subject

/**
 * Какой из скачанных учебников к какому классу и предмету относится, и какой взять для задания
 * ученика (задача 2026-10-22-domashka-raspisanie-uchebniki). Чистая логика, без Android.
 */
object TextbookMatch {
    /** «2 класс», «для 2 класса», «2-й клас», «2 кл.» в названии → 2; нет или вне 1–11 → null. */
    fun gradeFromTitle(title: String): Int? {
        val m = GRADE_IN_TITLE.find(title.lowercase().replace('ё', 'е')) ?: return null
        return m.groupValues[1].toIntOrNull()?.takeIf { it in 1..11 }
    }

    /** Класс ученика из поля «Класс» профиля: цифры в начале («2», «2Б», «5 "А"») → 2/5; иначе null. */
    fun pupilGrade(className: String): Int? =
        LEADING_NUMBER.find(className.trim())?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..11 }

    /** Класс учебника: заданный ([BookInfo.grade]) или по названию. */
    fun gradeOf(book: BookInfo): Int? = book.grade ?: gradeFromTitle(book.title)

    /** Предмет учебника по названию («Математика. 2 класс. Часть 1» → MATH); прочее — OTHER. */
    fun subjectOf(book: BookInfo): Subject = SubjectNames.match(book.title)

    /**
     * Учебники для задания по предмету [subject] (для OTHER — по первому слову названия предмета
     * [subjectName]: «Человек и мир» ищется по «человек») ученика класса [grade].
     * Порядок: сначала учебник, по которому уже делали задания ([preferredTitle]), затем остальные части
     * по названию («Часть 1» раньше «Часть 2»). Учебники другого класса отбрасываются; учебник без
     * известного класса подходит любому ученику, но идёт после учебников его класса.
     */
    fun candidates(
        books: List<BookInfo>,
        subject: Subject,
        subjectName: String,
        grade: Int?,
        preferredTitle: String? = null,
    ): List<BookInfo> {
        // Предмет урока узнан по названию — учебник того же предмета ([CourseNames]); не узнан — как раньше
        val lessonCourse = CourseNames.of(subjectName)
        val bySubject = books.filter { b ->
            if (lessonCourse != null) CourseNames.of(b.title)?.let { CourseNames.fits(lessonCourse, it) } ?: false
            else if (subject != Subject.OTHER) subjectOf(b) == subject
            else {
                val word = SubjectNames.firstWord(subjectName)
                word != null && word.length >= 3 && b.title.lowercase().replace('ё', 'е').contains(word)
            }
        }
        val fit = bySubject.filter { b -> val g = gradeOf(b); grade == null || g == null || g == grade }
        return fit.sortedWith(
            compareBy<BookInfo> { if (preferredTitle != null && it.title == preferredTitle) 0 else 1 }
                .thenBy { if (grade != null && gradeOf(it) == grade) 0 else 1 }
                .thenBy { it.title },
        )
    }

    private val GRADE_IN_TITLE = Regex("""(?<!\d)(\d{1,2})\s*(?:-?\s*(?:й|го|ы|і)\s*)?(?:клас|кл\.)""")
    private val LEADING_NUMBER = Regex("""^(\d{1,2})(?!\d)""")
}
