package by.semya.domashka.core.diary

import java.time.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Общий дневник родителя и ребёнка (сборка 57, задача 2026-11-12-domashka-uchenik-domoj-vremya-sinhron).
 * Дневник — файл на каждом телефоне; обмен — через закрытый репозиторий семьи, тот же, что у «Где дети»
 * ([by.semya.domashka.core.mesto.MestoRepo]). Каждый телефон пишет СВОЙ файл `dnevnik/<имя>.<роль>.json` —
 * задания, вписанные на нём (фото, голос, вручную; e-schools у каждого телефона свой) — и читает файл другой роли.
 * Чужие задания вливаются обычным слиянием дневника ([DiaryStore.merge]): дубли (тот же день, предмет, текст)
 * пропускаются, поэтому задание, вернувшееся «эхом», не задваивается. Удаление на одном телефоне на другой не
 * переносится (допущение: удаляют редко, а потерять задание хуже, чем увидеть лишнее).
 */
object FamilyDiary {
    /** Сколько дней назад ещё отдаются задания: старое другому телефону не нужно, файл не растёт. */
    const val KEEP_DAYS = 14L

    @Serializable
    data class Item(val source: DiarySource, val draft: DiaryDraft)

    @Serializable
    data class Shared(val version: Int = 1, val written: Long = 0, val items: List<Item> = emptyList())

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    /** Путь файла ученика [pupilName] от телефона с ролью [role] («parent» / «child»). */
    fun path(pupilName: String, role: String): String {
        val name = pupilName.trim().lowercase().replace('ё', 'е').filter { it.isLetterOrDigit() }.ifEmpty { "uchenik" }
        return "dnevnik/$name.$role.json"
    }

    /** Роль другого телефона. */
    fun other(role: String): String = if (role == "parent") "child" else "parent"

    /** Что отдать другому телефону: свои задания (не e-schools) с текстом, не старше [KEEP_DAYS] дней. */
    fun share(entries: List<DiaryEntry>, today: String, now: Long): String {
        val from = LocalDate.parse(today).minusDays(KEEP_DAYS).toString()
        val items = entries
            .filter { it.source != DiarySource.SCHOOLS_BY && it.hasHomework && !it.cancelled && it.date >= from }
            .sortedWith(compareBy({ it.date }, { it.createdAt }))
            .map { e ->
                Item(
                    e.source,
                    DiaryDraft(
                        date = e.date, subject = e.subject, subjectName = e.subjectName, text = e.text,
                        page = e.page, number = e.number, lessonNumber = e.lessonNumber, startTime = e.startTime,
                    ),
                )
            }
        return json.encodeToString(Shared.serializer(), Shared(written = now, items = items))
    }

    /** Разбор файла другого телефона; испорченный — пусто. */
    fun parse(text: String?): List<Item> =
        if (text.isNullOrBlank()) emptyList() else runCatching { json.decodeFromString(Shared.serializer(), text).items }.getOrDefault(emptyList())

    /** Влить чужие задания в дневник; число добавленных и обновлённых. */
    suspend fun mergeInto(store: DiaryStore, items: List<Item>): Int {
        var n = 0
        for ((source, group) in items.groupBy { it.source }) {
            if (source == DiarySource.SCHOOLS_BY) continue
            val r = store.merge(group.map { it.draft }, source)
            n += r.added + r.updated
        }
        return n
    }
}
