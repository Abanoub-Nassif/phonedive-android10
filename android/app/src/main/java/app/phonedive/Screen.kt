package app.phonedive

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.util.Base64
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.math.roundToInt

internal fun <T> List<T>.uniqueEnabledLabel(
    query: String, label: (T) -> String, enabled: (T) -> Boolean, control: (T) -> Boolean,
): T? {
    if (query.isBlank()) return null
    val exact = filter { enabled(it) && label(it).trim().equals(query.trim(), ignoreCase = true) }
    return exact.filter(control).ifEmpty { exact }.singleOrNull()
}

class Element(
    val id: Int,
    val node: AccessibilityNodeInfo,
    val bounds: Rect,
    val role: String,
    val label: String,
    val value: String,
    val viewId: String,
    val editable: Boolean,
    val scrollable: Boolean,
    val password: Boolean,
    val flags: List<String>,
)

/** One look at the screen: semantic element table, optional 960px (or Set-of-Marks) screenshot, monotonic revision, and fingerprint. */
class Observation(
    val pkg: String,
    val app: String,
    val elements: List<Element>,
    val width: Int,
    val height: Int,
    val keyboard: Boolean,
    val windowSerial: Int,
    val windowId: Int = -1,
    val sensitiveSystemDialog: Boolean = false,
    val takenAt: Long = SystemClock.uptimeMillis(),
    val splitPanes: List<WindowBox> = emptyList(),
    var screenRevision: Int = 0,
    val contentSerial: Int = 0,
    /** True when the user's private-apps list covers this screen: nothing may be read, captured or tapped blind. */
    val privateApp: Boolean = false,
) {
    var image: String? = null
    var somAnnotated: Boolean = false
    /** The size of the JPEG the model actually sees, so its pixel numbers can be mapped back to the screen. */
    var imageW = 0
    var imageH = 0
    /** The size of the last picture actually sent, so a turn with no new picture still has a space. */
    var lastImageW = 0
    var lastImageH = 0
    /** When the picture was produced, in uptime ms: a picture older than the table is a trap. */
    var frameAt = 0L
    /** False on Android 10 without a screen-sharing grant: no picture is possible at all. */
    var imagesPossible: Boolean = true

    val labelled get() = elements.count { it.label.isNotEmpty() }

    /** Fingerprint changes when package, labels, flags, or editor text or bounds change (catches keypad progress!). */
    val fingerprint: Int by lazy {
        val sb = StringBuilder(pkg).append('|').append(keyboard).append('|')
        for (e in elements) {
            sb.append(e.label).append(':').append(e.value).append(e.bounds).append(e.viewId).append(':').append(e.flags).append(';')
        }
        sb.toString().hashCode()
    }

    val signature get() = fingerprint

    fun element(id: Int) = elements.getOrNull(id - 1)

    fun gridX(px: Int) = (px * 1000L / (width - 1).coerceAtLeast(1)).toInt().coerceIn(0, 1000)
    fun gridY(px: Int) = (px * 1000L / (height - 1).coerceAtLeast(1)).toInt().coerceIn(0, 1000)
    fun pxX(grid: Int) = (grid.coerceIn(0, 1000) * (width - 1) / 1000f)
    fun pxY(grid: Int) = (grid.coerceIn(0, 1000) * (height - 1) / 1000f)

    /**
     * A number the model read off the picture, as a point on the screen. Same shape scales directly;
     * a picture of a different shape is scaled uniformly and centred. With no picture the numbers are
     * the 0-1000 grid, which is all the element table can give.
     */
    /** True when the numbers in the table and in a command are pixels of a picture. */
    fun inPictureSpace(): Boolean = spaceW() > 0 && spaceH() > 0

    /** The picture the numbers belong to: this observation's own, else the last one that was sent. */
    private fun spaceW(): Int = if (imageW > 0) imageW else lastImageW

    private fun spaceH(): Int = if (imageH > 0) imageH else lastImageH

    /**
     * A number the model read off the picture, as a point on the screen. Same shape scales directly;
     * a picture of a different shape is scaled uniformly and centred. With no picture the numbers are
     * the 0-1000 grid, which is all the element table can give.
     */
    fun picturePoint(a: Int, b: Int): Pair<Float, Float> {
        val iw = spaceW()
        val ih = spaceH()
        if (iw <= 0 || ih <= 0) return pxX(a) to pxY(b)
        val sx = width.toFloat() / iw
        val sy = height.toFloat() / ih
        if (kotlin.math.abs(sx - sy) <= 0.02f * maxOf(sx, sy)) return (a * sx) to (b * sy)
        val s = minOf(sx, sy)
        return (a * s + (width - iw * s) / 2f) to (b * s + (height - ih * s) / 2f)
    }

    fun at(x: Float, y: Float) = elements.filter { it.bounds.contains(x.toInt(), y.toInt()) }
        .minByOrNull { it.bounds.width().toLong() * it.bounds.height() }

    fun findByLabel(query: String): Element? =
        elements.uniqueEnabledLabel(query, { it.label }, { "disabled" !in it.flags }, { it.role != "text" })
            ?: search(query)

    /**
     * Ranked search instead of an exact string: a settings gear is often only a content description,
     * a view id or a hint. Scores every element of the whole screen and takes the best when it is
     * clearly better than the rest.
     */
    fun search(query: String): Element? {
        val q = Words.norm(query)
        if (q.isEmpty()) return null
        val tokens = q.split(' ').filter { it.length > 1 }
        var best: Element? = null
        var bestScore = 0
        var second = 0
        for (e in elements) {
            if ("disabled" in e.flags) continue
            val id = e.viewId.substringAfterLast('/').replace('_', ' ')
            val hay = Words.norm(listOf(e.label, e.value, id, e.role).joinToString(" "))
            if (hay.isBlank()) continue
            var score = 0
            if (Words.norm(e.label) == q) score += 100
            if (hay.contains(q)) score += 40
            score += tokens.count { hay.contains(it) } * 12
            if (e.role != "text") score += 10
            if (e.editable) score += 4
            if ("clickable" in e.flags) score += 6
            if (score > bestScore) { second = bestScore; bestScore = score; best = e }
            else if (score > second) second = score
        }
        // A near-tie means the screen has several similar controls; guessing there is worse than saying so.
        return if (bestScore >= 24 && bestScore > second) best else null
    }

    fun sameWindow(other: Observation) = pkg == other.pkg && windowId == other.windowId &&
        windowSerial == other.windowSerial && width == other.width && height == other.height &&
        !sensitiveSystemDialog && !other.sensitiveSystemDialog

    fun sameTarget(id: Int, old: Observation): Boolean {
        val a = old.element(id) ?: return false
        val b = element(id) ?: return false
        return sameWindow(old) && a.label == b.label && a.viewId == b.viewId &&
            a.role == b.role && a.value == b.value && a.bounds == b.bounds &&
            a.flags == b.flags && "disabled" !in b.flags
    }

    fun calculatorKey(cmd: Cmd): Element? {
        if (keyboard || cmd.verb != "tap" || cmd.nums.isNotEmpty() ||
            pkg !in setOf("com.google.android.calculator", "com.android.calculator2", "com.sec.android.app.popupcalculator")) return null
        val key = if (cmd.ref != null) element(cmd.ref) else findByLabel(cmd.text.orEmpty())
        return key?.takeIf { it.role != "text" && "disabled" !in it.flags &&
            it.label.lowercase() in setOf("0","1","2","3","4","5","6","7","8","9","+","−","-","×","÷","=",".","plus","minus","equals","multiply","divide") }
    }

    fun allowsKeyPair(first: Cmd, next: Cmd, fresh: Observation): Boolean {
        val keys = elements.filter { it.role != "text" }
        return calculatorKey(first) != null && calculatorKey(next) != null &&
            fresh.calculatorKey(next)?.id == calculatorKey(next)?.id &&
            keys.size >= 10 && keys.size == fresh.elements.count { it.role != "text" } &&
            keys.all { fresh.sameTarget(it.id, this) }
    }

    fun describe(limit: Int = Screen.PROMPT_ELEMENT_BUDGET): String = buildString {
        if (privateApp) {
            append("PRIVATE APP: the user turned screen reading off for this app. Nothing is readable, no ")
            append("picture is possible, and taps here need the user's own confirmation. Ask the user instead.\n")
        }
        val chosen = UiTreePrioritizer.select(elements, limit)
        for (e in chosen) {
            append('#').append(e.id).append(' ').append(e.role)
            if (e.label.isNotEmpty()) append(' ').append(quote(e.label))
            if (e.value.isNotEmpty()) append(" = ").append(quote(e.value))
            // The same space a command is executed in: one answer for the table and the press.
            val cx = e.bounds.centerX()
            val cy = e.bounds.centerY()
            val px = if (inPictureSpace()) cx * spaceW() / width.coerceAtLeast(1) else gridX(cx)
            val py = if (inPictureSpace()) cy * spaceH() / height.coerceAtLeast(1) else gridY(cy)
            append(" (").append(px).append(',').append(py).append(')')
            SplitState.paneTagForPoint(e.bounds.centerX(), e.bounds.centerY(), splitPanes)?.let {
                append(" [").append(it).append(']')
            }
            for (f in e.flags) append(" [").append(f).append(']')
            append('\n')
        }
        if (elements.isEmpty()) append("(no readable elements: use the screenshot and coordinates)\n")
    }

    companion object {
        fun quote(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

        /** Compact structured diff telling the model exactly what changed after an action. */
        fun diff(before: Observation, after: Observation): String {
            if (before.pkg != after.pkg) return "app -> ${after.app} (${after.elements.size} items)"
            val notes = ArrayList<String>()
            if (before.keyboard != after.keyboard) notes += if (after.keyboard) "keyboard opened" else "keyboard closed"
            val oldLabels = before.elements.mapTo(HashSet()) { "${it.role}:${it.label}:${it.value}:${it.flags}" }
            val added = after.elements.filter { "${it.role}:${it.label}:${it.value}:${it.flags}" !in oldLabels }
            val selected = added.firstOrNull { "selected" in it.flags && it.label.isNotEmpty() }
            if (selected != null) notes += "selected \"${selected.label.take(30)}\""
            val field = added.firstOrNull { it.editable && ("focused" in it.flags || it.value.isNotEmpty()) }
            if (field != null) notes += "field \"${field.label.ifEmpty { "input" }.take(24)}\"=${quote(field.value.take(30))}"
            val newTexts = added.filter { it.label.isNotEmpty() && it != selected && it != field }
                .map { it.label.take(28) }.distinct().take(3)
            if (newTexts.isNotEmpty()) notes += "new: ${newTexts.joinToString(", ")}"
            return if (notes.isEmpty()) {
                if (before.fingerprint == after.fingerprint) "no UI tree change" else "screen updated"
            } else notes.joinToString("; ")
        }
    }
}

class Screen(private val svc: AgentService) {
    private val sensitivePackages = setOf(
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
    )

    /** Apps the user marked private (banks, password managers): never read, never captured, never sent. */
    private fun privateApps(): Set<String> = runCatching { svc.prefs.privateAppSet }.getOrDefault(emptySet())

    private fun activePackage(): String =
        runCatching { svc.rootInActiveWindow?.packageName?.toString().orEmpty() }.getOrDefault("")

    fun isPrivateNow(): Boolean {
        val priv = privateApps()
        if (priv.isEmpty()) return false
        val p = activePackage().lowercase()
        if (p.isNotEmpty() && p in priv) return true
        // rootInActiveWindow is null in many apps on Android 10, and a private app can sit in a split pane
        // that is not the active window, so every visible application window is checked.
        return runCatching {
            svc.windows.any { w ->
                w.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION &&
                    (w.root?.packageName?.toString().orEmpty().lowercase() in priv)
            }
        }.getOrDefault(false)
    }
    private val revisionCounter = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile private var cachedTree: Observation? = null
    @Volatile private var cachedImageRevision = -1
    @Volatile private var cachedImageSom = false
    @Volatile private var cachedImageBase64: String? = null
    /** The size of the picture held in the cache: a cached picture without a size reads as a grid. */
    @Volatile private var cachedImageW = 0
    @Volatile private var cachedImageH = 0
    /** The size of the last picture actually sent, for a press that arrives with no picture of its own. */
    @Volatile var lastImageW = 0
    @Volatile var lastImageH = 0
    /** The size the last picture was encoded at: a different size is a different space. */
    private var lastMaxDim = 0

    fun invalidateCache() {
        cachedTree = null
        cachedImageRevision = -1
        cachedImageBase64 = null
    }

    /** Refreshes the cached accessibility tree proactively on background window/content events (Action #21). */
    fun refreshCacheInBackground() {
        runCatching { tree(forceFresh = true) }
    }

    /**
     * The screen's real size, from one source on every Android version: the display itself. A
     * WindowMetrics read from a service is not guaranteed to be the whole display, and two sources
     * that disagree by a status bar put every coordinate off by that much.
     */
    fun size(): Pair<Int, Int> = runCatching {
        val wm = svc.getSystemService(WindowManager::class.java)
        val dm = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        if (dm.widthPixels > 0 && dm.heightPixels > 0) {
            // A metrics read that disagrees with the window bounds is worth knowing about.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val b = wm.maximumWindowMetrics.bounds
                if (b.width() != dm.widthPixels || b.height() != dm.heightPixels) {
                    L.w("Screen", "size: real ${dm.widthPixels}x${dm.heightPixels} but window bounds ${b.width()}x${b.height()}")
                }
            }
            dm.widthPixels to dm.heightPixels
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            0 to 0
        }
    }.getOrDefault(0 to 0).let { if (it.first > 0 && it.second > 0) it else 1080 to 1920 }

    /**
     * The picture being sent decides the space: its size is recorded where the next turn, which may
     * look at the tree before it looks at the picture, can find it.
     */
    private fun rememberSpace(somFor: Observation?) {
        val w = somFor?.imageW ?: 0
        val h = somFor?.imageH ?: 0
        if (w <= 0 || h <= 0) return
        cachedImageW = w
        cachedImageH = h
        lastImageW = w
        lastImageH = h
    }

    /** True when the frame behind the next picture is fresh enough for badges to mean anything. */
    private fun marksFreshNow(): Boolean {
        val at = svc.projectionStream.frameAtMs
        return at == 0L || SystemClock.uptimeMillis() - at < 300L
    }

    /** Pictures need Android 11+ or an active MediaProjection grant; Android 10 has neither by default. */
    fun canCapture(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R || svc.projectionStream.isActive

    fun activeWindowId(): Int = runCatching {
        svc.windows.firstOrNull { it.isActive && it.type == AccessibilityWindowInfo.TYPE_APPLICATION }?.id
            ?: svc.rootInActiveWindow?.windowId ?: -1
    }.getOrDefault(-1)

    /**
     * The same walk, off the UI thread. A tree is up to 2500 nodes and several binder calls each, so
     * anything on the main thread that can wait should come through here.
     */
    suspend fun treeAsync(forceFresh: Boolean = false, stampAfter: Boolean = false): Observation =
        withContext(Dispatchers.Default) { tree(forceFresh, stampAfter) }

    /** Reads the semantic element table fast (~20-60 ms), reusing a hot cache when unchanged (Actions #21/#22). */
    fun tree(forceFresh: Boolean = false, stampAfter: Boolean = false): Observation {
        val now = SystemClock.uptimeMillis()
        if (!forceFresh) {
            val cached = cachedTree
            if (cached != null &&
                cached.windowSerial == svc.windowSerial &&
                cached.contentSerial == svc.contentSerial &&
                now - cached.takenAt < 250L
            ) {
                return cached
            }
        }
        // Read before the walk, not after: the walk now runs off the main thread while events keep
        // arriving, and a serial taken at the end would stamp old content as fresh. The one exception
        // is an after-action read (stampAfter), which wants the serial as it stands once the walk is
        // done so a change during the walk is not missed.
        val windowSerialAtStart = svc.windowSerial
        val contentSerialAtStart = svc.contentSerial
        val (w, h) = size()
        val screen = Rect(0, 0, w, h)
        val out = ArrayList<Element>()
        var visited = 0
        var keyboard = false
        var pkg = ""
        var winId = -1
        var sensitive = false

        val windows = runCatching { svc.windows }.getOrDefault(emptyList())
        val winBoxes = windows.mapNotNull { win ->
            val r = Rect().also(win::getBoundsInScreen)
            if (r.isEmpty) return@mapNotNull null
            val kind = when (win.type) {
                AccessibilityWindowInfo.TYPE_APPLICATION -> WindowBox.Kind.APP
                AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER -> WindowBox.Kind.DIVIDER
                else -> WindowBox.Kind.OTHER
            }
            val rPkg = win.root?.packageName?.toString().orEmpty()
            if (kind == WindowBox.Kind.APP && rPkg == svc.packageName) return@mapNotNull null
            WindowBox(kind, rPkg, if (rPkg.isNotEmpty()) appLabel(rPkg) else "", r.left, r.top, r.right, r.bottom)
        }
        val splitPanes = SplitState.panes(winBoxes, w, h)
        val splitPkgs = splitPanes.mapTo(HashSet()) { it.pkg }

        val roots = ArrayList<AccessibilityNodeInfo>()
        val activeWin = windows.firstOrNull { it.isActive && it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val activePkg = activeWin?.root?.packageName?.toString()
        if (activeWin != null) winId = activeWin.id
        val priv = privateApps()
        if (!activePkg.isNullOrEmpty() && activePkg.lowercase() in priv) {
            // The user marked this app private: the model gets the app name and nothing else.
            val blocked = Observation(
                pkg = activePkg,
                app = "${appLabel(activePkg)} (private)",
                elements = ArrayList(),
                width = w,
                height = h,
                keyboard = keyboard,
                windowSerial = windowSerialAtStart,
                windowId = winId,
                sensitiveSystemDialog = true,
                privateApp = true,
                splitPanes = splitPanes,
                screenRevision = revisionCounter.incrementAndGet(),
                contentSerial = contentSerialAtStart,
            ).also { it.lastImageW = lastImageW; it.lastImageH = lastImageH }
            cachedTree = blocked
            return blocked
        }

        for (win in windows.sortedByDescending { it.layer }) {
            when (win.type) {
                AccessibilityWindowInfo.TYPE_INPUT_METHOD -> { keyboard = true; continue }
                AccessibilityWindowInfo.TYPE_APPLICATION -> {}
                AccessibilityWindowInfo.TYPE_SYSTEM -> {
                    val r = Rect().also(win::getBoundsInScreen)
                    if (r.height() < h / 5) continue
                }
                else -> continue
            }
            val root = win.root ?: continue
            val rPkg = root.packageName?.toString().orEmpty()
            if (rPkg == svc.packageName) continue
            if (rPkg.isNotEmpty() && rPkg.lowercase() in priv) continue
            if (SystemUiPolicy.isSensitiveSystemWindow(win.type, rPkg, root)) sensitive = true
            if (win.type == AccessibilityWindowInfo.TYPE_APPLICATION && activePkg != null && rPkg != activePkg && rPkg !in splitPkgs) continue
            if (pkg.isEmpty() && win.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                pkg = rPkg
                if (winId < 0) winId = win.id
            }
            roots += root
        }
        if (roots.isEmpty()) {
            svc.rootInActiveWindow?.let {
                val rPkg = it.packageName?.toString().orEmpty()
                if (rPkg != svc.packageName) {
                    roots += it
                    pkg = rPkg
                    winId = it.windowId
                    if (rPkg in sensitivePackages) sensitive = true
                }
            }
        }

        val scratch = Rect()
        // A string key on purpose: a hash collision here would silently drop a real element, and an
        // agent that cannot see a button cannot press it - the worst failure this app can have.
        val seen = HashSet<String>(256)
        fun add(node: AccessibilityNodeInfo, r: Rect, role: String, label: String, value: String, flags: List<String>) {
            val vid = node.viewIdResourceName.orEmpty()
            // Two elements with the same text are the same element only when they sit within a few
            // pixels of each other and come from the same view: a 12px bucket dropped a real button.
            if (label.isNotEmpty() && !seen.add(label + "@" + r.centerX() / 4 + "," + r.centerY() / 4 + "#" + vid)) return
            val isPass = node.isPassword || EditorSecurity.isSensitiveInputType(
                node.inputType,
                label,
                node.hintText,
                node.contentDescription,
                vid,
                runCatching { node.labeledBy?.text }.getOrNull(),
            )
            out += Element(out.size + 1, node, r, role, label, value, vid, node.isEditable, node.isScrollable, isPass, flags)
        }

        fun walk(node: AccessibilityNodeInfo, insideAction: Boolean, depth: Int) {
            if (++visited > 2500 || out.size >= MAX_ELEMENTS || depth > 60) return
            if (!node.isVisibleToUser) return
            // One scratch Rect for the whole walk: every node used to allocate one just to ask whether
            // it is on screen. The bounds that are kept are copied at the moment they are kept, and no
            // line may read r after the children loop - the children have overwritten it by then.
            // It is emptied first: a call that throws or writes nothing would otherwise leave the
            // previous node's bounds here and register this element at another element's place.
            val r = scratch
            r.setEmpty()
            if (runCatching { node.getBoundsInScreen(r) }.isFailure) return
            if (!r.intersect(screen) || r.width() < 2 || r.height() < 2) return
            val own = ownLabel(node)
            val actionable = node.isClickable || node.isLongClickable || node.isEditable || node.isCheckable || node.isScrollable
            if (actionable) {
                val label = when {
                    node.isEditable -> clean(node.hintText ?: node.contentDescription ?: idName(node))
                    own.isNotEmpty() -> own
                    else -> childText(node).ifEmpty { idName(node) }
                }
                val value = if (node.isEditable && !node.isPassword && !node.isShowingHintText && node.text != null && node.text?.toString() != node.hintText?.toString())
                    clean(node.text) else if (node.isPassword && !node.text.isNullOrEmpty()) "•••" else ""
                add(node, Rect(r), role(node), label, value, flags(node))
                for (i in 0 until node.childCount) {
                    val child = node.getChild(i) ?: continue
                    val mark = out.size
                    walk(child, !node.isScrollable, depth + 1)
                    // API < 33 keeps every node it hands out until it is recycled, and the pool runs dry.
                    if (Build.VERSION.SDK_INT < 33 && out.size == mark) runCatching { child.recycle() }
                }
            } else {
                if (own.isNotEmpty() && !insideAction) add(node, Rect(r), "text", own, "", flags(node))
                for (i in 0 until node.childCount) {
                    val child = node.getChild(i) ?: continue
                    val mark = out.size
                    walk(child, insideAction, depth + 1)
                    if (Build.VERSION.SDK_INT < 33 && out.size == mark) runCatching { child.recycle() }
                }
            }
        }
        for (root in roots) walk(root, false, 0)
        val candidate = Observation(
            pkg = pkg,
            app = appLabel(pkg),
            elements = out,
            width = w,
            height = h,
            keyboard = keyboard,
            windowSerial = if (stampAfter) svc.windowSerial else windowSerialAtStart,
            windowId = winId,
            sensitiveSystemDialog = sensitive,
            splitPanes = splitPanes,
            screenRevision = 0,
            contentSerial = if (stampAfter) svc.contentSerial else contentSerialAtStart,
        ).also { it.lastImageW = lastImageW; it.lastImageH = lastImageH }
        val prev = cachedTree
        val sameVisualTree = prev != null &&
            prev.pkg == candidate.pkg &&
            prev.windowId == candidate.windowId &&
            prev.keyboard == candidate.keyboard &&
            prev.fingerprint == candidate.fingerprint
        val rev = if (sameVisualTree && prev.screenRevision > 0) prev.screenRevision else revisionCounter.incrementAndGet()
        candidate.screenRevision = rev
        // A stampAfter read takes its serials after the walk, so its content and its stamp do not
        // belong to each other. Caching it would make the next tree() a cache hit on a mixed tree.
        if (!stampAfter) cachedTree = candidate
        return candidate
    }

    private suspend fun captureRawBitmap(allowSplit: Boolean, timeoutMs: Long, retryOnNull: Boolean): Bitmap? {
        // A private app is never photographed, not even through the screen-sharing stream.
        if (isPrivateNow()) return null
        // The MediaProjection frame is deliberately not returned from here: it is the stream's live
        // buffer, and a caller that scaled or recycled it crashed the app. Both capture paths draw it
        // under the stream's own frame lock instead (see captureClean / captureBitmapClean).
        // On Android 10 there is no other way to take a picture: takeScreenshot() starts at 11.
        // Nothing is hidden for a capture that cannot happen, because that is what made the pill
        // blink for ~374 ms per attempt and still returned null.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            svc.noteCaptureNeedsShare()
            return null
        }
        var bmp: Bitmap? = null
        if (Build.VERSION.SDK_INT >= 34 && !allowSplit) {
            val win = runCatching { svc.windows }.getOrDefault(emptyList())
                .firstOrNull { it.isActive && it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            val r = Rect().also { win?.getBoundsInScreen(it) }
            val (w, h) = size()
            if (win != null && r.left <= 0 && r.top <= 0 && r.right >= w && r.bottom >= h) {
                bmp = withTimeoutOrNull(timeoutMs) { shotWindow(win.id) }
            }
        }
        if (bmp == null) {
            // Android 11 allows one picture each second. Wait before PhoneDive's own panel is hidden.
            if (Build.VERSION.SDK_INT < 31) delay((lastShotAt + 1050 - SystemClock.uptimeMillis()).coerceAtLeast(0))
            // One attempt inside the hidden window: a retry there would keep the screen hidden for nothing.
            bmp = svc.overlay.hiddenWhile { withTimeoutOrNull(timeoutMs) { shot() } }
            if (bmp == null && retryOnNull) {
                // The overlay is back before the second try.
                delay(340)
                bmp = svc.overlay.hiddenWhile { withTimeoutOrNull(timeoutMs) { shot() } }
            }
        }
        return bmp
    }

    /**
     * Captures a crisp 960px Q78 screenshot without PhoneDive's own overlays.
     * On API 34+, takeScreenshotOfWindow shoots ONLY the active app window (zero blink, zero MediaProjection prompt),
     * unless split-screen is active (in which case full-display capture shows both panes).
     * When [somFor] is provided, draws compact Set-of-Marks (#N) badges on the image sent to the VLM.
     */
    suspend fun captureClean(maxDim: Int = 960, quality: Int = 78, somFor: Observation? = null, marks: Boolean = true): String? {
        // A picture at a new size is a new space: the numbers read off the old one mean nothing here.
        if (maxDim != lastMaxDim) {
            lastMaxDim = maxDim
            lastImageW = 0
            lastImageH = 0
            cachedImageW = 0
            cachedImageH = 0
            cachedImageBase64 = null
            cachedImageRevision = -1
        }
        val rev = somFor?.screenRevision ?: -1
        val wantSom = marks && somFor != null && somFor.elements.isNotEmpty()
        if (rev > 0 && rev == cachedImageRevision && wantSom == cachedImageSom && cachedImageBase64 != null &&
            somFor != null && somFor.windowSerial == svc.windowSerial && somFor.contentSerial == svc.contentSerial
        ) {
            // A cached picture still has a size, and without it the numbers the model reads off that
            // picture would be read as a grid. The cache carries the size with the bytes.
            if (cachedImageW > 0 && cachedImageH > 0) {
                somFor.imageW = cachedImageW
                somFor.imageH = cachedImageH
                lastImageW = cachedImageW
                lastImageH = cachedImageH
            }
            return cachedImageBase64
        }
        // No picture can be taken on this Android version without the screen-sharing grant:
        // answer with the last picture (or none) and never blink the overlay for it.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R && !svc.projectionStream.isActive) {
            svc.noteCaptureNeedsShare()
            return cachedImageBase64
        }
        // A second attempt inside 400 ms cannot show anything new on this hardware.
        val since = SystemClock.uptimeMillis() - lastShotAt
        if (since in 0 until 400 && cachedImageBase64 != null && cachedImageBase64 != "null") {
            if (cachedImageW > 0 && cachedImageH > 0 && somFor != null) {
                somFor.imageW = cachedImageW
                somFor.imageH = cachedImageH
            }
            if (cachedImageW > 0 && cachedImageH > 0) {
                lastImageW = cachedImageW
                lastImageH = cachedImageH
            }
            return cachedImageBase64
        }
        // A picture whose shape is not the screen's would put every pixel somewhere else: say so.
        somFor?.let { o ->
            if (o.imageW > 0 && o.imageH > 0) {
                val pic = o.imageW.toFloat() / o.imageH
                val scr = size().let { (w, h) -> w.toFloat() / h.coerceAtLeast(1) }
                if (kotlin.math.abs(pic - scr) > 0.02f * scr) {
                    L.w("Screen", "picture ${o.imageW}x${o.imageH} (${"%.3f".format(pic)}) is not the screen's shape (${"%.3f".format(scr)})")
                }
            }
        }
        val isSplit = somFor?.splitPanes?.size?.let { it >= 2 } == true
        // The projection frame is scaled, marked and encoded while the stream holds its frame lock.
        // The frame itself never leaves the stream, so the next frame cannot be copied into it and
        // stop() cannot recycle it in the middle of the draw.
        if (svc.projectionStream.isActive && !isPrivateNow()) {
            var fromStream = withContext(Dispatchers.Default) {
                svc.projectionStream.withFrame { frame -> encode(frame, maxDim, quality, somFor, marks) }
            }
            if (fromStream == null) {
                // The stream publishes one frame a second on Android 10, so an empty cache is usually
                // the next frame arriving rather than a missing grant: wait long enough for it to.
                delay(if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) 300L else 120L)
                fromStream = withContext(Dispatchers.Default) {
                    svc.projectionStream.withFrame { frame -> encode(frame, maxDim, quality, somFor, marks) }
                }
            }
            if (fromStream != null) {
                rememberSpace(somFor)
                if (rev > 0) {
                    cachedImageRevision = rev
                    cachedImageSom = wantSom && marksFreshNow()
                    cachedImageW = somFor?.imageW ?: 0
                    cachedImageH = somFor?.imageH ?: 0
                    cachedImageBase64 = fromStream
                }
                return fromStream
            }
            // Nothing is cached yet. Android 10 has no other way to take a picture than this stream.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                svc.noteCaptureNeedsShare()
                // An older picture stands in only for the very tree it was taken for, never for a
                // different screen: a frame from a minute ago is worse than no picture at all.
                if (rev > 0 && cachedImageRevision == rev && cachedImageBase64 != null) {
                    somFor?.let {
                        it.imageW = cachedImageW
                        it.imageH = cachedImageH
                    }
                    if (cachedImageW > 0 && cachedImageH > 0) {
                        lastImageW = cachedImageW
                        lastImageH = cachedImageH
                    }
                    return cachedImageBase64
                }
                return null
            }
        }
        val bmp = captureRawBitmap(allowSplit = isSplit, timeoutMs = 1500, retryOnNull = true) ?: return null
        val encoded = withContext(Dispatchers.Default) { encode(bmp, maxDim, quality, somFor, marks) }
        // encode() no longer frees its source, because the projection frame is not its to free. A
        // screenshot from shot()/shotWindow() is a fresh bitmap owned here, and nothing else frees it.
        if (!svc.projectionStream.isLiveFrame(bmp)) bmp.recycle()
        if (rev > 0 && encoded != null) {
            cachedImageRevision = rev
            cachedImageSom = wantSom && marksFreshNow()
            cachedImageW = somFor?.imageW ?: 0
            cachedImageH = somFor?.imageH ?: 0
            cachedImageBase64 = encoded
        }
        if (encoded != null) {
            // The picture is about to be sent: this is the space the next command's numbers live in.
            val w = somFor?.imageW ?: 0
            val h = somFor?.imageH ?: 0
            if (w > 0 && h > 0) {
                lastImageW = w
                lastImageH = h
            }
        }
        return encoded
    }

    /**
     * Captures a clean ARGB_8888 bitmap (without PhoneDive's overlay) for Skydive WebRTC streaming.
     * When [targetWidth] and [targetHeight] are provided, scales directly to that exact size in one pass.
     */
    suspend fun captureBitmapClean(maxDim: Int = 1536, targetWidth: Int = 0, targetHeight: Int = 0): Bitmap? {
        // This caller owns and recycles what it gets, so the live frame is copied under the lock
        // instead of being handed out: it used to recycle the stream's own buffer.
        if (svc.projectionStream.isActive && !isPrivateNow()) {
            val copy = withContext(Dispatchers.Default) {
                svc.projectionStream.withFrame { frame ->
                    val out = scaleToTarget(frame, maxDim, targetWidth, targetHeight)
                    if (out === frame) runCatching { frame.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() else out
                }
            }
            if (copy != null) return copy
        }
        val bmp = captureRawBitmap(allowSplit = false, timeoutMs = 1200, retryOnNull = false) ?: return null
        val scaled = scaleToTarget(bmp, maxDim, targetWidth, targetHeight)
        if (scaled !== bmp) bmp.recycle()
        return scaled
    }

    /** The one scaling rule both capture paths share. Returns [bmp] itself when no scaling is needed. */
    private fun scaleToTarget(bmp: Bitmap, maxDim: Int, targetWidth: Int, targetHeight: Int): Bitmap {
        val (tw, th) = if (targetWidth > 0 && targetHeight > 0) {
            if (bmp.width == targetWidth && bmp.height == targetHeight) return bmp
            targetWidth to targetHeight
        } else {
            val ratio = minOf(1f, maxDim.toFloat() / maxOf(bmp.width, bmp.height).coerceAtLeast(1))
            if (ratio >= 0.99f) return bmp
            ((bmp.width * ratio).roundToInt() / 2 * 2).coerceAtLeast(2) to
                ((bmp.height * ratio).roundToInt() / 2 * 2).coerceAtLeast(2)
        }
        return Bitmap.createScaledBitmap(bmp, tw, th, true)
    }

    @android.annotation.TargetApi(34)
    private suspend fun shotWindow(id: Int): Bitmap? = suspendCancellableCoroutine { cont ->
        svc.takeScreenshotOfWindow(id, svc.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                val buffer = result.hardwareBuffer
                val bitmap = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                buffer.close()
                if (cont.isActive) cont.resume(bitmap)
            }
            override fun onFailure(errorCode: Int) { if (cont.isActive) cont.resume(null) }
        })
    }

    @Volatile private var lastShotAt = 0L

    private suspend fun shot(): Bitmap? {
        // AccessibilityService.takeScreenshot() only exists on Android 11+. On Android 10 the
        // picture has to come from the in-app screen-sharing grant (MediaProjection) instead.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return shotNow()
    }

    @androidx.annotation.RequiresApi(30)
    private suspend fun shotNow(): Bitmap? = suspendCancellableCoroutine { cont ->
        lastShotAt = SystemClock.uptimeMillis()
        svc.takeScreenshot(Display.DEFAULT_DISPLAY, svc.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                val buffer = result.hardwareBuffer
                val bitmap = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                buffer.close()
                if (cont.isActive) cont.resume(bitmap)
            }
            override fun onFailure(errorCode: Int) { if (cont.isActive) cont.resume(null) }
        })
    }

    private fun encode(bitmap: Bitmap, maxDim: Int, quality: Int, somFor: Observation?, marks: Boolean = true): String? {
        val ratio = minOf(1f, maxDim.toFloat() / maxOf(bitmap.width, bitmap.height))
        val tw = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val th = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        // One mutable bitmap at the final size: the scale and the Set-of-Marks pass used to need two
        // more full-size copies (~1MB each on a 720p screen).
        val outBmp = runCatching { Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888) }.getOrNull() ?: return null
        // A frame that died between the capture and this draw is a picture lost, not a crash: a
        // "Canvas: trying to use a recycled bitmap" here used to take the whole app down.
        // Badges drawn from the current table onto a frame that is a second old point at rows that have
        // already scrolled away: on a stale frame the picture carries no badges at all.
        val frameAge = svc.projectionStream.frameAtMs.let { if (it > 0L) SystemClock.uptimeMillis() - it else 0L }
        val marksFresh = marks && (svc.projectionStream.frameAtMs == 0L || frameAge < 300L)
        val drawn = runCatching {
            Canvas(outBmp).drawBitmap(bitmap, null, Rect(0, 0, tw, th), Paint(Paint.FILTER_BITMAP_FLAG))
            if (marksFresh && somFor != null && somFor.elements.isNotEmpty()) drawSetOfMarks(outBmp, somFor)
        }.isSuccess
        val bytes = if (!drawn) null else runCatching {
            ByteArrayOutputStream().also { outBmp.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
        }.getOrNull()
        runCatching { outBmp.recycle() }
        if (bytes == null) return null
        // Only a picture that actually reached the JPEG describes the marks that were drawn on it.
        // The size is recorded for every picture, marks or not: the model's numbers are read off this
        // image, and a picture with no size is a picture nobody can map back to the screen.
        somFor?.let {
            it.imageW = tw
            it.imageH = th
            it.frameAt = svc.projectionStream.frameAtMs.takeIf { at -> at > 0L } ?: SystemClock.uptimeMillis()
        }
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    /** Draws high-contrast Set-of-Marks (#N) badges directly onto the JPEG sent to the VLM (invisible to user). */
    private fun drawSetOfMarks(bmp: Bitmap, obs: Observation) {
        val canvas = Canvas(bmp)
        val sx = bmp.width.toFloat() / obs.width
        val sy = bmp.height.toFloat() / obs.height
        val box = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f; color = 0xCCFF3B30.toInt() }
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = 0xE6111827.toInt() }
        val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 13f; isFakeBoldText = true }
        var drawn = 0
        for (e in obs.elements) {
            if (e.role == "text" || e.role == "list") continue
            if (++drawn > 55) break
            val l = e.bounds.left * sx; val t = e.bounds.top * sy; val r = e.bounds.right * sx; val b = e.bounds.bottom * sy
            canvas.drawRect(l, t, r, b, box)
            val tag = "#${e.id}"
            val tw = txt.measureText(tag)
            val tx = l.coerceIn(0f, bmp.width - tw - 6f)
            val ty = t.coerceIn(0f, bmp.height - 16f)
            canvas.drawRoundRect(RectF(tx, ty, tx + tw + 6f, ty + 16f), 4f, 4f, bg)
            canvas.drawText(tag, tx + 3f, ty + 12f, txt)
        }
    }

    /**
     * One reference, not two fields: tree() runs on several threads, and two separate writes could be
     * seen as one package with another package's label - a wrong app name that then stays wrong.
     */
    private data class AppLabel(val pkg: String, val label: String)

    @Volatile private var lastApp: AppLabel? = null

    /** Memoised for the last package only: the tree asks for it every 400ms, the answer never moves. */
    private fun appLabel(pkg: String): String {
        lastApp?.let { if (it.pkg == pkg) return it.label }
        val label = runCatching {
            val pm = svc.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
        lastApp = AppLabel(pkg, label)
        return label
    }

    private fun clean(text: CharSequence?): String =
        (text?.toString() ?: "").replace(WS, " ").trim().take(80)

    /**
     * The deepest visible node whose bounds contain (x, y), or null when nothing is there.
     * A button that the app does not mark clickable is still a node here, so a tap can find
     * its real clickable parent or child instead of being refused.
     */
    fun nodeAt(x: Int, y: Int, obs: Observation? = null): AccessibilityNodeInfo? {
        // The observation that led here already holds every visible element with its bounds in screen
        // coordinates, so a tap point that lands on one is answered without touching the tree at all:
        // the walk below reads every window and every node of the screen for one tap.
        if (obs != null && obs.windowSerial == svc.windowSerial && obs.contentSerial == svc.contentSerial) {
            var bestElement: Element? = null
            var bestElementArea = Long.MAX_VALUE
            for (e in obs.elements) {
                if (!e.bounds.contains(x, y)) continue
                if (!runCatching { e.node.isVisibleToUser }.getOrDefault(false)) continue
                val area = e.bounds.width().toLong() * e.bounds.height()
                if (area <= bestElementArea) { bestElement = e; bestElementArea = area }
            }
            // The node is a snapshot from when the tree was built, and a click on a recycled id lands
            // on whatever view took the id over: refresh first, and walk for real when it is stale.
            // A label inside a real button is a fine answer here: the caller walks up to the pressable one.
            bestElement?.let { el ->
                val n = el.node
                // A semicolon here would throw refresh()'s result away and let a dead node through on
                // its stale isVisibleToUser. The point must still be inside the node after the refresh
                // (a scroll may have moved it), and the node must still be the same element: a recycled
                // id that now shows another row would send the tap to the wrong place.
                val fresh = runCatching {
                    n.refresh() && n.isVisibleToUser && Rect().also(n::getBoundsInScreen).contains(x, y)
                }.getOrDefault(false)
                if (fresh && runCatching { stillMatches(el) }.getOrDefault(false)) return n
            }
        }
        var best: AccessibilityNodeInfo? = null
        var bestArea = Long.MAX_VALUE
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (depth > 60) return
            val r = runCatching { Rect().also(n::getBoundsInScreen) }.getOrNull() ?: return
            if (r.isEmpty || !r.contains(x, y) || !runCatching { n.isVisibleToUser }.getOrDefault(false)) return
            val area = r.width().toLong() * r.height()
            if (area <= bestArea) { best = n; bestArea = area }
            val count = runCatching { n.childCount }.getOrDefault(0)
            for (i in 0 until count) {
                val c = runCatching { n.getChild(i) }.getOrNull() ?: continue
                walk(c, depth + 1)
                // Never recycle here: the node handed back (and its parents) must stay usable by the caller.
                // Recycling a node makes every later call on it throw "not a sealed instance".
            }
        }
        runCatching {
            for (w in svc.windows.sortedByDescending { it.layer }) {
                if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION && w.type != AccessibilityWindowInfo.TYPE_SYSTEM) continue
                runCatching { w.root }.getOrNull()?.let { walk(it, 0) }
            }
        }
        return best
    }

    fun stillMatches(element: Element): Boolean {
        val node = element.node
        val label = if (node.isEditable) clean(node.hintText ?: node.contentDescription ?: idName(node))
            else ownLabel(node).ifEmpty { childText(node).ifEmpty { idName(node) } }
        return label == element.label && node.viewIdResourceName.orEmpty() == element.viewId
    }

    private fun ownLabel(node: AccessibilityNodeInfo): String {
        val base = clean(node.text).ifEmpty { clean(node.contentDescription) }
        val state = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) clean(node.stateDescription) else ""
        return if (state.isNotEmpty() && base.isNotEmpty() && !base.contains(state)) "$base, $state" else base.ifEmpty { state }
    }

    private fun childText(node: AccessibilityNodeInfo): String {
        val parts = ArrayList<String>()
        fun collect(n: AccessibilityNodeInfo, depth: Int) {
            if (parts.size >= 3 || depth > 6) return
            val own = ownLabel(n)
            if (own.isNotEmpty() && n != node) parts += own
            for (i in 0 until n.childCount) n.getChild(i)?.let { collect(it, depth + 1) }
        }
        collect(node, 0)
        return parts.joinToString(" · ").take(80)
    }

    private fun idName(node: AccessibilityNodeInfo) =
        node.viewIdResourceName?.substringAfterLast('/')?.replace('_', ' ')?.take(40) ?: ""

    private fun role(node: AccessibilityNodeInfo): String {
        // A CharSequence, not a String: className.toString() allocated one per node of every walk.
        // Matched on the whole name, not on a dotted suffix: MaterialButton, AppCompatButton,
        // SwitchCompat and AppCompatCheckBox carry the word without a dot in front of it.
        val c: CharSequence = node.className ?: ""
        return when {
            node.isEditable -> "field"
            c.contains("Switch") -> "switch"
            c.contains("CheckBox") -> "checkbox"
            c.contains("RadioButton") -> "radio"
            c.contains("Button") -> "button"
            c.contains("Image") -> "icon"
            node.isScrollable -> "list"
            c.contains("Tab") && !c.contains("Table") -> "tab"
            else -> "item"
        }
    }

    private fun flags(node: AccessibilityNodeInfo): List<String> {
        // Most elements carry no state at all, and an empty list is the answer for them: hand back the
        // shared one instead of building a list and its backing array for every element of every walk.
        if (!node.isCheckable && !node.isSelected && !(node.isFocused && node.isEditable) &&
            !node.isScrollable && node.isEnabled && !node.isPassword
        ) return emptyList()
        return buildList {
            if (node.isCheckable) add(if (node.isChecked) "on" else "off")
            if (node.isSelected) add("selected")
            if (node.isFocused && node.isEditable) add("focused")
            if (node.isScrollable) add("scrolls")
            if (!node.isEnabled) add("disabled")
            if (node.isPassword) add("password")
        }
    }

    companion object {
        /**
         * Compiled once. `Regex("\\s+")` compiles eagerly at construction, and clean() runs three
         * times per node, so building it per call was thousands of Pattern compilations per walk -
         * more expensive than the walk itself on a slow phone.
         */
        private val WS = Regex("\\s+")
        const val MAX_ELEMENTS = 180
        const val PROMPT_ELEMENT_BUDGET = 120
    }
}

