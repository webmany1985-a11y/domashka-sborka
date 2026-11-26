package by.semya.domashka.core.eschools

// Каркас задачи 2026-10-21-domashka-dva-uchenika (arhitektura).
// Реализация клиента (порядок входа, шаги загрузки недели), транспорт на HttpURLConnection в :app,
// синхронизация и журнал — dannye. Порядок входа и поля ответов — по открытому клиенту
// github.com/nadaroot/dnevnik, src/lib/eschools/client.ts (чужой код, по документации не сверено).

/**
 * Один HTTP-запрос к schools.by / diary.e-schools.by / oauth.rios.unibel.by.
 * [headers] — как есть (Cookie, Authorization, Content-Type…). [body] — уже закодированное тело.
 */
class EschoolsRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
) {
    // Заголовки несут токен и куки, тело входа — пароль: в журнал/исключения через toString не попадают
    override fun toString(): String = "$method ${url.substringBefore('?')}"
}

/**
 * Ответ как есть: код, ВСЕ заголовки (имя → значения; Set-Cookie бывает несколько) и тело
 * (тело ошибки — тоже). Перенаправление (3xx) не выполняется транспортом, а возвращается сюда:
 * вход через РИОС идёт цепочкой 302 с куками на каждом шаге.
 */
class EschoolsResponse(
    val code: Int,
    val headers: Map<String, List<String>>,
    val body: String,
) {
    /** Первое значение заголовка без учёта регистра имени. */
    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()

    /** Адрес перенаправления (Location) как пришёл — может быть относительным. */
    val location: String? get() = header("Location")

    /** Куки из всех Set-Cookie: имя → значение (атрибуты после `;` отброшены). */
    val setCookies: List<Pair<String, String>>
        get() = headers.entries.filter { it.key.equals("Set-Cookie", ignoreCase = true) }
            .flatMap { it.value }
            .mapNotNull { raw ->
                val pair = raw.substringBefore(';')
                val name = pair.substringBefore('=').trim()
                if ('=' !in pair || name.isEmpty()) null else name to pair.substringAfter('=').trim()
            }

    override fun toString(): String = "HTTP $code"
}

/**
 * Транспорт. Реализация — :app (HttpURLConnection, `instanceFollowRedirects = false`, только HTTPS,
 * тайм-ауты), в тестах — записанные ответы. Куки транспорт НЕ хранит: ими управляет клиент
 * ([EschoolsCookies]), потому что у РИОС и дневника разные наборы.
 */
interface EschoolsHttp {
    /** @throws EschoolsException kind = NETWORK, если связи нет. Код ответа любой — не исключение. */
    suspend fun send(request: EschoolsRequest): EschoolsResponse
}

/** Куки одного сайта: имя → значение. Не потокобезопасно — один вход, один экземпляр. */
class EschoolsCookies {
    private val map = LinkedHashMap<String, String>()

    fun add(response: EschoolsResponse): EschoolsCookies {
        response.setCookies.forEach { (k, v) -> map[k] = v }
        return this
    }

    fun put(name: String, value: String) { map[name] = value }

    operator fun get(name: String): String? = map[name]

    /** Значение заголовка Cookie; пусто — кук нет. */
    fun header(): String = map.entries.joinToString("; ") { "${it.key}=${it.value}" }

    override fun toString(): String = "EschoolsCookies(${map.keys})"
}

/** Каким путём вошли. */
enum class EschoolsLoginRoute {
    /** Ученик через РИОС SSO (oauth.rios.unibel.by) → auth_token дневника. */
    STUDENT_RIOS,
    /** Родитель: POST diary.e-schools.by/api/v1/auth/login/parent → auth_token. */
    PARENT,
    /** Старый портал schools.by/login (csrfmiddlewaretoken) → куки sessionid; уроки — разметкой страницы. */
    PORTAL,
}

/**
 * Сессия. Для API — [token] (заголовок Authorization как есть, без «Bearer»); для портала — [portalCookies].
 * Секреты: в журнал и toString не попадают; сохраняется только [token] через PupilSecrets.
 */
class EschoolsSession(
    val route: EschoolsLoginRoute,
    val token: String? = null,
    val portalCookies: String? = null,
) {
    override fun toString(): String = "EschoolsSession($route)"
}

/** Урок недели из дневника. */
data class EschoolsLesson(
    /** День урока ISO `ГГГГ-ММ-ДД`. */
    val date: String,
    /** Номер урока в дне; null — сервер не дал. */
    val number: Int?,
    /** Начало «ЧЧ:ММ»; null — сервер не дал. */
    val startTime: String?,
    /** Название предмета как в дневнике. */
    val subjectTitle: String,
    /** Домашнее задание; null или пусто — не задано. */
    val homework: String?,
    /** Отметка строкой («9», «зач», «н»); null — нет. */
    val mark: String?,
    /** Тема урока; null — нет. */
    val topic: String?,
    /** lesson_uuid сервера; null — нет. */
    val lessonId: String? = null,
    /** teacher_id учителя урока; ФИО — по [EschoolsWeek.teachers]. */
    val teacherId: String? = null,
    /** Сообщение учителя к уроку (`message`); null или пусто — нет. */
    val message: String? = null,
    /** Комментарий к отметке (`lesson_mark.comment`). */
    val markComment: String? = null,
    /** К уроку прикреплены файлы или ссылки (`has_attachments_or_links`). */
    val hasAttachments: Boolean = false,
    /** lesson_template_id — связь с ячейкой расписания класса (кабинет, звонок). */
    val templateId: String? = null,
    /** Замена урока (`substitution`); null — замены нет. Форма заполненного поля не видна (29.10.2026). */
    val substitution: String? = null,
)

