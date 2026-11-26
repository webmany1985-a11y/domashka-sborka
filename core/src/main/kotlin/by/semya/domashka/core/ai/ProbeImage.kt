package by.semya.domashka.core.ai

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

/** Крошечная одноцветная картинка для проверки «читает ли модель фото»: PNG собирается в коде. */
internal object ProbeImage {
    const val SIZE = 64

    /** Сплошной красный квадрат [SIZE]x[SIZE] (около 100 байт). */
    val red: PageImage by lazy { PageImage(png(255, 0, 0), "image/png") }

    internal fun png(r: Int, g: Int, b: Int): ByteArray {
        val raw = ByteArrayOutputStream()
        repeat(SIZE) {
            raw.write(0) // фильтр строки: none
            repeat(SIZE) { raw.write(r); raw.write(g); raw.write(b) }
        }
        val deflater = Deflater()
        deflater.setInput(raw.toByteArray())
        deflater.finish()
        val z = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!deflater.finished()) z.write(buf, 0, deflater.deflate(buf))
        deflater.end()

        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        val ihdr = ByteArrayOutputStream().apply {
            writeInt(SIZE); writeInt(SIZE)
            write(8); write(2); write(0); write(0); write(0) // 8 бит, RGB, без чересстрочности
        }
        chunk(out, "IHDR", ihdr.toByteArray())
        chunk(out, "IDAT", z.toByteArray())
        chunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun ByteArrayOutputStream.writeInt(v: Int) {
        write(v ushr 24); write(v ushr 16); write(v ushr 8); write(v)
    }

    private fun chunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        out.writeInt(data.size)
        val td = type.toByteArray(Charsets.US_ASCII) + data
        out.write(td)
        val crc = CRC32().apply { update(td) }
        out.writeInt(crc.value.toInt())
    }
}
