package by.semya.domashka.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.book.BookFormatException
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import by.semya.domashka.core.book.TextbookPages
import kotlinx.coroutines.CancellationException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/**
 * Текст и описание PDF. [pageTexts] — по странице, пустая строка — текста нет (скан).
 * [textbookLayout] — текст извлечён построчно с отступами и метками кегля
 * (формат, который понимает core/book/TextbookPages); false — обычное извлечение.
 */
class PdfText(val title: String?, val author: String?, val pageTexts: List<String>, val textbookLayout: Boolean = false)

/** Всё, что для PDF требует Android: текстовый слой и отрисовка страницы. Подменяется в тестах. */
interface PdfSupport {
    /** @throws BookFormatException файл защищён, повреждён или слишком велик — текст для показа. */
    fun extractText(file: File): PdfText

    /**
     * То же с подсказкой и проверкой отмены.
     * @param textbookHint книга с портала учебников — сразу построчное извлечение учебника.
     * @param onPage зовётся между страницами; брошенное им исключение отмены (CancellationException)
     *   прерывает извлечение и выходит наружу как есть.
     */
    fun extractText(file: File, textbookHint: Boolean, onPage: () -> Unit): PdfText = extractText(file)

    /**
     * Число страниц без разбора текста (нативный PdfRenderer, памяти почти не держит): запасной
     * путь большого PDF, который не вмещает разбор текста.
     * @throws BookFormatException не удалось открыть.
     */
    fun pageCount(file: File): Int = throw BookFormatException("Не удалось определить число страниц PDF")

    /** Страница [page] (с 0) картинкой для модели: ~1600 px по длинной стороне, JPEG 85. */
    fun renderPage(file: File, page: Int): PageImage
}

/**
 * Текстовый слой — pdfbox-android (ради него +3 МБ к APK), отрисовка —
 * системный [PdfRenderer]. Проверено только сборкой и тестами на образцах;
 * PdfRenderer на настоящем телефоне — проверка пользователя.
 */
class AndroidPdfSupport(context: Context) : PdfSupport {
    private val app = context.applicationContext

    override fun extractText(file: File): PdfText = extractText(file, textbookHint = false, onPage = {})

    /**
     * Обычный PDF извлекается как до учебников: pdfbox с сортировкой по положению, текст страницы
     * одной строкой. Если на ≥ 3 страницах есть строка правообладателя (учебник НИО) или книга
     * с портала ([textbookHint]), — построчно, без сортировки (знак ударения остаётся у гласной),
     * с отступами и метками мелкого кегля ([PageLayout]).
     */
    override fun extractText(file: File, textbookHint: Boolean, onPage: () -> Unit): PdfText {
        PDFBoxResourceLoader.init(app)
        try {
            PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                val pages = doc.numberOfPages
                if (pages == 0) throw BookFormatException("В PDF нет страниц")
                if (pages > MAX_PAGES) {
                    throw BookFormatException("В PDF $pages страниц — это слишком много (предел $MAX_PAGES)")
                }
                val info = doc.documentInformation
                fun result(texts: List<String>, layout: Boolean): PdfText {
                    val padded = texts.take(pages).toMutableList()
                    while (padded.size < pages) padded.add("")
                    return PdfText(
                        title = info?.title?.trim()?.takeIf { it.isNotEmpty() && it.length <= 120 },
                        author = info?.author?.trim()?.takeIf { it.isNotEmpty() && it.length <= 120 },
                        pageTexts = padded,
                        textbookLayout = layout,
                    )
                }
                if (!textbookHint) {
                    val plain = PlainPages(onPage)
                    plain.getText(doc)
                    if (TextbookPages.footerPages(plain.pages) < TextbookPages.MIN_FOOTER_PAGES) return result(plain.pages, false)
                }
                val collector = PageLines(onPage)
                collector.getText(doc) // текст уходит в PageLines.pages, а не в строку: книга не собирается в памяти целиком
                val body = PageLayout.bodyStyle(collector.pages)
                return result(collector.pages.map { PageLayout.render(it, body) }, true)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: BookFormatException) {
            throw e
        } catch (e: InvalidPasswordException) {
            throw BookFormatException("PDF защищён паролем. Снимите защиту и загрузите файл снова", e)
        } catch (e: IOException) {
            throw BookFormatException("Не удалось прочитать PDF: файл повреждён", e)
        } catch (e: OutOfMemoryError) {
            throw BookFormatException("PDF слишком большой или сложный для этого телефона", e)
        } catch (e: RuntimeException) {
            throw BookFormatException("Не удалось прочитать PDF: файл устроен необычно", e)
        } catch (e: LinkageError) {
            // нет класса шифрования (BouncyCastle исключён из сборки) — для PDF с защитой открытым ключом
            throw BookFormatException("Этот PDF защищён и не открывается без пароля", e)
        }
    }

