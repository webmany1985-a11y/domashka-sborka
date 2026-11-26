package by.semya.domashka.core.pupil

import by.semya.domashka.core.io.AtomicFiles
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Файл учеников `files/pupils.json`. [version] — версия формата; сейчас 1. */
@Serializable
internal data class PupilsFile(
    val version: Int = 1,
    val selectedId: String = Pupil.FIRST_ID,
    val pupils: List<Pupil> = emptyList(),
)

/**
 * Ученики в одном JSON-файле. Без Android.
 *
 * Перенос при обновлении (критерий 4): файла нет — создаётся единственный ученик с id [Pupil.FIRST_ID]
 * и именем [legacyName] (прежнее `Settings.childName`; пустое — «Иван»), он выбран, файл записывается.
 * Его дневник и история — прежние `diary.json` и `history.json` ([PupilDataStores]), так что записи
 * переходят к нему без переписывания файлов.
 *
 * Файл читается в конструкторе (он крошечный; так у потоков сразу верное значение, как у SettingsStore).
 * Повреждённый файл убирается в `pupils.bad-<время>.json`, ученики создаются заново тем же переносом —
 * дневник первого ученика при этом не теряется; прочие ученики поднимаются по найденным `diary-<id>.json` и
 * `history-<id>.json` с именами «Ученик 2», «Ученик 3»… (класс и логин schools.by не восстанавливаются).
 * Файл более новой версии не перезаписывается: читается как есть, изменения бросают [PupilStoreException].
 */
