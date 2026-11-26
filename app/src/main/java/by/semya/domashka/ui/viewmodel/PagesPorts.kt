package by.semya.domashka.ui.viewmodel

import android.graphics.Bitmap
import java.io.File

/**
 * Страницы PDF для показа на экране. Настоящая реализация — storage/PdfPageRenderer; ViewModel
 * знает только этот интерфейс, в тестах подставляется подделка.
 */
interface PdfPages {
    val pageCount: Int

    /** Страница [page] (с 0) шириной [widthPx] на белом фоне. Бросает исключение, если не нарисовалась. */
    suspend fun render(page: Int, widthPx: Int): Bitmap

    /** Сбросить нарисованное (экран ушёл в фон), файл остаётся открытым. */
    fun trim() {}

    /** Освободить файл и память; вызывается при уходе с экрана. */
    fun close()
}

/** Открывает страницы PDF-файла книги. Бросает исключение, если файл не открылся. */
fun interface PdfPagesOpener {
    suspend fun open(file: File): PdfPages
}
