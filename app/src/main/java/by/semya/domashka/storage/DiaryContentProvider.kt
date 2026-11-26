package by.semya.domashka.storage

import android.content.ContentProvider
import android.content.ContentValues
import android.content.UriMatcher
import android.database.Cursor
import android.database.MatrixCursor
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Process
import android.util.Log
import by.semya.domashka.DomashkaApp
import by.semya.domashka.core.diary.DiaryEntry
import by.semya.domashka.core.diary.DiaryProviderContract
import by.semya.domashka.core.diary.DiaryStore
import by.semya.domashka.core.diary.FinalRows
import by.semya.domashka.core.diary.JarvisContract
import by.semya.domashka.core.diary.LessonRows
import by.semya.domashka.core.diary.PlaceRows
import by.semya.domashka.core.diary.SectionRows
import by.semya.domashka.core.diary.hasHomework
import by.semya.domashka.core.pupil.Pupil
import by.semya.domashka.core.homework.Subject
import kotlinx.coroutines.runBlocking
import java.security.MessageDigest
import java.time.LocalDate

/**
 * Задания дневника для JARVIS — только чтение.
 *
 * `content://by.semya.domashka.dnevnik/zadaniya` → записи с днём >= сегодня,
 * по возрастанию дня (внутри дня — порядок хранилища). Столбцы — из
 * [DiaryProviderContract]; что в них лежит — [DiaryProviderRows].
 * `content://by.semya.domashka.dnevnik/ucheniki` → все ученики (`uchenik_id`, `uchenik`).
 * Доступ — по разрешению `CHITAT_DNEVNIK` (манифест) и по вызывающему: JARVIS с известной подписью,
 * root/shell, свой uid ([DiaryCallerPolicy]); остальным — `SecurityException`, а не пустой ответ: JARVIS
 * отличает «нет доступа» (идёт через root) от «дневник не ответил». Запись запрещена.
 *
 * Ошибка чтения хранилища — `null` вместо курсора: JARVIS скажет, что дневник
 * не ответил, а не «заданий нет».
 */
class DiaryContentProvider : ContentProvider() {

    /** Для тестов: подставное хранилище (один ученик «Иван»), ученики со своими дневниками и «сегодня». В приложении не задаются. */
    internal var storeOverride: DiaryStore? = null
    internal var pupilsOverride: List<Pair<Pupil, DiaryStore>>? = null
    internal var todayOverride: LocalDate? = null

    override fun onCreate(): Boolean = true

    /** Все ученики с их дневниками — JARVIS спрашивает и про Ивана, и про Анну, кто бы ни был выбран. */
    private fun sources(): List<Pair<Pupil, DiaryStore>> {
        pupilsOverride?.let { return it }
        storeOverride?.let { return listOf(Pupil(Pupil.FIRST_ID, Pupil.DEFAULT_NAME) to it) }
        val container = (context!!.applicationContext as DomashkaApp).container
        return container.pupilStore.pupils.value.map { it to container.pupilData.diary(it.id) }
    }

    /** Для тестов: подставной вызывающий (uid, пакет). В приложении не задаётся. */
    internal var callerOverride: Pair<Int, String?>? = null

    /** Для тестов: отпечатки подписи пакета вместо чтения из PackageManager. */
    internal var signersOverride: ((String) -> Set<String>)? = null

