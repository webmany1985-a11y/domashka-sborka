package by.semya.domashka.core.book

import java.io.IOException

/**
 * Книга не прочиталась или не сохранилась; [message] — понятный текст по-русски,
 * его можно показывать как есть. IOException — чтобы экраны ловили её так же,
 * как сбой чтения фото.
 */
class BookFormatException(message: String, cause: Throwable? = null) : IOException(message, cause)
