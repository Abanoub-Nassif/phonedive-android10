package app.phonedive

/**
 * The characters that go into a field come from the user's own sentence, not from the model's reply.
 * The model still plans the action and picks the field; this only recovers the literal words.
 */
object Dictation {
    enum class Kind { WRITE, SEARCH }

    private val writeVerbs = listOf(
        "اكتبي", "اكتب", "اكتبلي", "اكتب لى", "اكتب لي", "اكتبله", "اكتبيلي", "أكتب", "سجل",
        "write", "type", "compose", "draft",
    )
    private val searchVerbs = listOf(
        "ابحثي", "ابحث", "ابحثلي", "ابحث لي", "دوري", "دور", "دوّر", "فتشي", "بحث", "أبحث",
        "search", "look up", "look for", "find", "google",
    )
    /** Words that connect the verb to the text and are never part of it. */
    private val connectors = listOf(
        "عن", "على", "لي", "لى", "له", "لها", "في", "علي", "من", "أن", "ان", "كلمة", "الجملة",
        "جملة", "نص", "النص", "رسالة", "الرسالة", "مسج", "المسج", "محتوى", "المحتوى",
        "the word", "the text", "the message", "for", "about", "the",
    )
    private val wrapping = listOf('"' to '"', '«' to '»', '“' to '”', '‘' to '’')

    /** Returns the literal text after the verb, or null when the sentence does not carry it clearly. */
    fun extract(request: String, kind: Kind): String? {
        val text = request.trim()
        if (text.isEmpty()) return null
        val verbs = if (kind == Kind.WRITE) writeVerbs else searchVerbs
        // The last verb wins: "افتح واتساب واكتب ..." carries the text after the second one.
        var cut = -1
        var cutLen = 0
        for (v in verbs) {
            val i = text.lastIndexOf(v, ignoreCase = true)
            if (i > cut) { cut = i; cutLen = v.length }
        }
        if (cut < 0) return null
        var rest = text.substring(cut + cutLen).trim()
        // Drop a leading connector, at most two of them ("عن كلمة ...").
        repeat(2) {
            val next = connectors.firstOrNull { c ->
                rest.startsWith(c, ignoreCase = true) &&
                    rest.length > c.length && !rest[c.length].isLetterOrDigit()
            }
            if (next != null) rest = rest.substring(next.length).trim() else return@repeat
        }
        rest = rest.trimStart(':', '：', '-', '–', '،', ',', '=').trim()
        for ((open, close) in wrapping) {
            if (rest.length > 1 && rest.first() == open && rest.last() == close) {
                rest = rest.substring(1, rest.length - 1).trim()
                break
            }
        }
        rest = rest.trimEnd('.', '!', '؟', '?', '،', ',')
        // Too short to be the real text, or it still carries another instruction: not clear enough.
        if (rest.length < 2 || rest.length > 400) return null
        val otherVerbs = (writeVerbs + searchVerbs).filter { !text.substring(cut, cut + cutLen).equals(it, true) }
        if (otherVerbs.any { rest.contains(it, ignoreCase = true) }) return null
        return rest
    }
}
