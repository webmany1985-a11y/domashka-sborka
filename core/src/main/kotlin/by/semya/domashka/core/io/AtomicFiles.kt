package by.semya.domashka.core.io

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Атомарная запись: временный файл рядом, сброс на диск, переименование поверх старого. Обрыв оставляет прежний файл целым. */
object AtomicFiles {
    /** @throws IOException не удалось записать (нет места и т. п.). */
    fun write(file: File, bytes: ByteArray) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        try {
            file.parentFile?.mkdirs()
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync()
            }
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: IOException) {
            runCatching { tmp.delete() }
            throw e
        }
    }

    fun writeText(file: File, text: String) = write(file, text.toByteArray(Charsets.UTF_8))
}
