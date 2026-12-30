package app.phonedive

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Region
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.roundToInt

class Outcome(val ok: Boolean, val note: String)

/**
 * Turns device commands into Android input with:
 * - Android 13+ AccessibilityInputConnection (commitText, IME_ACTION_SEARCH/GO/NEXT, key chords), NodeKeys below 13
 * - Region-aware safe swipe routing (avoids keyboard, overlays, SeekBars)
 * - Continuous drag gestures & pre-dispatch target recheck
 * - Compound "open App -> tap/point Label" verified locally without a 2nd LLM turn
 * - Direct Android Intent Teleportation
 */
class Executor(private val svc: AgentService) {
    private var lastGestureEnd = 0L
    /**
     * The tree the last picture was taken from. A live turn reads the tree again after it pushes the
     * picture, so the observation a command runs against is newer than the picture; the comparison has
     * to be against the picture's own tree.
     */
    @Volatile var pictureSource: Observation? = null
    /** The field that PhoneDive changed last and its earlier text, for undo on Android 11 and 12. */
    private var lastEdit: Pair<AccessibilityNodeInfo, FieldText>? = null
    /** Where PhoneDive left the caret, for the rich web editors that always report it at the start. */
    private var lastCaret: Pair<AccessibilityNodeInfo, FieldText>? = null
    /** The last text PhoneDive wrote, so a repeated command can never type it twice. */
    private var lastWrite: Write? = null

    private data class Write(val where: String, val text: String, val at: Long)

    fun isPasswordInput(type: Int, vararg fieldCues: CharSequence?): Boolean =
        EditorSecurity.isSensitiveInputType(type, *fieldCues)

    suspend fun run(cmd: Cmd, obs: Observation, allowSensitive: Boolean = false): Outcome {
        // Blind commands (key, scroll, swipe, drag, enter) must not run where screen reading is off.
        if (obs.privateApp && cmd.verb !in setOf("answer", "note", "done", "look", "point", "box", "arrow", "draw"))
            return Outcome(false, "screen reading is off for this app (private apps list)")
        return runCommand(cmd, obs, allowSensitive)
    }

