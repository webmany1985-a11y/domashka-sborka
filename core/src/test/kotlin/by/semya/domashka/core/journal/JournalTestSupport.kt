package by.semya.domashka.core.journal

internal fun entry(
    n: Int,
    at: Long = 1_000L * n,
    kind: JournalKind = JournalKind.MODEL_REQUEST,
    request: String = "запрос $n",
    response: String? = "ответ $n",
    error: String? = null,
) = JournalEntry(
    id = "e$n", at = at, kind = kind, operation = "Беседа", model = "google/gemma-4-26b-a4b-it:free",
    durationMs = 1234, request = request, response = response, error = error, inputTokens = 10, outputTokens = 20,
)
