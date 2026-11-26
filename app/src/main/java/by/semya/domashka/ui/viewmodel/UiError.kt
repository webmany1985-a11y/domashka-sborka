package by.semya.domashka.ui.viewmodel

import by.semya.domashka.R
import by.semya.domashka.core.ai.AiException
import by.semya.domashka.core.book.BookFormatException
import by.semya.domashka.ui.UiText
import kotlin.coroutines.cancellation.CancellationException

/** Ошибка на экране: текст и, когда уместно, «Повторить». */
data class UiError(val message: UiText, val canRetry: Boolean = true)

/** Сообщение модели (AiException) показывается как есть; нет ключа — просьба к родителю. */
fun Throwable.toUiText(): UiText = when {
    this is AiException && kind == AiException.Kind.NO_KEY -> UiText.Res(R.string.error_no_key)
    this is AiException && !message.isNullOrBlank() -> UiText.Raw(message!!)
    else -> UiText.Res(R.string.error_unknown)
}

/** Корутину отменили — это не ошибка для экрана. */
fun Throwable.rethrowIfCancelled() {
    if (this is CancellationException) throw this
}

/**
 * Сбой ввода-вывода, у которого уже есть готовый текст для экрана (строкой из ресурсов). [detail] — что
 * случилось, для журнала: без него в журнале было одно «UiIOException» (журнал с телефона 27.10.2026).
 */
class UiIOException(val text: UiText, detail: String? = null) :
    java.io.IOException(detail ?: (text as? UiText.Raw)?.value)

/**
 * Сбой работы с файлом или книгой: IOException и BookFormatException несут
 * текст, уже написанный для человека (по-русски) — он показывается как есть;
 * прочее заменяется общим текстом [fallback].
 */
fun Throwable.fileErrorText(fallback: Int): UiText = when {
    this is UiIOException -> text
    (this is java.io.IOException || this is BookFormatException) && !message.isNullOrBlank() -> UiText.Raw(message!!)
    else -> UiText.Res(fallback)
}
