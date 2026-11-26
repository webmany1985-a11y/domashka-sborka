package by.semya.domashka.core.eschools

import by.semya.domashka.core.journal.SecretRedactor

/**
 * Что можно писать в журнал из ответов schools.by / diary.e-schools.by / РИОС. Вырезаются: пароль и
 * токены (буквально и по виду), `auth_token`, `login` (логин родителя в профиле — журнал 28.10.2026), `__RequestVerificationToken`, csrf-поля, куки, `data=` и
 * `token=` в адресах. Ещё вырезаются идентификаторы профиля, школы, ученика и класса (`profile_id`,
 * `school_id`, `student_id`, `id`, `uuid` в JSON; числовые и uuid-сегменты пути после `/schools/`,
 * `/students/`, `/classes/`, `data_for_login/`): по схеме открытого клиента client.ts (166–174) из них
 * собирается токен входа base64("profile:school:student"), то есть журнал с ними — это вход в дневник
 * ребёнка. Длина — до [LIMIT] знаков (после вырезания, чтобы половинка секрета не осталась).
 * Тело ответа с уроками в журнале остаётся: так решено ради настройки разбора. Личные данные людей — ФИО,
 * телефон, почта, код, дата рождения, адрес — вырезаются (29.10.2026: в журнале остались ФИО и телефон родителя
 * из ответа о законном представителе): по имени поля, имя (`name`) — в объекте, где есть фамилия, и любой
 * белорусский номер телефона в тексте.
 */
object EschoolsLogRedactor {
    const val LIMIT = 20_000
    private const val MASK = SecretRedactor.MASK

    private val JSON_SECRET = Regex(
        """(?i)("[\w.\-]*(?:token|password|passwd|secret|sessionid|cookie|csrf|parent_code|invite_code|login)[\w.\-]*"\s*:\s*)"(?:[^"\\]|\\.)*"""",
    )
    private val JSON_PERSON = Regex(
        """(?i)("(?:surname|patronymic|full_name|fullname|first_name|last_name|middle_name|contact_number|phone|phone_number|mobile|email|e_mail|code|birth_date|birthday|date_of_birth|address|personal_number|passport[\w]*)"\s*:\s*)(?:"(?:[^"\\]|\\.)*"|-?[\w.\-]+)""",
    )
    /** Плоский объект с фамилией — в нём `name` это имя человека. */
    private val PERSON_OBJECT = Regex("""\{[^{}]*"surname"[^{}]*\}""")
    private val JSON_NAME = Regex("""("name"\s*:\s*)"(?:[^"\\]|\\.)*"""")
    private val PHONE = Regex("""\+?375[\s\-()]*\d{2}[\s\-()]*\d{3}[\s\-]*\d{2}[\s\-]*\d{2}""")

    /** `"profile_id": "…"`, `"id": 123`, `"school_id": 5`, `"uuid": "…"` — строка или число. */
    private val JSON_ID = Regex(
        """(?i)("(?:[\w.\-]*_)?(?:id|uuid)"\s*:\s*)(?:"(?:[^"\\]|\\.)*"|-?[\w.\-]+)""",
    )
    /** Сегмент пути-идентификатор: с цифрой внутри (число, uuid), чтобы слово `classes` в конце адреса осталось. */
    private val PATH_ID = Regex("""(?i)((?:/(?:schools|students|classes)|data_for_login)/)(?=[\w\-]*\d)[\w\-]+""")
    private val INPUT_TAG = Regex("""<input\b(?:[^>"']|"[^"]*"|'[^']*')*>""", RegexOption.IGNORE_CASE)
    private val SENSITIVE_NAME = Regex("""(?i)name\s*=\s*["']?[\w.\-]*(?:token|password|passwd|csrf|secret)[\w.\-]*""")
    private val VALUE_ATTR = Regex("""(?i)\bvalue\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)""")
    private val COOKIE_LINE = Regex("""(?i)\b((?:set-)?cookie\s*:\s*)[^\r\n]*""")
    private val COOKIE_NAMED = Regex(
        """(?i)(?<!\w)(sessionid|csrftoken|cvrf_id|auth_token|\.AspNetCore\.[\w.\-]+|idsrv[\w.\-]*)=[^;\s"'<>&]+""",
    )
    private val PARAM = Regex(
        """(?i)\b((?:[\w.]*(?:token|password|passwd|secret|sessionid)[\w.]*|data|code|state)=)[^&\s"'<>;]+""",
    )
    private val JSON_STRING_VALUE = Regex(""":\s*"(?:[^"\\]|\\.)*"""")

    fun redact(text: String, secrets: List<String> = emptyList()): String {
        var t = text
        for (s in secrets) if (s.length >= 4) t = t.replace(s, MASK)
        t = JSON_SECRET.replace(t) { it.groupValues[1] + "\"$MASK\"" }
        t = JSON_ID.replace(t) { it.groupValues[1] + "\"$MASK\"" }
        t = PERSON_OBJECT.replace(t) { o -> JSON_NAME.replace(o.value) { it.groupValues[1] + "\"$MASK\"" } }
        t = JSON_PERSON.replace(t) { it.groupValues[1] + "\"$MASK\"" }
        t = PHONE.replace(t, MASK)
        t = PATH_ID.replace(t) { it.groupValues[1] + MASK }
        t = INPUT_TAG.replace(t) { m ->
            if (SENSITIVE_NAME.containsMatchIn(m.value)) VALUE_ATTR.replace(m.value, "value=\"$MASK\"") else m.value
        }
        t = COOKIE_LINE.replace(t) { it.groupValues[1] + MASK }
        t = COOKIE_NAMED.replace(t) { it.groupValues[1] + "=" + MASK }
        t = PARAM.replace(t) { it.groupValues[1] + MASK }
        t = SecretRedactor.redact(t)
        return if (t.length <= LIMIT) t else t.take(LIMIT) + "… (обрезано, всего ${t.length} знаков)"
    }

    /**
     * Начало длинного ответа до очистки: в журнал всё равно идёт не больше [LIMIT] знаков, а очищать мегабайты
     * (список всех школ) — секунды на каждом выражении. Запас втрое: вырезание секретов укорачивает текст, а
     * половинка секрета на месте среза в журнал не попадёт — после очистки остаётся только первые [LIMIT].
     */
    fun head(text: String): String = if (text.length <= LIMIT * 3) text else text.take(LIMIT * 3)

    /** JSON с заменёнными строковыми значениями («…»): видна форма ответа, личных данных нет. */
    fun skeleton(json: String): String = JSON_STRING_VALUE.replace(json, ": \"…\"")
}