    /** Бросает [SecurityException], если вызывающему дневник читать нельзя (см. [DiaryCallerPolicy]). */
    private fun enforceCaller() {
        val ctx = context ?: throw SecurityException("Поставщик не готов")
        val (uid, pkg) = callerOverride ?: (Binder.getCallingUid() to callingPackage)
        val pm = ctx.packageManager
        val own = Process.myUid()
        // Дорогое (PackageManager) — только если решает не uid
        val trivial = uid == own || uid == DiaryCallerPolicy.UID_ROOT || uid == DiaryCallerPolicy.UID_SHELL
        val ok = trivial || DiaryCallerPolicy.isAllowed(
            uid, own, pkg,
            packagesOfUid = if (pkg == DiaryCallerPolicy.JARVIS_PACKAGE) pm.getPackagesForUid(uid)?.toList().orEmpty() else emptyList(),
            signerSha256 = if (pkg == DiaryCallerPolicy.JARVIS_PACKAGE) (signersOverride?.invoke(pkg) ?: signerDigests(pm, pkg)) else emptySet(),
        )
        if (!ok) {
            Log.w(TAG, "Чтение дневника отклонено: uid=$uid пакет=$pkg")
            throw SecurityException("Дневник «Домашки» доступен только JARVIS")
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        enforceCaller()
        if (MATCHER.match(uri) == UCHENIKI) {
            // Только имена: дневники не читаются, поэтому битый файл дневника список учеников не ломает
            return try {
                MatrixCursor(DiaryProviderRows.PUPIL_COLUMNS).also { c ->
                    sources().forEach { (p, _) -> c.addRow(arrayOf<Any?>(p.id, p.name)) }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Список учеников не прочитан", e)
                null
            }
        }
        when (MATCHER.match(uri)) {
            UROKI, ITOGOVYE, RAZDELY, MESTO -> return try {
                runBlocking { extra(MATCHER.match(uri)) }
            } catch (e: Exception) {
                Log.w(TAG, "Не прочитано: $uri", e)
                null
            }
        }
        if (MATCHER.match(uri) != ZADANIYA) return null
        val entries = try {
            // Поставщик вызывается на потоке Binder, не на главном: ждать чтения файла можно
            runBlocking { sources().map { (pupil, store) -> pupil to store.load() } }
        } catch (e: Exception) {
            Log.w(TAG, "Дневник не прочитан", e)
            return null
        }
        val today = todayOverride ?: LocalDate.now()
        val cursor = MatrixCursor(DiaryProviderRows.COLUMNS)
        DiaryProviderRows.rowsForPupils(entries, today.toString()).forEach { cursor.addRow(it) }
        return cursor
    }

    /** Расписание, итоговые, разделы e-schools, где дети (сборка 49) — строки [by.semya.domashka.core.diary.JarvisContract]. */
    private suspend fun extra(what: Int): Cursor {
        val today = todayOverride ?: LocalDate.now()
        val container = (context!!.applicationContext as DomashkaApp).container
        val pupils = sources().map { it.first }
        return when (what) {
            UROKI -> MatrixCursor(JarvisContract.LESSON_COLUMNS).also { c ->
                for (p in pupils) {
                    val entries = container.pupilData.diary(p.id).load()
                    val plan = runCatching { container.pupilData.plan(p.id).load() }.getOrDefault(by.semya.domashka.core.diary.LessonPlan())
                    LessonRows.rows(p, entries, plan, today).forEach(c::addRow)
                }
            }
            ITOGOVYE, RAZDELY -> MatrixCursor(if (what == ITOGOVYE) JarvisContract.FINAL_COLUMNS else JarvisContract.SECTION_COLUMNS).also { c ->
                for (p in pupils) {
                    val saved = runCatching { by.semya.domashka.core.eschools.EschoolsSections.decode(container.pupilData.sectionsFile(p.id).takeIf { it.exists() }?.readText()) }.getOrNull()
                    (if (what == ITOGOVYE) FinalRows.rows(p, saved) else SectionRows.rows(p, saved)).forEach(c::addRow)
                }
            }
            else -> MatrixCursor(JarvisContract.PLACE_COLUMNS).also { c ->
                val s = container.settingsStore.settings.value
                // Служба родителя держит свежий перечень; нет — прочитать самому (поток Binder, сеть допустима)
                val kids = by.semya.domashka.mesto.MestoHub.kids.value.ifEmpty {
                    runCatching { by.semya.domashka.mesto.MestoHub.repo(context!!, s)?.readAll() }.getOrNull().orEmpty()
                }
                val school = by.semya.domashka.core.settings.HomeRoute.parseStops(s.startStop)
                    .firstOrNull { it.name.contains("школ", ignoreCase = true) }?.let { by.semya.domashka.core.mesto.Point(it.lat, it.lon) }
                PlaceRows.rows(kids, by.semya.domashka.core.mesto.MestoJson.parsePoint(s.homePoint), school).forEach(c::addRow)
            }
        }
    }

    override fun getType(uri: Uri): String? = when (MATCHER.match(uri)) {
        ZADANIYA -> "vnd.android.cursor.dir/vnd.${DiaryProviderContract.AUTHORITY}.${DiaryProviderContract.PATH}"
        UCHENIKI -> "vnd.android.cursor.dir/vnd.${DiaryProviderContract.AUTHORITY}.${DiaryProviderContract.PATH_PUPILS}"
        else -> null
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw readOnly()

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw readOnly()

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw readOnly()

    private fun readOnly() = UnsupportedOperationException("Дневник «Домашки» доступен только для чтения")

    internal companion object {
        private const val TAG = "DomashkaDiaryProvider"

        /** SHA-256 сертификатов подписи пакета: API 28+ — `GET_SIGNING_CERTIFICATES`, ниже — `GET_SIGNATURES`. */
        @Suppress("DEPRECATION")
        fun signerDigests(pm: PackageManager, pkg: String): Set<String> = try {
            val sigs: Array<Signature>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners
            } else {
                pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures
            }
            sigs.orEmpty().map { sha256Hex(it.toByteArray()) }.toSet()
        } catch (e: Exception) {
            emptySet()
        }

        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        private const val ZADANIYA = 1
        private const val UCHENIKI = 2
        private const val UROKI = 3
        private const val ITOGOVYE = 4
        private const val RAZDELY = 5
        private const val MESTO = 6
        private val MATCHER = UriMatcher(UriMatcher.NO_MATCH).apply {
            addURI(DiaryProviderContract.AUTHORITY, DiaryProviderContract.PATH, ZADANIYA)
            addURI(DiaryProviderContract.AUTHORITY, DiaryProviderContract.PATH_PUPILS, UCHENIKI)
            addURI(DiaryProviderContract.AUTHORITY, JarvisContract.PATH_LESSONS, UROKI)
            addURI(DiaryProviderContract.AUTHORITY, JarvisContract.PATH_FINALS, ITOGOVYE)
            addURI(DiaryProviderContract.AUTHORITY, JarvisContract.PATH_SECTIONS, RAZDELY)
            addURI(DiaryProviderContract.AUTHORITY, JarvisContract.PATH_PLACES, MESTO)
        }
    }
}

/**
 * Строки поставщика — чистая функция, проверяется без Android.
 *
 * Содержимое столбцов (JARVIS читает их так же):
 * - `data` — день, НА который задано, ISO `ГГГГ-ММ-ДД`;
 * - `predmet` — название предмета для произнесения: [Subject.title]
 *   («Математика», «Русский язык», «Беларуская мова», «Литературное чтение»),
 *   для [Subject.OTHER] — как в дневнике ([DiaryEntry.subjectName]);
 * - `tekst` — задание как записано;
 * - `provereno` — 1 / 0;
 * - `uchenik_id`, `uchenik` — id и имя ученика;
 * - `itog` — TaskOutcome.name (DONE / DONE_WITH_MISTAKES) или null;
 * - `otmetka` — отметка из schools.by или null; `urok` — номер урока или null.
 * Строки уроков без задания (из schools.by) не отдаются: поставщик — о заданиях.
 */
internal object DiaryProviderRows {
    val COLUMNS = arrayOf(
        DiaryProviderContract.COL_DATE,
        DiaryProviderContract.COL_SUBJECT,
        DiaryProviderContract.COL_TEXT,
        DiaryProviderContract.COL_CHECKED,
        DiaryProviderContract.COL_PUPIL_ID,
        DiaryProviderContract.COL_PUPIL,
        DiaryProviderContract.COL_OUTCOME,
        DiaryProviderContract.COL_MARK,
        DiaryProviderContract.COL_LESSON,
    )

    val PUPIL_COLUMNS = arrayOf(DiaryProviderContract.COL_PUPIL_ID, DiaryProviderContract.COL_PUPIL)

    /** Записи одного ученика с днём >= [today] (ISO), по возрастанию дня; внутри дня — исходный порядок. */
    fun rows(
        entries: List<DiaryEntry>,
        today: String,
        pupil: Pupil = Pupil(Pupil.FIRST_ID, Pupil.DEFAULT_NAME),
    ): List<Array<Any?>> = rowsForPupils(listOf(pupil to entries), today)

    /** Все ученики: по возрастанию дня, внутри дня — ученики в порядке списка, у каждого — исходный порядок. */
    fun rowsForPupils(byPupil: List<Pair<Pupil, List<DiaryEntry>>>, today: String): List<Array<Any?>> =
        byPupil.flatMap { (p, entries) -> entries.filter { it.date >= today && it.hasHomework }.map { p to it } }
            .sortedBy { it.second.date } // sortedBy устойчива: порядок внутри дня сохраняется
            .map { (p, e) ->
                arrayOf(
                    e.date, subjectName(e), e.text, if (e.checked) 1 else 0,
                    p.id, p.name, e.outcome?.name, e.mark, e.lessonNumber,
                )
            }

    fun subjectName(e: DiaryEntry): String =
        if (e.subject == Subject.OTHER) e.subjectName.ifBlank { Subject.OTHER.title } else e.subject.title
}
