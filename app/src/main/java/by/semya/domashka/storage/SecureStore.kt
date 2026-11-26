package by.semya.domashka.storage

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Секреты: ключ облачной службы и токен GitHub для обновлений (критерий 10).
 *
 * Перенесено из JARVIS (prilozheniya/jarvis/.../core/SecureStore.kt) и
 * упрощено: приложение новое, переносить из открытых настроек нечего, поэтому
 * оба секрета живут ТОЛЬКО в EncryptedSharedPreferences (мастер-ключ — в
 * Keystore телефона). Не открылось шифрованное хранилище — секрет не
 * сохраняется (save* возвращает false), в открытые настройки он не падает.
 *
 * Сохранённое значение на экран не возвращается: экрану достаточно has*().
 */
class SecureStore private constructor(context: Context) : by.semya.domashka.core.pupil.PupilSecrets {

    private val appContext = context.applicationContext

    /** null — Keystore не открылся (бывает после переустановок); приложение работает дальше. */
    private val encrypted: SharedPreferences? by lazy { openEncrypted() }

    /** Работает ли шифрование — показать родителю в настройках. */
    val encryptionWorks: Boolean get() = encrypted != null

    val apiKey: String? get() = read(KEY_API)
    fun hasApiKey(): Boolean = apiKey != null
    /** true — легло и читается обратно. null/пусто — удалить. */
    fun saveApiKey(value: String?): Boolean = save(KEY_API, value)

    val githubToken: String? get() = read(KEY_GITHUB)
    fun hasGithubToken(): Boolean = githubToken != null
    fun saveGithubToken(value: String?): Boolean = save(KEY_GITHUB, value)

    /** Семейный вход в Qwen (почта и пароль; сборка 35): «Домашка» входит на chat.qwen.ai сама. */
    val qwenEmail: String? get() = read(KEY_QWEN_EMAIL)
    val qwenPassword: String? get() = read(KEY_QWEN_PASSWORD)
    fun saveQwen(email: String?, password: String?): Boolean = save(KEY_QWEN_EMAIL, email) and save(KEY_QWEN_PASSWORD, password)

    /** Вход в DeepSeek (сборка 50): почта и пароль, «Домашка» входит на chat.deepseek.com сама. */
    val deepseekEmail: String? get() = read(KEY_DS_EMAIL)
    val deepseekPassword: String? get() = read(KEY_DS_PASSWORD)
    fun saveDeepseek(email: String?, password: String?): Boolean = save(KEY_DS_EMAIL, email) and save(KEY_DS_PASSWORD, password)

    /** Ключ к репозиторию места детей (сборка 34) — отдельный от ключа обновлений: доступ только к этому репозиторию. */
    val mestoToken: String? get() = read(KEY_MESTO)
    fun saveMestoToken(value: String?): Boolean = save(KEY_MESTO, value)

    // Пароль и токен schools.by на ученика (задача 2026-10-21): ключи `schools_password_<id>`, `schools_token_<id>`
    override fun schoolsPassword(pupilId: String): String? = read(KEY_SCHOOLS_PASSWORD + pupilId)
    override fun saveSchoolsPassword(pupilId: String, value: String?): Boolean = save(KEY_SCHOOLS_PASSWORD + pupilId, value)
    override fun schoolsToken(pupilId: String): String? = read(KEY_SCHOOLS_TOKEN + pupilId)
    override fun saveSchoolsToken(pupilId: String, value: String?): Boolean = save(KEY_SCHOOLS_TOKEN + pupilId, value)

    private fun read(key: String): String? {
        val store = encrypted ?: return null
        // Расшифровка падает, если мастер-ключ в Keystore сменился: тогда
        // секрет считается не заданным, родитель введёт его заново
        return runCatching { store.getString(key, null) }
            .getOrElse { error ->
                Log.w(TAG, "Секрет не прочитался: ${error::class.simpleName}")
                null
            }
            ?.takeIf { it.isNotBlank() }
    }

