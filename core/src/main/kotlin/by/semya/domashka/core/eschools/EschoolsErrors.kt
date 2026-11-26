package by.semya.domashka.core.eschools

/** Тексты ошибок обмена со schools.by для экрана — по-русски, без паролей и технических подробностей. */
object EschoolsErrors {
    const val NO_CREDENTIALS = "Впишите логин и пароль schools.by в профиле ученика."

    /**
     * @param logged ответ сервера записан в журнал — об этом говорится в тексте.
     */
    fun userText(e: EschoolsException, logged: Boolean): String {
        val detail = e.message.orEmpty().trim()
        val log = if (logged) " Ответ сервера записан в журнал (без паролей) — его можно отправить разработчику." else ""
        return when (e.kind) {
            EschoolsException.Kind.NETWORK ->
                detail.ifEmpty { "Нет связи со schools.by. Проверьте интернет и попробуйте ещё раз." }
            EschoolsException.Kind.BAD_CREDENTIALS ->
                (detail.ifEmpty { "Неверный логин или пароль." }.trimEnd('.') + ". Проверьте логин и пароль в профиле ученика.") + log
            EschoolsException.Kind.SESSION_EXPIRED ->
                "Сессия schools.by истекла, и войти заново не удалось. Попробуйте ещё раз."
            EschoolsException.Kind.NOT_LINKED ->
                detail.ifEmpty { "Аккаунт не привязан к школе или классу." } + log
            EschoolsException.Kind.SERVER ->
                "Сервер schools.by ответил ошибкой" + (if (detail.isEmpty()) "." else ": $detail".trimEnd('.') + ".") + " Попробуйте позже." + log
            EschoolsException.Kind.PARSE ->
                "Не удалось разобрать ответ schools.by (" + detail.ifEmpty { "формат изменился" }.trimEnd('.') + ")." + log
            EschoolsException.Kind.MAINTENANCE ->
                "На e-schools идут регламентные работы — сайт временно не работает. Дневник обновится сам, когда работы " +
                    "закончатся; логин и пароль менять не нужно."
            EschoolsException.Kind.UNSUPPORTED ->
                detail.ifEmpty { "Этот способ входа пока не поддерживается." }
        }
    }
}
