package app.phonedive

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One rule the user stated in his own words. */
data class Rule(val id: String, var text: String, val addedAt: Long, var uses: Int = 0) {
    fun day(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(addedAt))
}

/**
 * The user's own rules, kept on disk in plain markdown he can open, read and edit by hand.
 * A rule is written the moment he says it, and a capped, relevance-sorted selection goes into every prompt.
 */
class RulesStore(context: Context) {
    val file = File(context.filesDir, "rules.md")
    private val rules = ArrayList<Rule>()
    private var nextId = 1

    init { load() }

    @Synchronized fun load() {
        rules.clear()
        nextId = 1
        runCatching {
            if (file.exists()) {
                for (raw in file.readLines()) {
                    val line = raw.trim()
                    if (!line.startsWith("- ")) continue
                    val body = line.removePrefix("- ").trim()
                    if (body.isEmpty()) continue
                    val meta = META.find(body)?.groupValues
                    val text = body.replace(META, "").trim()
                    if (text.isEmpty()) continue
                    val id = meta?.getOrNull(1)?.ifBlank { null } ?: "r$nextId"
                    val added = meta?.getOrNull(2)?.toLongOrNull() ?: System.currentTimeMillis()
                    val uses = meta?.getOrNull(3)?.toIntOrNull() ?: 0
                    rules += Rule(id, text, added, uses)
                    nextId = maxOf(nextId, id.removePrefix("r").toIntOrNull() ?: nextId) + 1
                }
            }
        }
    }

    @Synchronized private fun save() {
        runCatching {
            val out = StringBuilder("# PhoneDive rules\n\n")
            out.append("Every line below is a rule you gave. Add, edit or delete lines by hand; the app reads this file again on start.\n\n")
            for (r in rules) out.append("- ").append(r.text.replace('\n', ' ')).append("   <!-- ").append(r.id).append('|').append(r.addedAt).append('|').append(r.uses).append(" -->\n")
            file.writeText(out.toString())
        }
    }

    @Synchronized fun all(): List<Rule> = rules.toList()

    fun path(): String = file.absolutePath

    /** Writes a rule straight away. Returns null when the text is empty. */
    @Synchronized fun add(text: String): Rule? {
        val clean = text.trim().replace('\n', ' ').take(400)
        if (clean.length < 2) return null
        val same = rules.firstOrNull { Words.norm(it.text) == Words.norm(clean) }
        if (same != null) return same
        val rule = Rule("r$nextId", clean, System.currentTimeMillis())
        nextId++
        rules += rule
        save()
        return rule
    }

    @Synchronized fun update(id: String, text: String): Rule? {
        val clean = text.trim().replace('\n', ' ').take(400)
        if (clean.length < 2) return null
        val rule = rules.firstOrNull { it.id == id } ?: return null
        rule.text = clean
        save()
        return rule
    }

    @Synchronized fun delete(id: String): Boolean {
        if (!rules.removeAll { it.id == id }) return false
        save()
        return true
    }

    /** Best match for a spoken phrase: the rule the user most likely means. */
    @Synchronized fun find(spoken: String): Rule? {
        val q = Words.norm(spoken)
        if (q.isEmpty()) return null
        rules.firstOrNull { Words.norm(it.text) == q }?.let { return it }
        rules.firstOrNull { Words.norm(it.text).contains(q) }?.let { return it }
        val qWords = q.split(' ').filter { it.length > 2 }.toSet()
        return rules.map { r -> r to Words.norm(r.text).split(' ').count { it in qWords } }
            .filter { it.second > 0 }
            .maxByOrNull { it.second }?.first
    }

    @Synchronized fun bump(rule: Rule) {
        rule.uses++
        save()
    }

