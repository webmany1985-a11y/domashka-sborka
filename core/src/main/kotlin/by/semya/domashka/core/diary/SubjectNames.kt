package by.semya.domashka.core.diary

import by.semya.domashka.core.homework.Subject

/** Название предмета из дневника (русское или белорусское, полное или сокращённое) → [Subject]. Прочее — OTHER. */
object SubjectNames {
    fun match(name: String): Subject {
        val tokens = name.lowercase().replace('ё', 'е')
            .split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return Subject.OTHER
        fun any(vararg prefixes: String) = tokens.any { t -> prefixes.any { t.startsWith(it) } }
        val hasLanguageWord = any("яз", "мов")

        if (any("чтен", "чытан") || (any("литератур", "літаратур") && !hasLanguageWord)) return Subject.READING
        if (any("белорус", "беларус") || ("бел" in tokens && hasLanguageWord)) return Subject.BELARUSIAN
        if (any("русск", "руск") || ("рус" in tokens && hasLanguageWord)) return Subject.RUSSIAN
        if (any("матем", "матэм", "алгебр", "геометр") || "мат" in tokens) return Subject.MATH
        return Subject.OTHER
    }

    /** Первое слово названия предмета в нижнем регистре (ё → е): «Человек и мир» → «человек»; нет слов — null. */
    fun firstWord(name: String): String? =
        name.lowercase().replace('ё', 'е').split(Regex("[^\\p{L}]+")).firstOrNull { it.isNotEmpty() }
}
