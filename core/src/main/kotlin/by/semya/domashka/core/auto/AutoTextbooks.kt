package by.semya.domashka.core.auto

import by.semya.domashka.core.catalog.TeachingLanguage
import by.semya.domashka.core.catalog.TextbookEntry
import by.semya.domashka.core.diary.Course
import by.semya.domashka.core.diary.CourseNames

/**
 * Какие учебники скачать ученику само (задача 2026-10-22-domashka-avtoobnovlenie): по предметам из его
 * дневника и классу — учебники того же класса из каталога портала. По предмету берётся самое новое
 * издание со всеми частями («Часть 1», «Часть 2»). Уже скачанные ([have] — book-id портала) пропускаются.
 */
object AutoTextbooks {
    /** Предметы без учебника на портале — не ищутся. */
    private val NO_TEXTBOOK = setOf(Course.PE, Course.SAFETY, Course.PREMILITARY)

    /** Предметы урока по названиям из дневника; неузнанные и без учебников отбрасываются. */
    fun courses(subjectNames: Collection<String>): Set<Course> =
        subjectNames.mapNotNull(CourseNames::of).filter { it !in NO_TEXTBOOK }.toSet()

    /** Язык обучения школы — по названиям предметов в дневнике: «Матэматыка», «Фізіка» — белорусский. */
    fun schoolLanguage(subjectNames: Collection<String>): TeachingLanguage {
        val be = subjectNames.count { n -> val l = n.lowercase(); !l.contains("бел") && (l.contains('і') || l.contains('ў')) }
        return if (be * 2 >= subjectNames.size && be > 0) TeachingLanguage.BE else TeachingLanguage.RU
    }

    fun pick(courses: Set<Course>, grade: Int, catalog: List<TextbookEntry>, have: Set<String>): List<TextbookEntry> {
        val out = ArrayList<TextbookEntry>()
        for (course in courses) {
            val fit = catalog.filter { e ->
                (e.grade == null || e.grade == grade) && CourseNames.of(e.title)?.let { CourseNames.fits(course, it) } == true
            }
            if (fit.isEmpty()) continue
            // «Математика» — алгебра и геометрия: новое издание выбирается для каждого учебника отдельно
            for ((_, group) in fit.groupBy { CourseNames.of(it.title) }) {
                val newest = group.maxOf { it.year ?: 0 }
                val chosen = group.filter { (it.year ?: 0) == newest }
                // Одно издание в нескольких частях — все части; разные авторы одного года — одна книга (первая)
                val byAuthors = chosen.groupBy { it.authors.trim().lowercase() }
                val parts = byAuthors.values.maxByOrNull { it.size } ?: chosen
                out += parts
            }
        }
        return out.filter { it.id !in have }.distinctBy { it.id }
    }
}
