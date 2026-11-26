package by.semya.domashka.storage

import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.ui.viewmodel.NotebookPhotoStore
import java.io.File

/**
 * Непроверенные фото тетради (сборка 74): files/tetrad/<запись>.jpg. Лежит до успешной проверки — без сети
 * снимок не теряется и переживает выход с экрана и перезапуск. Старше [MAX_AGE_MS] — удаляется при записи.
 */
class FileNotebookPhotoStore(private val dir: File) : NotebookPhotoStore {
    private fun file(id: String) = File(dir, id.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".jpg")

    override suspend fun save(diaryId: String, image: PageImage) {
        dir.mkdirs()
        val cutoff = System.currentTimeMillis() - MAX_AGE_MS
        dir.listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }
        val target = file(diaryId)
        val tmp = File(dir, target.name + ".tmp")
        tmp.writeBytes(image.bytes)
        if (!tmp.renameTo(target)) {
            target.delete()
            tmp.renameTo(target)
        }
    }

    override suspend fun load(diaryId: String): PageImage? =
        file(diaryId).takeIf { it.isFile && it.length() > 0 }?.let { PageImage(it.readBytes(), "image/jpeg") }

    override suspend fun delete(diaryId: String) {
        file(diaryId).delete()
    }

    companion object {
        const val DIR = "tetrad"
        const val MAX_AGE_MS = 14L * 24 * 60 * 60 * 1000
    }
}
