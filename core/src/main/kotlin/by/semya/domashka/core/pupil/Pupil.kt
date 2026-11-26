package by.semya.domashka.core.pupil

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

// Каркас задачи 2026-10-21-domashka-dva-uchenika (arhitektura).
// Профили и переключатель — interfeys; пароль и токен schools.by — PupilSecrets (в :app на SecureStore).

/**
 * Ученик. [id] — латиница, цифры и дефис: из него строятся имена файлов дневника и истории
 * ([PupilDataStores]). Первый ученик, созданный при обновлении из прежнего имени ребёнка, имеет
 * id [FIRST_ID], и его дневник и история — прежние `diary.json` и `history.json`.
 */
@Serializable
data class Pupil(
    val id: String,
    /** Имя для обращения модели и для JARVIS («Иван», «Анна»). */
    val name: String,
    /** Класс как вписал родитель («3 «Б»»); свободное поле. */
    val className: String = "",
    /**
     * Логин schools.by (ученика или родителя — порядок входа перебирает оба). Не секрет: показывается
     * в поле настроек. Пароль сюда не входит — только [PupilSecrets].
     */
    val schoolsLogin: String = "",
    val createdAt: Long = 0,
) {
    companion object {
        /** id ученика, созданного из прежнего `Settings.childName` при первом запуске после обновления. */
        const val FIRST_ID = "1"

        /** Имя по умолчанию, если прежнее имя пустое (указание пользователя 06.10.2026). */
        const val DEFAULT_NAME = "Иван"

        private val ID_PATTERN = Regex("[A-Za-z0-9-]{1,64}")

        fun isValidId(id: String): Boolean = ID_PATTERN.matches(id)
    }
}

/**
 * Ученики и выбранный ученик. Всегда есть хотя бы один ученик; [selected] всегда из [pupils].
 * Все изменения атомарно пишутся в файл до обновления потоков.
 */
interface PupilStore {
    /** Ученики в порядке добавления. */
    val pupils: StateFlow<List<Pupil>>

    /** Выбранный ученик — по нему работают дневник, история и обращение модели к ребёнку. */
    val selected: StateFlow<Pupil>

    /** Новый ученик (id — новый UUID). Пустое имя — [PupilStoreException]. @return созданный ученик. */
    suspend fun add(name: String, className: String = "", schoolsLogin: String = ""): Pupil

    /** Заменить поля ученика с тем же id (id не меняется). Неизвестный id — ничего. */
    suspend fun update(pupil: Pupil)

    /**
     * Убрать ученика из списка. Последнего убрать нельзя — [PupilStoreException]. Убран выбранный —
     * выбирается первый оставшийся. Файлы его дневника и истории НЕ удаляются (данные не теряются
     * молча); пароль и токен удаляет вызывающий через [PupilSecrets.clear].
     */
    suspend fun remove(id: String)

    /** Выбрать ученика. Неизвестный id — ничего. */
    suspend fun select(id: String)
}

/** Операция с учениками не удалась; [message] — понятный текст по-русски. */
class PupilStoreException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Секреты schools.by на ученика. Реализация — :app `SecureStore` (EncryptedSharedPreferences);
 * в открытые настройки, файл учеников и журнал не попадают. Всё блокирующее — звать не с главного потока.
 */
interface PupilSecrets {
    fun schoolsPassword(pupilId: String): String?

    /** true — легло и читается обратно; null/пусто — удалить. */
    fun saveSchoolsPassword(pupilId: String, value: String?): Boolean

    /** Токен сессии diary.e-schools.by (`auth_token`), чтобы не входить каждый раз; null — нет. */
    fun schoolsToken(pupilId: String): String?

    fun saveSchoolsToken(pupilId: String, value: String?): Boolean

    /** Удалить пароль и токен ученика (при удалении ученика). */
    fun clear(pupilId: String) {
        saveSchoolsPassword(pupilId, null)
        saveSchoolsToken(pupilId, null)
    }

    /** Все сохранённые пароли и токены — для вырезания из журнала (SecretRedactor). */
    fun allSecrets(pupilIds: List<String>): List<String> =
        pupilIds.flatMap { listOfNotNull(schoolsPassword(it), schoolsToken(it)) }
}
