package by.semya.domashka.ui.viewmodel


/**
 * Литература при ручном добавлении записи (сборка 76): предмет «Литературное чтение» уточняется — русская или
 * белорусская. Название уходит в запись: по нему подбирается учебник и язык проверки (белорусская — па-беларуску).
 */
object LiteratureNames {
    const val READING = "Литературное чтение"
    const val RUSSIAN = "Русская литература"
    const val BELARUSIAN = "Беларуская літаратура"
    val CHOICES = listOf(READING, RUSSIAN, BELARUSIAN)

    /** Какой из вариантов соответствует названию записи; незнакомое или пустое — «Литературное чтение». */
    fun selected(name: String): String {
        val n = name.lowercase().replace('ё', 'е')
        return when {
            n.isBlank() -> READING
            "белар" in n || "белор" in n || "літарат" in n -> BELARUSIAN
            "рус" in n -> RUSSIAN
            else -> READING
        }
    }
}