// ---- Pure Testable UI-Tree Prioritization, Target Resolution, Batch Policy, Outcome Verifier & Health Gate ----

/** Prioritizes focused inputs, enabled interactive controls, and top/bottom chrome over passive middle text (Action #11). */
object UiTreePrioritizer {
    fun <T> selectGeneric(
        items: List<T>,
        budget: Int,
        scoreOf: (T) -> Int,
    ): List<T> {
        if (budget <= 0) return emptyList()
        if (items.size <= budget) return items
        val keep = items.withIndex()
            .sortedWith(compareByDescending<IndexedValue<T>> { scoreOf(it.value) }.thenBy { it.index })
            .take(budget)
            .mapTo(HashSet()) { it.index }
        return items.withIndex().filter { it.index in keep }.map { it.value }
    }

    fun score(e: Element): Int {
        var s = 0
        if ("focused" in e.flags) s += 100
        if (e.editable || e.role == "field") s += 80
        val interactive = e.role != "text" && e.role != "list"
        val enabled = "disabled" !in e.flags
        if (interactive && enabled) s += 55 else if (interactive) s += 15
        if ("selected" in e.flags) s += 15
        if (e.label.isNotEmpty()) s += 12
        if (e.value.isNotEmpty()) s += 8
        if (!enabled) s -= 15
        return s
    }

