package by.semya.domashka.storage

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import by.semya.domashka.core.eschools.EschoolsAttachment
import by.semya.domashka.ui.viewmodel.AttachmentOpener
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Файл урока из e-schools: ссылка живёт секунды (X-Amz-Expires=10, журнал 28.10.2026), поэтому файл скачивается
 * сразу в cache/vlozheniya/ и открывается приложением телефона по ссылке FileProvider. Ссылка на сайт
 * открывается браузером. Скачивание — только https и только с e-schools.by.
 */
class AndroidAttachmentOpener(private val context: Context) : AttachmentOpener {

    override suspend fun open(attachment: EschoolsAttachment) {
        if (attachment.isLink) {
            view(Uri.parse(attachment.link), null, attachment.name)
            return
        }
        val file = withContext(Dispatchers.IO) { download(attachment) }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val ext = file.extension.lowercase()
        view(uri, MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream", attachment.name)
    }

    private fun download(a: EschoolsAttachment): File {
        val url = URL(a.link)
        val host = url.host.lowercase()
        if (!url.protocol.equals("https", true) || !(host == "e-schools.by" || host.endsWith(".e-schools.by"))) {
            throw IOException("Файл «${a.name}» лежит не на e-schools.by — не скачиваю.")
        }
        val dir = File(context.cacheDir, DIR).apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, safeName(a.name))
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 60_000
        }
        try {
            if (conn.responseCode !in 200..299) throw IOException("Файл «${a.name}» не скачался (HTTP ${conn.responseCode}). Попробуйте ещё раз.")
            var total = 0L
            conn.inputStream.use { input ->
                out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) throw IOException("Файл «${a.name}» больше 100 МБ — не скачиваю.")
                        o.write(buf, 0, n)
                    }
                }
            }
        } catch (e: IOException) {
            out.delete()
            throw if (e.message?.contains("«") == true) e else IOException("Файл «${a.name}» не скачался: нет связи с e-schools.by.", e)
        } finally {
            conn.disconnect()
        }
        return out
    }

    private suspend fun view(uri: Uri, mime: String?, name: String) = withContext(Dispatchers.Main) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            if (mime != null) setDataAndType(uri, mime) else data = uri
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            throw IOException("На телефоне нет приложения, чтобы открыть «$name».", e)
        }
    }

    private companion object {
        const val DIR = "vlozheniya"
        const val MAX_BYTES = 100L * 1024 * 1024

        /** Имя файла без пути и запрещённых знаков; пустое — «файл». */
        fun safeName(name: String): String =
            name.substringAfterLast('/').replace(Regex("[\\\\:*?\"<>|\\u0000-\\u001F]"), "_").trim().ifEmpty { "файл" }.take(120)
    }
}
