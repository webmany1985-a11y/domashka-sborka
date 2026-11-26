package by.semya.domashka.storage

/**
 * Кому можно читать дневник через [DiaryContentProvider]. Чистая функция, проверяется без Android.
 *
 * Разрешение `CHITAT_DNEVNIK` — normal: его получает любое приложение, просто указав его в манифесте, а в
 * поставщике имена детей, отметки и итоги. Поэтому круг ограничен ещё и вызывающим:
 *  - JARVIS — пакет [JARVIS_PACKAGE] с подписью, отпечаток сертификата которой [JARVIS_CERT_SHA256];
 *  - root (uid 0) и shell (uid 2000) — запасной путь JARVIS: `content query` через root, когда обычное
 *    чтение не прошло;
 *  - само «Домашка» (свой uid).
 * Остальным — `SecurityException`: JARVIS так и отличает «нет доступа» от «дневник не ответил»
 * (DomashkaBridge.readDiary: SecurityException → чтение через root).
 */
internal object DiaryCallerPolicy {
    const val JARVIS_PACKAGE = "com.jarvis.assistant"

    /** SHA-256 сертификата подписи выпускной сборки JARVIS, строчные hex без разделителей (проверено 21.10.2026). */
    const val JARVIS_CERT_SHA256 = "d00e98d685bb818ce64865b39ae7483f379da0e6f5d7c30c06866d85f6b6d117"

    const val UID_ROOT = 0
    const val UID_SHELL = 2000

    /**
     * @param callingPackage пакет вызывающего по данным системы (`ContentProvider.getCallingPackage`); null — неизвестен
     * @param packagesOfUid пакеты, которым принадлежит [callingUid]
     * @param signerSha256 отпечатки сертификатов подписи пакета [callingPackage] (пусто — не удалось прочитать)
     */
    fun isAllowed(
        callingUid: Int,
        ownUid: Int,
        callingPackage: String?,
        packagesOfUid: List<String>,
        signerSha256: Set<String>,
    ): Boolean {
        if (callingUid == ownUid || callingUid == UID_ROOT || callingUid == UID_SHELL) return true
        if (callingPackage != JARVIS_PACKAGE) return false
        if (JARVIS_PACKAGE !in packagesOfUid) return false
        return JARVIS_CERT_SHA256 in signerSha256.map { it.lowercase() }
    }
}