    private suspend fun runCommand(cmd: Cmd, obs: Observation, allowSensitive: Boolean): Outcome = when (cmd.verb) {
        "tap", "long", "double" -> pointer(cmd, obs)
        "drag" -> drag(cmd, obs)
        "swipe" -> {
            val n = cmd.nums
            val a = obs.picturePoint(n[0], n[1])
            val b = obs.picturePoint(n[2], n[3])
            val ok = swipe(a.first, a.second, b.first, b.second, (n.getOrNull(4) ?: 320).toLong().coerceIn(80, 3000))
            Outcome(ok, if (ok) "swiped" else "swipe failed")
        }
        "stroke" -> drawStroke(cmd, obs)
        "circle" -> drawCircle(cmd, obs)
        "scroll" -> scroll(cmd, obs)
        "scroll_until" -> scrollUntil(cmd.text ?: "", cmd.word ?: "down", obs)
        "wait_for" -> waitFor(cmd.text ?: "", (cmd.nums.firstOrNull() ?: 6000).toLong().coerceIn(500, 10_000))
        "type", "replace", "type_enter" -> type(cmd, obs, allowSensitive = allowSensitive)
        "search" -> inAppSearch(cmd.text ?: "", obs)
        "appsearch" -> appSearch(cmd.text ?: "", cmd.word ?: "")
        "key" -> sendKey(cmd.text ?: cmd.word ?: "")
        "enter" -> enter()
        "hide_keyboard" -> hideKeyboard(obs)
        "back" -> global(AccessibilityService.GLOBAL_ACTION_BACK, "went back")
        "home" -> global(AccessibilityService.GLOBAL_ACTION_HOME, "went home")
        "recents" -> global(AccessibilityService.GLOBAL_ACTION_RECENTS, "opened recent apps")
        "notifications" -> global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS, "opened notifications")
        "quicksettings" -> global(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS, "opened quick settings")
        "screenshot" -> takeSystemScreenshot()
        "open" -> open(cmd.text ?: "", cmd.word)
        "settings" -> Teleport.openSettings(svc, cmd.text ?: cmd.word ?: "")
        "default" -> Teleport.openDefaultApp(svc, cmd.text ?: cmd.word ?: "")
        "maps" -> Teleport.mapsSearch(svc, cmd.text ?: "", navigate = false)
        "navigate" -> Teleport.mapsSearch(svc, cmd.text ?: "", navigate = true)
        "yt" -> Teleport.youtubeSearch(svc, cmd.text ?: "")
        "playstore" -> Teleport.playStoreSearch(svc, cmd.text ?: "")
        "websearch" -> Teleport.webSearch(svc, cmd.text ?: "")
        "whatsapp" -> whatsapp(cmd.text ?: "", cmd.word ?: "")
        "sms" -> Teleport.smsDraft(svc, cmd.text ?: "", cmd.word ?: "")
        "mail" -> Teleport.emailDraft(svc, cmd.text ?: "", cmd.word ?: "", cmd.extra ?: "")
        "call" -> Teleport.dialNumber(svc, cmd.text ?: "")
        "set_clip" -> setClipboard(cmd.text ?: "")
        "volume" -> Teleport.adjustVolume(svc, cmd.text ?: cmd.word ?: "")
        "device_info" -> Outcome(true, LocalTools.deviceSummary(svc, obs.app))
        "list_apps" -> Outcome(true, svc.apps.formatListResponse(cmd.text.orEmpty(), limit = 25))
        "timer" -> Teleport.setTimer(svc, cmd.nums.firstOrNull() ?: 60, cmd.text)
        "alarm" -> Teleport.setAlarm(svc, cmd.nums.getOrNull(0) ?: 7, cmd.nums.getOrNull(1) ?: 0, cmd.text)
        "url" -> runCatching {
            svc.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(cmd.text)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Outcome(true, "opened link")
        }.getOrElse { Outcome(false, "could not open the link") }
        else -> Outcome(false, "unknown command")
    }

    /** Screen point for a command: element #N, 0-1000 grid point, or named label ("Search", "Send"). */
    fun target(cmd: Cmd, obs: Observation): Pair<Float, Float>? {
        cmd.ref?.let { id ->
            val e = obs.element(id) ?: return null
            return e.bounds.exactCenterX() to e.bounds.exactCenterY()
        }
        if (cmd.nums.size >= 2) return obs.picturePoint(cmd.nums[0], cmd.nums[1])
        cmd.text?.takeIf { it.isNotBlank() }?.let { label ->
            val e = findElementByLabel(label, obs) ?: return null
            return e.bounds.exactCenterX() to e.bounds.exactCenterY()
        }
        return null
    }

    private fun findElementByLabel(query: String, obs: Observation): Element? = obs.findByLabel(query)

    private fun refreshPoint(cmd: Cmd, obs: Observation): Pair<Float, Float>? {
        lastRefusal = null
        if (svc.windowSerial != obs.windowSerial || svc.screen.activeWindowId() != obs.windowId) return null
        if (cmd.ref == null && cmd.nums.size == 2) {
            // The snapshot can be older than the screen: the same window can change its content under it.
            // A point resolved against a stale map lands on whatever moved into that place, which is the
            // one way a tap still goes somewhere nobody asked for. Resolve against a fresh read instead.
            val live = if (obs.contentSerial != svc.contentSerial) {
                val fresh = runCatching { svc.screen.tree(forceFresh = true) }.getOrNull()
                if (fresh == null || fresh.elements.isEmpty()) {
                    L.w("Executor", "tap: fresh tree unavailable, resolving against the snapshot")
                    obs
                } else {
                    // A fresh tree has no picture of its own: the model's numbers belong to the picture
                    // it was sent, so its size travels with them.
                    fresh.imageW = obs.imageW
                    fresh.imageH = obs.imageH
                    fresh.frameAt = obs.frameAt
                    fresh
                }
            } else obs
            val a = cmd.nums[0]
            val b = cmd.nums[1]
            // The model reads its numbers off the picture it was sent, so a number IS a pixel of that
            // picture: 250,368 on a 288x640 picture is the send button. The picture is what it can see,
            // and nothing else is assumed. Without a picture there is nothing to read, and the element
            // table's own numbers (the 0-1000 grid) are what the model has.
            // One space, the same one the table was printed in: picture pixels when there is a picture
            // (this turn's or the last one sent), the 0-1000 grid when the device cannot show one.
            if (live.inPictureSpace()) {
                val iw = if (live.imageW > 0) live.imageW else live.lastImageW
                val ih = if (live.imageH > 0) live.imageH else live.lastImageH
                if (a < 0 || b < 0 || a > iw || b > ih) {
                    refuse("that point is outside the ${iw}x${ih} picture")
                    return null
                }
            } else if (a !in 0..1000 || b !in 0..1000) {
                refuse("numbers outside the 0-1000 grid")
                return null
            }
            val point = live.picturePoint(a, b)
            // The picture was taken from this observation. When the screen has moved on, the same pixel
            // sits on different content, and pressing it silently is how a tap landed on a message
            // nobody asked for. Same control under the point -> the press is the one that was meant;
            // nothing under it in both (canvas, WebView) -> the point is the press. Anything else is a
            // refusal with a reason, never a guess.
            val from = pictureSource ?: obs
            if (from !== live) {
                val before = under(from, point)
                val now = under(live, point)
                if (!before.known || !now.known) {
                    // A recycled node makes the answer unknown, and an unknown answer is a refusal:
                    // pressing on a screen nobody could read is the one thing not to do.
                    refuse("could not read the screen under the point: take a fresh look")
                    return null
                }
                val b = before.el
                val n = now.el
                if (b != null && n != null && !sameControl(b, n)) {
                    refuse("the screen changed since the picture: take a fresh look")
                    return null
                }
            }
            if (point.first !in 0f..(live.width - 1).toFloat() || point.second !in 0f..(live.height - 1).toFloat()) {
                refuse("the point is off this screen")
                return null
            }
            val keyboardTop = keyboardTop()
            if (keyboardTop > 0 && point.second >= keyboardTop) {
                // Under the keyboard the touch never reaches the app: refuse instead of pressing keys.
                refuse("that point is under the keyboard")
                return null
            }
            val blocked = runCatching { svc.overlay.touchRects() }.getOrDefault(emptyList())
                .any { it.contains(point.first.toInt(), point.second.toInt()) }
            if (blocked) {
                // A coordinate has no control to move inside: our window is over the point, so there is
                // nowhere else in the same target to go.
                refuse("PhoneDive's own window is over that point")
                return null
            }
            logTap("grid", cmd, obs, "chosen=(${point.first.toInt()},${point.second.toInt()})")
            return point
        }
        // A number the model never saw must not press anything: the table prints at most
        // PROMPT_ELEMENT_BUDGET elements, so a #N past that is a guess.
        if (cmd.ref != null && UiTreePrioritizer.select(obs.elements, Screen.PROMPT_ELEMENT_BUDGET).none { it.id == cmd.ref }) {
            refuse("#${cmd.ref} is not in the table that was shown")
            return null
        }
        val el = (if (cmd.ref != null) obs.element(cmd.ref) else obs.findByLabel(cmd.text.orEmpty()))
        if (el == null) {
            refuse(if (cmd.ref != null) "element #${cmd.ref} is gone from this screen" else "no control labelled \"${cmd.text}\"")
            return null
        }
        if (cmd.text != null && !el.label.trim().equals(cmd.text.trim(), true)) {
            refuse("the control labelled \"${cmd.text}\" changed")
            return null
        }
        // A node the framework has recycled throws on every read: that is a refusal, never a crash.
        val bounds = runCatching {
            if (!el.node.refresh() || !el.node.isEnabled || !el.node.isVisibleToUser) return null
            Rect().also(el.node::getBoundsInScreen)
        }.getOrNull()
        if (bounds == null) {
            refuse("element #${el.id} is gone or disabled")
            return null
        }
        // The list under a chat moves by a pixel or two all the time. The element is still the same
        // element (refresh + label + view id), so its new place is the place to press.
        if (bounds.isEmpty || !bounds.intersect(0, 0, obs.width, obs.height)) {
            refuse("element #${el.id} is off this screen now")
            return null
        }
        if (!svc.screen.stillMatches(el)) {
            refuse("element #${el.id} is no longer the same control")
            return null
        }
        val point = clearOfOurWindows(bounds, obs, "element", cmd, obs) ?: return null
        logTap("element", cmd, obs, "element=#${el.id} bounds=$bounds point=(${point.first.toInt()},${point.second.toInt()})")
        return point
    }

    /**
     * A pixel of the picture the model was sent, as a point on the screen. A picture of the same shape
     * as the screen scales directly; a picture with a different shape (a letterboxed or cropped frame)
     * is scaled uniformly and centred, so a pixel still lands where the model saw it.
     */
    /** The top edge of the keyboard in screen pixels, or 0 when it is not showing. */
    private fun keyboardTop(): Int = runCatching {
        svc.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            ?.let { w -> Rect().also(w::getBoundsInScreen).top } ?: 0
    }.getOrDefault(0)

    /**
     * A point inside [rect] that is clear of our own windows and still lands on the same control.
     * A press is injected as a real touch, so a window of ours over the target takes it and the app
     * below never sees it. The point moves inside the control instead: right or left first (the
     * capsule sits on the right edge), then up or down, then the corners. Every candidate is checked
     * with nodeAt, and a candidate that resolves to a different element is never used: no clear
     * candidate means the press is refused, never sent to our own window.
     */
    private fun clearOfOurWindows(
        rect: Rect, live: Observation, stage: String, cmd: Cmd, obs: Observation,
    ): Pair<Float, Float>? {
        val centre = rect.exactCenterX() to rect.exactCenterY()
        val blocked = runCatching { svc.overlay.touchRects() }.getOrDefault(emptyList())
            .map { Rect(it).apply { inset(-3, -3) } }
        if (blocked.isEmpty()) return centre
        fun clear(p: Pair<Float, Float>) = blocked.none { it.contains(p.first.toInt(), p.second.toInt()) }
        if (clear(centre)) return centre
        val ix = rect.width() * 0.25f
        val iy = rect.height() * 0.25f
        val cx = rect.exactCenterX()
        val cy = rect.exactCenterY()
        val candidates = listOf(
            (rect.right - ix) to cy,
            (rect.left + ix) to cy,
            cx to (rect.top + iy),
            cx to (rect.bottom - iy),
            (rect.right - ix) to (rect.top + iy),
            (rect.left + ix) to (rect.top + iy),
            (rect.right - ix) to (rect.bottom - iy),
            (rect.left + ix) to (rect.bottom - iy),
        )
        for (p in candidates) {
            if (!rect.contains(p.first.toInt(), p.second.toInt())) continue
            if (!clear(p)) continue
            if (!sameControlAt(p, rect, live)) continue
            logTap("moved-clear", cmd, obs,
                "stage=$stage rect=$rect from=(${cx.toInt()},${cy.toInt()}) to=(${p.first.toInt()},${p.second.toInt()})")
            return p
        }
        logTap("refused", cmd, obs, "stage=$stage rect=$rect reason=our own window covers it")
        return null
    }

    /** True when the topmost node at [p] is [rect] itself, or a label inside the control that fills it. */
    private fun sameControlAt(p: Pair<Float, Float>, rect: Rect, live: Observation): Boolean = runCatching {
        val n = svc.screen.nodeAt(p.first.toInt(), p.second.toInt(), live) ?: return false
        val own = Rect().also { n.getBoundsInScreen(it) }
        if (own == rect) return true
        val pressable = pressableFor(n) ?: return false
        Rect().also { pressable.getBoundsInScreen(it) } == rect
    }.getOrDefault(false)

    /** Why the last press was refused, so the model is told which of the cases it hit. */
    @Volatile private var lastRefusal: String? = null

    private fun refuse(reason: String): Nothing? {
        lastRefusal = reason
        return null
    }

    /** One line per tap in the log: the ask, the real bounds, the real screen, the point, the path. */
    private fun logTap(stage: String, cmd: Cmd, obs: Observation, extra: String = "") {
        val dm = svc.resources.displayMetrics
        L.i(
            "Tap",
            "stage=$stage verb=${cmd.verb} nums=${cmd.nums} raw=\"${cmd.raw.take(80)}\" " +
                "screen=${obs.width}x${obs.height} densityDpi=${dm.densityDpi} " +
                "shot=${obs.imageW}x${obs.imageH} " +
                "overlay=${runCatching { svc.overlay.touchRects().joinToString("|") { "${it.left},${it.top},${it.right},${it.bottom}" } }.getOrDefault("")} $extra",
        )
    }

    private suspend fun pointer(cmd: Cmd, obs: Observation): Outcome {
        if (obs.privateApp) return Outcome(false, "screen reading is off for this app (private apps list)")
        if (obs.sensitiveSystemDialog) return Outcome(false, "blocked over system permission/install dialog")
        if (!svc.isDeviceInteractiveAndUnlocked()) return Outcome(false, "screen is locked or off")
        // One resolution per press: a second one can pick a different point and turn a good press into
        // a "target changed" refusal. No scroll of our own either: a failed label is a refusal the model
        // can answer with a scroll, not a screen we move under its feet.
        val point = refreshPoint(cmd, obs)
        val wanted = cmd.text?.takeIf { it.isNotBlank() } ?: cmd.ref?.let { "#$it" } ?: cmd.verb
        if (point == null) {
            // A refused press used to leave the screen untouched with no word at all, which reads as
            // a dead app. One short line, once per session, then silence.
            svc.overlay.refuseTapOnce()
            val why = lastRefusal ?: "the target could not be resolved"
            return Outcome(false, "refused: $why ($wanted)")
        }
        // A control the app does not mark clickable still has a real press: its own clickable
        // child or wrapper. Try that before falling back to a plain gesture in its bounds.
        // Only a named control gets the wrapper shortcut. A tap given as numbers has a resolved point
        // already, and jumping to a node would ignore it.
        if (cmd.verb == "tap" && (cmd.ref != null || !cmd.text.isNullOrBlank())) {
            val node = runCatching { targetNode(cmd, obs) }.getOrNull()
            if (node != null && !runCatching { node.isClickable }.getOrDefault(false)) {
                val hit = press(node)
                if (hit != null) {
                    val r = runCatching { Rect().also { hit.getBoundsInScreen(it) } }.getOrNull()
                    if (r != null && !r.isEmpty) {
                        svc.overlay.cursorTo(r.exactCenterX(), r.exactCenterY(), press = true)
                        svc.overlay.ripple(r.exactCenterX(), r.exactCenterY())
                    }
                    return Outcome(true, "tapped")
                }
                L.i("Executor", "no clickable child or parent for this node; using a gesture")
            }
        }
        val (x, y) = point
        // Zero-delay tap dispatch (Joyride pattern): cursor animates in parallel instead of stalling 60ms before every tap.
        svc.overlay.cursorTo(x, y, press = true)
        val gap = MIN_TAP_GAP_MS - (SystemClock.uptimeMillis() - lastGestureEnd)
        if (gap > 0) {
            delay(gap)
            // A coordinate cannot move; an element can, and only a changed element stops the press.
            val again = if (cmd.ref != null) refreshPoint(cmd, obs) else null
            if (cmd.ref != null && (again == null ||
                    kotlin.math.abs(again.first - x) > 2f || kotlin.math.abs(again.second - y) > 2f)
            ) {
                return Outcome(false, "refused: the target moved before the gesture")
            }
        }
        val serialBefore = svc.contentSerial
        val ok = when (cmd.verb) {
            "long" -> stroke(x, y, x, y, 600)
            "double" -> doubleTap(x, y)
            else -> stroke(x, y, x, y, 45)
        }
        if (ok) svc.overlay.ripple(x, y)
        if (ok) L.i("Executor", "tap via gesture at (${x.toInt()},${y.toInt()})")
        // One readable line per press in the history the card shows: the numbers that came in, the
        // pixel they became, the sizes they were computed from, and where the root and our canvas sit.
        val rootBox = runCatching {
            val r = Rect().also(svc.rootInActiveWindow!!::getBoundsInScreen)
            "(${r.left},${r.top},${r.width()},${r.height()})"
        }.getOrDefault("(none)")
        val canvasAt = runCatching {
            val xy = IntArray(2)
            svc.overlay.canvasOrigin(xy)
            "(${xy[0]},${xy[1]})"
        }.getOrDefault("(none)")
        val stage = when {
            cmd.ref != null -> "element"
            cmd.nums.size == 2 && obs.imageW > 0 -> "picture"
            cmd.nums.size == 2 -> "grid"
            else -> "label"
        }
        val space = if (stage == "picture") "picture ${obs.imageW}x${obs.imageH} -> " else ""
        val where = "${space}point(${x.toInt()},${y.toInt()}) chosen(${x.toInt()},${y.toInt()}) " +
            "stage=$stage screen=${obs.width}x${obs.height} shot=${obs.imageW}x${obs.imageH} " +
            "root=$rootBox loc=$canvasAt"
        var note = if (ok) where else "${cmd.verb} failed"
        // A press given as X Y has no element behind it, so the screen is the only evidence it landed.
        // Say it plainly when nothing changed; #N is re-checked against its element already.
        if (ok && cmd.verb == "tap" && cmd.ref == null && cmd.nums.size == 2) {
            delay(260)
            if (svc.contentSerial == serialBefore) note += " (screen unchanged after the tap)"
        }
        return Outcome(ok, note)
    }

    /** Opens the default launcher's App Drawer directly via `Intent.ACTION_ALL_APPS` (Joyride spotlight pattern). */
    fun openAppDrawer(): Boolean = runCatching {
        val home = svc.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
        val pkg = home?.activityInfo?.packageName ?: return false
        svc.startActivity(Intent(Intent.ACTION_ALL_APPS).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)

    private suspend fun drag(cmd: Cmd, obs: Observation): Outcome {
        val (x1, y1, x2, y2) = if (cmd.ref != null && cmd.ref2 != null) {
            val a = obs.element(cmd.ref) ?: return Outcome(false, "element #${cmd.ref} not found")
            val b = obs.element(cmd.ref2) ?: return Outcome(false, "element #${cmd.ref2} not found")
            floatArrayOf(a.bounds.exactCenterX(), a.bounds.exactCenterY(), b.bounds.exactCenterX(), b.bounds.exactCenterY())
        } else if (cmd.nums.size >= 4) {
            run {
                val a = obs.picturePoint(cmd.nums[0], cmd.nums[1])
                val b = obs.picturePoint(cmd.nums[2], cmd.nums[3])
                floatArrayOf(a.first, a.second, b.first, b.second)
            }
        } else return Outcome(false, "drag needs two targets or 4 coordinates")

        svc.overlay.cursorTo(x1, y1, press = true)
        delay(60)
        // Use Android's two-phase hold-then-slide gesture (like Joyride's continued stroke) so drag-and-drop engages reliably.
        val hold = GestureDescription.StrokeDescription(Path().apply { moveTo(x1, y1) }, 0, 260, true)
        val okHold = dispatch(GestureDescription.Builder().addStroke(hold).build(), 260, x1, y1)
        if (!okHold) return Outcome(false, "drag hold failed")
        svc.overlay.cursorTo(x2, y2, press = false)
        val move = hold.continueStroke(Path().apply { moveTo(x1, y1); lineTo(x2, y2) }, 0, 380, false)
        val okMove = dispatch(GestureDescription.Builder().addStroke(move).build(), 380, x2, y2)
        return Outcome(okMove, if (okMove) "dragged" else "drag failed")
    }

    private fun clickable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? = runCatching {
        var n: AccessibilityNodeInfo? = node
        var depth = 0
        while (n != null && depth < 8) {
            if (n.isClickable) return@runCatching n
            n = n.parent; depth++
        }
        null
    }.getOrNull()

    /** A clickable node inside [node]: the icon or label that really carries the button's press. */
    private fun clickableInside(node: AccessibilityNodeInfo, depth: Int = 0): AccessibilityNodeInfo? = runCatching {
        if (depth > 6) return@runCatching null
        for (i in 0 until node.childCount) {
            val c = node.getChild(i) ?: continue
            if (!c.isVisibleToUser) continue
            if (c.isClickable && c.isEnabled) return@runCatching c
            clickableInside(c, depth + 1)?.let { return@runCatching it }
        }
        null
    }.getOrNull()

    /**
     * The node that actually takes a press for [node]: itself, a child, or a wrapper above it.
     * Apps that build a button out of a plain text view inside a clickable row have no
     * ACTION_CLICK on the text, so the press has to move to the node that does.
     *
     * Every read here is guarded: a node the framework has recycled throws
     * IllegalStateException ("not a sealed instance") from getParent(), and that must cost a
     * fallback gesture, never a crash.
     */
    private fun pressableFor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? = runCatching {
        runCatching { node.refresh() }
        if (node.isClickable && node.isEnabled && node.isVisibleToUser) return@runCatching node
        clickableInside(node)?.let { return@runCatching it }
        var p = node.parent
        var depth = 0
        while (p != null && depth < 8) {
            if (p.isClickable && p.isEnabled && p.isVisibleToUser) return@runCatching p
            p = p.parent; depth++
        }
        null
    }.getOrNull()

    /** Presses [node] by accessibility click when the node itself cannot take a gesture. */
    private fun press(node: AccessibilityNodeInfo): AccessibilityNodeInfo? = runCatching {
        val target = pressableFor(node) ?: return@runCatching null
        val where = if (target === node || node.isClickable) "self" else "relative"
        val ok = target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        if (!ok) return@runCatching null
        L.i("Executor", "tap via click ($where) viewId=${target.viewIdResourceName.orEmpty()}")
        target
    }.getOrNull()

    /** The node a command points at, from a ref, a label, or the guessed 0-1000 grid point. */
    private fun targetNode(cmd: Cmd, obs: Observation): AccessibilityNodeInfo? = runCatching {
        cmd.ref?.let { id -> return@runCatching obs.element(id)?.node }
        cmd.text?.takeIf { it.isNotBlank() }?.let { label -> return@runCatching findElementByLabel(label, obs)?.node }
        if (cmd.nums.size == 2) {
            return@runCatching svc.screen.nodeAt(obs.pxX(cmd.nums[0]).toInt(), obs.pxY(cmd.nums[1]).toInt(), obs)
        }
        null
    }.getOrNull()

    /** Region-aware safe scroll (subtracts keyboard, higher system layers, and SeekBars like Freedive's AgentGesture). */
    private suspend fun scroll(cmd: Cmd, obs: Observation): Outcome {
        val baseArea: Rect = cmd.ref?.let { obs.element(it)?.bounds }
            ?: obs.elements.filter { it.scrollable }.maxByOrNull { it.bounds.width().toLong() * it.bounds.height() }?.bounds
            ?: Rect(0, obs.height / 5, obs.width, obs.height * 4 / 5)

        val safe = Region(baseArea)
        // Subtract keyboard & system overlays above the app window.
        runCatching {
            val wins = svc.windows
            val appLayer = wins.firstOrNull { it.id == obs.windowId }?.layer ?: 0
            for (w in wins) {
                if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD ||
                    (w.id != obs.windowId && w.layer > appLayer && w.root?.packageName != svc.packageName)) {
                    val r = Rect().also(w::getBoundsInScreen)
                    safe.op(r, Region.Op.DIFFERENCE)
                }
            }
        }
        val area = safe.bounds.takeIf { !it.isEmpty && it.width() > 60 && it.height() > 100 } ?: baseArea
        val cx = area.exactCenterX(); val cy = area.exactCenterY()
        val dy = area.height() * 0.34f; val dx = area.width() * 0.34f
        val ok = when (cmd.word) {
            "up" -> swipe(cx, cy - dy, cx, cy + dy, 300)
            "left" -> swipe(cx - dx, cy, cx + dx, cy, 300)
            "right" -> swipe(cx + dx, cy, cx - dx, cy, 300)
            else -> swipe(cx, cy + dy, cx, cy - dy, 300)
        }
        return Outcome(ok, if (ok) "scrolled ${cmd.word}" else "scroll failed")
    }

    /**
     * Hybrid text entry:
     * 1. Focuses target field (waiting up to 900ms after a prior tap).
     * 2. Uses Android 13+ AccessibilityInputConnection.commitText when available (works in WebViews/Flutter/Compose!).
     * 3. Falls back to ACTION_SET_TEXT + caret placement.
     */
    private suspend fun type(cmd: Cmd, obs: Observation, allowSensitive: Boolean = false): Outcome {
        // Only the body is typed: no «الرسالة:» label, no wrapping quotes, no commentary.
        val fromModel = Compose.body(cmd.text ?: return Outcome(false, "nothing to type"))
        // The user's own words win: the model plans and picks the field, the characters come from the sentence.
        val dictated = Dictation.extract(svc.agent.requestTextForTyping(), Dictation.Kind.WRITE)
        val text = dictated ?: fromModel
        if (dictated != null && dictated != fromModel) L.d("Executor", "typed the user's words (${dictated.length} chars)")
        val targetEl: Element? = when {
            cmd.ref != null -> obs.element(cmd.ref)
                ?: return Outcome(false, "target field #${cmd.ref} not found on current screen; nothing was typed. Tap the field first.")
            !cmd.word.isNullOrBlank() -> findElementByLabel(cmd.word, obs)
                ?: return Outcome(false, "target field \"${cmd.word}\" not found on current screen; nothing was typed. Tap the field first.")
            else -> null
        }
        var node: AccessibilityNodeInfo? = targetEl?.node ?: focusedField()
        if (node != null) {
            node.refresh()
            if (!node.isEditable) node = editableInside(node)
        }
        // His own typing is his: never add anything on top of a field he is editing right now.
        if (node != null) {
            val pkg = node.packageName?.toString().orEmpty()
            if (svc.userTypingIn(pkg)) {
                L.i("Executor", "type skipped: the user is typing in $pkg")
                return Outcome(false, "the user is typing in this field; nothing was typed")
            }
            val where = writeKey(node)
            val prev = lastWrite
            if (prev != null && prev.where == where && prev.text == text &&
                SystemClock.uptimeMillis() - prev.at < 10_000L
            ) {
                L.i("Executor", "type skipped: the same text was already typed here")
                return Outcome(true, "already typed that text here; skipped the repeat")
            }
        }
        // Focus target field first if needed.
        if (node != null && !node.isFocused) {
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK) || node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            delay(140)
            node.refresh()
        }
        val shouldReplace = cmd.verb == "replace"
        val shouldSubmit = cmd.verb == "type_enter"
        // Check Android 13+ IME InputConnection (handles custom/tree-less editors & WebViews across all providers!).
        if (Build.VERSION.SDK_INT >= 33) {
            val ime = svc.inputMethod
            val info = ime?.currentInputEditorInfo
            val conn = if (ime != null && ime.currentInputStarted) ime.currentInputConnection else null
            val activeWinId = svc.screen.activeWindowId()
            val imeCues = info?.let {
                listOfNotNull(it.hintText, it.label, it.fieldName)
                    .map { s -> s.toString().trim() }
                    .filter { s -> s.isNotEmpty() }
                    .joinToString(" ")
            }.orEmpty()
            val nodeSensitive = node != null && (
                node.isPassword || EditorSecurity.isSensitiveInputType(
                    node.inputType,
                    node.hintText,
                    node.contentDescription,
                    node.viewIdResourceName,
                    runCatching { node.labeledBy?.text }.getOrNull(),
                    imeCues,
                )
            )
            val imeSensitive = info != null && EditorSecurity.isSensitiveInputType(
                info.inputType,
                info.hintText,
                info.label,
                info.fieldName,
                node?.hintText,
                node?.contentDescription,
                node?.viewIdResourceName,
            )
            val treeLessAllowed = node == null && info != null &&
                (allowSensitive || svc.editorBinding?.matches(activeWinId, info.packageName, info.inputType, imeCues) == true)
            val nodeAllowed = node != null && (allowSensitive || !nodeSensitive)
            val imeAllowed = info != null && (allowSensitive || !imeSensitive)
            if (conn != null && imeAllowed && (nodeAllowed || treeLessAllowed)) {
                val existing = node?.let { if (it.isShowingHintText) "" else it.text?.toString().orEmpty() } ?: ""
                if (shouldReplace && existing.isNotEmpty()) {
                    conn.performContextMenuAction(android.R.id.selectAll)
                }
                conn.commitText(text, 1, null)
                svc.noteOwnWrite(text, node?.packageName?.toString() ?: info?.packageName.orEmpty())
                node?.let {
                    lastWrite = Write(writeKey(it), text, SystemClock.uptimeMillis())
                    val r = Rect().also(it::getBoundsInScreen)
                    if (!r.isEmpty) svc.overlay.cursorTo(r.exactCenterX(), r.exactCenterY(), press = false)
                }
                if (shouldSubmit) {
                    delay(100)
                    val sub = enter()
                    return Outcome(true, "typed via IME and ${sub.note}")
                }
                return Outcome(true, if (shouldReplace) "replaced via IME" else "typed via IME")
            }
        }
        node ?: return Outcome(false, "no text field is focused; tap a field first")
        val fallbackSensitive = node.isPassword || EditorSecurity.isSensitiveInputType(
            node.inputType,
            node.hintText,
            node.contentDescription,
            node.viewIdResourceName,
            runCatching { node.labeledBy?.text }.getOrNull(),
        )
        if (!allowSensitive && fallbackSensitive) {
            return Outcome(false, "refused to type into password field without explicit approval")
        }
        // A password field shows dots in place of its text, so the dots must not be typed back.
        val existingText = if (node.isShowingHintText || (node.isPassword && Build.VERSION.SDK_INT < 33)) "" else node.text?.toString().orEmpty()
        val caret = readField(node)
        val (finalText, caretPos) = if (!shouldReplace && existingText.isNotEmpty()) {
            EditorSecurity.spliceText(existingText, caret.start, caret.end, text)
                ?: ((existingText + text) to (existingText.length + text.length))
        } else {
            text to text.length
        }
        rememberEdit(node)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, finalText) }
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (ok) {
            svc.noteOwnWrite(finalText, node.packageName?.toString().orEmpty())
            lastWrite = Write(writeKey(node), text, SystemClock.uptimeMillis())
            val end = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, caretPos)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, caretPos)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, end)
            rememberCaret(node, FieldText(finalText, caretPos, caretPos))
            val r = Rect().also(node::getBoundsInScreen)
            svc.overlay.cursorTo(r.exactCenterX(), r.exactCenterY(), press = false)
            if (shouldSubmit) {
                delay(100)
                val sub = enter()
                return Outcome(true, "typed and ${sub.note}")
            }
        }
        if (!ok && Build.VERSION.SDK_INT < 33) {
            if (shouldReplace) NodeKeys.select(node, 0, existingText.length)
            val clip = setClipboard(text)
            // Never claim success when the paste path cannot work on this Android version.
            if (!clip.ok) return Outcome(false, "the field refused the text (${clip.note})")
            if (node.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                svc.noteOwnWrite(text, node.packageName?.toString().orEmpty())
                lastWrite = Write(writeKey(node), text, SystemClock.uptimeMillis())
                if (shouldSubmit) {
                    delay(100)
                    return Outcome(true, "pasted and ${enter().note}")
                }
                return Outcome(true, "pasted")
            }
        }
        return Outcome(ok, if (ok) (if (shouldReplace) "replaced" else "typed") else "the field refused the text")
    }

    /** Keyboard chords & editor navigation via Android 13+ AccessibilityInputConnection (ported from Joyride SkydiveEditor). */
    private suspend fun sendKey(raw: String): Outcome {
        val k = raw.trim().lowercase()
        if (Build.VERSION.SDK_INT >= 33) {
            val ime = svc.inputMethod
            val info = ime?.currentInputEditorInfo
            val conn = if (ime != null && ime.currentInputStarted) ime.currentInputConnection else null
            if (conn != null) {
                when (k) {
                    "clear", "clear_all" -> {
                        conn.performContextMenuAction(android.R.id.selectAll)
                        val now = SystemClock.uptimeMillis()
                        conn.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL, 0))
                        conn.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL, 0))
                        return Outcome(true, "cleared field")
                    }
                    "select_all", "ctrl+a" -> { conn.performContextMenuAction(android.R.id.selectAll); return Outcome(true, "selected all") }
                    "copy", "ctrl+c" -> { conn.performContextMenuAction(android.R.id.copy); return Outcome(true, "copied") }
                    "paste", "ctrl+v" -> { conn.performContextMenuAction(android.R.id.paste); return Outcome(true, "pasted") }
                    "cut", "ctrl+x" -> { conn.performContextMenuAction(android.R.id.cut); return Outcome(true, "cut") }
                    "undo", "ctrl+z" -> { conn.performContextMenuAction(android.R.id.undo); return Outcome(true, "undid") }
                    "tab" -> {
                        val nav = info?.let { EditorSecurity.safeNavigationAction("tab", it.imeOptions) }
                        if (nav != null) {
                            conn.performEditorAction(nav); return Outcome(true, "next field")
                        }
                    }
                    "search" -> { conn.performEditorAction(EditorInfo.IME_ACTION_SEARCH); return Outcome(true, "submitted search") }
                    "go" -> { conn.performEditorAction(EditorInfo.IME_ACTION_GO); return Outcome(true, "pressed go") }
                    "next" -> { conn.performEditorAction(EditorInfo.IME_ACTION_NEXT); return Outcome(true, "pressed next") }
                    "done" -> { conn.performEditorAction(EditorInfo.IME_ACTION_DONE); return Outcome(true, "pressed done") }
                }
                val keyCode = when (k) {
                    "backspace", "del" -> KeyEvent.KEYCODE_DEL
                    "delete", "forward_delete" -> KeyEvent.KEYCODE_FORWARD_DEL
                    "left" -> KeyEvent.KEYCODE_DPAD_LEFT
                    "right" -> KeyEvent.KEYCODE_DPAD_RIGHT
                    "up" -> KeyEvent.KEYCODE_DPAD_UP
                    "down" -> KeyEvent.KEYCODE_DPAD_DOWN
                    "home" -> KeyEvent.KEYCODE_MOVE_HOME
                    "end" -> KeyEvent.KEYCODE_MOVE_END
                    "enter", "return" -> KeyEvent.KEYCODE_ENTER
                    else -> -1
                }
                if (keyCode > 0) {
                    val now = SystemClock.uptimeMillis()
                    conn.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
                    conn.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
                    return Outcome(true, "pressed $k")
                }
            }
        }
        if (k == "clear" || k == "clear_all") {
            val node = focusedField()
            if (node != null) {
                rememberEdit(node)
                val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "") }
                if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return Outcome(true, "cleared field")
            }
        }
        if (k == "enter" || k == "search" || k == "go") return enter()
        if (Build.VERSION.SDK_INT < 33) return nodeKey(k)
        return Outcome(false, "no active keyboard connection for key \"$k\"")
    }

    /** A stable name for a field, so a repeat can be recognised without trusting node identity. */
    private fun writeKey(node: AccessibilityNodeInfo): String {
        val r = Rect().also { node.getBoundsInScreen(it) }
        return listOf(
            node.packageName?.toString().orEmpty(),
            node.viewIdResourceName.orEmpty(),
            node.className?.toString().orEmpty(),
            "${r.left},${r.top},${r.right},${r.bottom}",
        ).joinToString("|")
    }

    private fun rememberEdit(node: AccessibilityNodeInfo) {
        lastEdit = if (node.isPassword) null else node to NodeKeys.read(node)
    }

    private fun rememberCaret(node: AccessibilityNodeInfo, field: FieldText) {
        lastCaret = if (node.isPassword || Build.VERSION.SDK_INT >= 33) null else node to field
    }

    private fun readField(node: AccessibilityNodeInfo): FieldText {
        val now = NodeKeys.read(node)
        val left = lastCaret?.takeIf { it.first == node }?.second ?: return now
        return if (now.start <= 0 && now.end <= 0 && now.text == left.text) left else now
    }

    /** The keys of [sendKey] on Android 11 and 12. */
    private suspend fun nodeKey(k: String): Outcome {
        if (k == "return") return enter()
        val node = focusedField() ?: return Outcome(false, "no text field is focused; tap a field first")
        node.refresh()
        fun outcome(ok: Boolean, note: String) = Outcome(ok, if (ok) note else "key \"$k\" failed in this field")
        when (k) {
            "copy", "ctrl+c" -> return outcome(node.performAction(AccessibilityNodeInfo.ACTION_COPY), "copied")
            "cut", "ctrl+x" -> { rememberEdit(node); return outcome(node.performAction(AccessibilityNodeInfo.ACTION_CUT), "cut") }
            "paste", "ctrl+v" -> { rememberEdit(node); return outcome(node.performAction(AccessibilityNodeInfo.ACTION_PASTE), "pasted") }
            "undo", "ctrl+z" -> {
                val before = lastEdit?.takeIf { it.first == node }?.second
                    ?: return Outcome(false, "nothing to undo in this field")
                lastEdit = null
                val ok = NodeKeys.setText(node, before.text)
                if (ok) NodeKeys.select(node, before.start.coerceIn(0, before.text.length), before.end.coerceIn(0, before.text.length))
                return outcome(ok, "undid the last change")
            }
            "up", "down" -> return outcome(NodeKeys.moveLine(node, up = k == "up"), "pressed $k")
            "tab", "next" -> return if (NodeKeys.focusNext(svc.rootInActiveWindow, node)) Outcome(true, "next field")
                else Outcome(false, "there is no next field on this screen")
            "done" -> return if (!NodeKeys.keyboardOpen(svc.windows)) Outcome(true, "keyboard already closed")
                else global(AccessibilityService.GLOBAL_ACTION_BACK, "hid keyboard")
        }
        val field = readField(node)
        val next = NodeKeys.edit(field, k)
            ?: return Outcome(false, "key \"$k\" needs Android 13 or later")
        if (next.text != field.text) {
            // The text of a password field is only dots here.
            if (node.isPassword) return Outcome(false, "can't edit part of a password; use replace")
            rememberEdit(node)
            if (!NodeKeys.setText(node, next.text)) return outcome(false, "")
        }
        val moved = NodeKeys.select(node, next.start, next.end)
        rememberCaret(node, next)
        return outcome(moved || next.text != field.text, "pressed $k")
    }

    private fun editableInside(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = editableInside(child)
            if (found != null) return found
            if (Build.VERSION.SDK_INT < 33) runCatching { child.recycle() }
        }
        return null
    }

    private suspend fun focusedField(): AccessibilityNodeInfo? {
        val until = SystemClock.uptimeMillis() + 900
        while (true) {
            svc.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { if (it.isEditable) return it }
            // Chrome does not report a focused web field to findFocus. The field itself knows.
            if (Build.VERSION.SDK_INT < 33) {
                NodeKeys.editable(svc.rootInActiveWindow).firstOrNull { it.isFocused }?.let { return it }
            }
            if (SystemClock.uptimeMillis() > until) break
            delay(50)
        }
        return NodeKeys.editable(svc.rootInActiveWindow, maxDepth = 40).singleOrNull()
    }

    /** Submits search/go/next/enter using Android 13+ InputConnection first, then ACTION_IME_ENTER fallback. */
    private suspend fun enter(): Outcome {
        if (Build.VERSION.SDK_INT >= 33) {
            val ime = svc.inputMethod
            val info = ime?.currentInputEditorInfo
            val conn = if (ime != null && ime.currentInputStarted) ime.currentInputConnection else null
            if (conn != null && info != null) {
                val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
                if (action in EditorInfo.IME_ACTION_GO..EditorInfo.IME_ACTION_PREVIOUS) {
                    conn.performEditorAction(action)
                    return Outcome(true, "submitted IME action")
                }
                val now = SystemClock.uptimeMillis()
                conn.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0))
                conn.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, 0))
                return Outcome(true, "pressed enter")
            }
        }
        val node = focusedField() ?: return Outcome(false, "no focused field for enter")
        // ACTION_IME_ENTER is Android 11+ only; on older versions go straight to the keyboard's enter key.
        var ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            node.performAction(AccessibilityAction.ACTION_IME_ENTER.id) else false
        if (!ok && Build.VERSION.SDK_INT < 33) {
            NodeKeys.enterKey(svc.windows)?.let { key ->
                ok = send(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(
                    Path().apply { moveTo(key.exactCenterX(), key.exactCenterY()) }, 0, 45)).build(), 45L)
            }
        }
        return Outcome(ok, if (ok) "pressed enter" else "enter failed")
    }

    private suspend fun takeSystemScreenshot(): Outcome {
        if (!svc.isDeviceInteractiveAndUnlocked()) return Outcome(false, "screen is locked or off")
        val ok = svc.overlay.hiddenWhile {
            val dispatched = svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
            if (dispatched) delay(350)
            dispatched
        }
        return Outcome(ok, if (ok) "took screenshot" else "screenshot failed")
    }

    private fun global(action: Int, note: String): Outcome {
        val ok = svc.performGlobalAction(action)
        return Outcome(ok, if (ok) note else "$note failed")
    }

    /**
     * Opens an app. If [thenTapLabel] is given (compound "open App -> Tab"), waits for the app to settle
     * and taps the matching visible tab/button locally without burning a second LLM turn!
     */
    private fun setClipboard(text: String): Outcome = runCatching {
        // Android 10 only lets the app that is in front write the clipboard, and PhoneDive lives in an overlay.
        if (Build.VERSION.SDK_INT < 30) return Outcome(false, "the clipboard is blocked on Android 10")
        val cm = svc.getSystemService(ClipboardManager::class.java) ?: return Outcome(false, "clipboard unavailable")
        cm.setPrimaryClip(ClipData.newPlainText("PhoneDive", text))
        Outcome(true, "copied \"${text.take(40)}\" to clipboard")
    }.getOrElse { Outcome(false, "clipboard write failed") }

    private fun hideKeyboard(obs: Observation): Outcome {
        if (!obs.keyboard) return Outcome(true, "keyboard already closed")
        return global(AccessibilityService.GLOBAL_ACTION_BACK, "hid keyboard")
    }

    /** Deterministic in-app search: finds search box/button, opens if needed, clears, types, and submits! */
    private suspend fun inAppSearch(rawQuery: String, obs: Observation): Outcome {
        val query = Dictation.extract(svc.agent.lastRequestText, Dictation.Kind.SEARCH) ?: rawQuery
        if (query.isBlank()) return Outcome(false, "search requires a query")
        val hints = listOf("search", "find", "بحث", "ابحث", "البحث", "explore", "استكشف")
        fun isSearchLabel(lbl: String): Boolean {
            val n = Words.norm(lbl)
            return hints.any { n == it || n.startsWith("$it ") || n.contains("search") || n.contains("بحث") }
        }
        // 1. If an editable search field is already visible, replace & submit right away!
        val existingField = obs.elements.firstOrNull { it.editable && (isSearchLabel(it.label) || obs.elements.count { e -> e.editable } == 1) }
        if (existingField != null) {
            return type(Cmd("type_enter", ref = existingField.id, text = query, raw = "type_enter \"$query\" #${existingField.id}"), obs)
        }
        // 2. Otherwise tap the Search icon/button/bar, wait for the search field to appear, then type & submit!
        val searchBtn = obs.elements.firstOrNull { isSearchLabel(it.label) || it.viewId.contains("search", true) }
            ?: return Outcome(false, "no Search button or search box found on current screen")
        val tapRes = pointer(Cmd("tap", ref = searchBtn.id, raw = "tap #${searchBtn.id}"), obs)
        if (!tapRes.ok) return tapRes
        svc.awaitIdle(quietMs = 180, maxMs = 1000)
        val fresh = svc.screen.treeAsync()
        val field = fresh.elements.firstOrNull { it.editable }
            ?: return Outcome(false, "tapped \"${searchBtn.label}\" but no search input opened yet")
        return type(Cmd("type_enter", ref = field.id, text = query, raw = "type_enter \"$query\" #${field.id}"), fresh)
    }

    /** Opens an app and searches inside it in ONE deterministic command (native ACTION_SEARCH or in-app search). */
    private suspend fun appSearch(appName: String, query: String): Outcome {
        val comp = svc.apps.find(appName) ?: run {
            val suggestions = svc.apps.search(appName, limit = 6)
            return Outcome(false, "no installed app matched \"$appName\". Closest: ${suggestions.joinToString(", ")}")
        }
        if (Teleport.nativeAppSearch(svc, comp, query)) {
            return Outcome(true, "searched \"$query\" in ${comp.packageName}")
        }
        if (!svc.apps.launch(comp)) return Outcome(false, "could not open \"$appName\"")
        val until = SystemClock.uptimeMillis() + 2600
        while (svc.rootInActiveWindow?.packageName?.toString() != comp.packageName && SystemClock.uptimeMillis() < until) delay(50)
        svc.awaitIdle(quietMs = 200, maxMs = 1200)
        val fresh = svc.screen.treeAsync()
        val res = inAppSearch(query, fresh)
        return Outcome(res.ok, "opened ${comp.packageName} -> ${res.note}")
    }

    /** Scrolls deterministically up to 6 times until [target] appears on screen, returning its exact #N ID! */
    private suspend fun scrollUntil(target: String, direction: String, initialObs: Observation): Outcome {
        if (target.isBlank()) return Outcome(false, "scroll_until requires target text")
        fun findUniqueOrReport(obs: Observation): TargetResolution<Element> = TargetResolver.resolve(
            query = target,
            candidates = obs.elements,
            label = { it.label },
            enabled = { "disabled" !in it.flags },
            preferInteractive = { it.role != "text" },
            allowSubstring = true,
        )
        when (val hit = findUniqueOrReport(initialObs)) {
            is TargetResolution.Unique -> {
                val it = hit.item
                return Outcome(true, "\"${it.label}\" is already visible at #${it.id} (${initialObs.gridX(it.bounds.centerX())},${initialObs.gridY(it.bounds.centerY())})")
            }
            is TargetResolution.Ambiguous -> {
                val choices = hit.matches.take(4).joinToString(", ") { "#${it.id} \"${it.label}\"" }
                return Outcome(true, "multiple matches for \"$target\" already visible: $choices")
            }
            TargetResolution.NotFound -> {}
        }
        var obs = initialObs
        for (step in 1..6) {
            val beforeFp = obs.fingerprint
            val out = scroll(Cmd("scroll", word = direction, raw = "scroll $direction"), obs)
            if (!out.ok) return out
            svc.awaitIdle(quietMs = 180, maxMs = 1000)
            obs = svc.screen.treeAsync(forceFresh = true)
            when (val hit = findUniqueOrReport(obs)) {
                is TargetResolution.Unique -> {
                    val it = hit.item
                    return Outcome(true, "found \"${it.label}\" at #${it.id} (${obs.gridX(it.bounds.centerX())},${obs.gridY(it.bounds.centerY())}) after $step scroll(s)")
                }
                is TargetResolution.Ambiguous -> {
                    val choices = hit.matches.take(4).joinToString(", ") { "#${it.id} \"${it.label}\"" }
                    return Outcome(true, "found multiple matches for \"$target\" after $step scroll(s): $choices")
                }
                TargetResolution.NotFound -> {}
            }
            if (obs.fingerprint == beforeFp) {
                return Outcome(false, "reached end of list after $step scroll(s); \"$target\" not found")
            }
        }
        return Outcome(false, "\"$target\" not visible after 6 scrolls $direction")
    }

    /** Waits deterministically up to [timeoutMs] for [target] text/element to appear on screen. */
    private suspend fun waitFor(target: String, timeoutMs: Long): Outcome {
        if (target.isBlank()) return Outcome(false, "wait_for requires target text")
        val until = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < until) {
            val obs = svc.screen.treeAsync(forceFresh = true)
            when (val hit = TargetResolver.resolve(
                query = target,
                candidates = obs.elements,
                label = { it.label },
                enabled = { "disabled" !in it.flags },
                preferInteractive = { it.role != "text" },
                allowSubstring = true,
            )) {
                is TargetResolution.Unique -> {
                    val it = hit.item
                    return Outcome(true, "\"${it.label}\" appeared at #${it.id} (${obs.gridX(it.bounds.centerX())},${obs.gridY(it.bounds.centerY())})")
                }
                is TargetResolution.Ambiguous -> {
                    val choices = hit.matches.take(4).joinToString(", ") { "#${it.id} \"${it.label}\"" }
                    return Outcome(true, "multiple matches for \"$target\" appeared: $choices")
                }
                TargetResolution.NotFound -> {}
            }
            delay(250)
        }
        return Outcome(false, "timed out waiting ${timeoutMs}ms for \"$target\"")
    }

    /** Direct WhatsApp chat by number (wa.me draft) or by contact name (open WhatsApp + search + draft without sending). */
    private suspend fun whatsapp(target: String, message: String): Outcome {
        val digits = target.filter { it.isDigit() }
        if (digits.length >= 7) return Teleport.whatsappNumber(svc, digits, message)
        val searchRes = appSearch("WhatsApp", target)
        if (!searchRes.ok || message.isBlank()) return searchRes
        // Do not silently drop `message`: wait for search results, require a UNIQUE matching contact row,
        // and type draft without sending (never guess when multiple contacts match!).
        svc.awaitIdle(quietMs = 200, maxMs = 1100)
        val resultsObs = svc.screen.treeAsync(forceFresh = true)
        val rowPool = resultsObs.elements.filter { el ->
            !el.editable && "disabled" !in el.flags && resultsObs.gridY(el.bounds.centerY()) in 160..820 && el.label.isNotBlank()
        }
        when (val resolved = TargetResolver.resolve(
            query = target,
            candidates = rowPool,
            label = { it.label },
            enabled = { "disabled" !in it.flags },
            preferInteractive = { it.role != "text" },
            allowSubstring = true,
        )) {
            is TargetResolution.Unique -> {
                val contactRow = resolved.item
                val tapOut = pointer(Cmd("tap", ref = contactRow.id, raw = "tap #${contactRow.id}"), resultsObs)
                if (tapOut.ok) {
                    svc.awaitIdle(quietMs = 200, maxMs = 1100)
                    val chatObs = svc.screen.treeAsync(forceFresh = true)
                    val compose = chatObs.elements.firstOrNull { it.editable && "disabled" !in it.flags }
                    if (compose != null) {
                        val typed = type(Cmd("type", ref = compose.id, text = message, raw = "type \"$message\" #${compose.id}"), chatObs)
                        if (typed.ok) {
                            return Outcome(true, "opened WhatsApp chat with \"${contactRow.label}\" and typed draft \"${message.take(40)}\" (not sent yet)")
                        }
                    }
                    return Outcome(false, "opened WhatsApp chat with \"${contactRow.label}\", but could not type \"${message.take(40)}\" — tap the message input and call `type`")
                }
            }
            is TargetResolution.Ambiguous -> {
                val choices = resolved.matches.take(5).joinToString(", ") { "#${it.id} \"${it.label}\"" }
                return Outcome(false, "ambiguous WhatsApp contact \"$target\" — multiple matches: $choices. Ask the user or tap the exact #N contact, then type the draft.")
            }
            TargetResolution.NotFound -> {}
        }
        return Outcome(false, "searched WhatsApp for \"$target\", but no unique matching contact appeared — inspect the screen, tap the right contact, then run `type`")
    }

    private suspend fun open(name: String, thenTapLabel: String? = null): Outcome {
        val component = svc.apps.find(name) ?: run {
            val suggestions = svc.apps.search(name, limit = 6)
            val hint = if (suggestions.isNotEmpty())
                " Closest installed apps: ${suggestions.joinToString(", ")}. Call open with one of those exact names or use list_apps."
            else " Use list_apps to see installed app names."
            return Outcome(false, "no installed app matched \"$name\".$hint")
        }
        if (!svc.apps.launch(component)) return Outcome(false, "could not open \"$name\"")
        // Wait briefly for the launched app window to actually move to the foreground so the model sees it immediately.
        val until = SystemClock.uptimeMillis() + if (thenTapLabel.isNullOrBlank()) 1600 else 2600
        while (svc.rootInActiveWindow?.packageName?.toString() != component.packageName && SystemClock.uptimeMillis() < until) {
            delay(50)
        }
        if (thenTapLabel.isNullOrBlank()) return Outcome(true, "opened ${component.packageName}")

        // Wait for the target package to settle, then tap the requested tab/control.
        svc.awaitIdle(quietMs = 200, maxMs = 1200)
        val fresh = svc.screen.treeAsync()
        if (fresh.pkg != component.packageName) return Outcome(false, "target app is not in front")
        val match = fresh.findByLabel(thenTapLabel)
            ?: return Outcome(false, "opened ${component.packageName}, no unique enabled target")
        val cmd = Cmd("tap", ref = match.id, raw = "tap #${match.id}")
        if (!svc.prefs.yoloMode && Safety.risk(cmd, fresh, svc) != null) return Outcome(false, "request the tap separately for confirmation")
        val tapRes = pointer(cmd, fresh)
        return Outcome(tapRes.ok, "opened ${component.packageName}, ${tapRes.note}")
    }

    /** Closes the foreground app via Recents swipe-up, then returns home. */
    suspend fun closeCurrentApp(): Outcome {
        if (!svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)) {
            return Outcome(false, "could not open recent apps")
        }
        delay(440)
        val (w, h) = svc.screen.size()
        swipe(w * 0.50f, h * 0.62f, w * 0.50f, h * 0.14f, 220)
        delay(280)
        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        return Outcome(true, "closed foreground app")
    }

    /** Closes all recent apps via the OEM Clear All button (or swipes up cards), then returns home. */
    suspend fun closeAllApps(): Outcome {
        if (!svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)) {
            return Outcome(false, "could not open recent apps")
        }
        delay(480)
        val obs = svc.screen.treeAsync()
        val clearHints = listOf("clear all", "close all", "dismiss all", "مسح الكل", "إغلاق الكل", "اغلاق الكل")
        val clearBtn = obs.elements.firstOrNull { el ->
            val n = Words.norm(el.label)
            clearHints.any { n == it || n.contains(it) }
        }
        if (clearBtn != null) {
            pointer(Cmd("tap", ref = clearBtn.id, raw = "tap #${clearBtn.id}"), obs)
            delay(320)
        } else {
            val (w, h) = svc.screen.size()
            repeat(4) {
                swipe(w * 0.50f, h * 0.62f, w * 0.50f, h * 0.14f, 200)
                delay(240)
            }
        }
        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        return Outcome(true, "closed recent apps")
    }

    /** Opens two installed apps side-by-side in Android split-screen mode. */
    suspend fun splitApps(firstApp: String, secondApp: String): Outcome {
        val c1 = svc.apps.find(firstApp) ?: return Outcome(false, "could not find \"$firstApp\"")
        val c2 = svc.apps.find(secondApp) ?: return Outcome(false, "could not find \"$secondApp\"")
        if (!svc.apps.launch(c1)) return Outcome(false, "could not open \"$firstApp\"")
        val until = SystemClock.uptimeMillis() + 2200
        while (svc.rootInActiveWindow?.packageName?.toString() != c1.packageName && SystemClock.uptimeMillis() < until) {
            delay(50)
        }
        delay(220)
        val toggled = svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
        delay(550)
        val ok2 = runCatching {
            val intent = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(c2)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            svc.startActivity(intent)
            true
        }.getOrDefault(false)
        if (!ok2) svc.apps.launch(c2)
        return Outcome(toggled || ok2, "split ${c1.packageName} with ${c2.packageName}")
    }

    private suspend fun doubleTap(x: Float, y: Float): Boolean {
        val p = Path().apply { moveTo(x, y) }
        val d = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, 40))
            .addStroke(GestureDescription.StrokeDescription(Path().apply { moveTo(x, y) }, 120, 40))
            .build()
        return dispatch(d, 220, x, y)
    }

    /** One tap at raw screen pixels: used by the on-device tap accuracy test. */
    suspend fun tapScreenPoint(x: Float, y: Float): Boolean = stroke(x, y, x, y, 45)

    private suspend fun stroke(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): Boolean {
        val path = Path().apply { moveTo(x1, y1); if (x1 != x2 || y1 != y2) lineTo(x2, y2) }
        return dispatch(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build(), ms, x1, y1)
    }

    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): Boolean {
        val (w, h) = svc.screen.size()
        fun cx(v: Float) = v.coerceIn(1f, w - 2f)
        fun cy(v: Float) = v.coerceIn(1f, h - 2f)
        svc.overlay.cursorTo(cx(x1), cy(y1), press = false)
        return stroke(cx(x1), cy(y1), cx(x2), cy(y2), ms)
    }

    /** Executes a normalized gesture translated from OpenAI Skydive's desktop command stream. */
    suspend fun executeSkydiveGesture(gesture: SkydiveGesture): Boolean {
        if (!svc.isDeviceInteractiveAndUnlocked()) return false
        val (w, h) = svc.screen.size()
        return when (gesture) {
            is SkydiveGesture.Hold -> {
                val x = (gesture.x.toFloat() * (w - 1)).coerceIn(1f, w - 2f)
                val y = (gesture.y.toFloat() * (h - 1)).coerceIn(1f, h - 2f)
                svc.overlay.cursorTo(x, y, press = true)
                stroke(x, y, x, y, (gesture.seconds * 1000).toLong())
            }
            is SkydiveGesture.Tap -> {
                val x = (gesture.x.toFloat() * (w - 1)).coerceIn(1f, w - 2f)
                val y = (gesture.y.toFloat() * (h - 1)).coerceIn(1f, h - 2f)
                svc.overlay.cursorTo(x, y, press = true)
                val ok = stroke(x, y, x, y, 45)
                if (ok) svc.overlay.ripple(x, y)
                ok
            }
            is SkydiveGesture.Drag -> if (gesture.via.isNotEmpty()) {
                val points = listOf(SkydivePoint(gesture.x1, gesture.y1)) + gesture.via + SkydivePoint(gesture.x2, gesture.y2)
                val line = StrokeGeometry.polyline(points.flatMap { listOf((it.x * 1000).roundToInt(), (it.y * 1000).roundToInt()) }, w.toFloat(), h.toFloat())
                line.size >= 2 && dispatchPath(line)
            } else {
                val x1 = (gesture.x1.toFloat() * (w - 1)).coerceIn(1f, w - 2f)
                val y1 = (gesture.y1.toFloat() * (h - 1)).coerceIn(1f, h - 2f)
                val x2 = (gesture.x2.toFloat() * (w - 1)).coerceIn(1f, w - 2f)
                val y2 = (gesture.y2.toFloat() * (h - 1)).coerceIn(1f, h - 2f)
                val ms = (gesture.durationSec * 1000.0).toLong().coerceIn(150L, 650L)
                swipe(x1, y1, x2, y2, ms)
            }
            is SkydiveGesture.Text -> {
                val obs = svc.screen.treeAsync(forceFresh = true)
                type(Cmd(verb = "type", text = gesture.value, raw = "type \"${gesture.value}\""), obs).ok
            }
            SkydiveGesture.Enter -> enter().ok
            SkydiveGesture.Erase -> sendKey("backspace").ok
            SkydiveGesture.Home -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            SkydiveGesture.Spotlight -> openAppDrawer() || svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            SkydiveGesture.Switcher -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            SkydiveGesture.Screenshot -> takeSystemScreenshot().ok
            is SkydiveGesture.Open -> open(gesture.appName, null).ok
        }
    }

    private suspend fun drawStroke(cmd: Cmd, obs: Observation): Outcome {
        if (obs.sensitiveSystemDialog) return Outcome(false, "blocked over system permission/install dialog")
        val (w, h) = svc.screen.size()
        // The stroke's numbers are in the same space as a press: picture pixels when there is a
        // picture. They are mapped to the screen and handed on as grid equivalents, so the geometry
        // itself stays a pure function of the screen size.
        val grid = ArrayList<Int>(cmd.nums.size)
        var i = 0
        while (i + 1 < cmd.nums.size) {
            val (px, py) = obs.picturePoint(cmd.nums[i], cmd.nums[i + 1])
            grid += (px * 1000f / (w - 1).coerceAtLeast(1)).toInt()
            grid += (py * 1000f / (h - 1).coerceAtLeast(1)).toInt()
            i += 2
        }
        val pts = StrokeGeometry.polyline(grid, w.toFloat(), h.toFloat())
        if (pts.size < 2) return Outcome(false, "stroke needs at least 2 points")
        val ok = dispatchPath(pts)
        return Outcome(ok, if (ok) "stroked ${cmd.nums.size / 2} pts" else "stroke failed")
    }

    /** What sits under a point: known = false when a recycled node made the answer impossible. */
    private class Under(val known: Boolean, val el: Element?)

    /**
     * The smallest visible element under a point, or null on a canvas or a WebView. The bounds are
     * filtered first, because they never touch the node; visibility is read on the candidates only, and
     * a node the framework recycled makes the whole answer unknown rather than silently empty.
     */
    private fun under(obs: Observation, p: Pair<Float, Float>): Under {
        val cands = obs.elements
            .filter { it.bounds.contains(p.first.toInt(), p.second.toInt()) }
            .sortedBy { it.bounds.width().toLong() * it.bounds.height() }
        if (cands.isEmpty()) return Under(true, null)
        for (c in cands) {
            val visible = runCatching { c.node.isVisibleToUser }.getOrNull() ?: return Under(false, null)
            if (visible) return Under(true, c)
        }
        return Under(true, null)
    }

    /** The same control in two trees: the same label and view id, and within two pixels of the same place. */
    private fun sameControl(a: Element, b: Element): Boolean {
        val ab = a.bounds
        val bb = b.bounds
        val moved = kotlin.math.abs(ab.left - bb.left) > 2 || kotlin.math.abs(ab.top - bb.top) > 2 ||
            kotlin.math.abs(ab.right - bb.right) > 2 || kotlin.math.abs(ab.bottom - bb.bottom) > 2
        return !moved && a.label == b.label && a.viewId == b.viewId
    }

    /** A radius is read off the same picture as the centre: scale it the way the centre was scaled. */
    private fun scaleRadius(r: Int, obs: Observation, vertical: Boolean = false): Int {
        if (!obs.inPictureSpace()) return r
        val extent = if (vertical) {
            if (obs.imageH > 0) obs.imageH else obs.lastImageH
        } else {
            if (obs.imageW > 0) obs.imageW else obs.lastImageW
        }
        // StrokeGeometry takes 0-1000 numbers and scales each axis itself, so the radius goes back to
        // that space on the axis it belongs to: the grid is not square, and one radius for both axes
        // drew an ellipse 2.2x too tall.
        return (r * 1000f / extent.coerceAtLeast(1)).toInt().coerceAtLeast(1)
    }

    private suspend fun drawCircle(cmd: Cmd, obs: Observation): Outcome {
        if (obs.sensitiveSystemDialog) return Outcome(false, "blocked over system permission/install dialog")
        if (cmd.nums.size < 3) return Outcome(false, "circle needs cx cy r [ry]")
        val (w, h) = svc.screen.size()
        val c = obs.picturePoint(cmd.nums[0], cmd.nums[1])
        val pts = StrokeGeometry.circle(
            cx = (c.first * 1000f / (w - 1).coerceAtLeast(1)).toInt(),
            cy = (c.second * 1000f / (h - 1).coerceAtLeast(1)).toInt(),
            rx = scaleRadius(cmd.nums[2], obs),
            ry = cmd.nums.getOrNull(3)?.let { scaleRadius(it, obs, vertical = true) },
            width = w.toFloat(),
            height = h.toFloat(),
        )
        if (pts.size < 2) return Outcome(false, "invalid circle dimensions")
        val ok = dispatchPath(pts)
        return Outcome(ok, if (ok) "drew circle" else "circle failed")
    }

    private suspend fun dispatchPath(pts: List<StrokeGeometry.Pt>): Boolean {
        val gap = MIN_DRAW_GAP_MS - (SystemClock.uptimeMillis() - lastGestureEnd)
        if (gap > 0) delay(gap)
        val path = Path().apply {
            moveTo(pts[0].x, pts[0].y)
            for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
        }
        val dur = StrokeGeometry.durationMs(pts)
        svc.overlay.cursorTo(pts.first().x, pts.first().y, press = false)
        return dispatch(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, dur)).build(),
            dur,
            pts.first().x,
            pts.first().y,
        )
    }

    private suspend fun dispatch(gesture: GestureDescription, ms: Long, x: Float, y: Float): Boolean {
        svc.ownTouchUntil = SystemClock.uptimeMillis() + ms + 400
        svc.overlay.passThrough(true, x, y)
        try { return send(gesture, ms) } finally {
            lastGestureEnd = SystemClock.uptimeMillis()
            withContext(NonCancellable) { svc.overlay.passThrough(false) }
        }
    }

    suspend fun testTap(x: Float, y: Float): Boolean {
        if (svc.sessionOn || !svc.isDeviceInteractiveAndUnlocked() ||
            svc.rootInActiveWindow?.packageName != svc.packageName) return false
        val path = Path().apply { moveTo(x, y) }
        return send(GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 45)).build(), 45L)
    }

    suspend fun testDrag(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): Boolean {
        if (svc.sessionOn || !svc.isDeviceInteractiveAndUnlocked() ||
            svc.rootInActiveWindow?.packageName != svc.packageName) return false
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        val dur = ms.coerceIn(80L, 1200L)
        return send(GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, dur)).build(), dur)
    }

    private suspend fun send(gesture: GestureDescription, ms: Long = 600L): Boolean {
        // A service that stops mid-gesture never calls the callback; without a timeout the task hangs forever.
        // The limit follows the gesture itself, so a 3 s drag is not cut short.
        return withTimeoutOrNull(ms + 1_500L) {
            suspendCancellableCoroutine { cont ->
                val sent = svc.dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(g: GestureDescription) { if (cont.isActive) cont.resume(true) }
                    override fun onCancelled(g: GestureDescription) { if (cont.isActive) cont.resume(false) }
                }, null)
                if (!sent && cont.isActive) cont.resume(false)
            }
        } ?: false
    }

    private companion object {
        const val MIN_TAP_GAP_MS = 45L
        const val MIN_DRAW_GAP_MS = 35L
    }
}
