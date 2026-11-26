package by.semya.domashka.ui.viewmodel

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

/**
 * Копирование текста в буфер обмена. ViewModel знает только этот интерфейс; настоящий —
 * [ClipboardTextCopier], в тестах подставляется подделка.
 */
fun interface TextCopier {
    /** true — текст положен в буфер. */
    fun copy(label: String, text: String): Boolean
}

class ClipboardTextCopier(context: Context) : TextCopier {
    private val app = context.applicationContext

    override fun copy(label: String, text: String): Boolean = try {
        val manager = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText(label, text))
        true
    } catch (e: Exception) {
        false
    }
}