    fun select(elements: List<Element>, budget: Int): List<Element> =
        selectGeneric(elements, budget, ::score)
}

/** Strict ambiguity-aware resolver for contacts, tabs, and specialized searches (Actions #9/#10). */
sealed interface TargetResolution<out T> {
    data class Unique<T>(val item: T) : TargetResolution<T>
    data class Ambiguous<T>(val matches: List<T>) : TargetResolution<T>
    data object NotFound : TargetResolution<Nothing>
}

object TargetResolver {
    fun <T> resolve(
        query: String,
        candidates: List<T>,
        label: (T) -> String,
        enabled: (T) -> Boolean = { true },
        preferInteractive: (T) -> Boolean = { true },
        allowSubstring: Boolean = true,
    ): TargetResolution<T> {
        val rawQ = query.trim()
        if (rawQ.isEmpty()) return TargetResolution.NotFound
        val active = candidates.filter(enabled)
        if (active.isEmpty()) return TargetResolution.NotFound

        fun pick(pool: List<T>): TargetResolution<T>? {
            if (pool.isEmpty()) return null
            val narrowed = pool.filter(preferInteractive).ifEmpty { pool }
            return if (narrowed.size == 1) TargetResolution.Unique(narrowed[0]) else TargetResolution.Ambiguous(narrowed)
        }

        val rawExact = active.filter { label(it).trim().equals(rawQ, ignoreCase = true) }
        pick(rawExact)?.let { return it }

        val nq = Words.norm(rawQ)
        if (nq.isEmpty()) return TargetResolution.NotFound
        val normExact = active.filter { Words.norm(label(it)) == nq }
        pick(normExact)?.let { return it }

        if (!allowSubstring) return TargetResolution.NotFound

        val prefix = active.filter {
            val nl = Words.norm(label(it))
            nl.startsWith("$nq ") || (nq.length >= 3 && nl.startsWith(nq))
        }
        pick(prefix)?.let { return it }

        if (nq.length >= 3) {
            val contains = active.filter { Words.norm(label(it)).contains(nq) }
            pick(contains)?.let { return it }
        }
        return TargetResolution.NotFound
    }
}

