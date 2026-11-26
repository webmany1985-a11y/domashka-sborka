package by.semya.domashka.ui.viewmodel

import by.semya.domashka.core.settings.PinCheck
import by.semya.domashka.core.settings.Settings
import by.semya.domashka.storage.SecureStore
import by.semya.domashka.storage.SettingsStore
import kotlinx.coroutines.flow.StateFlow
import java.security.SecureRandom

// SettingsStore и SecureStore — конкретные классы с Android внутри. ViewModel
// знает только эти узкие интерфейсы; в тестах подставляются поддельные.

interface SettingsSource {
    val settings: StateFlow<Settings>
    fun update(transform: (Settings) -> Settings)
}

interface SecretsSource {
    val encryptionWorks: Boolean
    fun hasApiKey(): Boolean

    /** Сохранённый ключ — только для проверки модели; на экран не выводится. */
    fun apiKey(): String?
    fun saveApiKey(value: String?): Boolean
    fun hasGithubToken(): Boolean
    fun saveGithubToken(value: String?): Boolean
}

class SettingsStoreSource(private val store: SettingsStore) : SettingsSource {
    override val settings: StateFlow<Settings> get() = store.settings
    override fun update(transform: (Settings) -> Settings) = store.update(transform)
}

class SecureStoreSecrets(private val store: SecureStore) : SecretsSource {
    override val encryptionWorks: Boolean get() = store.encryptionWorks
    override fun hasApiKey() = store.hasApiKey()
    override fun apiKey() = store.apiKey
    override fun saveApiKey(value: String?) = store.saveApiKey(value)
    override fun hasGithubToken() = store.hasGithubToken()
    override fun saveGithubToken(value: String?) = store.saveGithubToken(value)
}

/** Хэширование ПИН — интерфейс над [PinCheck], чтобы тестировать без его реализации. */
interface PinChecker {
    fun hash(pin: String, salt: String): String
    fun matches(pin: String, salt: String, hash: String): Boolean
}

object CorePinChecker : PinChecker {
    override fun hash(pin: String, salt: String) = PinCheck.hash(pin, salt)
    override fun matches(pin: String, salt: String, hash: String) = PinCheck.matches(pin, salt, hash)
}

/**
 * Settings.pinHash — одна строка, а PinCheck требует отдельную соль, поэтому
 * в строке хранится «соль:хэш». Соль — 16 случайных байт в шестнадцатеричном
 * виде (двоеточия в ней нет, делим по первому).
 */
class PinVault(
    private val checker: PinChecker,
    private val newSalt: () -> String = ::randomSalt,
) {
    fun create(pin: String): String {
        val salt = newSalt()
        return "$salt:${checker.hash(pin, salt)}"
    }

    fun verify(pin: String, stored: String): Boolean {
        val i = stored.indexOf(':')
        if (i <= 0) return false
        return checker.matches(pin, stored.substring(0, i), stored.substring(i + 1))
    }

    private companion object {
        fun randomSalt(): String =
            ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    }
}
