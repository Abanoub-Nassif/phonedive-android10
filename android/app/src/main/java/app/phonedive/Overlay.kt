package app.phonedive

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Minimal, clear pill states — IDLE and WAKE collapse into a sleek 44dp orb with zero text clutter. */
enum class AgentState(val color: Int, val labelRes: Int) {
    IDLE(DivePalette.OVERLAY_SLATE, 0),
    WAKE(DivePalette.OVERLAY_INDIGO, 0),
    LISTENING(DivePalette.OVERLAY_ACCENT, R.string.state_listening),
    FOLLOW_UP(DivePalette.OVERLAY_TEAL, R.string.state_follow_up),
    HEARING(DivePalette.OVERLAY_CYAN, R.string.state_listening),
    FINISHING(DivePalette.OVERLAY_CYAN, R.string.state_processing),
    THINKING(DivePalette.OVERLAY_WARN, R.string.state_thinking),
    ACTING(DivePalette.OVERLAY_GREEN, R.string.state_acting),
    WAITING(DivePalette.OVERLAY_RED, R.string.state_confirm),
    RECORDING(DivePalette.OVERLAY_RED_DEEP, R.string.state_recording),
    DONE(DivePalette.OVERLAY_GREEN, R.string.state_done),
}

/**
 * Skydive-grade accessibility overlay suite (zero "draw over other apps" permission needed):
 * 1. Full-screen touch-transparent Canvas: expressive edge-flipping cursor, tap ripples, rings, boxes, arrows,
 *    contrast-rimmed vector ink strokes, status bubble, and silky-smooth non-resizing capsule pill.
 * 2. Fixed-size Pill Touch Target: tap to talk/stop, swipe-left for inline Command/Mode bar, drag vertically, long-press to end.
 * 3. Smart Anchored Movable Answer Card with Follow-up, Copy & Neural Speak.
 * 4. Inline Quick Command & Mic Mode Bar (type or switch Smart PTT / Live / Silent over any app).
 * 5. Risky-Action Confirm Card with Yes/No buttons.
 */
class Overlay(private val svc: AgentService) {
    private val wm = svc.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val density = svc.resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val canvasView = CanvasView(svc)
    private val pill = PillView(svc)
    private var shown = false
    /** One short line per session when a press is refused; he does not want the same sentence twice. */
    private var refusalShown = false
    private var pillParams: WindowManager.LayoutParams? = null
    private var confirmCard: View? = null
    private var confirmAnimator: ValueAnimator? = null
    private var confirmTick: Runnable? = null
    private var answerCard: View? = null
    private var commandBar: View? = null
    private var endPill: View? = null

    /** Service windows follow the phone locale, not the app language, so the direction is set by hand. */
    private fun overlayDirection(): Int =
        if (Strings.isRtl(svc.prefs.appLanguage)) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

