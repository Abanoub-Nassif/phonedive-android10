package app.phonedive

/**
 * The text PhoneDive types must be the message itself: no «الرسالة:» label, no quotes around it and
 * no commentary, and in the user's own voice as the sender (never "he said" / "منه").
 */
object Compose {
    private val labelPrefix = Regex(
        """^\s*(?:الرسالة|الرساله|الرساله النصية|نص الرسالة|النص|المحتوى|الرد|الرسالة كالتالي|""" +
            """message|message body|text|body|content|reply|sms|draft)\s*[:：\-–=]\s*""",
        RegexOption.IGNORE_CASE,
    )
    private val quotes = listOf('"' to '"', '\u201C' to '\u201D', '\u00AB' to '\u00BB', '\u2018' to '\u2019', '«' to '»')
    private val commentary = Regex(
        """^\s*(?:هي|هو|كالتالي|كما يلي|فيما يلي|here(?:'s| is)|the message is)\s*[:：]?\s*""",
        RegexOption.IGNORE_CASE,
    )

    fun body(raw: String): String {
        var t = raw.trim()
        // A label, then possibly a "here is" line, then the body.
        repeat(3) {
            val before = t
            t = t.replaceFirst(labelPrefix, "").trim()
            t = t.replaceFirst(commentary, "").trim()
            if (t == before) return@repeat
        }
        // Wrapping quotes around the whole body, but never a quote inside the sentence.
        for ((open, close) in quotes) {
            if (t.length > 1 && t.startsWith(open) && t.endsWith(close) &&
                t.indexOf(open, 1) !in 1 until t.length - 1
            ) {
                t = t.substring(1, t.length - 1).trim()
                break
            }
        }
        return t
    }
}
