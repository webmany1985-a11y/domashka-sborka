package by.semya.domashka.ui.viewmodel

import by.semya.domashka.core.ai.PageImage
import java.io.File

/**
 * Фото страницы задания на диске, чтобы после «убийства» процесса задание продолжилось.
 * Путь хранится в SavedStateHandle. [load] вернёт null, если файла уже нет.
 */
interface PageStash {
    suspend fun save(image: PageImage): String
    suspend fun load(path: String): PageImage?
}

class FilePageStash(private val dir: File) : PageStash {
    override suspend fun save(image: PageImage): String {
        dir.deleteRecursively()
        dir.mkdirs()
        val file = File(dir, "stranica-${System.currentTimeMillis()}.jpg")
        file.writeBytes(image.bytes)
        return file.path
    }

    override suspend fun load(path: String): PageImage? {
        val file = File(path)
        return if (file.isFile) PageImage(file.readBytes(), "image/jpeg") else null
    }
}