/** Ячейка расписания класса: конец урока «ЧЧ:ММ» и кабинет («каб. 101, корпус Г»); null — не пришло. */
data class EschoolsSlot(val endTime: String?, val room: String?)

/** Расписание класса на неделю: по «день|№|lesson_template_id» (подгруппы) и по (день недели 1–7, № урока). */
data class EschoolsTimetable(
    val byTemplate: Map<String, EschoolsSlot> = emptyMap(),
    val byDayNumber: Map<Pair<Int, Int>, EschoolsSlot> = emptyMap(),
)

/** Прикреплённый к уроку файл или ссылка. [link] у файла живёт секунды (X-Amz-Expires=10, 28.10.2026) — скачивать сразу. */
data class EschoolsAttachment(val name: String, val size: Long?, val link: String, val isLink: Boolean = false)

/** Клиент дневника schools.by. Реализация — dannye (`HttpEschoolsClient` в :core поверх [EschoolsHttp]). */
interface EschoolsClient {
    /**
     * Вход: ученик через РИОС → родитель → старый портал (первый удавшийся).
     * @throws EschoolsException BAD_CREDENTIALS — логин/пароль не подошли ни к одному пути (текст — последнего
     *   содержательного отказа); NETWORK; SERVER; PARSE (форма входа изменилась).
     */
    suspend fun login(login: String, password: String): EschoolsSession

    /**
     * Уроки недели, в которую входит [anyDayIso]: профиль → класс → недели года → уроки недели.
     * @throws EschoolsException SESSION_EXPIRED — токен не принят (войти заново); NOT_LINKED — у аккаунта
     *   нет школы/класса/ученика; PARSE — ответ не разобран ([EschoolsException.rawBody] — тело для журнала).
     */
    suspend fun weekLessons(session: EschoolsSession, anyDayIso: String): List<EschoolsLesson>

    /**
     * То же, что [weekLessons], плюс ФИО и класс из профиля сервера (если пришли). [pupilName] — имя ученика
     * в приложении: при родительском входе по нему выбирается ребёнок из профиля родителя.
     */
    suspend fun weekData(session: EschoolsSession, anyDayIso: String, pupilName: String? = null): EschoolsWeek =
        EschoolsWeek(weekLessons(session, anyDayIso))

    /** Файлы и ссылки урока [lessonId] со свежими (секундными) ссылками на скачивание. */
    suspend fun lessonAttachments(session: EschoolsSession, pupilName: String?, lessonId: String): List<EschoolsAttachment> =
        throw EschoolsException(EschoolsException.Kind.UNSUPPORTED, "Файлы урока этим способом входа не загружаются.")
}

/** Уроки недели и то, что сервер сообщил об ученике. */
data class EschoolsWeek(
    val lessons: List<EschoolsLesson>,
    /** ФИО из профиля сервера; null — не пришло. */
    val studentName: String? = null,
    /** Класс из профиля сервера («3Б»); null — не пришёл. */
    val className: String? = null,
    /** Учебной недели на этот день в дневнике нет — каникулы; уроков нет, и это не ошибка. */
    val holiday: Boolean = false,
    /** teacher_id → ФИО из предметов ученика (`…/students/{id}/classes/{id}/subjects`). */
    val teachers: Map<String, String> = emptyMap(),
    /** Конец урока и кабинет из расписания класса; пусто — не загрузилось. */
    val timetable: EschoolsTimetable = EschoolsTimetable(),
    /** Номера школы, класса, ученика и недели — для разделов e-schools ([EschoolsSections]); null — не известны. */
    val ids: EschoolsSiteScan.Ids? = null,
)

/**
 * Ошибка обмена со schools.by; [message] — понятный текст по-русски для экрана.
 * [rawBody] — тело ответа, который не разобрался (только для журнала: перед записью — SecretRedactor
 * и вырезание пароля/токена; в исключение не попадают тела ответов входа с паролем).
 */
class EschoolsException(
    val kind: Kind,
    message: String,
    cause: Throwable? = null,
    val rawBody: String? = null,
    /** Какой запрос дал [rawBody]: «GET https://… → HTTP 200». Для журнала; пароля тут нет. */
    val rawUrl: String? = null,
) : Exception(message, cause) {
    /** Та же ошибка с указанием запроса (разбор ответа не знает адреса). */
    fun withUrl(url: String): EschoolsException =
        if (rawUrl != null) this else EschoolsException(kind, message.orEmpty(), cause, rawBody, url)

    /** MAINTENANCE — сайт закрыт на регламентные работы (страница «Регламентные работы» вместо ответа, 29.10.2026). */
    enum class Kind { NETWORK, BAD_CREDENTIALS, SESSION_EXPIRED, NOT_LINKED, SERVER, PARSE, UNSUPPORTED, MAINTENANCE }
}
