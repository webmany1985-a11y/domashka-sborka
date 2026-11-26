package by.semya.domashka.core.book

import by.semya.domashka.core.Language

/** Язык книги: по метаданным, иначе по буквам (і, ў — только в белорусском). */
object BookLanguage {

    /** «be», «be-BY», «bel» → BE; «ru», «rus» → RU; остальное (en, uk, пусто) — null: решают буквы. */
    fun fromMetadata(tag: String?): Language? {
        val code = tag?.trim()?.lowercase()?.substringBefore('-')?.substringBefore('_') ?: return null
        return when (code) {
            "be", "bel", "bel-by" -> Language.BE
            "ru", "rus" -> Language.RU
            else -> null
        }
    }

    /** По первым ~20 000 знакам: доля белорусских букв (і, ў) среди кириллицы не меньше 0,5 % и их не меньше трёх. */
    fun fromText(text: String): Language {
        var cyrillic = 0
        var belarusian = 0
        val limit = minOf(text.length, SAMPLE)
        for (i in 0 until limit) {
            val c = text[i]
            if (c in 'Ѐ'..'ӿ') {
                cyrillic++
                if (c == 'і' || c == 'І' || c == 'ў' || c == 'Ў') belarusian++
            }
        }
        return if (belarusian >= 3 && belarusian * 200 >= cyrillic) Language.BE else Language.RU
    }

    fun detect(metadataTag: String?, text: String): Language =
        fromMetadata(metadataTag) ?: fromText(text)

    private const val SAMPLE = 20_000
}