class FilePupilStore(
    private val file: File,
    legacyName: () -> String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : PupilStore {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var readOnly = false

    /** Куда убран повреждённый файл при чтении; null — всё было в порядке. */
    @Volatile
    var quarantinedTo: File? = null
        private set

    private val state: MutableStateFlow<PupilsFile>
    private val _pupils: MutableStateFlow<List<Pupil>>
    private val _selected: MutableStateFlow<Pupil>

    override val pupils: StateFlow<List<Pupil>> get() = _pupils
    override val selected: StateFlow<Pupil> get() = _selected

    init {
        val initial = readOrMigrate(legacyName)
        state = MutableStateFlow(initial)
        _pupils = MutableStateFlow(initial.pupils)
        _selected = MutableStateFlow(selectedOf(initial))
    }

    override suspend fun add(name: String, className: String, schoolsLogin: String): Pupil = change { f ->
        val clean = name.trim()
        if (clean.isEmpty()) throw PupilStoreException("Впишите имя ученика")
        val id = newId()
        if (!Pupil.isValidId(id) || f.pupils.any { it.id == id }) throw PupilStoreException("Не удалось завести ученика")
        val p = Pupil(id, clean, className.trim(), schoolsLogin.trim(), clock())
        f.copy(pupils = f.pupils + p) to p
    }

    override suspend fun update(pupil: Pupil) {
        change { f ->
            if (f.pupils.none { it.id == pupil.id }) return@change f to Unit
            val clean = pupil.copy(name = pupil.name.trim().ifEmpty { f.pupils.first { it.id == pupil.id }.name })
            f.copy(pupils = f.pupils.map { if (it.id == pupil.id) clean else it }) to Unit
        }
    }

    override suspend fun remove(id: String) {
        change { f ->
            if (f.pupils.none { it.id == id }) return@change f to Unit
            if (f.pupils.size == 1) throw PupilStoreException("Нельзя удалить единственного ученика")
            val rest = f.pupils.filterNot { it.id == id }
            val sel = if (f.selectedId == id) rest.first().id else f.selectedId
            PupilsFile(FORMAT_VERSION, sel, rest) to Unit
        }
    }

    override suspend fun select(id: String) {
        change { f -> (if (f.pupils.any { it.id == id }) f.copy(selectedId = id) else f) to Unit }
    }

    /** Изменение под замком: запись в файл, затем потоки. Не изменилось — файл не пишется. */
    private suspend fun <T> change(block: (PupilsFile) -> Pair<PupilsFile, T>): T = mutex.withLock {
        val old = state.value
        val (next, result) = block(old)
        if (next != old) {
            if (readOnly) throw PupilStoreException("Список учеников записан более новой версией приложения; обновите приложение")
            withContext(Dispatchers.IO) { write(next) }
            publish(next)
        }
        result
    }

    private fun publish(f: PupilsFile) {
        state.value = f
        _pupils.value = f.pupils
        _selected.value = selectedOf(f)
    }

    private fun selectedOf(f: PupilsFile): Pupil = f.pupils.firstOrNull { it.id == f.selectedId } ?: f.pupils.first()

    private fun readOrMigrate(legacyName: () -> String): PupilsFile {
        var corrupted = false
        val text = if (file.exists()) {
            try {
                file.readText(Charsets.UTF_8)
            } catch (e: IOException) {
                throw PupilStoreException("Не удалось прочитать список учеников", e)
            }
        } else ""
        if (text.isNotBlank()) {
            val parsed = try {
                json.decodeFromString(PupilsFile.serializer(), text)
            } catch (e: SerializationException) {
                null
            } catch (e: IllegalArgumentException) {
                null
            }
            if (parsed != null && parsed.version > FORMAT_VERSION && parsed.pupils.isNotEmpty()) {
                readOnly = true
                return parsed
            }
            val valid = parsed?.pupils?.filter { Pupil.isValidId(it.id) }?.distinctBy { it.id }
            if (parsed != null && !valid.isNullOrEmpty()) return parsed.copy(pupils = valid)
            quarantine()
            corrupted = true
        }
        val name = legacyName().trim().ifEmpty { Pupil.DEFAULT_NAME }
        val now = clock()
        // Список потерян, а файлы прочих учеников на месте: поднимаем их с временными именами, чтобы
        // их дневник не остался «сиротой» (имена родитель поправит в настройках)
        val others = if (corrupted) orphanPupilIds().mapIndexed { i, id -> Pupil(id, "Ученик ${i + 2}", createdAt = now) } else emptyList()
        val first = PupilsFile(
            FORMAT_VERSION, Pupil.FIRST_ID,
            listOf(Pupil(Pupil.FIRST_ID, name, createdAt = now)) + others,
        )
        // Не записалось (нет места) — работаем с первым учеником в памяти; запишется при первом изменении
        runCatching { write(first) }
        return first
    }

    /** id учеников по найденным `diary-<id>.json` и `history-<id>.json`, без первого; порядок — по давности файлов. */
    private fun orphanPupilIds(): List<String> {
        val dir = file.parentFile ?: return emptyList()
        val found = LinkedHashMap<String, Long>()
        for (f in dir.listFiles().orEmpty()) {
            val id = ORPHAN_FILE.matchEntire(f.name)?.groupValues?.get(1) ?: continue
            if (id == Pupil.FIRST_ID || !Pupil.isValidId(id)) continue
            found[id] = minOf(found[id] ?: Long.MAX_VALUE, f.lastModified())
        }
        return found.entries.sortedWith(compareBy({ it.value }, { it.key })).map { it.key }
    }

    private fun quarantine() {
        val bad = File(file.parentFile, "${file.nameWithoutExtension}.bad-${clock()}.json")
        if (runCatching { file.renameTo(bad) }.getOrDefault(false)) quarantinedTo = bad
        else throw PupilStoreException("Список учеников повреждён, и убрать файл не удалось")
    }

    private fun write(f: PupilsFile) {
        try {
            AtomicFiles.writeText(file, json.encodeToString(PupilsFile.serializer(), f.copy(version = FORMAT_VERSION)))
        } catch (e: IOException) {
            throw PupilStoreException("Не удалось сохранить список учеников (возможно, нет места)", e)
        }
    }

    private companion object {
        const val FORMAT_VERSION = 1
        val ORPHAN_FILE = Regex("""(?:diary|history)-([A-Za-z0-9-]{1,64})\.json""")
    }
}