/** Verified multi-step batching beyond Calculator (Action #20). */
object BatchPolicy {
    fun canContinue(prev: Cmd, next: Cmd, before: Observation, fresh: Observation): Boolean {
        if (prev.verb in Cmd.DRAWING && next.verb in Cmd.DRAWING) {
            return before.pkg == fresh.pkg
        }
        if (before.pkg != fresh.pkg || fresh.sensitiveSystemDialog) return false
        if (before.allowsKeyPair(prev, next, fresh)) return true
        if (prev.verb == "tap" && next.verb in setOf("type", "replace", "type_enter")) {
            val tapped = prev.ref?.let { before.element(it) } ?: prev.text?.let { before.findByLabel(it) }
            if (tapped != null && (tapped.editable || tapped.role == "field")) {
                val sameRef = next.ref == null || next.ref == tapped.id
                val stillEditable = fresh.keyboard || fresh.elements.any { it.editable || it.role == "field" }
                if (sameRef && stillEditable) return true
            }
        }
        if (prev.verb in setOf("type", "replace") && next.verb in setOf("enter", "key", "hide_keyboard")) {
            return true
        }
        if (prev.verb in setOf("type", "replace") && next.verb == "tap") {
            val target = next.ref?.let { before.element(it) } ?: next.text?.let { before.findByLabel(it) }
            if (target != null && (target.editable || target.role == "field") && fresh.sameTarget(target.id, before)) {
                return true
            }
        }
        return false
    }
}

