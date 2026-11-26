package by.semya.domashka.core.eschools

import by.semya.domashka.core.pupil.PupilDataStores
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Загрузка разделов e-schools ([EschoolsSections]) после недели дневника: не чаще раза в [FRESH_MS] на ученика;
 * адреса из кода сайта — раз в сутки на всех. Ответы — в файл ученика как пришли (персональные данные остаются на
 * телефоне, в журнал не идут).
 */
class EschoolsSectionsCollector(
    private val probe: EschoolsProbe,
    private val data: PupilDataStores,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var paths: List<String>? = null
    private var pathsAt = 0L

    suspend fun collect(pupilId: String, token: String, ids: EschoolsSiteScan.Ids, force: Boolean = false) =
        kotlinx.coroutines.withContext(Dispatchers.Default) { collectIn(pupilId, token, ids, force) }

    /** Адреса разделов из кода сайта — в файле на [PATHS_MS]: код сайта (мегабайты) не скачивается каждый раз. */
    private suspend fun sectionPaths(): List<String> {
        paths?.takeIf { clock() - pathsAt < PATHS_MS }?.let { return it }
        val file = java.io.File(data.sectionsFile("paths").parentFile, "eschools-paths.txt")
        val saved = withContext(Dispatchers.IO) { if (file.exists()) file.readLines() else emptyList() }
        val at = saved.firstOrNull()?.toLongOrNull()
        if (at != null && clock() - at < PATHS_MS && saved.size > 1) {
            return saved.drop(1).also { paths = it; pathsAt = at }
        }
        val fresh = probe.scanSite().paths.filter { EschoolsSections.kindOf(it) != null }
        if (fresh.isNotEmpty()) withContext(Dispatchers.IO) { file.writeText((listOf(clock().toString()) + fresh).joinToString("\n")) }
        paths = fresh; pathsAt = clock()
        return fresh
    }

    private suspend fun collectIn(pupilId: String, token: String, ids: EschoolsSiteScan.Ids, force: Boolean) {
        val file = data.sectionsFile(pupilId)
        val old = withContext(Dispatchers.IO) { EschoolsSections.decode(if (file.exists()) file.readText() else null) }
        if (!force && old != null && clock() - old.at < FRESH_MS) return
        val p = sectionPaths()
        if (p.isEmpty()) return
        val want = EschoolsSections.urls(p, ids)
        val kinds = want.associate { (k, u) -> u to k }
        val got = probe.replay(want.map { it.second }, token).filter { it.code in 200..299 }
        val parts = got.mapNotNull { c -> kinds[c.url]?.let { EschoolsSections.Part(it, template(c.url), c.body) } }
        if (parts.isEmpty() && old != null) return
        withContext(Dispatchers.IO) {
            file.parentFile?.mkdirs()
            val tmp = java.io.File(file.path + ".tmp")
            tmp.writeText(EschoolsSections.encode(EschoolsSections.Saved(clock(), parts)))
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }

    /** Адрес без номеров ученика — чтобы файл не держал их лишний раз. */
    private fun template(url: String) = url.substringAfter("/api/v1/").substringBefore('?')
        .replace(Regex("[0-9a-fA-F-]{20,}"), "…").replace(Regex("/\\d+(/|$)"), "/…$1")

    companion object {
        const val FRESH_MS = 6 * 60 * 60_000L
        const val PATHS_MS = 7 * 24 * 60 * 60_000L
    }
}
