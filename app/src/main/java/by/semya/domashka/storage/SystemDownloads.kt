package by.semya.domashka.storage

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import java.io.File
import java.io.IOException

/** Состояние загрузки в системном загрузчике, без привязки к его константам. */
enum class SystemStatus { PENDING, RUNNING, PAUSED, SUCCESSFUL, FAILED }

/**
 * Строка запроса к системному загрузчику. [reason] — COLUMN_REASON как есть
 * (причина паузы или код ошибки/HTTP), [total] — null, пока размер неизвестен.
 */
class SystemDownloadRow(
    val status: SystemStatus,
    val reason: Int,
    val bytes: Long,
    val total: Long?,
    /** Путь готового файла (COLUMN_LOCAL_URI), если загрузчик его назвал. */
    val localPath: String?,
)

/**
 * Тонкая обёртка над [DownloadManager]: всё, что TextbookDownloader берёт у системы. Отдельный
 * интерфейс — чтобы проверять логику подделкой, не имитируя системную службу.
 */
interface SystemDownloads {
    /**
     * Поставить загрузку [url] в очередь: файл ляжет в [dir]/[fileName] каталога приложения на
     * внешней памяти (разрешения не нужны). Прежний файл с этим именем убирается.
     * @return номер загрузки в системе
     * @throws IOException внешняя память недоступна
     */
    fun enqueue(url: String, dir: String, fileName: String, title: String): Long

    /** Состояние загрузок; номера, которых система не знает (удалены), в результате нет. */
    fun query(ids: Collection<Long>): Map<Long, SystemDownloadRow>

    /** Убрать загрузку и недокачанный файл (готовый файл по этому пути система тоже удаляет). */
    fun remove(id: Long)

    /** Где ляжет файл [dir]/[fileName]; null — внешняя память недоступна. */
    fun targetFile(dir: String, fileName: String): File?
}

class AndroidSystemDownloads(context: Context) : SystemDownloads {
    private val app = context.applicationContext
    private val manager: DownloadManager
        get() = app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    override fun targetFile(dir: String, fileName: String): File? = app.getExternalFilesDir(dir)?.let { File(it, fileName) }

    override fun enqueue(url: String, dir: String, fileName: String, title: String): Long {
        val target = targetFile(dir, fileName) ?: throw IOException("Память телефона недоступна для загрузки")
        target.delete() // иначе загрузчик откажет: файл уже существует
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(title)
            .setDescription("Учебник")
            .setMimeType("application/pdf")
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(true)
            // ход виден в шторке, по окончании остаётся уведомление «Загрузка завершена»
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(app, dir, fileName)
        return manager.enqueue(request)
    }

    override fun query(ids: Collection<Long>): Map<Long, SystemDownloadRow> {
        if (ids.isEmpty()) return emptyMap()
        val result = HashMap<Long, SystemDownloadRow>()
        val cursor = manager.query(DownloadManager.Query().setFilterById(*ids.toLongArray())) ?: return result
        cursor.use { c ->
            val idCol = c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
            val statusCol = c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
            val reasonCol = c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)
            val doneCol = c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val totalCol = c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            val uriCol = c.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI)
            while (c.moveToNext()) {
                val status = when (c.getInt(statusCol)) {
                    DownloadManager.STATUS_PENDING -> SystemStatus.PENDING
                    DownloadManager.STATUS_RUNNING -> SystemStatus.RUNNING
                    DownloadManager.STATUS_PAUSED -> SystemStatus.PAUSED
                    DownloadManager.STATUS_SUCCESSFUL -> SystemStatus.SUCCESSFUL
                    else -> SystemStatus.FAILED
                }
                result[c.getLong(idCol)] = SystemDownloadRow(
                    status = status,
                    reason = c.getInt(reasonCol),
                    bytes = c.getLong(doneCol).coerceAtLeast(0),
                    total = c.getLong(totalCol).takeIf { it > 0 },
                    localPath = if (c.isNull(uriCol)) null else Uri.parse(c.getString(uriCol)).path,
                )
            }
        }
        return result
    }

    override fun remove(id: Long) {
        manager.remove(id)
    }
}
