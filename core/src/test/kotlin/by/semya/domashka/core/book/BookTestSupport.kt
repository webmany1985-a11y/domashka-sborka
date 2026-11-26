package by.semya.domashka.core.book

internal fun sample(name: String): ByteArray =
    BookParserTest::class.java.getResourceAsStream("/book/$name")?.use { it.readBytes() }
        ?: error("Нет образца book/$name")

internal fun BookChapter.text(): String = fragments.joinToString("\n") { it.text }
