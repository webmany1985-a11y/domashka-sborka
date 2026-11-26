package by.semya.domashka.ui.viewmodel

import by.semya.domashka.core.book.BookInfo
import by.semya.domashka.core.catalog.TextbookEntry
import by.semya.domashka.core.catalog.TextbookPage
import by.semya.domashka.core.catalog.TextbookQuery

/**
 * Учебники с портала e-padruchnik.adu.by для экранов. Настоящий класс —
 * storage/TextbookPortal (зона dannye); ViewModel о сети не знает, в тестах
 * подставляется подделка. Сбой — IOException; [by.semya.domashka.core.catalog.TextbookSourceException]
 * несёт текст для экрана.
 */
interface TextbookSource {
    suspend fun search(q: TextbookQuery): TextbookPage

    /**
     * Скачивает учебник в «Мои книги». Уже скачанный возвращает существующую
     * книгу, не создавая копию. [onProgress] — сколько байт получено и сколько
     * всего (null — размер неизвестен); зовётся из фонового потока.
     */
    suspend fun download(entry: TextbookEntry, onProgress: (bytes: Long, total: Long?) -> Unit): BookInfo
}