    override fun pageCount(file: File): Int {
        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { return it.pageCount }
            }
        } catch (e: SecurityException) {
            throw BookFormatException("PDF защищён паролем", e)
        } catch (e: IOException) {
            throw BookFormatException("Не удалось открыть PDF", e)
        } catch (e: RuntimeException) {
            throw BookFormatException("Не удалось открыть PDF", e)
        }
    }

    override fun renderPage(file: File, page: Int): PageImage {
        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { renderer ->
                    if (page < 0 || page >= renderer.pageCount) throw BookFormatException("В PDF нет страницы ${page + 1}")
                    renderer.openPage(page).use { p ->
                        val scale = PhotoFiles.MAX_SIDE.toFloat() / maxOf(p.width, p.height)
                        val w = (p.width * scale).toInt().coerceAtLeast(1)
                        val h = (p.height * scale).toInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        try {
                            bitmap.eraseColor(Color.WHITE) // без подложки прозрачные места станут чёрными в JPEG
                            p.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val out = ByteArrayOutputStream()
                            bitmap.compress(Bitmap.CompressFormat.JPEG, PhotoFiles.QUALITY, out)
                            return PageImage(out.toByteArray(), "image/jpeg")
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
            }
        } catch (e: BookFormatException) {
            throw e
        } catch (e: SecurityException) {
            throw BookFormatException("PDF защищён паролем: страницу не показать", e)
        } catch (e: IOException) {
            throw BookFormatException("Не удалось открыть страницу PDF", e)
        } catch (e: OutOfMemoryError) {
            throw BookFormatException("Страница PDF слишком велика для этого телефона", e)
        } catch (e: RuntimeException) {
            throw BookFormatException("Не удалось показать страницу PDF", e)
        }
    }

    private companion object {
        const val MAX_PAGES = 1500
    }
}

/**
 * Строка страницы с геометрией: слева [x], кегль [fontSize], шрифт первого знака [font] (без
 * префикса подмножества «ABCDEF+»); слова через пробел, разрыв колонок — табуляция.
 */
internal class PageRow(val x: Float, val fontSize: Float, val font: String = "") {
    val text = StringBuilder()
    var endX = 0f
}

/**
 * Собирает текст страниц строками с положением (а не одной строкой): по ней
 * [PageLayout] расставляет отступы и разрывы колонок, которые нужны разбору
 * учебника (абзацы, стихи в две колонки). Порядок — как в потоке PDF, без
 * сортировки по позиции: у знака ударения своя позиция, и сортировка
 * уносила его от гласной («песЂ товать»).
 */
internal class PageLines(private val onPage: () -> Unit = {}) : PDFTextStripper() {
    val pages = ArrayList<List<PageRow>>()
    private var rows = ArrayList<PageRow>()
    private var current: PageRow? = null
    private var newLine = true
    private var wordBreak = false

    init {
        sortByPosition = false
    }

    override fun writePage() {
        onPage()
        rows = ArrayList()
        current = null
        newLine = true
        wordBreak = false
        super.writePage()
        pages.add(rows)
    }

    override fun writeLineSeparator() {
        newLine = true
    }

    /** pdfbox сам решил, что между словами пробел: учитываем, если зазор не отрицательный. */
    override fun writeWordSeparator() {
        wordBreak = true
    }

    override fun writeString(text: String, textPositions: List<TextPosition>) {
        if (textPositions.isEmpty() || text.isBlank()) return
        val first = textPositions.first()
        val fs = first.fontSizeInPt
        var row = current
        if (newLine || row == null) {
            row = PageRow(first.xDirAdj, fs, PageLayout.fontName(first.font?.name))
            rows.add(row)
            current = row
            newLine = false
        }
        // Текст собирается по знакам: pdfbox отдаёт строку целиком, а разрыв колонок виден только по положению
        var prevEnd = if (row.text.isEmpty()) Float.NaN else row.endX
        // продолжение строки: пробел, если он есть в тексте, его поставил pdfbox или он виден по зазору
        var pendingSpace = false
        var separator = wordBreak
        wordBreak = false
        for (i in textPositions.indices) {
            val p = textPositions[i]
            val u = p.unicode ?: continue
            if (u.isBlank()) {
                val next = textPositions.getOrNull(i + 1)
                // «Пробел» с тем же x, что у следующей буквы, — мягкий перенос шрифта (за­гадки), не пробел
                if (next != null && Math.abs(next.xDirAdj - p.xDirAdj) < p.widthDirAdj * 0.25f) continue
                pendingSpace = true
                continue
            }
            if (!prevEnd.isNaN()) {
                val gap = p.xDirAdj - prevEnd
                when {
                    gap > fs * PageLayout.COLUMN_GAP_EM -> row.text.append('\t')
                    pendingSpace || gap > fs * SPACE_GAP_EM -> row.text.append(' ')
                    // после знака ударения pdfbox ставит разделитель внутри слова («хмызняка́ мі») — не верим ему
                    separator && gap > fs * SEPARATOR_GAP_EM && row.text.lastOrNull()?.let { it in ACCENT_MARKS } != true &&
                        u[0] !in ACCENT_MARKS -> row.text.append(' ')
                }
            }
            pendingSpace = false
            separator = false
            row.text.append(u)
            prevEnd = maxOf(p.xDirAdj + p.widthDirAdj, if (prevEnd.isNaN()) 0f else prevEnd)
        }
        row.endX = if (prevEnd.isNaN()) row.endX else prevEnd
    }

