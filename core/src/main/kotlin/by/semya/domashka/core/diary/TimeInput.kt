package by.semya.domashka.core.diary

/**
 * Ввод времени урока без двоеточия (задача 2026-11-12-domashka-uchenik-domoj-vremya-sinhron): на телефоне Ивана (прошивка)
 * поле с цифровой клавиатурой открывало набор номера — двоеточия там нет, урок не добавлялся. Теперь двоеточие
 * ставится само: «1430» → «14:30», «0830» → «08:30», «830» → «8:30»; точка, запятая, пробел, дефис — как двоеточие.
 */
object TimeInput {
    private val SEPARATORS = setOf('.', ',', ' ', '-', ':')

    /** Что показать в поле после нажатия: только цифры и одно двоеточие, двоеточие подставляется само. */
    fun typing(raw: String): String {
        val cleaned = buildString {
            for (c in raw) when {
                c.isDigit() -> append(c)
                c in SEPARATORS && !contains(':') && isNotEmpty() -> append(':')
            }
        }
        if (cleaned.contains(':')) {
            val (h, m) = cleaned.split(':', limit = 2)
            return h.take(2) + ":" + m.take(2)
        }
        val d = cleaned.take(4)
        return when {
            d.length == 4 -> d.substring(0, 2) + ":" + d.substring(2)
            // «830»: часов больше 23 не бывает, значит «8:30» (а «143» — ещё набирают «14:30»)
            d.length == 3 && d[0] >= '3' -> d.substring(0, 1) + ":" + d.substring(1)
            else -> d
        }
    }

    /** Время «ЧЧ:ММ» из того, что вписано (с двоеточием или без); не время — null. */
    fun normalize(raw: String?): String? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        val t = typing(s)
        val (h, m) = when {
            t.contains(':') -> t.substringBefore(':') to t.substringAfter(':')
            t.length <= 2 -> t to "00" // «9» → 09:00, «14» → 14:00
            t.length == 3 -> t.substring(0, 1) to t.substring(1) // «130» → 01:30
            else -> return null
        }
        if (h.isEmpty() || m.length != 2) return null
        val hh = h.toIntOrNull() ?: return null
        val mm = m.toIntOrNull() ?: return null
        if (hh > 23 || mm > 59) return null
        return "%02d:%02d".format(hh, mm)
    }
}
