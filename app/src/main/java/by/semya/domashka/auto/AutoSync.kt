package by.semya.domashka.auto

import by.semya.domashka.core.auto.AutoTextbooks
import by.semya.domashka.core.auto.DiaryChanges
import by.semya.domashka.core.book.TextbookMatch
import by.semya.domashka.core.catalog.TextbookEntry
import by.semya.domashka.core.catalog.TextbookQuery
import by.semya.domashka.core.diary.DiaryEntry
import by.semya.domashka.core.diary.DiaryStore
import by.semya.domashka.core.eschools.SchoolsSync
import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalKind
import by.semya.domashka.core.journal.JournalSink
import by.semya.domashka.core.pupil.Pupil
import by.semya.domashka.core.pupil.PupilSecrets
import by.semya.domashka.core.pupil.PupilStore
import by.semya.domashka.ui.viewmodel.BookShelf
import by.semya.domashka.ui.viewmodel.TextbookDownloads
import by.semya.domashka.ui.viewmodel.TextbookSource
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.CancellationException

/** Уведомление родителю о новом в дневнике. */
fun interface ChangeNotifier {
    fun notify(pupil: Pupil, changes: List<DiaryChanges.Change>)
}

/** Когда последний раз выполнялась суточная часть (учебники) — по ученику. */
interface AutoSyncPrefs {
    fun lastDaily(pupilId: String): String?
    fun setLastDaily(pupilId: String, dayIso: String)
}

/**
 * Автообновление (задача 2026-10-22-domashka-avtoobnovlenie): для каждого ученика с логином и паролем
 * schools.by — текущая и следующая неделя дневника, уведомление о новых заданиях и отметках; раз в сутки —
 * учебники его класса по предметам дневника с портала (по любой сети — указание пользователя 22.10.2026).
 * Сбой у одного ученика или учебника не останавливает остальных; всё — в журнал.
 */
class AutoSync(
    private val pupils: PupilStore,
    private val secrets: PupilSecrets,
    private val diaryOf: (pupilId: String) -> DiaryStore,
    private val sync: SchoolsSync,
    private val catalog: TextbookSource,
    private val downloads: TextbookDownloads,
    private val shelf: BookShelf,
    private val notifier: ChangeNotifier,
    private val prefs: AutoSyncPrefs,
    private val journal: JournalSink,
    private val today: () -> LocalDate = LocalDate::now,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    data class Result(val pupils: Int, val changes: Int, val textbooksStarted: Int, val failures: Int)

    suspend fun run(): Result {
        var done = 0
        var changes = 0
        var started = 0
        var failures = 0
        for (pupil in pupils.pupils.value) {
            // Пропуск и успех — тоже в журнал: без записи не видно, обновлялся ли дневник (28.10.2026, после переустановки)
            if (pupil.schoolsLogin.isBlank() || secrets.schoolsPassword(pupil.id).isNullOrEmpty()) {
                log("Автообновление дневника: ${pupil.name}", "Пропущено: в профиле ученика нет логина или пароля schools.by", JournalKind.LESSON_EVENT)
                continue
            }
            try {
                val found = syncDiary(pupil)
                changes += found
                done++
                log("Автообновление дневника: ${pupil.name}", "Загружены текущая и следующая неделя, нового: $found", JournalKind.LESSON_EVENT)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                failures++
                log("Автообновление дневника: ${pupil.name}", e.message ?: e.javaClass.simpleName, JournalKind.ERROR)
                continue
            }
            val day = today().toString()
            if (prefs.lastDaily(pupil.id) != day) {
                try {
                    started += textbooks(pupil)
                    prefs.setLastDaily(pupil.id, day)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    failures++
                    log("Автоподбор учебников: ${pupil.name}", e.message ?: e.javaClass.simpleName, JournalKind.ERROR)
                }
            }
        }
        return Result(done, changes, started, failures)
    }

    private suspend fun syncDiary(pupil: Pupil): Int {
        val store = diaryOf(pupil.id)
        val before = store.load()
        val now = today()
        syncWithRetry(pupil.id, now.toString())
        syncWithRetry(pupil.id, now.plusDays(7).toString())
        val after = store.load()
        // Первая загрузка (дневник был пуст) — без уведомлений: «новым» было бы всё
        if (before.isEmpty()) return 0
        val found = DiaryChanges.between(before, after, now.toString())
        if (found.isNotEmpty()) notifier.notify(pupil, found)
        return found.size
    }

    /** schools.by иногда не отвечает вовремя (журнал 22.10.2026) — один повтор при сбое связи. */
    private suspend fun syncWithRetry(pupilId: String, day: String) {
        try {
            sync.syncWeek(pupilId, day)
        } catch (e: by.semya.domashka.core.eschools.EschoolsException) {
            if (e.kind != by.semya.domashka.core.eschools.EschoolsException.Kind.NETWORK) throw e
            sync.syncWeek(pupilId, day)
        }
    }

    /** @return сколько учебников поставлено на скачивание. */
    private suspend fun textbooks(pupil: Pupil): Int {
        val entries: List<DiaryEntry> = diaryOf(pupil.id).load()
        val names = entries.map { it.subjectName }.filter { it.isNotBlank() }.distinct()
        val courses = AutoTextbooks.courses(names)
        // Класс мог прийти из schools.by только что, при загрузке недели
        val className = pupils.pupils.value.firstOrNull { it.id == pupil.id }?.className ?: pupil.className
        val grade = TextbookMatch.pupilGrade(className) ?: return 0
        if (courses.isEmpty()) return 0
        val language = AutoTextbooks.schoolLanguage(names)
        val list = ArrayList<TextbookEntry>()
        var page = 0
        do {
            val p = catalog.search(TextbookQuery(grade = grade, language = language, page = page))
            list += p.items
            page++
        } while (page <= p.lastPage && page < MAX_PAGES)
        val have = shelf.list().mapNotNull { it.sourceId }.toSet()
        val pick = AutoTextbooks.pick(courses, grade, list, have)
        for (e in pick) downloads.start(e)
        log(
            "Автоподбор учебников: ${pupil.name}, $grade класс",
            if (pick.isEmpty()) "Все учебники по предметам дневника уже скачаны (найдено в каталоге: ${list.size})."
            else "Скачиваются: " + pick.joinToString("; ") { it.title },
            JournalKind.LESSON_EVENT,
        )
        return pick.size
    }

    private fun log(operation: String, text: String, kind: JournalKind) {
        runCatching {
            journal.record(
                JournalEntry(
                    id = UUID.randomUUID().toString(), at = clock(), kind = kind, operation = operation,
                    request = "", response = if (kind == JournalKind.ERROR) null else text,
                    error = if (kind == JournalKind.ERROR) text else null,
                ),
            )
        }
    }

    private companion object {
        const val MAX_PAGES = 20
    }
}