    private companion object {
        /** Зазор шире стольких кеглей — пробел (на плотных строках набора зазор между словами ~0,15–0,2). */
        const val SPACE_GAP_EM = 0.13f

        /** Пробел, поставленный pdfbox, принимается при зазоре от стольких кеглей (знак ударения стоит с отрицательным). */
        const val SEPARATOR_GAP_EM = 0.03f

        /** Знаки, которыми шрифты учебников передают ударение (см. core TextbookPages.fixChars). */
        const val ACCENT_MARKS = "Ђ՛ˊʹ′\u0301"
    }
}

/** Обычное извлечение, как до учебников: сортировка по положению, страница — строка с переводами строк. */
internal class PlainPages(private val onPage: () -> Unit = {}) : PDFTextStripper() {
    val pages = ArrayList<String>()
    private var page = StringBuilder()

    init {
        sortByPosition = true
        lineSeparator = "\n"
    }

    override fun writePage() {
        onPage()
        page = StringBuilder()
        super.writePage()
        pages.add(page.toString())
    }

    override fun writeString(text: String, textPositions: List<TextPosition>) {
        page.append(text)
    }

    override fun writeLineSeparator() {
        page.append('\n')
    }

    override fun writeWordSeparator() {
        page.append(wordSeparator)
    }
}

/** Основной шрифт книги: шрифт и кегль, которыми набрано больше всего знаков. */
internal class BodyStyle(val font: String, val fontSize: Float)

/**
 * Строки страницы → текст страницы: слева столько пробелов, на сколько
 * половин кегля строка отступает от левого края текста (абзацный отступ
 * виден разбору), между колонками — '\t'. Перед отступом — метки
 * [TextbookPages.SMALL_FONT] (кегль мельче основного шрифта книги) и
 * [TextbookPages.OTHER_FONT] (первый знак строки набран не основным шрифтом:
 * полужирный номер вопроса, полужирный курсив пояснения, другая гарнитура).
 */
internal object PageLayout {
    /** Разрыв шире стольких кеглей между словами — другая колонка. */
    const val COLUMN_GAP_EM = 1.5f
    private const val MAX_INDENT = 40

    /** Кегль строки меньше основного на столько — мелкий шрифт (у учебника НИО 17 пт при основном 19). */
    private const val SMALL_RATIO = 0.95f

    fun fontName(raw: String?): String = raw?.substringAfter('+')?.trim().orEmpty()

    fun bodyStyle(pages: List<List<PageRow>>): BodyStyle? {
        val weight = HashMap<Pair<String, Int>, Int>()
        for (rows in pages) for (r in rows) weight.merge(r.font to Math.round(r.fontSize * 2), r.text.length, Int::plus)
        val top = weight.maxByOrNull { it.value } ?: return null
        return BodyStyle(top.key.first, top.key.second / 2f)
    }

    fun render(rows: List<PageRow>, bodyStyle: BodyStyle? = null): String {
        val body = rows.filter { it.text.length >= 8 }.ifEmpty { rows }
        val left = body.minOfOrNull { it.x } ?: return ""
        val sb = StringBuilder()
        for (row in rows) {
            if (bodyStyle != null) {
                if (row.fontSize < bodyStyle.fontSize * SMALL_RATIO) sb.append(TextbookPages.SMALL_FONT)
                if (row.font.isNotEmpty() && bodyStyle.font.isNotEmpty() && row.font != bodyStyle.font) sb.append(TextbookPages.OTHER_FONT)
            }
            val unit = (row.fontSize * 0.5f).coerceAtLeast(1f)
            val indent = Math.round((row.x - left) / unit).coerceIn(0, MAX_INDENT)
            repeat(indent) { sb.append(' ') }
            sb.append(row.text).append('\n')
        }
        return sb.toString()
    }
}