    fun show() {
        if (shown) return
        shown = true
        refusalShown = false
        dismissEndPill()
        canvasView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        pill.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        // A service window follows the phone locale, not the app language, so the direction is set by hand.
        canvasView.layoutDirection = overlayDirection()
        pill.layoutDirection = overlayDirection()
        val full = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // A window added by a service is drawn by the CPU unless it asks for acceleration: 720x1600 per frame.
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setFitInsetsTypes(0)
            title = "PhoneDive canvas"
        }
        if (runCatching { wm.addView(canvasView, full) }.isFailure) {
            // The service was torn down while the window was being added.
            shown = false
            L.w(AgentService.TAG, "overlay canvas was refused (session already ending)")
            return
        }
        val (_, h) = svc.screen.size()
        pillParams = WindowManager.LayoutParams(
            dp(PILL_H + 12f).toInt(), dp(PILL_H).toInt(), WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // No keep-awake flag anywhere: the screen keeps its normal timeout.
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(10f).toInt()
            y = (h * 0.22f).toInt()
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setFitInsetsTypes(0)
            title = "PhoneDive pill"
        }
        // The capsule grows with its label, but its window was one fixed size: whatever the capsule
        // drew to the left of that window could not be touched, and a tap on it arrived as a tap
        // outside the pill. Size the window to what is actually drawn, never wider than the screen.
        pill.ensureTextWidth()
        pillParams?.let { p ->
            val (sw, _) = svc.screen.size()
            p.width = maxOf(p.width, pill.drawnWidth().toInt().coerceAtMost(sw))
        }
        pill.onWidthNeeded = { w -> if (w > 0f) dockPill(force = true) }
        if (runCatching { wm.addView(pill, pillParams) }.isFailure) {
            runCatching { wm.removeView(canvasView) }
            shown = false
            L.w(AgentService.TAG, "overlay pill was refused (session already ending)")
        }
        // The cutout is read from the display itself, in screen coordinates, before the first placement.
        cutoutRect = cutoutFromDisplay() ?: cutoutRect
        dockPill()
        runCatching {
            // The canvas is full screen at 0,0 and never moves, so its insets are stable.
            // It is only a fallback source for the cutout, and it never re-docks.
            canvasView.setOnApplyWindowInsetsListener { _, insets ->
                if (cutoutRect == null) {
                    learnCutoutFrom(insets)
                    if (cutoutRect != null) dockPill()
                }
                insets
            }
            canvasView.requestApplyInsets()
        }
    }

    /** Status-bar strip height from the system resource alone: nothing relative to this window. */
    private fun statusBarPx(): Int {
        val id = svc.resources.getIdentifier("status_bar_height", "dimen", "android")
        val res = if (id > 0) runCatching { svc.resources.getDimensionPixelSize(id) }.getOrDefault(0) else 0
        return maxOf(res, dp(22f).toInt())
    }

    /** The camera cutout, in screen coordinates. Read once and kept. */
    private var cutoutRect: Rect? = null
    /** The screen and cutout the current placement was computed for. Never derived from the pill. */
    private var placedFor: String? = null
    /** The user dragged the pill: leave it where he put it until the next session. */
    private var draggedByUser = false

    /** Display-level cutout: already in screen coordinates, independent of any window. */
    private fun cutoutFromDisplay(): Rect? = runCatching {
        val dm = svc.getSystemService(android.hardware.display.DisplayManager::class.java)
        val display = dm?.getDisplay(android.view.Display.DEFAULT_DISPLAY) ?: return@runCatching null
        val cut = display.cutout ?: return@runCatching null
        cut.boundingRects.filter { it.width() > 0 }.maxByOrNull { it.width() }?.let { Rect(it) }
    }.getOrNull()

    /** Fallback: the canvas spans the whole screen at 0,0, so its insets are screen coordinates too. */
    private fun learnCutoutFrom(insets: WindowInsets?) {
        if (cutoutRect != null) return
        val cut = runCatching { insets?.displayCutout }.getOrNull() ?: return
        cutoutRect = runCatching {
            cut.boundingRects.filter { it.width() > 0 }.maxByOrNull { it.width() }?.let { Rect(it) }
        }.getOrNull()
    }

    /**
     * Docks the pill in the status bar strip beside the front camera, once per screen shape.
     * Placement depends only on the screen size and the screen-coordinate cutout, so it cannot
     * feed on its own result. It never overlaps the cutout, shrinks to fit the free gap beside it,
     * and drops just below the status bar when the strip has no room.
     */
    fun dockPill(force: Boolean = false) = main.post {
        val p = pillParams ?: return@post
        if (!shown) return@post
        val screenW = svc.screen.size().first
        // The capsule is as wide as its label, wherever the pill sits. While he is dragging it the place
        // is his, but the window still follows the label: a frozen window is the untouchable part again.
        val width = maxOf(dp(PILL_H + 12f).toInt(), pill.capsuleWidth().toInt()).coerceAtMost(screenW)
        if (draggedByUser) {
            applyPillWidth(p, width, screenW)
            return@post
        }
        val bar = statusBarPx()
        val cut = cutoutRect
        val signature = "${screenW}x${bar}:${cut?.left},${cut?.top},${cut?.right},${cut?.bottom}"
        if (!force && signature == placedFor) return@post
        placedFor = signature
        // The pill keeps its original height: it is docked, not shrunk.
        val height = dp(PILL_H).toInt()
        var x: Int
        // Below the status bar, never inside it: a capsule drawn in the strip sits under the clock.
        var y = bar
        val edge = dp(4f).toInt()
        val clock = dp(62f).toInt()
        val cutGap = dp(6f).toInt()
        // A place he dragged it to wins, as long as it is still on this screen.
        if (svc.prefs.pillMoved) {
            val sx = svc.prefs.pillX
            val sy = svc.prefs.pillY
            val h = svc.screen.size().second
            // Only sanity: the place is his as long as it is on this screen. Testing it against the
            // capsule's current width threw the choice away the first time a label grew.
            if (sx != Int.MIN_VALUE && sy != Int.MIN_VALUE &&
                sx in 0..screenW && sy in 0..h
            ) {
                pill.compact = false
                p.gravity = Gravity.TOP or Gravity.LEFT
                // The width follows the label, so a longer one has to stay on the screen from where he
                // put it rather than run off the edge.
                p.x = sx.coerceIn(0, (screenW - width).coerceAtLeast(0))
                p.y = sy
                p.width = width
                p.height = height
                runCatching { wm.updateViewLayout(pill, p) }
                canvasView.invalidatePill()
                return@post
            }
            svc.prefs.pillMoved = false
        }
        if (cut == null) {
            // No cutout on this phone: sit where the clock would be, clear of the icons, on the side
            // the language reads from.
            x = if (Strings.isRtl(svc.prefs.appLanguage)) (screenW - width - clock) else clock
        } else {
            val leftOfCamera = cut.left - cutGap - width
            val rightOfCamera = cut.right + cutGap
            x = when {
                leftOfCamera >= edge -> leftOfCamera
                rightOfCamera + width <= screenW - edge -> rightOfCamera
                // No room beside the camera: drop just under the status bar, never over it.
                else -> (screenW - width - dp(8f).toInt()).coerceAtLeast(edge)
            }
            if (x != leftOfCamera && x != rightOfCamera) y = bar
        }
        pill.dockedHeight = height.toFloat()
        pill.compact = false
        val newX = x.coerceIn(edge, (screenW - width - edge).coerceAtLeast(0))
        // The state changes six to ten times per interaction and each change asks for a re-dock: only a
        // real change is worth a WindowManager round trip.
        if (signature == placedFor && p.width == width && p.x == newX && p.y == y && p.height == height) return@post
        // LEFT, not START: x is measured from the left edge here, and a window's START follows the
        // phone locale while the app has its own language.
        p.gravity = Gravity.TOP or Gravity.LEFT
        p.x = newX
        p.y = y
        p.width = width
        p.height = height
        runCatching { wm.updateViewLayout(pill, p) }
        canvasView.invalidatePill()
    }

    /** Width-only update, for the case where the pill's place belongs to the person dragging it. */
    private fun applyPillWidth(p: WindowManager.LayoutParams, width: Int, screenW: Int) {
        if (p.width == width) return
        val edge = dp(4f).toInt()
        p.width = width
        p.x = p.x.coerceIn(edge, (screenW - width - edge).coerceAtLeast(0))
        runCatching { wm.updateViewLayout(pill, p) }
    }

    /**
     * Where the capsule sits, in the same 0-1000 grid the element table uses. The capsule's window is
     * ours, so it is not in the table, and it takes the touch of anything drawn under it: a model that
     * can see the rectangle can steer clear of it instead of being told to remember.
     */
    fun pillNote(obs: Observation): String? {
        if (!shown) return null
        val p = pillParams ?: return null
        if (p.width <= 0 || p.height <= 0) return null
        val left = obs.gridX(p.x)
        val right = obs.gridX(p.x + p.width)
        val top = obs.gridY(p.y)
        val bottom = obs.gridY(p.y + p.height)
        return "PhoneDive's own capsule (not in the table, takes any tap under it): x $left-$right, y $top-$bottom on the same grid."
    }

    /** The capsule's rectangle on screen, in the same pixels the accessibility bounds use. */
    fun pillRect(): Rect? {
        if (!shown) return null
        val xy = IntArray(2)
        var w = 0
        var h = 0
        val ok = runCatching {
            if (!pill.isShown) return null
            pill.getLocationOnScreen(xy)
            w = pill.width
            h = pill.height
            w > 0 && h > 0
        }.getOrDefault(false)
        if (!ok) return null
        // The real position, not the gravity we set: gravity is applied by the window manager and the
        // capsule is re-docked, so params.x/y is not where the capsule is drawn.
        return Rect(xy[0], xy[1], xy[0] + w, xy[1] + h)
    }

    /**
     * Every rectangle of ours that takes a touch before the app under it does. PhoneDive presses the
     * screen itself, and a press lands on the topmost window like a finger: a press under our own card
     * or capsule would drive our window instead of the app. The executor steers around these.
     */
    fun touchRects(): List<Rect> {
        val out = ArrayList<Rect>(4)
        fun add(v: View?) {
            if (v == null) return
            val xy = IntArray(2)
            val ok = runCatching {
                if (!v.isShown || v.width <= 0 || v.height <= 0) return
                v.getLocationOnScreen(xy)
                true
            }.getOrDefault(false)
            if (!ok) return
            out += Rect(xy[0], xy[1], xy[0] + v.width, xy[1] + v.height)
        }
        runCatching { add(answerCard) }
        runCatching { add(commandBar) }
        runCatching { add(confirmCard) }
        runCatching { pillRect()?.let { out += it } }
        return out
    }

    /** One short sentence the first time in a session a press is refused: silence reads as a dead app. */
    fun refuseTapOnce() = main.post {
        if (!shown || refusalShown) return@post
        refusalShown = true
        agentText(svc.getString(R.string.overlay_tap_refused), 2600)
    }

    fun hide() {
        if (!shown) return
        shown = false
        draggedByUser = false
        placedFor = null
        runCatching { wm.removeView(canvasView) }
        runCatching { wm.removeView(pill) }
        hideConfirm()
        hideAnswer()
        hideCommandBar()
        canvasView.reset()
    }

    /** Non-interactive 5-second session-end pill that outlives VoiceService (Joyride pattern). */
    fun showEndPill(message: String, durationMs: Long = 5_000L) = main.post {
        hide()
        dismissEndPill()
        if (!svc.isDeviceInteractiveAndUnlocked()) return@post
        val notice = TextView(svc).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            layoutDirection = overlayDirection()
            // The same surface as the answer card, so the last thing a session shows matches the rest.
            background = GradientDrawable().apply {
                setColor(DivePalette.OVERLAY_SURFACE)
                cornerRadius = dp(24f)
                setStroke(maxOf(1, dp(1f).toInt()), DivePalette.OVERLAY_ACCENT_EDGE)
            }
            text = message
            textSize = 13.5f
            setTextColor(Color.WHITE)
            setPadding(dp(16f).toInt(), dp(8f).toInt(), dp(16f).toInt(), dp(8f).toInt())
            gravity = Gravity.CENTER
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(42f).toInt()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            title = "PhoneDive session end"
        }
        runCatching {
            wm.addView(notice, lp)
            endPill = notice
            notice.postDelayed({ if (endPill === notice) dismissEndPill() }, durationMs)
        }.onFailure { L.w(AgentService.TAG, "end message not shown: ${it.message}") }
    }

    private fun dismissEndPill() {
        val view = endPill ?: return
        endPill = null
        runCatching { if (view.parent != null) wm.removeViewImmediate(view) }
    }

    // ---- Smart Anchored Movable Answer Card (ported from Freedive AnswerPlacement + AnswerOverlay) ----

    @SuppressLint("ClickableViewAccessibility")
    fun showAnswer(text: String, anchorBounds: Rect? = null, onFollowUp: (String) -> Unit) = main.post {
        hideAnswerNow()
        val uiRes = Strings.of(svc, svc.prefs)
        val uiRtl = Strings.isRtl(svc.prefs.appLanguage)
        val textRtl = Words.hasArabic(text)
        val (sw, sh) = svc.screen.size()
        // The answer card carries a text field and a send button, and the keyboard is a window above it,
        // which the system reports as partially obscured: filtering here would silently kill the send
        // button. This card decides nothing dangerous, so the filter stays off it.
        val box = LinearLayout(svc).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            layoutDirection = if (uiRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            orientation = LinearLayout.VERTICAL
            val pad = dp(14f).toInt()
            setPadding(pad, dp(10f).toInt(), pad, pad)
            background = GradientDrawable().apply {
                setColor(DivePalette.OVERLAY_SURFACE)
                setStroke(dp(1f).toInt(), DivePalette.OVERLAY_ACCENT_EDGE)
                cornerRadius = dp(20f)
            }
            layoutDirection = if (uiRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        // Minimal draggable header with hairline grab pill + Copy / Speak / Close.
        val header = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val grab = View(svc).apply {
            background = GradientDrawable().apply { setColor(DivePalette.OVERLAY_WHITE_EDGE); cornerRadius = dp(3f) }
        }
        val grabWrap = LinearLayout(svc).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(grab, LinearLayout.LayoutParams(dp(34f).toInt(), dp(4f).toInt()))
            layoutParams = LinearLayout.LayoutParams(0, dp(24f).toInt(), 1f)
        }
        fun smallBtn(label: String, onClick: () -> Unit) = TextView(svc).apply {
            this.text = label
            textSize = 12.5f
            gravity = Gravity.CENTER
            setTextColor(DivePalette.OVERLAY_TEXT_SOFT)
            setPadding(dp(12f).toInt(), 0, dp(12f).toInt(), 0)
            minWidth = dp(48f).toInt()
            minHeight = dp(48f).toInt()
            // A 48dp target: the mockup's 24dp chips were too small to hit with a thumb.
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(48f).toInt())
            background = GradientDrawable().apply { setColor(DivePalette.OVERLAY_WHITE_FAINT); cornerRadius = dp(14f) }
            setOnClickListener { onClick() }
        }
        header.addView(grabWrap)
        header.addView(smallBtn(uiRes.getString(R.string.btn_copy)) {
            svc.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("PhoneDive", text))
            Toast.makeText(svc, uiRes.getString(R.string.toast_copied), Toast.LENGTH_SHORT).show()
        })
        header.addView(View(svc), LinearLayout.LayoutParams(dp(6f).toInt(), 1))
        header.addView(smallBtn(uiRes.getString(R.string.btn_speak)) { svc.voice.say(text, force = true) })
        header.addView(View(svc), LinearLayout.LayoutParams(dp(6f).toInt(), 1))
        header.addView(smallBtn("✕") { hideAnswer() })
        box.addView(header)

        // Scrollable answer body.
        val scroll = ScrollView(svc).apply {
            isVerticalScrollBarEnabled = true
            addView(TextView(svc).apply {
                this.text = text
                textSize = 16f
                setTextColor(Color.WHITE)
                setLineSpacing(dp(3f), 1f)
                setPadding(0, dp(8f).toInt(), 0, dp(8f).toInt())
                textDirection = if (textRtl) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
            })
        }
        // The window is a fixed share of the screen, so the body takes what is left of it and scrolls
        // there: a wrapping window grew past the screen on a long answer and the buttons fell off it.
        // Wrapped until the card is measured: a weight of 1 from the start measured the body to zero
        // height under an UNSPECIFIED pass, which would have shown a short answer as an empty card.
        box.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(4f).toInt()
        })

        // Inline follow-up row.
        val followRow = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val input = EditText(svc).apply {
            hint = uiRes.getString(R.string.hint_follow_up)
            setHintTextColor(DivePalette.OVERLAY_TEXT_DIM)
            setTextColor(Color.WHITE)
            textSize = 14f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(dp(12f).toInt(), dp(8f).toInt(), dp(12f).toInt(), dp(8f).toInt())
            background = GradientDrawable().apply { setColor(DivePalette.OVERLAY_FIELD); cornerRadius = dp(12f) }
        }
        val sendBtn = TextView(svc).apply {
            this.text = uiRes.getString(R.string.btn_send)
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(14f).toInt(), dp(9f).toInt(), dp(14f).toInt(), dp(9f).toInt())
            background = GradientDrawable().apply { setColor(DivePalette.OVERLAY_ACCENT); cornerRadius = dp(14f) }
            setOnClickListener {
                val q = input.text.toString().trim()
                if (q.isNotEmpty()) { hideAnswer(); onFollowUp(q) }
            }
        }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) { sendBtn.performClick(); true } else false
        }
        followRow.addView(input, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8f).toInt() })
        followRow.addView(sendBtn)
        box.addView(followRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6f).toInt() })

        // Smart placement: avoid covering the anchored element AND avoid colliding with the right-edge pill!
        val placeAtTop = anchorBounds == null || anchorBounds.centerY() > sh / 2
        // The card is as tall as its answer, up to a share of the screen. A one-line answer used to sit
        // in a 62%-of-screen panel with most of it empty. The share keeps a floor, because in landscape
        // 62% of the height is under the header alone.
        val maxH = (sh * 0.62f).toInt().coerceAtLeast(minOf(dp(240f).toInt(), sh - dp(24f).toInt()))
        box.measure(
            View.MeasureSpec.makeMeasureSpec((sw * 0.92f).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val natural = box.measuredHeight
        // A zero measurement means the pass told us nothing; the window wraps its content then, and the
        // placement maths below still needs a height, so it borrows the cap.
        val scrollable = natural > maxH
        // Only a card that is too tall scrolls: then the body takes what is left and the follow-up row
        // stays at the bottom of the card, inside the screen.
        if (scrollable) scroll.layoutParams = LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = dp(4f).toInt()
        }
        val cardH = if (natural <= 0 || scrollable) maxH else natural
        val params = WindowManager.LayoutParams(
            (sw * 0.92f).toInt(), if (scrollable) maxH else WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // NOT_FOCUSABLE: a focused overlay window takes BACK and every key away from the app below
            // it, and the person loses the back button while an answer is on screen. NOT_TOUCH_MODAL:
            // a touch outside the card belongs to whatever is under it.
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            // 0.70 of the screen plus a 0.62-of-screen card put a third of it under the bottom edge,
            // follow-up row and all. The card is placed so that it ends inside the screen.
            y = if (placeAtTop) dp(72f).toInt().coerceAtMost((sh - cardH - dp(12f).toInt()).coerceAtLeast(dp(8f).toInt()))
            else (sh - cardH - dp(12f).toInt()).coerceAtLeast(dp(72f).toInt())
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
            title = "PhoneDive answer"
        }

        // The card stays out of the focus path until the field is touched, and then only this window
        // becomes focusable: typing needs it, and nothing else about the card does.
        input.setOnClickListener {
            if (params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0) {
                params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                runCatching { wm.updateViewLayout(box, params) }
            }
            input.requestFocus()
            runCatching {
                svc.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    ?.showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            }
        }

        // Drag header to reposition anywhere vertically.
        var startY = 0; var downY = 0f
        header.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downY = ev.rawY; startY = params.y; true }
                MotionEvent.ACTION_MOVE -> {
                    params.y = (startY + (ev.rawY - downY)).toInt()
                        .coerceIn(dp(40f).toInt(), (sh - cardH).coerceAtLeast(dp(40f).toInt()))
                    runCatching { wm.updateViewLayout(box, params) }
                    true
                }
                else -> false
            }
        }
        runCatching { wm.addView(box, params); answerCard = box }
    }

    private fun hideAnswerNow() {
        answerCard?.let { runCatching { wm.removeView(it) } }
        answerCard = null
    }

    fun hideAnswer() = main.post { hideAnswerNow() }

    /** Where the full-screen canvas window actually sits, for the press log. */
    fun canvasOrigin(out: IntArray) {
        runCatching { canvasView.getLocationOnScreen(out) }
    }

    /** The card takes the focus from the app below it. Returns true when a card was open. */
    suspend fun closeAnswer(): Boolean = withContext(Dispatchers.Main) {
        val open = answerCard != null
        hideAnswerNow()
        open
    }

    // ---- Inline Command & Mic-Mode Bar (swipe pill left OR tap pill in Silent Type mode) ----

    fun toggleCommandBar() = main.post { if (commandBar != null) hideCommandBarNow() else showCommandBarNow() }
    fun showCommandBar() = main.post { showCommandBarNow() }

    /** Opens the command bar with a request already in it, for a request that could not run. */
    fun showCommandBarWith(text: String) = main.post {
        pendingPrefill = text
        showCommandBarNow()
    }
    @Volatile private var pendingPrefill: String? = null
    fun hideCommandBar() = main.post { hideCommandBarNow() }

    private fun hideCommandBarNow() {
        commandBar?.let { runCatching { wm.removeView(it) } }
        commandBar = null
    }

    private fun showCommandBarNow() {
        hideCommandBarNow()
        val uiRes = Strings.of(svc, svc.prefs)
        val uiRtl = Strings.isRtl(svc.prefs.appLanguage)
        val (sw, _) = svc.screen.size()
        // This bar is the one window of ours that takes the focus, so it is the one that takes BACK.
        // The field would otherwise hand the key to the app below and leave the bar sitting there.
        val box = object : LinearLayout(svc) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_UP) hideCommandBarNow()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            // No touch filter here: this card only holds a text field and its send button, and the
            // keyboard sits above it, which the system reports as an obscured window.
            orientation = LinearLayout.VERTICAL
            val pad = dp(14f).toInt()
            setPadding(pad, dp(12f).toInt(), pad, pad)
            background = GradientDrawable().apply {
                setColor(DivePalette.OVERLAY_SURFACE_SOFT_2)
                setStroke(dp(1f).toInt(), DivePalette.OVERLAY_ACCENT_EDGE_2)
                cornerRadius = dp(22f)
            }
            layoutDirection = if (uiRtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }

        // Row 1: 1-Tap Mic Mode Switcher (Smart PTT / Hands-Free Live / Silent Type) + Clear + Close.
        val modes = LinearLayout(svc).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun modeChip(id: String, label: String): TextView {
            val active = svc.prefs.micMode == id
            return TextView(svc).apply {
                text = label; textSize = 12f
                gravity = Gravity.CENTER
                // 12sp and 6dp of padding was a 28dp chip: a thumb misses it.
                minHeight = dp(48f).toInt()
                setTypeface(typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (active) Color.WHITE else DivePalette.OVERLAY_TEXT_DIM)
                setPadding(dp(12f).toInt(), dp(6f).toInt(), dp(12f).toInt(), dp(6f).toInt())
                background = GradientDrawable().apply {
                    setColor(if (active) DivePalette.OVERLAY_ACCENT else DivePalette.OVERLAY_FIELD)
                    cornerRadius = dp(14f)
                }
                setOnClickListener {
                    svc.prefs.micMode = id
                    svc.applySettings()
                    hideCommandBarNow()
                    agentText(when (id) {
                        "smart" -> uiRes.getString(R.string.overlay_mode_smart)
                        "wake" -> uiRes.getString(R.string.overlay_mode_wake)
                        "live" -> uiRes.getString(R.string.overlay_mode_live)
                        else -> uiRes.getString(R.string.overlay_mode_type)
                    }, 1600)
                }
            }
        }
        modes.addView(modeChip("smart", uiRes.getString(R.string.overlay_chip_smart)))
        modes.addView(View(svc), LinearLayout.LayoutParams(dp(5f).toInt(), 1))
        modes.addView(modeChip("wake", uiRes.getString(R.string.overlay_chip_wake)))
        modes.addView(View(svc), LinearLayout.LayoutParams(dp(5f).toInt(), 1))
        modes.addView(modeChip("live", uiRes.getString(R.string.overlay_chip_live)))
        modes.addView(View(svc), LinearLayout.LayoutParams(dp(5f).toInt(), 1))
        modes.addView(modeChip("type", uiRes.getString(R.string.overlay_chip_type)))
        modes.addView(View(svc), LinearLayout.LayoutParams(0, 1, 1f))
        modes.addView(TextView(svc).apply {
            text = "✕"; textSize = 15f; setTextColor(DivePalette.OVERLAY_TEXT_DIM)
            gravity = Gravity.CENTER
            minWidth = dp(48f).toInt(); minHeight = dp(48f).toInt()
            setOnClickListener { hideCommandBarNow() }
        })
        box.addView(modes)

        // Row 2: Type any command over any app.
        val row = LinearLayout(svc).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val input = EditText(svc).apply {
            hint = uiRes.getString(R.string.hint_type_command)
            setHintTextColor(DivePalette.OVERLAY_TEXT_DIM)
            setTextColor(Color.WHITE)
            textSize = 15f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_GO
            setPadding(dp(12f).toInt(), dp(10f).toInt(), dp(12f).toInt(), dp(10f).toInt())
            background = GradientDrawable().apply { setColor(DivePalette.OVERLAY_FIELD); cornerRadius = dp(14f) }
        }
        pendingPrefill?.let { kept ->
            pendingPrefill = null
            input.setText(kept)
            input.setSelection(kept.length)
        }
        val goBtn = TextView(svc).apply {
            text = uiRes.getString(R.string.btn_run)
            textSize = 14f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.WHITE)
            setPadding(dp(16f).toInt(), dp(10f).toInt(), dp(16f).toInt(), dp(10f).toInt())
            background = GradientDrawable().apply { setColor(DivePalette.OVERLAY_GREEN); cornerRadius = dp(14f) }
            setOnClickListener {
                val cmd = input.text.toString().trim()
                // Without a session the request would be dropped, so the button starts one first.
                if (!svc.sessionOn) svc.startSession(listenNow = false)
                hideCommandBarNow()
                if (cmd.isNotEmpty()) svc.agent.handle(cmd)
            }
        }
        input.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_GO || id == EditorInfo.IME_ACTION_DONE) { goBtn.performClick(); true } else false
        }
        row.addView(input, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8f).toInt() })
        row.addView(goBtn)
        box.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10f).toInt() })

        val params = WindowManager.LayoutParams(
            (sw * 0.94f).toInt(), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(90f).toInt()
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
            title = "PhoneDive command bar"
        }
        runCatching { wm.addView(box, params); commandBar = box; input.requestFocus() }
    }

    // ---- Confirm Card (Skydive-style 6s auto-proceed countdown or manual explicit confirm for passwords) ----

    fun showConfirm(question: String, yes: String, no: String, autoProceedSec: Int = 0) = main.post {
        hideConfirmNow()
        val uiRes = Strings.of(svc, svc.prefs)
        val rtl = Words.hasArabic(question) || Strings.isRtl(svc.prefs.appLanguage)
        val isAuto = autoProceedSec > 0
        // A touch that arrives through a foreign overlay is dropped, and he is told why. No timer:
        // the card waits as long as he needs, and only a real blocked touch cancels anything.
        val box = object : LinearLayout(svc) {
            override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
                // Filtering happens per child for a button, so the message is raised here, where every
                // touch for the card passes before it reaches the button.
                if (ev.flags and android.view.MotionEvent.FLAG_WINDOW_IS_OBSCURED != 0) {
                    L.w("Overlay", "confirm touch blocked by an overlay above the card")
                    svc.overlay.agentText(uiRes.getString(R.string.confirm_blocked), 6000)
                }
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            filterTouchesWhenObscured = true
            orientation = LinearLayout.VERTICAL
            val pad = dp(16f).toInt(); setPadding(pad, pad, pad, dp(12f).toInt())
            background = GradientDrawable().apply {
                setColor(DivePalette.OVERLAY_SURFACE)
                setStroke(dp(1.5f).toInt(), if (isAuto) DivePalette.OVERLAY_WARN_SOFT else DivePalette.OVERLAY_RED_SOFT)
                cornerRadius = dp(22f)
            }
            layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        box.addView(TextView(svc).apply {
            text = question; textSize = 17f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.WHITE)
            textDirection = if (rtl) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
        })
        val subtitle = TextView(svc).apply {
            text = if (isAuto) uiRes.getString(R.string.confirm_countdown_fmt, autoProceedSec)
                   else uiRes.getString(R.string.confirm_say_yes_no)
            textSize = 12.5f; setTextColor(if (isAuto) DivePalette.OVERLAY_AMBER else DivePalette.OVERLAY_TEXT_DIM)
            textDirection = if (rtl) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
            setPadding(0, dp(4f).toInt(), 0, 0)
        }
        box.addView(subtitle)

        var progressFill: View? = null
        if (isAuto) {
            val track = LinearLayout(svc).apply {
                background = GradientDrawable().apply { setColor(DivePalette.OVERLAY_FIELD); cornerRadius = dp(4f) }
            }
            val fill = View(svc).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(DivePalette.OVERLAY_WARN, DivePalette.OVERLAY_RED)
                ).apply { cornerRadius = dp(4f) }
            }
            track.addView(fill, LinearLayout.LayoutParams(0, dp(6f).toInt(), 1f))
            box.addView(track, LinearLayout.LayoutParams(-1, dp(6f).toInt()).apply { topMargin = dp(10f).toInt() })
            progressFill = fill
        }

        val row = LinearLayout(svc).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        fun button(label: String, color: Int, answer: Boolean) = Button(svc).apply {
            filterTouchesWhenObscured = true
            text = label; isAllCaps = false; textSize = 14.5f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(color); cornerRadius = dp(14f) }
            setOnClickListener { hideConfirm(); svc.agent.confirmTapped(answer) }
        }
        val cancelLabel = if (isAuto) uiRes.getString(R.string.btn_cancel) else no
        val proceedLabel = if (isAuto) uiRes.getString(R.string.confirm_proceed_now) else yes
        row.addView(
            button(cancelLabel, DivePalette.OVERLAY_RED_DEEP, false),
            LinearLayout.LayoutParams(0, dp(48f).toInt(), 1f).apply { marginEnd = dp(10f).toInt() }
        )
        row.addView(
            button(proceedLabel, if (isAuto) DivePalette.OVERLAY_GREEN else DivePalette.OVERLAY_ACCENT, true),
            LinearLayout.LayoutParams(0, dp(48f).toInt(), 1f)
        )
        box.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12f).toInt() })
        val p = WindowManager.LayoutParams(
            (svc.screen.size().first * 0.9f).toInt(), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = dp(120f).toInt(); title = "PhoneDive confirm" }
        runCatching { wm.addView(box, p); confirmCard = box }

        if (isAuto) {
            val totalMs = autoProceedSec * 1000L
            val startedAt = SystemClock.uptimeMillis()
            val anim = ValueAnimator.ofFloat(1f, 0f).apply {
                duration = totalMs
                interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener { va ->
                    val frac = (va.animatedValue as Float).coerceIn(0f, 1f)
                    progressFill?.let { f ->
                        val lp = f.layoutParams as? LinearLayout.LayoutParams ?: return@let
                        lp.weight = frac.coerceAtLeast(0.001f)
                        f.layoutParams = lp
                        (f.parent as? LinearLayout)?.weightSum = 1f
                    }
                }
                start()
            }
            confirmAnimator = anim
            val tick = object : Runnable {
                override fun run() {
                    if (confirmCard == null) return
                    val leftMs = totalMs - (SystemClock.uptimeMillis() - startedAt)
                    val secLeft = ((leftMs + 999L) / 1000L).toInt().coerceAtLeast(0)
                    subtitle.text = uiRes.getString(R.string.confirm_countdown_fmt, secLeft)
                    if (leftMs > 0L) main.postDelayed(this, 250L)
                }
            }
            confirmTick = tick
            main.postDelayed(tick, 250L)
        }
    }

    private fun hideConfirmNow() {
        confirmAnimator?.cancel(); confirmAnimator = null
        confirmTick?.let { main.removeCallbacks(it) }; confirmTick = null
        confirmCard?.let { runCatching { wm.removeView(it) } }; confirmCard = null
    }

    fun hideConfirm() = main.post { hideConfirmNow() }

    /**
     * Hides PhoneDive's own windows for the length of one capture. Alpha, not visibility: one
     * property change per window instead of a visibility flip that forces a full relayout.
     * A capture that cannot happen never reaches this function (see Screen.captureRawBitmap).
     */
    suspend fun <T> hiddenWhile(block: suspend () -> T): T {
        if (!shown) return block()
        canvasView.alpha = 0f
        pill.alpha = 0f
        delay(24)
        try { return block() } finally {
            canvasView.alpha = 1f
            pill.alpha = 1f
        }
    }

    suspend fun passThrough(on: Boolean, x: Float = -1f, y: Float = -1f) {
        withContext(Dispatchers.Main) {
            val p = pillParams ?: return@withContext
            if (!shown) return@withContext
            p.flags = if (on) p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            // The pill is never moved here: only the touch flag changes. Moving it on every tap
            // passing nearby is what made it jump up and down.
            runCatching { wm.updateViewLayout(pill, p) }
            canvasView.invalidatePill()
        }
        if (on) delay(34)
    }

    // ---- State & Visual Dispatch ----

    private var lastChange = 0L
    private var pending: AgentState? = null
    private val applyPending = Runnable {
        pending?.let {
            pending = null
            lastChange = SystemClock.uptimeMillis()
            pill.show(it, null)
            dockPill(force = true)
        }
    }


    fun state(s: AgentState) = main.post {
        if ((pending ?: pill.state) == s) return@post
        pending = s
        main.removeCallbacks(applyPending)
        val wait = lastChange + MIN_DWELL_MS - SystemClock.uptimeMillis()
        if (wait <= 0) applyPending.run() else main.postDelayed(applyPending, wait)
    }
    val state get() = pending ?: pill.state

    fun detail(text: String?) = main.post {
        if (pending == null) {
            pill.show(pill.state, plain(text))
            dockPill(force = true)
        }
    }

    /** Only plain words reach the pill or the card: no command names, no technical terms, no Latin identifiers. */
    private fun plain(d: String?): String? {
        val s = d?.trim() ?: return null
        if (s.isEmpty()) return null
        // One digit, one Latin word or one bracket used to throw the whole detail away, so a real
        // sentence like «بيشتغل 3 ثواني» reached the pill as nothing. Keep the Arabic words, drop the rest.
        return s.filter { it in '\u0600'..'\u06FF' || it == ' ' }.trim().take(18).ifEmpty { null }
    }
    private var lastLevelAt = 0L
    fun level(rms: Float) = main.post {
        pill.target = ((rms + 2f) / 12f).coerceIn(0f, 1f)
        val now = SystemClock.uptimeMillis()
        if (now - lastLevelAt < 100L) return@post
        lastLevelAt = now
        canvasView.invalidatePill()
    }
    fun cursorTo(x: Float, y: Float, press: Boolean = false) = main.post { canvasView.flyTo(x, y, press) }
    fun ripple(x: Float, y: Float) = main.post { canvasView.ripple(x, y) }
    fun mark(x: Float, y: Float, label: String?) = main.post { canvasView.mark(x, y, label) }
    fun box(rect: Rect, label: String?) = main.post { canvasView.box(rect, label) }
    fun arrow(x1: Float, y1: Float, x2: Float, y2: Float, label: String?) = main.post { canvasView.arrow(x1, y1, x2, y2, label) }
    fun inkStroke(colorName: String, widthDp: Float, pts: FloatArray) = main.post { canvasView.ink(colorName, widthDp, pts) }
    fun clearMarks() = main.post { canvasView.clearMarks() }
    fun userText(text: String) = main.post { canvasView.bubble(text, user = true, holdMs = 3600) }
    fun agentText(text: String, holdMs: Long = 5500) = main.post { canvasView.bubble(text, user = false, holdMs = holdMs) }

    // ---- Full-Screen Skydive Canvas (Expressive Pointer, Boxes, Arrows, Vector Ink, Status Capsule) ----

    private data class ArrowMark(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val label: String?)
    private data class BoxMark(val rect: Rect, val label: String?)
    private data class InkMark(val path: Path, val color: Int, val widthPx: Float)
    private data class Sparkle(val x: Float, val y: Float, val dx: Float, val dy: Float, val color: Int, val bornAt: Long)

    private inner class CanvasView(context: Context) : View(context) {
        private var cx = -1f; private var cy = -1f
        private var cursorAlpha = 0f
        private var cursorScale = 1f
        private var cursorTilt = 0f
        private var lastMove = 0L
        private val cursorBitmap: Bitmap? = runCatching {
            BitmapFactory.decodeResource(context.resources, R.drawable.ic_cursor_glider)
        }.getOrNull()
        private val cursorW = dp(CURSOR_W_DP)
        private val cursorH = dp(CURSOR_W_DP * CURSOR_ASPECT)
        private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val cursorShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cursorW * 0.46f,
                cursorH * 0.56f,
                cursorW * 0.42f,
                intArrayOf(DivePalette.OVERLAY_SURFACE_FAINT, DivePalette.OVERLAY_SURFACE_FAINT_2, DivePalette.OVERLAY_SURFACE_NONE),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        private val cursorDest = RectF()
        private val sparklePath = Path()
        private val trail = ArrayList<Triple<Float, Float, Long>>()
        private val sparkles = ArrayList<Sparkle>()
        private val ripples = ArrayList<Triple<Float, Float, Long>>()
        private val marks = ArrayList<Triple<Float, Float, String?>>()
        private val boxes = ArrayList<BoxMark>()
        private val arrows = ArrayList<ArrowMark>()
        private val inks = ArrayList<InkMark>()
        private var bubbleText: String? = null
        private var bubbleUser = false
        private var bubbleUntil = 0L
        private var bubbleFrom = 0L
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = dp(15f); color = Color.WHITE }
        private val offset = IntArray(2)
        private val pillAt = IntArray(2)
        private var animator: ValueAnimator? = null
        private var pressAnim: ValueAnimator? = null
        private val fadeCursor = Runnable { invalidate() }

        private val pillDirty = Rect()
        /** The area the ripples, trail, sparkles and cursor cover in the current frame. */
        private val animDirty = Rect()
        /** The same area in the frame before, because an element can leave its own rect between frames. */
        private val animPrev = Rect()

        /** Repaints only the capsule's own rectangle instead of the whole transparent screen. */
        fun invalidatePill() {
            if (!shown) { postInvalidateOnAnimation(); return }
            getLocationOnScreen(offset)
            pill.getLocationOnScreen(pillAt)
            // The capsule is drawn from its RIGHT edge leftwards, so the rect has to be built the same way.
            val right = pillAt[0] - offset[0] + pill.width + dp(6f).toInt()
            val fresh = Rect(
                right - maxOf(pill.width, pill.drawnWidth().toInt()) - dp(12f).toInt(),
                pillAt[1] - offset[1] - dp(4f).toInt(),
                right,
                pillAt[1] - offset[1] + pill.height + dp(4f).toInt(),
            )
            val dirty = Rect(fresh)
            if (!pillDirty.isEmpty) dirty.union(pillDirty)
            pillDirty.set(fresh)
            invalidate(dirty.left, dirty.top, dirty.right, dirty.bottom)
        }

        fun reset() {
            animDirty.setEmpty(); animPrev.setEmpty()
            animator?.cancel(); pressAnim?.cancel(); removeCallbacks(fadeCursor)
            cx = -1f; cursorAlpha = 0f; cursorScale = 1f; cursorTilt = 0f
            trail.clear(); sparkles.clear(); ripples.clear(); marks.clear()
            boxes.clear(); arrows.clear(); inks.clear(); bubbleText = null
        }

        fun flyTo(x: Float, y: Float, press: Boolean) {
            animator?.cancel()
            removeCallbacks(fadeCursor)
            val hadPos = cx >= 0f
            if (!hadPos) { cx = x; cy = y }
            val sx = cx; val sy = cy
            val dx = x - sx; val dy = y - sy
            val dist = hypot(dx, dy)
            val peakTilt = if (dist > dp(14f)) ((dx / dist) * 10f - (dy / dist) * 4f).coerceIn(-12f, 12f) else 0f
            cursorAlpha = 1f
            lastMove = SystemClock.uptimeMillis()
            if (hadPos && dist > dp(10f)) {
                recordTrail(sx, sy, lastMove)
            }
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 140
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    val f = it.animatedFraction
                    cx = sx + dx * f
                    cy = sy + dy * f
                    cursorTilt = peakTilt * sin(f * Math.PI).toFloat()
                    if (hadPos && dist > dp(10f)) recordTrail(cx, cy, SystemClock.uptimeMillis())
                    invalidate()
                }
                start()
            }
            if (press) {
                pressAnim?.cancel()
                pressAnim = ValueAnimator.ofFloat(0.78f, 1.0f).apply {
                    duration = 200
                    interpolator = android.view.animation.OvershootInterpolator(2.3f)
                    addUpdateListener { cursorScale = it.animatedValue as Float; invalidate() }
                    start()
                }
                spawnSparkles(x, y, lastMove)
            }
            postDelayed(fadeCursor, CURSOR_IDLE_MS + 30L)
        }

        private fun recordTrail(x: Float, y: Float, now: Long) {
            val fx = if (width > 0 && x + cursorW > width - dp(4f)) -1f else 1f
            val nearBottom = height > 0 && y + cursorH > height - dp(4f)
            val tx = x + fx * cursorW * (if (nearBottom) 0.58f else 0.56f)
            val ty = y + cursorH * (if (nearBottom) -0.34f else 0.58f)
            val prev = trail.lastOrNull()
            if (prev == null || hypot(tx - prev.first, ty - prev.second) >= dp(5f)) {
                trail += Triple(tx, ty, now)
                while (trail.size > 12) trail.removeAt(0)
            }
        }

        private fun spawnSparkles(x: Float, y: Float, now: Long) {
            val spread = dp(20f)
            val colors = intArrayOf(DivePalette.OVERLAY_AMBER, DivePalette.SKY_BLUE, DivePalette.OVERLAY_ROSE, Color.WHITE)
            val angles = doubleArrayOf(-2.45, -1.35, -0.35, 2.35)
            for (i in angles.indices) {
                val r = spread * (0.85f + (i % 2) * 0.3f)
                sparkles += Sparkle(
                    x = x,
                    y = y,
                    dx = (cos(angles[i]) * r).toFloat(),
                    dy = (sin(angles[i]) * r).toFloat(),
                    color = colors[i],
                    bornAt = now,
                )
            }
            while (sparkles.size > 16) sparkles.removeAt(0)
        }

        private fun drawSparkle(canvas: Canvas, x: Float, y: Float, r: Float, color: Int, alpha: Int) {
            val inner = r * 0.32f
            sparklePath.reset()
            sparklePath.moveTo(x, y - r)
            sparklePath.lineTo(x + inner, y - inner)
            sparklePath.lineTo(x + r, y)
            sparklePath.lineTo(x + inner, y + inner)
            sparklePath.lineTo(x, y + r)
            sparklePath.lineTo(x - inner, y + inner)
            sparklePath.lineTo(x - r, y)
            sparklePath.lineTo(x - inner, y - inner)
            sparklePath.close()
            stroke.color = Color.argb((alpha * 0.7f).toInt(), 15, 23, 42)
            stroke.strokeWidth = dp(1.8f)
            canvas.drawPath(sparklePath, stroke)
            fill.color = Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
            canvas.drawPath(sparklePath, fill)
        }

        fun ripple(x: Float, y: Float) { ripples += Triple(x, y, SystemClock.uptimeMillis()); invalidate() }
        fun mark(x: Float, y: Float, label: String?) { marks += Triple(x, y, label); invalidate() }
        fun box(rect: Rect, label: String?) { boxes += BoxMark(Rect(rect), label); invalidate() }
        fun arrow(x1: Float, y1: Float, x2: Float, y2: Float, label: String?) { arrows += ArrowMark(x1, y1, x2, y2, label); invalidate() }

        fun ink(colorName: String, widthDp: Float, pts: FloatArray) {
            val path = Path().apply {
                moveTo(pts[0], pts[1])
                var i = 2
                while (i + 1 < pts.size) { lineTo(pts[i], pts[i + 1]); i += 2 }
            }
            inks += InkMark(path, parseInkColor(colorName), dp(widthDp))
            invalidate()
        }

        fun clearMarks() { marks.clear(); boxes.clear(); arrows.clear(); inks.clear(); invalidate() }

        fun bubble(s: String, user: Boolean, holdMs: Long) {
            bubbleText = s; bubbleUser = user
            bubbleFrom = SystemClock.uptimeMillis(); bubbleUntil = bubbleFrom + holdMs
            invalidate()
        }

        private fun parseInkColor(name: String): Int = when (name.lowercase()) {
            "red" -> DivePalette.OVERLAY_RED_BRIGHT
            "orange" -> DivePalette.OVERLAY_ORANGE
            "yellow", "gold" -> DivePalette.OVERLAY_YELLOW
            "green" -> DivePalette.OVERLAY_IOS_GREEN
            "cyan", "sky" -> DivePalette.OVERLAY_CYAN_BRIGHT
            "purple", "violet" -> DivePalette.OVERLAY_MAGENTA
            "pink" -> DivePalette.OVERLAY_ROSE_DEEP
            "white" -> Color.WHITE
            "black", "ink" -> DivePalette.OVERLAY_INK_DEEP
            else -> DivePalette.OVERLAY_BLUE_STRONG
        }

        override fun onDraw(canvas: Canvas) {
            getLocationOnScreen(offset)
            canvas.translate(-offset[0].toFloat(), -offset[1].toFloat())
            val now = SystemClock.uptimeMillis()
            var again = false
            // Only the area the ripples, the trail, the sparkles and the cursor cover is repainted:
            // a full-screen invalidate 60 times a second is what made the overlay cost frames.
            animDirty.setEmpty()

            // 1. Vector Ink Strokes with Contrast Rim (SkydiveInk style — legible on both light & dark apps!)
            for (ink in inks) {
                stroke.color = if (Color.luminance(ink.color) > 0.55f) DivePalette.OVERLAY_SHADOW_3 else DivePalette.OVERLAY_WHITE_SOFT
                stroke.strokeWidth = ink.widthPx + dp(2f)
                canvas.drawPath(ink.path, stroke)
                stroke.color = ink.color
                stroke.strokeWidth = ink.widthPx
                canvas.drawPath(ink.path, stroke)
            }

            // 2. Highlight Boxes
            for (b in boxes) {
                val rf = RectF(b.rect)
                fill.color = DivePalette.OVERLAY_ACCENT_FAINT; canvas.drawRoundRect(rf, dp(12f), dp(12f), fill)
                stroke.color = DivePalette.OVERLAY_ACCENT; stroke.strokeWidth = dp(3f)
                canvas.drawRoundRect(rf, dp(12f), dp(12f), stroke)
                b.label?.takeIf { it.isNotBlank() }?.let { pillLabel(canvas, it, rf.centerX(), rf.top - dp(16f)) }
            }

            // 3. Directional Arrows
            for (a in arrows) {
                val angle = atan2((a.y2 - a.y1).toDouble(), (a.x2 - a.x1).toDouble())
                val head = dp(16f)
                val p = Path().apply {
                    moveTo(a.x1, a.y1); lineTo(a.x2, a.y2)
                    moveTo(a.x2, a.y2)
                    lineTo((a.x2 - head * cos(angle - 0.5)).toFloat(), (a.y2 - head * sin(angle - 0.5)).toFloat())
                    moveTo(a.x2, a.y2)
                    lineTo((a.x2 - head * cos(angle + 0.5)).toFloat(), (a.y2 - head * sin(angle + 0.5)).toFloat())
                }
                stroke.color = DivePalette.OVERLAY_SHADOW_1; stroke.strokeWidth = dp(6f); canvas.drawPath(p, stroke)
                stroke.color = DivePalette.OVERLAY_GOLD; stroke.strokeWidth = dp(3.5f); canvas.drawPath(p, stroke)
                a.label?.takeIf { it.isNotBlank() }?.let { pillLabel(canvas, it, (a.x1 + a.x2) / 2f, (a.y1 + a.y2) / 2f - dp(18f)) }
            }

            // 4. Target Rings
            for (m in marks) {
                stroke.color = DivePalette.OVERLAY_SHADOW_2; stroke.strokeWidth = dp(6f)
                canvas.drawCircle(m.first, m.second, dp(34f), stroke)
                stroke.color = DivePalette.OVERLAY_GOLD; stroke.strokeWidth = dp(3.5f)
                canvas.drawCircle(m.first, m.second, dp(34f), stroke)
                m.third?.takeIf { it.isNotBlank() }?.let { pillLabel(canvas, it, m.first, m.second + dp(52f)) }
            }

            // 5. Dual-Ring Tap Ripples (SkydivePointer style)
            ripples.removeAll { now - it.third > 360 }
            for (r in ripples) {
                val t = (now - r.third) / 360f
                val rad = dp(10f) + dp(32f) * t
                val alpha = (220 * (1f - t)).toInt()
                stroke.color = Color.argb(alpha, 15, 23, 42); stroke.strokeWidth = dp(5f)
                canvas.drawCircle(r.first, r.second, rad, stroke)
                stroke.color = Color.argb(alpha, 255, 255, 255); stroke.strokeWidth = dp(2.8f)
                canvas.drawCircle(r.first, r.second, rad, stroke)
                val pad = dp(8f)
                animDirty.union(
                    (r.first - rad - pad).toInt(), (r.second - rad - pad).toInt(),
                    (r.first + rad + pad).toInt(), (r.second + rad + pad).toInt()
                )
                again = true
            }

            // 6. Cute PhoneDive Sunny Sky Glider Cursor + Soft Contrail Ribbon + Tap Sparkles
            trail.removeAll { now - it.third > 240 }
            if (trail.size >= 2) {
                for (i in 1 until trail.size) {
                    val p0 = trail[i - 1]
                    val p1 = trail[i]
                    val age = ((now - p1.third) / 240f).coerceIn(0f, 1f)
                    val progress = i / trail.size.toFloat()
                    val a = ((1f - age) * progress * 155f).toInt()
                    if (a > 4) {
                        val w = dp(1.5f + 3.5f * progress * (1f - age))
                        stroke.color = Color.argb(a, 56, 189, 248)
                        stroke.strokeWidth = w + dp(2f)
                        canvas.drawLine(p0.first, p0.second, p1.first, p1.second, stroke)
                        stroke.color = Color.argb((a * 1.15f).toInt().coerceAtMost(215), 255, 255, 255)
                        stroke.strokeWidth = w
                        canvas.drawLine(p0.first, p0.second, p1.first, p1.second, stroke)
                    }
                    val pad = dp(8f)
                    animDirty.union(
                        (minOf(p0.first, p1.first) - pad).toInt(), (minOf(p0.second, p1.second) - pad).toInt(),
                        (maxOf(p0.first, p1.first) + pad).toInt(), (maxOf(p0.second, p1.second) + pad).toInt()
                    )
                }
                again = true
            }

            sparkles.removeAll { now - it.bornAt > 340 }
            for (s in sparkles) {
                val t = ((now - s.bornAt) / 340f).coerceIn(0f, 1f)
                val easeOut = 1f - (1f - t) * (1f - t)
                val sx = s.x + s.dx * easeOut
                val sy = s.y + s.dy * easeOut
                val r = dp(5.5f) * sin(t * Math.PI).toFloat().coerceAtLeast(0f)
                val alpha = ((1f - t) * 240f).toInt()
                if (r > 0.5f && alpha > 6) {
                    drawSparkle(canvas, sx, sy, r, s.color, alpha)
                    val pad = dp(10f)
                    animDirty.union(
                        (sx - r - pad).toInt(), (sy - r - pad).toInt(),
                        (sx + r + pad).toInt(), (sy + r + pad).toInt()
                    )
                }
                again = true
            }

            if (cx >= 0) {
                val cpad = dp(24f)
                animDirty.union(
                    (cx - cursorW - cpad).toInt(), (cy - cursorH - cpad).toInt(),
                    (cx + cursorW + cpad).toInt(), (cy + cursorH + cpad).toInt()
                )
                if (now - lastMove > CURSOR_IDLE_MS) cursorAlpha = (cursorAlpha - 0.05f).coerceAtLeast(0f)
                val flipX = if (cx + cursorW > width - dp(4f)) -1f else 1f
                val bottomDive = if (cy + cursorH > height - dp(4f)) -75f else 0f
                val a = (255 * cursorAlpha).toInt()
                val bmp = cursorBitmap
                canvas.save()
                canvas.translate(cx, cy)
                if (bmp != null) {
                    canvas.scale(flipX * cursorScale, cursorScale)
                    canvas.rotate(bottomDive + cursorTilt * flipX)
                    cursorShadowPaint.alpha = a
                    canvas.drawCircle(cursorW * 0.46f, cursorH * 0.56f, cursorW * 0.42f, cursorShadowPaint)
                    cursorDest.set(
                        -cursorW * CURSOR_TIP_X,
                        -cursorH * CURSOR_TIP_Y,
                        cursorW * (1f - CURSOR_TIP_X),
                        cursorH * (1f - CURSOR_TIP_Y),
                    )
                    cursorPaint.alpha = a
                    canvas.drawBitmap(bmp, null, cursorDest, cursorPaint)
                } else {
                    val flipY = if (cy + dp(36f) > height) -1f else 1f
                    canvas.scale(flipX * cursorScale, flipY * cursorScale)
                    val ptr = Path().apply {
                        moveTo(0f, 0f)
                        lineTo(0f, dp(24f))
                        lineTo(dp(6.5f), dp(18.5f))
                        lineTo(dp(11.5f), dp(27f))
                        lineTo(dp(15.5f), dp(25f))
                        lineTo(dp(10.5f), dp(16.5f))
                        lineTo(dp(18.5f), dp(16.5f))
                        close()
                    }
                    stroke.color = Color.argb(a, 15, 23, 42); stroke.strokeWidth = dp(3.5f)
                    canvas.drawPath(ptr, stroke)
                    fill.color = Color.argb(a, 59, 130, 246)
                    canvas.drawPath(ptr, fill)
                    stroke.color = Color.argb(a, 255, 255, 255); stroke.strokeWidth = dp(1.6f)
                    canvas.drawPath(ptr, stroke)
                }
                canvas.restore()
                if (now - lastMove > CURSOR_IDLE_MS && cursorAlpha > 0f) again = true
            }

            // 7. Live Transcript / Status Bubble
            val b = bubbleText
            if (b != null && now < bubbleUntil) {
                val maxW = (width * 0.86f).toInt()
                text.color = if (bubbleUser) DivePalette.OVERLAY_TEXT else Color.WHITE
                val layout = StaticLayout.Builder.obtain(b, 0, b.length, text, maxW)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL).setMaxLines(4)
                    .setEllipsize(TextUtils.TruncateAt.END).build()
                var lw = 0f
                for (i in 0 until layout.lineCount) lw = maxOf(lw, layout.getLineWidth(i))
                val pad = dp(14f)
                val left = (width - lw) / 2f - pad + offset[0]
                // Under the capsule when it is on screen, where the eye already is; 64dp is only the
                // fallback for a frame before the pill has been placed.
                val bubbleH = layout.height + pad * 2
                val below = if (shown && pill.width > 0) {
                    pill.getLocationOnScreen(pillAt)
                    pillAt[1] + pill.height + dp(10f)
                } else dp(64f)
                // He can drag the capsule anywhere, including to the bottom edge; a bubble that only
                // ever went below it was drawn past the last pixel of the screen.
                val top = (if (below + bubbleH > height) {
                    (below - bubbleH - dp(20f)).coerceAtLeast(dp(8f))
                } else below).coerceAtMost((height - bubbleH - dp(8f)).coerceAtLeast(dp(8f)))
                // A quarter of a second in, rather than a card that blinks on. fill and text are the
                // canvas' shared paints: every use below sets color (which resets alpha) before drawing,
                // so the alpha set here reaches this bubble and nothing after it.
                val fade = ((now - bubbleFrom) / 150f).coerceIn(0f, 1f)
                fill.color = if (bubbleUser) DivePalette.OVERLAY_FIELD_SOFT else DivePalette.OVERLAY_SURFACE_SOFT
                fill.alpha = (255 * fade).toInt()
                text.alpha = (255 * fade).toInt()
                canvas.drawRoundRect(RectF(left, top, left + lw + pad * 2, top + layout.height + pad * 2), dp(20f), dp(20f), fill)
                canvas.save()
                canvas.translate(left + pad - (maxW - lw).let { if (layout.getParagraphDirection(0) == Layout.DIR_RIGHT_TO_LEFT) it else 0f }, top + pad)
                layout.draw(canvas)
                canvas.restore()
                postInvalidateDelayed(if (fade < 1f) 16 else (bubbleUntil - now))
            }

            // 8. Smooth Status Capsule Pill (drawn in fixed full-screen layer -> zero resize jump!)
            if (shown && pill.width > 0) {
                pill.getLocationOnScreen(pillAt)
                pill.drawInto(canvas, (pillAt[0] + pill.width).toFloat(), pillAt[1].toFloat())
            }
            if (again) {
                // The previous frame's rect is repainted as well: the cursor can fly about 87px in one
                // frame, and the new segment is entirely outside the rect computed after the last draw.
                val dirty = Rect(animDirty)
                if (!animPrev.isEmpty) dirty.union(animPrev)
                animPrev.set(animDirty)
                if (dirty.isEmpty) {
                    postInvalidateOnAnimation()
                } else {
                    invalidate(dirty)
                    // The capsule is drawn on the same canvas and its width, colour and alpha move
                    // while it animates, so its own rect has to be repainted too.
                    if (shown && pill.width > 0 && pill.animating()) canvasView.invalidatePill()
                }
            }
        }

        private fun pillLabel(canvas: Canvas, s: String, x: Float, y: Float) {
            val w = text.measureText(s)
            val pad = dp(9f)
            val clampedX = x.coerceIn(w / 2 + pad + dp(8f), width - w / 2 - pad - dp(8f))
            val clampedY = y.coerceIn(dp(60f), height - dp(40f))
            fill.color = DivePalette.OVERLAY_SURFACE_SOFT
            canvas.drawRoundRect(RectF(clampedX - w / 2 - pad, clampedY - dp(14f), clampedX + w / 2 + pad, clampedY + dp(10f)), dp(12f), dp(12f), fill)
            text.color = Color.WHITE
            canvas.drawText(s, clampedX - w / 2, clampedY + dp(4f), text)
        }
    }

    // ---- Capsule Pill Controller (Tap = Talk/Stop, Swipe Left = Command & Mic-Mode Bar, Drag Y = Move, Long = End) ----

    private inner class PillView(context: Context) : View(context) {
        var state = AgentState.IDLE
            private set
        private var detail: String? = null
        var target = 0f
        private var level = 0f
        private var from = AgentState.IDLE
        private var fromText = ""
        private var fromW = 0f
        private var toW = 0f
        private var t0 = 0L
        private var tState = 0L
        private var fromColor = AgentState.IDLE.color
        private val evaluator = ArgbEvaluator()
        private val ease = DecelerateInterpolator(1.6f)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(2.4f); strokeCap = Paint.Cap.ROUND }
        private val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = dp(11f); isFakeBoldText = true; textAlign = Paint.Align.RIGHT }
        /** The long press that ends a session: its ring shows how much of it is left. */
        private val pressArc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private var downX = 0f; private var downY = 0f; private var startX = 0; private var startY = 0; private var downAt = 0L
        private var dragged = false; private var swipedLeft = false
        private val longPress = Runnable { if (!dragged && !swipedLeft) svc.endSession("pill long press") }
        /** Repaints the capsule while it is held: the press ring has to move on its own. */
        private val pressFrame = object : Runnable {
            override fun run() {
                if (downAt <= 0L) return
                canvasView.invalidatePill()
                postOnAnimation(this)
            }
        }

        var compact = false
        /** Height of the docked capsule in px, set once by dockPill; PILL_H is only the default. */
        var dockedHeight = 0f
        private val capsuleH get() = if (dockedHeight > 0f) dockedHeight else dp(PILL_H)

        private fun textOf(st: AgentState, d: String?): String {
            if (compact || st.labelRes == 0) return ""
            val base = Strings.of(svc, svc.prefs).getString(st.labelRes)
            if (base.isEmpty()) return ""
            val clean = plain(d)
            return if (clean != null) "$base · $clean" else base
        }

        /**
         * The label for the state being drawn, kept between frames: building it costs a new
         * Configuration context and a new string, and this used to happen 60 times a second.
         */
        private var cachedState: AgentState? = null
        private var cachedDetail: String? = null
        private var cachedText: String = ""
        private fun currentText(): String {
            if (cachedState != state || cachedDetail != detail) {
                cachedState = state
                cachedDetail = detail
                cachedText = textOf(state, detail)
            }
            return cachedText
        }
        private fun widthOf(text: String) = if (text.isEmpty()) capsuleH else capsuleH + dp(8f) + label.measureText(text) + dp(16f)

        fun show(st: AgentState, d: String?) {
            val newText = textOf(st, d)
            if (st == state && newText == textOf(state, detail)) return
            val now = SystemClock.uptimeMillis()
            if (st != state) {
                fromColor = evaluator.evaluate(ease.getInterpolation(progress(tState)), fromColor, state.color) as Int
                from = state
                tState = now
            }
            fromW = if (toW == 0f) widthOf(newText) else fromW + (toW - fromW) * ease.getInterpolation(progress(t0))
            fromText = textOf(state, detail)
            state = st; detail = if (st == AgentState.ACTING || st == AgentState.RECORDING) plain(d) else null
            toW = widthOf(newText)
            t0 = now
            onWidthNeeded?.invoke(capsuleWidth())
            canvasView.invalidatePill()
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            canvasView.invalidatePill()
        }

        /** True while the width, the colour or the alpha is still moving. */
        fun animating(): Boolean = progress() < 1f || progress(tState) < 1f

        /** How wide the capsule is actually drawn (the text can be wider than its window). */
        fun drawnWidth(): Float = maxOf(fromW, toW, width.toFloat())

        /** Measures the label before the first frame, so its window can be sized to the capsule. */
        fun ensureTextWidth() {
            if (toW == 0f) { toW = widthOf(currentText()); fromW = toW }
        }

        /**
         * The width the capsule is drawn at. Not drawnWidth(): that one folds in the window's own width,
         * so a window sized from it could only ever grow, and one long label left a status-bar-wide
         * window behind - a touch area that swallowed every tap along the top of the screen. This one
         * follows the animation and shrinks once it has run.
         */
        fun capsuleWidth(): Float = maxOf(fromW, toW, capsuleH)

        /** Called with the width the capsule needs whenever its label changes; the window follows. */
        var onWidthNeeded: ((Float) -> Unit)? = null

        private fun progress(start: Long = t0) = if (start == 0L) 1f else ((SystemClock.uptimeMillis() - start) / ANIM_MS.toFloat()).coerceIn(0f, 1f)

        fun drawInto(canvas: Canvas, right: Float, top: Float) {
            if (toW == 0f) { toW = widthOf(currentText()); fromW = toW }
            val raw = progress()
            // Once the shrink has run, fromW is the width being drawn: leaving it at the old, wider value
            // kept the window wide for good.
            if (raw >= 1f && fromW != toW) { fromW = toW; onWidthNeeded?.invoke(capsuleWidth()) }
            val e = ease.getInterpolation(raw)
            val es = ease.getInterpolation(progress(tState))
            val h = capsuleH; val w = right
            canvas.save()
            canvas.translate(0f, top)
            val capW = fromW + (toW - fromW) * e
            val left = w - capW
            val color = evaluator.evaluate(es, fromColor, state.color) as Int
            level += (target - level) * 0.25f

            paint.color = DivePalette.OVERLAY_SURFACE_SOFT_3
            canvas.drawRoundRect(RectF(left, 0f, w, h), h / 2, h / 2, paint)
            ring.color = color; ring.alpha = 120
            canvas.drawRoundRect(RectF(left + dp(1f), dp(1f), w - dp(1f), h - dp(1f)), h / 2, h / 2, ring)
            ring.alpha = 255

            val cx = w - h / 2; val cy = h / 2
            paint.color = color
            canvas.drawCircle(cx, cy, h / 2 - dp(5f), paint)
            // A press that will end the session shows how far along it is, so it is not a surprise.
            if (downAt > 0L && !dragged && !swipedLeft) {
                val held = ((SystemClock.uptimeMillis() - downAt) / LONG_PRESS_MS.toFloat()).coerceIn(0f, 1f)
                if (held > 0.04f) {
                    pressArc.color = DivePalette.ON_ACCENT
                    pressArc.strokeWidth = dp(2.4f)
                    canvas.drawArc(
                        RectF(cx - h / 2 + dp(2f), cy - h / 2 + dp(2f), cx + h / 2 - dp(2f), cy + h / 2 - dp(2f)),
                        -90f, 360f * held, false, pressArc,
                    )
                }
                // The capsule is drawn on canvasView, not on this view: a frame has to be asked for
                // while it is held, or the ring never moves.
                canvasView.invalidatePill()
            }
            if (es < 1f && from != state) drawIcon(canvas, from, cx, cy, ((1f - es) * 255).toInt())
            drawIcon(canvas, state, cx, cy, if (from == state) 255 else (es * 255).toInt())

            if (capW > h + dp(4f)) {
                val tx = w - h - dp(2f)
                val fm = label.fontMetrics
                val ty = cy - (fm.ascent + fm.descent) / 2
                canvas.save()
                canvas.clipRect(left + dp(12f), 0f, tx + dp(1f), h)
                if (raw < 0.5f && fromText.isNotEmpty()) {
                    label.alpha = ((1f - raw * 2f) * 255).toInt()
                    canvas.drawText(fromText, tx, ty, label)
                }
                val cur = currentText()
                if (cur.isNotEmpty()) {
                    label.alpha = (((raw - 0.35f) / 0.65f).coerceIn(0f, 1f) * 255).toInt()
                    canvas.drawText(cur, tx, ty, label)
                }
                label.alpha = 255
                canvas.restore()
            }

            canvas.restore()
            // downAt: the ring that shows the long press has to be redrawn while it is being held, and
            // the capsule is usually IDLE for the whole 1500ms - so nothing else asked for a frame.
            if (raw < 1f || progress(tState) < 1f || downAt > 0L ||
                (state != AgentState.IDLE && state != AgentState.DONE)
            ) canvasView.invalidatePill()
        }

        private fun drawIcon(canvas: Canvas, st: AgentState, cx: Float, cy: Float, alpha: Int) {
            if (alpha <= 0) return
            paint.color = Color.WHITE; paint.alpha = alpha
            ring.color = Color.WHITE; ring.alpha = alpha
            when (st) {
                AgentState.WAKE -> {
                    // Subtle breathing indigo mic icon — signals "Hey Jarvis" is armed offline.
                    val pulse = 0.65f + 0.35f * sin(SystemClock.uptimeMillis() / 550.0).toFloat()
                    paint.alpha = (alpha * pulse).toInt()
                    canvas.drawRoundRect(RectF(cx - dp(3.6f), cy - dp(8f), cx + dp(3.6f), cy + dp(2f)), dp(3.6f), dp(3.6f), paint)
                    ring.alpha = (alpha * pulse).toInt()
                    canvas.drawArc(RectF(cx - dp(6.8f), cy - dp(3.5f), cx + dp(6.8f), cy + dp(5.5f)), 10f, 160f, false, ring)
                    canvas.drawLine(cx, cy + dp(5.5f), cx, cy + dp(9f), ring)
                }
                AgentState.LISTENING, AgentState.FOLLOW_UP, AgentState.HEARING -> {
                    val bw = dp(3.4f); val gap = dp(3.4f)
                    val live = if (st == AgentState.HEARING) level else level * 0.35f
                    val t = SystemClock.uptimeMillis() / 220.0
                    for (i in -1..1) {
                        val idle = if (st != AgentState.HEARING) dp(1.5f) * (1f + sin(t + i).toFloat()) else 0f
                        val hgt = dp(7f) + idle + dp(14f) * live * (if (i == 0) 1f else 0.65f)
                        val x = cx + i * (bw + gap)
                        canvas.drawRoundRect(RectF(x - bw / 2, cy - hgt / 2, x + bw / 2, cy + hgt / 2), bw, bw, paint)
                    }
                }
                AgentState.IDLE -> {
                    canvas.drawRoundRect(RectF(cx - dp(3.8f), cy - dp(8.5f), cx + dp(3.8f), cy + dp(2.5f)), dp(3.8f), dp(3.8f), paint)
                    canvas.drawLine(cx - dp(8.5f), cy - dp(8.5f), cx + dp(8.5f), cy + dp(8.5f), ring)
                }
                AgentState.FINISHING -> {
                    val step = (SystemClock.uptimeMillis() / 240) % 3
                    for (i in -1..1) {
                        paint.alpha = if (i + 1 == step.toInt()) alpha else alpha / 3
                        canvas.drawCircle(cx + i * dp(6.8f), cy, dp(2.5f), paint)
                    }
                    paint.alpha = alpha
                }
                AgentState.DONE -> {
                    val p = Path().apply { moveTo(cx - dp(6.5f), cy); lineTo(cx - dp(1.8f), cy + dp(4.8f)); lineTo(cx + dp(7.5f), cy - dp(5.8f)) }
                    canvas.drawPath(p, ring)
                }
                AgentState.THINKING -> {
                    val a = (SystemClock.uptimeMillis() % 1500) / 1500f * 360f
                    canvas.drawArc(RectF(cx - dp(8.5f), cy - dp(8.5f), cx + dp(8.5f), cy + dp(8.5f)), a, 260f, false, ring)
                }
                AgentState.WAITING -> {
                    // Live reacting mic waves inside red confirm orb so the user clearly sees hands-free voice is open!
                    val bw = dp(3.2f); val gap = dp(3.2f)
                    val t = SystemClock.uptimeMillis() / 220.0
                    for (i in -1..1) {
                        val idle = dp(1.5f) * (1f + sin(t + i).toFloat())
                        val hgt = dp(6.5f) + idle + dp(13f) * level * (if (i == 0) 1f else 0.65f)
                        val x = cx + i * (bw + gap)
                        canvas.drawRoundRect(RectF(x - bw / 2, cy - hgt / 2, x + bw / 2, cy + hgt / 2), bw, bw, paint)
                    }
                }
                AgentState.ACTING -> {
                    val sz = dp(6.2f) + dp(1.1f) * sin(SystemClock.uptimeMillis() / 180.0).toFloat()
                    canvas.drawRoundRect(RectF(cx - sz, cy - sz, cx + sz, cy + sz), dp(2.4f), dp(2.4f), paint)
                }
                AgentState.RECORDING -> {
                    val r = dp(6.5f) + dp(1.5f) * sin(SystemClock.uptimeMillis() / 200.0).toFloat()
                    canvas.drawCircle(cx, cy, r, paint)
                }
            }
            paint.alpha = 255; ring.alpha = 255
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_OUTSIDE -> { svc.agent.userTouched(); return false }
                MotionEvent.ACTION_DOWN -> {
                    if (SystemClock.uptimeMillis() < svc.ownTouchUntil) return false
                    downAt = SystemClock.uptimeMillis()
                    downX = e.rawX; downY = e.rawY
                    startX = pillParams?.x ?: 0
                    startY = pillParams?.y ?: 0
                    downAt = SystemClock.uptimeMillis()
                    dragged = false; swipedLeft = false
                    postDelayed(longPress, LONG_PRESS_MS)
                    removeCallbacks(pressFrame)
                    postOnAnimation(pressFrame)
                }
                MotionEvent.ACTION_MOVE -> {
                    val left = downX - e.rawX          // swipe-left opens the command bar
                    val moveX = e.rawX - downX
                    val moveY = e.rawY - downY
                    if (!dragged && !swipedLeft && left > dp(34f) && left > abs(moveY) * 1.4f) {
                        swipedLeft = true
                        removeCallbacks(longPress)
                    } else if (!swipedLeft && !dragged && (abs(moveX) > dp(12f) || abs(moveY) > dp(12f))) {
                        // A real drag, in any direction. A wobble of up to 12dp on a tap stays a tap.
                        dragged = true
                        draggedByUser = true
                        removeCallbacks(longPress)
                    }
                    if (dragged) {
                        pillParams?.let {
                            val (sw, sh) = svc.screen.size()
                            it.x = (startX + moveX).toInt().coerceIn(0, (sw - it.width).coerceAtLeast(0))
                            it.y = (startY + moveY).toInt().coerceIn(0, (sh - it.height).coerceAtLeast(0))
                            wm.updateViewLayout(this, it)
                            canvasView.invalidatePill()
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    removeCallbacks(longPress)
                    removeCallbacks(pressFrame)
                    downAt = 0L
                    if (dragged) {
                        // He chose this place: keep it, even after a restart. A nudge under 20dp is
                        // not a choice, so the pill goes back where it was instead of sitting
                        // somewhere that is not saved.
                        val moved = abs(e.rawX - downX) + abs(e.rawY - downY)
                        if (moved > dp(20f)) {
                            pillParams?.let {
                                svc.prefs.pillX = it.x; svc.prefs.pillY = it.y; svc.prefs.pillMoved = true
                            }
                        } else {
                            pillParams?.let {
                                it.x = startX; it.y = startY
                                wm.updateViewLayout(this, it)
                                canvasView.invalidatePill()
                            }
                        }
                    }
                    when {
                        swipedLeft -> toggleCommandBar()
                        !dragged && SystemClock.uptimeMillis() - downAt < 950 -> svc.agent.pillTapped()
                    }
                }
                MotionEvent.ACTION_CANCEL -> { removeCallbacks(longPress); removeCallbacks(pressFrame); downAt = 0L }
            }
            return true
        }
    }

    private companion object {
        const val PILL_H = 48f
        /** How long the capsule must be held to end the session; the ring shows the wait. */
        const val LONG_PRESS_MS = 1500L
        const val ANIM_MS = 240L
        const val MIN_DWELL_MS = 280L
        const val CURSOR_W_DP = 40f
        const val CURSOR_ASPECT = 228f / 256f
        const val CURSOR_TIP_X = 0.0436f
        const val CURSOR_TIP_Y = 0.0489f
        const val CURSOR_IDLE_MS = 4500L
    }
}
