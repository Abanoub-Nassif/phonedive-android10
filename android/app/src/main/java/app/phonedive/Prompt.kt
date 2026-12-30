package app.phonedive

import android.content.Context
import android.os.SystemClock

/** One request and its execution history, dedup set, and learned macro trace. */
class Task(val id: String, var text: String) {
    val added = ArrayList<String>()
    val log = ArrayList<String>()
    val notes = ArrayList<String>()
    val attempted = HashSet<String>() // (verb|target) loop breaker; the screen fingerprint is not part of it
    val trace = ArrayList<MacroStep>()
    var approved = false
    var lookNext = false
    var stuck = 0
    var extraContext: String? = null
    var lastAgentMessage: String? = null
    var lastApp: String = ""
}

object Prompt {
    fun systemPrompt(provider: String = "chatgpt", languageMode: String, yoloMode: Boolean = false): String =
        ModelPrompts.systemPrompt(provider = provider, languageMode = languageMode, yoloMode = yoloMode)

    fun systemPrompt(languageMode: String): String =
        systemPrompt(provider = "chatgpt", languageMode = languageMode)

    /**
     * Prompt-cache-first ordering: stable app notes & current screen come in predictable layout,
     * with dynamic turn state cleanly separated so DeepSeek ($0.003/1M) & Claude/ChatGPT cache hits stay high.
     */
    fun turn(
        task: Task,
        obs: Observation,
        n: Int,
        appNote: String? = null,
        conversation: String = "",
        overlayNote: String? = null,
    ): String = buildString {
        // The conversation stays the same during a task, so it comes first: the provider can cache it.
        if (conversation.isNotEmpty()) append(conversation).append('\n')
        if (!appNote.isNullOrBlank()) {
            append("User notes for ${obs.app}:\n").append(appNote).append("\n\n")
        }
        append("App: ").append(obs.app)
        if (obs.pkg.isNotEmpty() && obs.pkg != obs.app) append(" (").append(obs.pkg).append(')')
        append(" | Keyboard: ").append(if (obs.keyboard) "open" else "closed")
        if (obs.privateApp) append(" | PRIVATE APP (screen reading off: ask the user, never tap blind)")
        else if (obs.sensitiveSystemDialog) append(" | SYSTEM PERMISSION/INSTALL DIALOG (do not tap)")
        append('\n')
        SplitState.describe(obs.splitPanes)?.let { append(it).append('\n') }
        append(when {
            obs.image != null && obs.somAnnotated -> "Crisp screenshot attached WITH Set-of-Marks #N tags.\n"
            obs.image != null -> "Crisp screenshot attached.\n"
            !obs.imagesPossible -> "No screenshots on this device (Android 10 has no accessibility screenshot and no screen-sharing grant). Work from the element table only: #ids, labels, values and (x,y). Never write look. Many apps (YouTube, Facebook, Instagram, Play Store) hide controls from accessibility: if the target is not in the table, do not tap blind and do not give up - open the account avatar, the More/menu button, the left drawer or the app's search, then re-read the tree.\n"
            else -> "No screenshot this turn (write look if needed).\n"
        })
        if (obs.image != null && obs.imageW > 0 && obs.imageH > 0) append(
            "Coordinates: the picture is ${obs.imageW}\u00d7${obs.imageH} pixels. Any X Y you send is a " +
                "PIXEL in that picture, exactly as you read it there, and the (x,y) in the table below " +
                "are in the same pixels.\n",
        )
        if (obs.image != null && obs.frameAt > 0L) {
            val age = SystemClock.uptimeMillis() - obs.frameAt
            if (age > 250L) append("The picture is ${age} ms older than the table. Where they disagree, the table wins.\n")
        }
        if (!overlayNote.isNullOrBlank()) append(overlayNote).append('\n')
        append("Elements (#id role \"label\" = \"value\" (x,y) [state]):\n")
        append(obs.describe())
        append("\nRequest: ").append(task.text).append('\n')
        if (task.added.isNotEmpty()) {
            append("User steered while working (newest wins):\n")
            task.added.forEach { append("- ").append(it).append('\n') }
        }
        if (!task.extraContext.isNullOrBlank()) {
            append("Phone Brain context:\n").append(task.extraContext).append('\n')
        }
        if (task.notes.isNotEmpty()) {
            append("Notes:\n")
            task.notes.forEach { append("- ").append(it).append('\n') }
        }
        if (task.log.isNotEmpty()) {
            append("History (oldest first):\n")
            task.log.takeLast(20).forEach { append("- ").append(it).append('\n') }
            if (task.log.size > 20) {
                // Twenty lines of history hide what was already tried: say it in one line.
                val failed = task.log.filter { it.contains("refused:") || it.contains("failed") }
                    .map { it.substringBefore(" -> ").take(40) }.distinct().takeLast(8)
                if (failed.isNotEmpty()) append("Tried and failed (do not repeat): ").append(failed.joinToString("; ")).append('\n')
            }
        }
        if (task.stuck > 0) {
            if (obs.imagesPossible) {
                append("NOTE: The accessibility tree did not change after the last action. Check the screenshot first — some apps (calculator, canvas, games) hide updates from accessibility. Only try a different approach if the screenshot shows no progress.\n")
            } else {
                append("NOTE: The accessibility tree did not change after the last action. No screenshot is available on this device, so do not ask for one: compare the element labels and values above, then try a different element #id, a scroll, or type into the field by #id.\n")
            }
        }
        append("Turn ").append(n).append(". Output next command lines:")
    }