    /** Запись с проверкой обратным чтением: commit() не гарантирует расшифровку. */
    private fun save(key: String, value: String?): Boolean {
        val store = encrypted ?: return false
        val expected = value?.trim()?.takeIf { it.isNotBlank() }
        return runCatching {
            val edit = store.edit()
            if (expected == null) edit.remove(key) else edit.putString(key, expected)
            edit.commit() && read(key) == expected
        }.getOrElse { error ->
            // Только тип ошибки: текст мог бы содержать значение
            Log.w(TAG, "Секрет не сохранился: ${error::class.simpleName}")
            false
        }
    }

    /**
     * Три попытки с нарастающей паузой (Keystore сразу после загрузки телефона
     * отвечает разовой ошибкой). Если и после них Keystore недоступен
     * (KeyStoreException, ProviderException) — это временно: файл не трогаем,
     * секреты просто не читаются до следующего запуска. Очищаем файл, только
     * если он именно не расшифровывается (мастер-ключ сброшен): тогда секреты
     * вводятся заново, но хранилище не остаётся недоступным навсегда.
     */
    private fun openEncrypted(): SharedPreferences? {
        create()?.let { return it }
        for (delay in longArrayOf(RETRY_DELAY_MS, RETRY_DELAY_LONG_MS)) {
            runCatching { Thread.sleep(delay) }
            create()?.let { return it }
        }
        if (lastError.isKeystoreUnavailable()) {
            Log.w(TAG, "Keystore временно недоступен — файл не трогаю")
            return null
        }
        if (secureFileHasData()) {
            Log.w(TAG, "Шифрованное хранилище не расшифровывается — очищаю, секреты вводятся заново")
        }
        runCatching { appContext.deleteSharedPreferences(SECURE_FILE) }
        return create()
    }

    private fun secureFileHasData(): Boolean = runCatching {
        appContext.getSharedPreferences(SECURE_FILE, Context.MODE_PRIVATE)
            .all.keys.any { !it.startsWith(KEYSET_PREFIX) }
    }.getOrDefault(true)

    /** Последняя ошибка открытия — по ней отличаем «Keystore занят» от «не расшифровывается». */
    @Volatile private var lastError: Throwable? = null

    private fun Throwable?.isKeystoreUnavailable(): Boolean {
        var e = this
        while (e != null) {
            if (e is java.security.KeyStoreException || e is java.security.ProviderException) return true
            e = e.cause
        }
        return false
    }

    private fun create(): SharedPreferences? = runCatching {
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            appContext,
            SECURE_FILE,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }.getOrElse { error ->
        lastError = error
        Log.w(TAG, "Не удалось открыть шифрованное хранилище: ${error::class.simpleName}")
        null
    }

    companion object {
        private const val TAG = "DomashkaSecure"
        private const val SECURE_FILE = "domashka_secure"
        private const val KEY_API = "api_key"
        private const val KEY_GITHUB = "github_token"
        private const val KEY_MESTO = "mesto_token"
        private const val KEY_QWEN_EMAIL = "qwen_email"
        private const val KEY_QWEN_PASSWORD = "qwen_password"
        private const val KEY_DS_EMAIL = "deepseek_email"
        private const val KEY_DS_PASSWORD = "deepseek_password"
        private const val KEY_SCHOOLS_PASSWORD = "schools_password_"
        private const val KEY_SCHOOLS_TOKEN = "schools_token_"
        private const val KEYSET_PREFIX = "__androidx_security_crypto"
        private const val RETRY_DELAY_MS = 50L
        private const val RETRY_DELAY_LONG_MS = 500L

        @Volatile
        private var instance: SecureStore? = null

        /** Один экземпляр на процесс: каждое открытие — обращение к Keystore. */
        fun get(context: Context): SecureStore =
            instance ?: synchronized(this) {
                instance ?: SecureStore(context).also { instance = it }
            }
    }
}
