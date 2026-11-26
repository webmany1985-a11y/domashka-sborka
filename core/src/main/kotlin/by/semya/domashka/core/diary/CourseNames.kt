package by.semya.domashka.core.diary

/**
 * Учебный предмет по названию — из дневника («Беларуская літаратура (літаратурнае чытанне)») или из названия
 * учебника («Всемирная история. 8 класс»), по-русски и по-белорусски. Нужен для выбора учебника к заданию:
 * пяти предметов [by.semya.domashka.core.homework.Subject] (начальная школа) для 8 класса мало — обе литературы
 * сходились в «Литературное чтение», «История Беларуси» находила «Всемирную историю» по слову «история»
 * (жалоба пользователя 22.10.2026, названия предметов — из журнала с телефона).
 */
enum class Course {
    MATH, ALGEBRA, GEOMETRY,
    RUSSIAN, BELARUSIAN, RUSSIAN_LIT, BELARUSIAN_LIT,
    ENGLISH, GERMAN, FRENCH, SPANISH, CHINESE,
    HISTORY_BELARUS, HISTORY_WORLD, SOCIAL,
    PHYSICS, CHEMISTRY, BIOLOGY, GEOGRAPHY, INFORMATICS, ASTRONOMY,
    MAN_AND_WORLD, ART, MUSIC, LABOR, PE, SAFETY, PREMILITARY, DRAWING,
}

object CourseNames {
    /** Предмет по названию; не узнан — null. */
    fun of(name: String): Course? {
        // «…с русским языком обучения» / «…з рускай мовай навучання» в названии учебника — не предмет
        val t = name.lowercase().replace('ё', 'е').replace(LANGUAGE_OF_TEACHING, " ")
        fun has(vararg stems: String) = stems.any { s -> Regex("(?<![\\p{L}])$s").containsMatchIn(t) }
        val belarusian = has("белорус", "беларус") || t.contains('і') || t.contains('ў')

        // Литература раньше языка: «Беларуская літаратура» — не «Беларуская мова»
        if (has("литератур", "літаратур", "чтени", "чытанн")) return when {
            has("русск", "руск") -> Course.RUSSIAN_LIT
            belarusian -> Course.BELARUSIAN_LIT
            else -> Course.RUSSIAN_LIT
        }
        if (has("истори", "гісторы")) {
            return if (has("беларус", "белорус")) Course.HISTORY_BELARUS else Course.HISTORY_WORLD
        }
        if (has("алгебр")) return Course.ALGEBRA
        if (has("геометр")) return Course.GEOMETRY
        if (has("матем", "матэм")) return Course.MATH
        if (has("англ")) return Course.ENGLISH
        if (has("немец", "нямец", "нем\\.")) return Course.GERMAN
        if (has("француз", "францу")) return Course.FRENCH
        if (has("испан", "іспан")) return Course.SPANISH
        if (has("китай", "кітай")) return Course.CHINESE
        if (has("физик", "фізік")) return Course.PHYSICS
        if (has("физическ", "фізічн", "физкульт", "фізкульт")) return Course.PE
        if (has("хими", "хімі")) return Course.CHEMISTRY
        if (has("биолог", "біялог")) return Course.BIOLOGY
        if (has("географ", "геаграф")) return Course.GEOGRAPHY
        if (has("информат", "інфарматык")) return Course.INFORMATICS
        if (has("астроном", "астраном")) return Course.ASTRONOMY
        if (has("обществовед", "грамадазнаўств")) return Course.SOCIAL
        if (has("человек и мир", "чалавек і свет")) return Course.MAN_AND_WORLD
        if (has("искусств", "мастацтв")) return Course.ART
        if (has("музык")) return Course.MUSIC
        if (has("трудов", "працоўн")) return Course.LABOR
        if (has("черчени", "чарчэнн")) return Course.DRAWING
        if (has("допризыв", "дапрызыўн", "медицинск", "медыцынск")) return Course.PREMILITARY
        if (has("безопасн", "бяспек", "обж")) return Course.SAFETY
        if (has("русск", "руск")) return Course.RUSSIAN
        if (has("мов")) return Course.BELARUSIAN
        if (belarusian && has("яз")) return Course.BELARUSIAN
        return null
    }

    private val LANGUAGE_OF_TEACHING = Regex("(?<![\\p{L}])[сз]\\s+\\p{L}+\\s+(?:языком|мовай)\\s+(?:обучения|навучання)")

    /** Учебник предмета [book] годится для урока предмета [lesson]: тот же предмет; «Математика» — и алгебра, и геометрия. */
    fun fits(lesson: Course, book: Course): Boolean =
        lesson == book || (lesson == Course.MATH && (book == Course.ALGEBRA || book == Course.GEOMETRY))
}