    /**
     * The rules that go into this prompt: the ones that share words with the request first,
     * then the newest, capped so they cannot crowd out the request.
     */
    @Synchronized fun promptBlock(request: String): String {
        if (rules.isEmpty()) return ""
        val wanted = tokens(request)
        val ranked = rules.map { r ->
            val hits = tokens(r.text).count { it in wanted }
            r to (hits * 100 + r.uses * 2 + recency(r))
        }.sortedByDescending { it.second }
        val chosen = ranked.take(MAX_RULES).map { it.first }
        val out = StringBuilder()
        out.append("RULES FROM THE USER (he stated these himself; they override any default behaviour. Follow them.):\n")
        for (r in chosen) out.append("- ").append(r.text.take(240)).append('\n')
        val left = rules.size - chosen.size
        if (left > 0) out.append("($left more rules were left out to save space.)\n")
        if (out.length > MAX_CHARS) out.setLength(MAX_CHARS)
        return out.toString()
    }

    private fun recency(r: Rule): Int {
        val days = ((System.currentTimeMillis() - r.addedAt) / 86_400_000L).toInt()
        return when {
            days <= 1 -> 30
            days <= 7 -> 20
            days <= 30 -> 10
            else -> 0
        }
    }

    private fun tokens(s: String): Set<String> =
        Words.norm(s).split(' ', '\n', '.', ',', '،', '؟', '?', '!', ':', ';').filter { it.length > 1 }.toSet()

    companion object {
        const val MAX_RULES = 12
        const val MAX_CHARS = 1400
        private val META = Regex("<!--\\s*([^|>]*)\\|([^|>]*)\\|([^>]*)-->")
    }
}

/**
 * A short rolling record of what the user asked for, what was done and what failed,
 * in plain text on disk. Newest last. Injected briefly into each prompt.
 */
object Journal {
    private var file: File? = null
    private val lines = ArrayDeque<String>()

    @Synchronized fun init(dir: File) {
        file = File(dir, "memory.md")
        lines.clear()
        runCatching {
            file?.takeIf { it.exists() }?.readLines()?.forEach { raw ->
                val line = raw.trim()
                if (line.startsWith("- ")) lines += line.removePrefix("- ")
            }
        }
        while (lines.size > MAX_LINES) lines.removeFirst()
    }

    fun path(): String = file?.absolutePath ?: ""

    @Synchronized fun record(request: String, app: String, did: String, ok: Boolean) {
        val clean = request.trim().replace('\n', ' ').take(200)
        if (clean.isEmpty()) return
        val line = buildString {
            append(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()))
            append(" | «").append(clean).append("»")
            if (app.isNotBlank()) append(" | app: ").append(app.take(40))
            if (did.isNotBlank()) append(" | did: ").append(did.replace('\n', ' ').take(200))
            append(if (ok) " | done" else " | failed")
        }
        lines += line
        while (lines.size > MAX_LINES) lines.removeFirst()
        save()
    }

    @Synchronized fun entries(): List<String> = lines.toList()

    @Synchronized fun remove(index: Int) {
        if (index !in lines.indices) return
        val list = lines.toMutableList()
        list.removeAt(index)
        lines.clear()
        lines.addAll(list)
        save()
    }

    @Synchronized fun clear() {
        lines.clear()
        save()
    }

    /** The newest few entries, short, for the prompt. */
    @Synchronized fun promptBlock(): String {
        if (lines.isEmpty()) return ""
        val out = StringBuilder("WHAT HE ASKED BEFORE (newest last; use it to resolve «تاني», «زي المرة اللي فاتت», or a follow-up; never redo these):\n")
        for (l in lines.takeLast(PROMPT_LINES)) out.append("- ").append(l.take(180)).append('\n')
        return out.toString()
    }

    @Synchronized private fun save() {
        runCatching {
            val out = StringBuilder("# PhoneDive memory\n\nWhat you asked for, what was done, and what failed. Newest last. Delete lines by hand if you want.\n\n")
            for (l in lines) out.append("- ").append(l).append('\n')
            file?.writeText(out.toString())
        }
    }

    const val MAX_LINES = 200
    const val PROMPT_LINES = 8
}