    fun confirmQuestion(ctx: Context, arabic: Boolean, what: String): String {
        val clean = what.trim().trimEnd('?', '؟').trim()
        return Strings.of(ctx, arabic).getString(R.string.prompt_confirm_question_fmt, clean)
    }
    fun riskyTap(ctx: Context, arabic: Boolean, label: String): String =
        Strings.of(ctx, arabic).getString(R.string.prompt_risky_tap_fmt, label)
    fun stopped(ctx: Context, arabic: Boolean): String =
        Strings.of(ctx, arabic).getString(R.string.prompt_stopped)
    fun declined(ctx: Context, arabic: Boolean): String =
        Strings.of(ctx, arabic).getString(R.string.prompt_cancelled)
    fun tookOver(ctx: Context, arabic: Boolean): String =
        Strings.of(ctx, arabic).getString(R.string.prompt_paused)
    fun problem(ctx: Context, arabic: Boolean, msg: String): String =
        Strings.of(ctx, arabic).getString(R.string.prompt_error_fmt, msg)
    fun yes(ctx: Context, arabic: Boolean): String =
        Strings.of(ctx, arabic).getString(R.string.prompt_yes)
    fun no(ctx: Context, arabic: Boolean): String =
        Strings.of(ctx, arabic).getString(R.string.prompt_no)

    private val visual = Regex("(?i)\\b(see|look|image|photo|picture|color|colour|icon|screen|video|draw|sketch|doodle|paint|canvas|illustrate)\\b|صوره|صورة|شوف|شكل|لون|الشاشه|الشاشة|فيديو|ارسم|رسم|تلوين|خربش")
    private val drawingRx = Regex("(?i)\\b(draw|sketch|doodle|paint|canvas|illustrate)\\b|ارسم|رسم|تلوين|خربش")
    private val visualAppRx = Regex("(?i)draw|sketch|paint|canvas|ibis|procreate|infinitepainter|krita|artflow|mediabang|concepts|whiteboard")
    fun visual(text: String) = visual.containsMatchIn(text)
    fun drawing(text: String) = drawingRx.containsMatchIn(text)
    fun isVisualApp(pkg: String, app: String) = visualAppRx.containsMatchIn(pkg) || visualAppRx.containsMatchIn(app)
}