/** Detects clarifying questions in English & Arabic even without trailing `?` (Action #3). */
object LiveQuestionDetector {
    private val enStarters = listOf(
        "which ", "who ", "what ", "where ", "when ", "do you want", "would you like",
        "should i ", "can you ", "could you ", "did you mean", "are you sure"
    )
    private val arStarters = listOf(
        "اي ", "أي ", "مين ", "شو ", "وين ", "هل ", "بدك ", "تريد ", "قصدك ", "تقصد "
    )

    fun isClarifyingQuestion(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        if ('?' in trimmed || '؟' in trimmed) return true
        if (trimmed.length > 140) return false
        val low = trimmed.lowercase()
        if (enStarters.any { low.startsWith(it) }) return true
        val norm = Words.norm(trimmed)
        return arStarters.any { norm.startsWith(Words.norm(it)) }
    }
}

/** Execution health gate pausing pending gestures on screen/control/mic loss while keeping typed sessions usable (Action #33). */
sealed interface ExecutionHealthVerdict {
    data object Ready : ExecutionHealthVerdict
    data class Paused(val reason: String) : ExecutionHealthVerdict
    val isReady: Boolean get() = this is Ready
}

object ExecutionHealthGate {
    fun check(
        screenReady: Boolean,
        inputReady: Boolean,
        voiceRequired: Boolean,
        micHealthy: Boolean,
    ): ExecutionHealthVerdict = when {
        !screenReady -> ExecutionHealthVerdict.Paused("screen capture unavailable")
        !inputReady -> ExecutionHealthVerdict.Paused("phone control unavailable")
        voiceRequired && !micHealthy -> ExecutionHealthVerdict.Paused("microphone interrupted")
        else -> ExecutionHealthVerdict.Ready
    }
}