/**
 * The rule commands, handled on the phone with no model round trip, so a rule is written the moment he says it.
 */
object RulesCommand {
    private const val ADD = "(?:دي قاعدة|دى قاعدة|قاعدة جديدة|اضف قاعدة|أضف قاعدة|ضيف قاعدة|خزن قاعدة|احفظ قاعدة|سجل قاعدة|قاعدة:|new rule|add rule|remember rule|rule)"
    private const val DEL = "(?:امسح قاعدة|احذف قاعدة|شيل قاعدة|الغ قاعدة|ألغي قاعدة|delete rule|remove rule|forget rule)"
    private const val EDIT = "(?:عدل قاعدة|غير قاعدة|بدل قاعدة|edit rule)"

    private val addRx = Regex("^\\s*$ADD\\s*[:\\-–]?\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val delRx = Regex("^\\s*$DEL\\s*[:\\-–]?\\s*(.+)$", RegexOption.IGNORE_CASE)
    private val editRx = Regex("^\\s*$EDIT\\s+(.+?)\\s+(?:لـ|الى|إلى|ل|to|=>|=)\\s+(.+)$", RegexOption.IGNORE_CASE)
    private val listRx = Regex(
        "^\\s*(?:القواعد|قواعدي|وريني القواعد|ورينى القواعد|قولي القواعد|اعرض القواعد|كل القواعد|ايه القواعد|إيه القواعد|rules|list rules|show rules)\\s*[؟?]?\\s*$",
        RegexOption.IGNORE_CASE,
    )
    private val memoryRx = Regex(
        "^\\s*(?:الذاكرة|وريني الذاكرة|قولي الذاكرة|memory|show memory)\\s*[؟?]?\\s*$",
        RegexOption.IGNORE_CASE,
    )

    /** Returns true when the sentence was a rule or memory command and was answered here. */
    fun handle(svc: AgentService, text: String): Boolean {
        val store = svc.rules
        editRx.matchEntire(text)?.let { m ->
            val rule = store.find(m.groupValues[1])
            if (rule == null) return reply(svc, "مفيش قاعدة بالكلام ده. القواعد: " + (store.all().size))
            store.update(rule.id, m.groupValues[2])
            return reply(svc, "اتعدلت القاعدة: " + m.groupValues[2].trim())
        }
        delRx.matchEntire(text)?.let { m ->
            val rule = store.find(m.groupValues[1])
            if (rule == null) return reply(svc, "مفيش قاعدة بالكلام ده.")
            store.delete(rule.id)
            return reply(svc, "اتمسحت القاعدة: " + rule.text.take(80))
        }
        addRx.matchEntire(text)?.let { m ->
            val rule = store.add(m.groupValues[1])
            if (rule == null) return reply(svc, "القاعدة فاضية. قول: دي قاعدة: …")
            return reply(svc, "اتحفظت القاعدة (" + store.all().size + "): " + rule.text.take(120))
        }
        if (listRx.matches(text)) {
            val all = store.all()
            if (all.isEmpty()) return reply(svc, "مفيش قواعد لسه. قول: دي قاعدة: …")
            val msg = all.mapIndexed { i, r -> "${i + 1}. ${r.text}" }.joinToString("\n")
            return reply(svc, msg)
        }
        if (memoryRx.matches(text)) {
            val entries = Journal.entries()
            if (entries.isEmpty()) return reply(svc, "الذاكرة فاضية لسه.")
            return reply(svc, entries.takeLast(10).joinToString("\n"))
        }
        return false
    }

    private fun reply(svc: AgentService, msg: String): Boolean {
        svc.overlay.showAnswer(msg, anchorBounds = null, onFollowUp = { svc.agent.sendFollowUp(it) })
        svc.voice.say(msg)
        return true
    }
}
