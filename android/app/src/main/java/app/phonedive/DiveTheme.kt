package app.phonedive

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Build
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowInsetsController
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * PhoneDive Sky & Origami design system for Android.
 * Applies Mobile Dive's dreamy sky gradient canvas, floating 6-lobe glass cloud,
 * frosted cloud-white cards, and capsule buttons — recolored from PhoneDive's own App Icon
 * (sky blue #218DFA -> cyan #4CC2F9, sunlit golden glow #FFE4AD, origami amber-coral #F5AD3D -> #F0654A).
 */
object DivePalette {
    // Typography & surfaces: the dark glass palette the user approved in the mockups.
    const val INK = 0xFFEAF2FF.toInt()
    const val DETAIL = 0xFF93A8C6.toInt()
    const val MUTED = 0xFF7E96B6.toInt()
    const val HAIRLINE = 0x33FFFFFF

    // Night sky canvas
    const val SKY_TOP = 0xFF0B1220.toInt()
    const val SKY_MID = 0xFF101B33.toInt()
    const val SKY_CALM_TOP = 0xFF0D1424.toInt()
    const val SKY_SHEET = 0xFF0A1428.toInt()
    const val CARD_FILL = 0xF216233B.toInt()
    const val FIELD_FILL = 0xF00F1A2E.toInt()

    // Brand accents (cyan pair from the mockups)
    const val SKY_BLUE = 0xFF38BDF8.toInt()
    /** Fill for primary buttons and selected segments: deep enough for white text to sit on it. */
    const val SKY_START = 0xFF0B7BB8.toInt()
    const val SKY_DEEP = 0xFF0A5A86.toInt()
    const val SKY_CYAN = 0xFF22D3EE.toInt()
    const val SUN_GOLD = 0xFFF5AD3D.toInt()
    const val SUN_GLOW = 0xFFFFE4AD.toInt()
    const val CORAL = 0xFFF0654A.toInt()
    const val CORAL_DEEP = 0xFFD93F41.toInt()
    /** The single danger fill (stop, destructive): deep enough for white text, calm on the dark canvas. */
    const val DANGER_START = 0xFF9F2B2E.toInt()
    const val DANGER_END = 0xFF7A1E22.toInt()
    const val SEA = 0xFF34D399.toInt()
    const val SEA_LIGHT = 0xFF34D399.toInt()
    /** Text and icons on the accent fill. */
    const val ON_ACCENT = 0xFFFFFFFF.toInt()
    /** Section headers in Settings: brighter than the muted body text so they read as headers. */
    const val SECTION_LABEL = 0xFFAFC3DC.toInt()

    // ---- Overlay (accessibility window) colours ----
    // One source for the colours the overlay draws with. Every value below is the literal it replaced:
    // these are the same pixels as before, collected so a change is made in one place.
    const val OVERLAY_TEXT_DIM = 0xFF94A3B8.toInt()
    /** The overlay's blue. The app's own accent is SKY_BLUE; see the commit that aligns them. */
    const val OVERLAY_ACCENT = 0xFF3B82F6.toInt()
    const val OVERLAY_ACCENT_EDGE = 0x553B82F6
    const val OVERLAY_ACCENT_EDGE_2 = 0x663B82F6
    const val OVERLAY_ACCENT_FAINT = 0x223B82F6
    const val OVERLAY_FIELD = 0xFF1E293B.toInt()
    const val OVERLAY_FIELD_SOFT = 0xE61E293B.toInt()
    const val OVERLAY_GREEN = 0xFF10B981.toInt()
    /** Fully opaque: at 96% a bright wallpaper and big white icons ghosted through the card. */
    const val OVERLAY_SURFACE = 0xFF111827.toInt()
    const val OVERLAY_SURFACE_SOFT = 0xF00F172A.toInt()
    const val OVERLAY_SURFACE_SOFT_2 = 0xF50F172A.toInt()
    const val OVERLAY_SURFACE_SOFT_3 = 0xED0F172A.toInt()
    const val OVERLAY_SURFACE_FAINT = 0x3D0F172A
    const val OVERLAY_SURFACE_FAINT_2 = 0x1A0F172A
    const val OVERLAY_SURFACE_NONE = 0x000F172A
    const val OVERLAY_GOLD = 0xFFFFC83D.toInt()
    const val OVERLAY_AMBER = 0xFFFBBF24.toInt()
    const val OVERLAY_WARN = 0xFFF59E0B.toInt()
    const val OVERLAY_WARN_SOFT = 0xCCF59E0B.toInt()
    const val OVERLAY_RED = 0xFFEF4444.toInt()
    const val OVERLAY_RED_SOFT = 0xAAEF4444.toInt()
    const val OVERLAY_RED_DEEP = 0xFFDC2626.toInt()
    const val OVERLAY_RED_BRIGHT = 0xFFFF383C.toInt()
    const val OVERLAY_CYAN = 0xFF0EA5E9.toInt()
    const val OVERLAY_CYAN_BRIGHT = 0xFF00C0E8.toInt()
    const val OVERLAY_YELLOW = 0xFFFFCC00.toInt()
    const val OVERLAY_ORANGE = 0xFFFF8D28.toInt()
    const val OVERLAY_ROSE = 0xFFFB7185.toInt()
    const val OVERLAY_ROSE_DEEP = 0xFFFF2D55.toInt()
    const val OVERLAY_TEXT = 0xFFE2E8F0.toInt()
    const val OVERLAY_TEXT_SOFT = 0xFFCBD5E1.toInt()
    const val OVERLAY_MAGENTA = 0xFFCB30E0.toInt()
    const val OVERLAY_INDIGO = 0xFF6366F1.toInt()
    const val OVERLAY_SLATE = 0xFF475569.toInt()
    const val OVERLAY_IOS_GREEN = 0xFF34C759.toInt()
    const val OVERLAY_INK_DEEP = 0xFF161522.toInt()
    const val OVERLAY_TEAL = 0xFF06B6D4.toInt()
    const val OVERLAY_BLUE_STRONG = 0xFF0088FF.toInt()
    const val OVERLAY_WHITE_SOFT = 0xCAFFFFFF.toInt()
    const val OVERLAY_WHITE_EDGE = 0x44FFFFFF
    const val OVERLAY_WHITE_FAINT = 0x1FFFFFFF
    const val OVERLAY_SHADOW_1 = 0xBB000000.toInt()
    const val OVERLAY_SHADOW_2 = 0xAA000000.toInt()
    const val OVERLAY_SHADOW_3 = 0x99000000.toInt()

}

/** Configures transparent sunlit edge-to-edge bars with dark status/navigation glyphs. */
fun applyLightEdgeToEdge(activity: Activity) {
    val w = activity.window ?: return
    // Ensure PhoneWindow installs its DecorView before accessing insetsController (avoids NPE before setContentView).
    val decor = w.decorView
    @Suppress("DEPRECATION")
    w.statusBarColor = Color.TRANSPARENT
    @Suppress("DEPRECATION")
    w.navigationBarColor = Color.TRANSPARENT
    w.isNavigationBarContrastEnforced = false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < 35) w.setDecorFitsSystemWindows(false)
        decor.post {
            try {
                // Dark theme: light (white) bar icons, so the LIGHT appearance flags are cleared, not set.
                w.insetsController?.setSystemBarsAppearance(0, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
            } catch (_: Throwable) {
            }
        }
    }
}

/** Applies airy blue-navy tinted shadow styling on API 28+ so frosted cards float cleanly on the sky. */
fun View.applySkyElevation(elevationDp: Float, spotTint: Int = 0x66000000) {
    val d = resources.displayMetrics.density
    elevation = elevationDp * d
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        outlineAmbientShadowColor = 0x4A000000
        outlineSpotShadowColor = spotTint
    }
}

fun diveCardDrawable(d: Float, radiusDp: Float = 24f, strokeColor: Int = DivePalette.HAIRLINE, fillColor: Int = DivePalette.CARD_FILL): GradientDrawable =
    GradientDrawable().apply {
        setColor(fillColor)
        cornerRadius = radiusDp * d
        setStroke((1f * d).toInt().coerceAtLeast(1), strokeColor)
    }

/**
 * A touch ripple for a card or a chip. It goes on the foreground, so the background keeps the fill,
 * the border and the corner it was given: the pressed state is the only thing that changes.
 */
fun View.addDiveRipple(radiusDp: Float, color: Int = 0x33FFFFFF) {
    val d = resources.displayMetrics.density
    val mask = GradientDrawable().apply {
        setColor(0xFFFFFFFF.toInt())
        cornerRadius = radiusDp * d
    }
    foreground = RippleDrawable(ColorStateList.valueOf(color), null, mask)
}

fun diveFieldDrawable(d: Float, radiusDp: Float = 16f, strokeColor: Int = DivePalette.HAIRLINE): GradientDrawable =
    GradientDrawable().apply {
        setColor(DivePalette.FIELD_FILL)
        cornerRadius = radiusDp * d
        setStroke((1f * d).toInt().coerceAtLeast(1), strokeColor)
    }

fun diveGradientPill(d: Float, startColor: Int, endColor: Int, radiusDp: Float = 999f, strokeColor: Int = 0x45FFFFFF): GradientDrawable =
    GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(startColor, endColor)).apply {
        cornerRadius = radiusDp * d
        if (strokeColor != 0) setStroke((1f * d).toInt().coerceAtLeast(1), strokeColor)
    }

fun diveQuietPill(d: Float, radiusDp: Float = 999f): GradientDrawable =
    GradientDrawable().apply {
        setColor(DivePalette.FIELD_FILL)
        cornerRadius = radiusDp * d
        setStroke((1f * d).toInt().coerceAtLeast(1), 0x1D0C1E38)
    }

/**
 * Full-bleed atmospheric sky canvas matching Mobile Dive's FlightSky architecture,
 * colored from PhoneDive's own App Icon (azure zenith, warm sunlight halo, lower cyan mist, whisper of coral).
 */
class DiveSkyDrawable(var calm: Boolean = false) : Drawable() {
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bloomPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lastW = 0
    private var lastH = 0
    private var lastCalm = calm

    private var baseShader: Shader? = null
    private var bloomAzure: Shader? = null
    private var bloomSun: Shader? = null
    private var bloomCyan: Shader? = null
    private var bloomCoral: Shader? = null

    private fun rebuild(bounds: Rect) {
        val w = bounds.width().toFloat().coerceAtLeast(1f)
        val h = bounds.height().toFloat().coerceAtLeast(1f)
        val r = min(w, h * 0.72f).coerceAtLeast(1f)
        val topColor = if (calm) DivePalette.SKY_CALM_TOP else DivePalette.SKY_TOP
        baseShader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(topColor, DivePalette.SKY_MID, DivePalette.SKY_SHEET),
            floatArrayOf(0f, 0.46f, 1f),
            Shader.TileMode.CLAMP,
        )
        val mul = if (calm) 0.62f else 1f
        fun alphaColor(rgb: Int, a: Float): Int =
            ((a * mul * 255f).toInt().coerceIn(0, 255) shl 24) or (rgb and 0x00FFFFFF)

        bloomAzure = RadialGradient(
            w * 0.78f, h * (if (calm) -0.04f else -0.08f), r * 0.92f,
            intArrayOf(alphaColor(0x38BDF8, 0.22f), 0x0038BDF8),
            null, Shader.TileMode.CLAMP,
        )
        bloomSun = RadialGradient(
            w * 0.08f, h * (if (calm) 1.02f else 1.08f), r * 0.86f,
            intArrayOf(alphaColor(0x22D3EE, 0.16f), 0x0022D3EE),
            null, Shader.TileMode.CLAMP,
        )
        bloomCyan = RadialGradient(
            w * 0.50f, h * 0.42f, r * 1.05f,
            intArrayOf(alphaColor(0x0EA5E9, 0.10f), 0x000EA5E9),
            null, Shader.TileMode.CLAMP,
        )
        bloomCoral = RadialGradient(
            w * 0.50f, h * 0.50f, r * 1.10f,
            intArrayOf(alphaColor(0xFFFFFF, 0.03f), 0x00FFFFFF),
            null, Shader.TileMode.CLAMP,
        )
        lastW = bounds.width()
        lastH = bounds.height()
        lastCalm = calm
    }

    fun setCalmMode(next: Boolean) {
        if (calm != next) {
            calm = next
            invalidateSelf()
        }
    }

    private var skyBitmap: Bitmap? = null
    private var skyKey = ""
    private val skyPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        if (b.width() != lastW || b.height() != lastH || calm != lastCalm) rebuild(b)
        val key = "${b.width()}x${b.height()}|$calm"
        var bmp = skyBitmap
        if (bmp == null || bmp.isRecycled || key != skyKey) {
            // Five full-screen shader layers become one picture. Half size keeps the memory small on a low-RAM phone.
            val bw = (b.width() / 2).coerceAtLeast(1)
            val bh = (b.height() / 2).coerceAtLeast(1)
            bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.scale(bw.toFloat() / b.width(), bh.toFloat() / b.height())
            paintSky(c, b)
            skyBitmap?.recycle()
            skyBitmap = bmp
            skyKey = key
        }
        canvas.drawBitmap(bmp, null, android.graphics.RectF(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat()), skyPaint)
    }

    private fun paintSky(canvas: Canvas, b: Rect) {
        val bf = b.left.toFloat()
        val tf = b.top.toFloat()
        val rf = b.right.toFloat()
        val btm = b.bottom.toFloat()

        basePaint.shader = baseShader
        canvas.drawRect(bf, tf, rf, btm, basePaint)

        for (shader in arrayOf(bloomAzure, bloomSun, bloomCyan, bloomCoral)) {
            bloomPaint.shader = shader
            canvas.drawRect(bf, tf, rf, btm, bloomPaint)
        }
    }

    override fun setAlpha(alpha: Int) {
        basePaint.alpha = alpha
        bloomPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        basePaint.colorFilter = colorFilter
        bloomPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}

/** Shared Origami Paper Glider vector painter (directly matching PhoneDive's App Icon). */
internal object DiveGliderPainter {
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    fun draw(canvas: Canvas, left: Float, top: Float, size: Float, outlined: Boolean = false) {
        fun x(f: Float) = left + size * f
        fun y(f: Float) = top + size * f

        // Soft drop shadow under the origami glider
        paint.shader = null
        paint.color = if (outlined) 0x1E0C1E38 else 0x360C1E38
        path.reset()
        path.moveTo(x(0.10f), y(0.47f))
        path.lineTo(x(0.92f), y(0.76f))
        path.lineTo(x(0.43f), y(0.88f))
        path.close()
        canvas.drawPath(path, paint)

        // A shader draws with the alpha of the paint color, so the wings need an opaque color again.
        paint.color = Color.WHITE
        // Vibrant warm amber-to-coral under-wing keel (prominently visible like AppIcon-1024.png)
        paint.shader = LinearGradient(
            x(0.26f), y(0.56f), x(0.90f), y(0.80f),
            0xFFFFAD33.toInt(), 0xFFF25A3B.toInt(), Shader.TileMode.CLAMP,
        )
        path.reset()
        path.moveTo(x(0.26f), y(0.54f))
        path.lineTo(x(0.90f), y(0.72f))
        path.lineTo(x(0.44f), y(0.84f))
        path.lineTo(x(0.31f), y(0.74f))
        path.close()
        canvas.drawPath(path, paint)

        // Upper folded bright origami wing
        paint.shader = LinearGradient(
            x(0.48f), y(0.14f), x(0.93f), y(0.71f),
            Color.WHITE, 0xFFECF6FF.toInt(), Shader.TileMode.CLAMP,
        )
        path.reset()
        path.moveTo(x(0.48f), y(0.14f))
        path.lineTo(x(0.93f), y(0.71f))
        path.lineTo(x(0.40f), y(0.46f))
        path.close()
        canvas.drawPath(path, paint)

        // Center origami fold shadow
        paint.shader = LinearGradient(
            x(0.40f), y(0.46f), x(0.93f), y(0.71f),
            0xFFB6D9F8.toInt(), 0xFF8CBCEB.toInt(), Shader.TileMode.CLAMP,
        )
        path.reset()
        path.moveTo(x(0.40f), y(0.46f))
        path.lineTo(x(0.93f), y(0.71f))
        path.lineTo(x(0.30f), y(0.59f))
        path.close()
        canvas.drawPath(path, paint)

        // Front pure crisp white folded wing
        paint.shader = LinearGradient(
            x(0.07f), y(0.41f), x(0.93f), y(0.71f),
            Color.WHITE, 0xFFF3F9FF.toInt(), Shader.TileMode.CLAMP,
        )
        path.reset()
        path.moveTo(x(0.07f), y(0.41f))
        path.lineTo(x(0.36f), y(0.36f))
        path.lineTo(x(0.93f), y(0.71f))
        path.lineTo(x(0.22f), y(0.55f))
        path.close()
        canvas.drawPath(path, paint)
        paint.shader = null

        if (outlined) {
            edgePaint.color = 0x520C1E38
            edgePaint.strokeWidth = (size * 0.036f).coerceAtLeast(1.3f)
            path.reset()
            path.moveTo(x(0.07f), y(0.41f))
            path.lineTo(x(0.36f), y(0.36f))
            path.lineTo(x(0.48f), y(0.14f))
            path.lineTo(x(0.93f), y(0.71f))
            path.lineTo(x(0.44f), y(0.84f))
            path.lineTo(x(0.31f), y(0.74f))
            path.lineTo(x(0.28f), y(0.57f))
            path.lineTo(x(0.22f), y(0.55f))
            path.close()
            canvas.drawPath(path, edgePaint)
        }
    }
}

/** Crisp vector header wordmark emblem showing PhoneDive's Origami Glider. */
class DiveGliderView(context: Context) : View(context) {
    override fun onDraw(canvas: Canvas) {
        val side = min(width, height).toFloat()
        if (side <= 0f) return
        DiveGliderPainter.draw(canvas, (width - side) / 2f, (height - side) / 2f, side, outlined = true)
    }
}

/**
 * Floating 6-lobe scalloped glass cloud emblem inspired by Mobile Dive's FlightCloud,
 * rendered in PhoneDive's AppIcon sky-blue, sunlit gold, and coral-amber palette with
 * the Origami Paper Glider floating inside. Gently hovers at rest and spins on tap.
 */
class DiveCloudView(context: Context) : View(context) {
    var live: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var alert: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private var phase = 0f
    private var spinTurns = 0f
    private var animator: ValueAnimator? = null

    private val cloudPath = Path()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val symbolPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
        strokeCap = Paint.Cap.ROUND
    }

    init {
        isClickable = true
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            spin()
        }
    }

    fun spin() {
        if (!animatorsEnabled()) return
        spinTurns += 360f
        animate()
            .rotation(spinTurns)
            .setDuration(680L)
            .setInterpolator(OvershootInterpolator(1.25f))
            .start()
    }

    private fun animatorsEnabled(): Boolean = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }.getOrDefault(true)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startMotionIfVisible()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) startMotionIfVisible() else stopMotion()
    }

    /** Only one cloud animates at 60 fps; the small one in the setup banner is painted once. */
    var animate: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            if (value) startMotionIfVisible() else stopMotion()
            invalidate()
        }

    private var glassBitmap: Bitmap? = null
    private var glassKey = ""

    private fun startMotionIfVisible() {
        if (!animate || !animatorsEnabled() || visibility != VISIBLE || animator != null) return
        animator = ValueAnimator.ofFloat(0f, (Math.PI * 2.0).toFloat()).apply {
            duration = 3800L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                postInvalidateOnAnimation()
            }
            start()
        }
    }

    private fun stopMotion() {
        animator?.cancel()
        animator = null
    }

    override fun onDetachedFromWindow() {
        stopMotion()
        super.onDetachedFromWindow()
    }

    private fun buildCloudPath(cx: Float, cy: Float, side: Float) {
        cloudPath.reset()
        val turn = (Math.PI / 3.0)
        fun px(angle: Double, r: Double) = (cx + side * r * cos(angle)).toFloat()
        fun py(angle: Double, r: Double) = (cy + side * r * sin(angle)).toFloat()
        for (n in 0 until 6) {
            val a = n * turn + 0.14
            val sx = px(a - turn * 0.45, 0.457)
            val sy = py(a - turn * 0.45, 0.457)
            if (n == 0) cloudPath.moveTo(sx, sy)
            cloudPath.cubicTo(
                px(a - 0.247, 0.555), py(a - 0.247, 0.555),
                px(a + 0.247, 0.555), py(a + 0.247, 0.555),
                px(a + turn * 0.45, 0.457), py(a + turn * 0.45, 0.457),
            )
            cloudPath.quadTo(
                px(a + turn * 0.50, 0.444), py(a + turn * 0.50, 0.444),
                px(a + turn * 0.55, 0.457), py(a + turn * 0.55, 0.457),
            )
        }
        cloudPath.close()
    }

    /** The glass cloud is a dozen shaders and a clip path: paint it once per size and mode, then only move it. */
    private fun glass(side: Float): Bitmap {
        val key = "${side.toInt()}|$alert|$live"
        glassBitmap?.let { if (!it.isRecycled && key == glassKey) return it }
        val extent = (side * 1.36f).toInt().coerceAtLeast(8)
        val bmp = Bitmap.createBitmap(extent, extent, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = extent / 2f
        val cy = extent / 2f
        val wave = 0f
        val left = cx - side / 2f
        val top = cy - side / 2f
        // Soft colored ambient halo beneath the cloud
        val haloColor = when {
            alert -> 0x48D93F41
            live -> 0x480D9488
            else -> 0x45218DFA
        }
        glowPaint.shader = RadialGradient(
            cx, cy + side * 0.08f, side * 0.62f,
            intArrayOf(haloColor, 0x00218DFA), null, Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy + side * 0.08f, side * 0.62f, glowPaint)

        buildCloudPath(cx, cy, side)

        // Clipped multi-layer iridescent glass cloud fill
        val save = canvas.save()
        canvas.clipPath(cloudPath)

        val baseColors = when {
            alert -> intArrayOf(DivePalette.SUN_GOLD, DivePalette.CORAL, DivePalette.CORAL_DEEP)
            live -> intArrayOf(0xFF4CEBD6.toInt(), DivePalette.SEA_LIGHT, DivePalette.SKY_BLUE, DivePalette.SUN_GOLD)
            else -> intArrayOf(0xFF62D8FF.toInt(), DivePalette.SKY_BLUE, DivePalette.SKY_DEEP, 0xFFFCAB70.toInt())
        }
        fillPaint.shader = LinearGradient(left, top, left + side, top + side, baseColors, null, Shader.TileMode.CLAMP)
        canvas.drawRect(left, top, left + side, top + side, fillPaint)

        // Top warm sunlit golden halo (honoring AppIcon zenith)
        fillPaint.shader = RadialGradient(
            left + side * (0.50f + wave * 0.05f), top + side * 0.10f, side * 0.46f,
            intArrayOf(0xB8FFE4AD.toInt(), 0x00FFE4AD), null, Shader.TileMode.CLAMP,
        )
        canvas.drawRect(left, top, left + side, top + side, fillPaint)

        // Moving bright sky-cyan internal bloom
        fillPaint.shader = RadialGradient(
            left + side * (0.28f + wave * 0.10f), top + side * 0.42f, side * 0.50f,
            intArrayOf(if (alert) 0x44FFF2CC else 0xD46BE8FF.toInt(), 0x006BE8FF), null, Shader.TileMode.CLAMP,
        )
        canvas.drawRect(left, top, left + side, top + side, fillPaint)

        // Warm coral-amber sunset shimmer on lower right
        fillPaint.shader = RadialGradient(
            left + side * 0.78f, top + side * 0.86f, side * 0.42f,
            intArrayOf(if (alert) 0xD8F0654A.toInt() else 0x9EF0654A.toInt(), 0x00F0654A), null, Shader.TileMode.CLAMP,
        )
        canvas.drawRect(left, top, left + side, top + side, fillPaint)

        // Glossy top-left white specular highlight
        fillPaint.shader = RadialGradient(
            left + side * (0.31f + wave * 0.03f), top + side * 0.16f, side * 0.21f,
            intArrayOf(0xD8FFFFFF.toInt(), 0x44FFFFFF, 0x00FFFFFF), null, Shader.TileMode.CLAMP,
        )
        canvas.drawRect(left, top, left + side, top + side, fillPaint)

        // Subtle lower-right glass caustic
        fillPaint.shader = RadialGradient(
            left + side * 0.79f, top + side * 0.75f, side * 0.13f,
            intArrayOf(0x8EFFFFFF.toInt(), 0x00FFFFFF), null, Shader.TileMode.CLAMP,
        )
        canvas.drawRect(left, top, left + side, top + side, fillPaint)

        // Soft blown-glass frosted inner rim (flush with edge, zero detached ring)
        strokePaint.shader = null
        strokePaint.color = 0x80FFFFFF.toInt()
        strokePaint.strokeWidth = side * 0.085f
        canvas.drawPath(cloudPath, strokePaint)

        strokePaint.color = 0xE6FFFFFF.toInt()
        strokePaint.strokeWidth = side * 0.026f
        canvas.drawPath(cloudPath, strokePaint)

        canvas.restoreToCount(save)

        // Delicate specular sky-glass edge flush on the cloud silhouette
        strokePaint.color = if (alert) 0x3AD93F41 else 0x38218DFA
        strokePaint.strokeWidth = (side * 0.006f).coerceAtLeast(1.2f)
        canvas.drawPath(cloudPath, strokePaint)

        // Static foreground: the alert glyph or the origami glider. The live bars are drawn per frame.
        if (alert) {
            symbolPaint.strokeWidth = side * 0.075f
            symbolPaint.style = Paint.Style.STROKE
            canvas.drawLine(cx, cy - side * 0.17f, cx, cy + side * 0.05f, symbolPaint)
            symbolPaint.style = Paint.Style.FILL
            canvas.drawCircle(cx, cy + side * 0.165f, side * 0.044f, symbolPaint)
        } else if (!live) {
            val gliderSize = side * 0.60f
            DiveGliderPainter.draw(canvas, cx - gliderSize / 2f - side * 0.01f, cy - gliderSize / 2f + side * 0.01f, gliderSize, outlined = false)
        }
        glassBitmap?.recycle()
        glassBitmap = bmp
        glassKey = key
        return bmp
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val side = min(w, h) * 0.78f
        val cx = w / 2f
        val cy = h / 2f
        val wave = sin(phase.toDouble()).toFloat()
        val d = resources.displayMetrics.density
        val bobY = wave * 2.8f * d
        val breathScale = if (live) 1.0f + 0.032f * wave else 1.0f + 0.012f * wave

        val bmp = glass(side)
        val rootSave = canvas.save()
        canvas.translate(cx, cy + bobY)
        canvas.scale(breathScale, breathScale)
        canvas.drawBitmap(bmp, -bmp.width / 2f, -bmp.height / 2f, null)
        canvas.restoreToCount(rootSave)

        // Only the live waveform changes between frames.
        if (live && !alert) {
            val save = canvas.save()
            canvas.translate(0f, bobY)
            canvas.scale(breathScale, breathScale, cx, cy)
            symbolPaint.style = Paint.Style.STROKE
            symbolPaint.strokeWidth = side * 0.068f
            val h1 = side * (0.11f + 0.04f * sin((phase * 2f).toDouble()).toFloat())
            val h2 = side * (0.20f + 0.05f * cos((phase * 2.4f).toDouble()).toFloat())
            val h3 = side * (0.12f - 0.04f * sin((phase * 1.8f).toDouble()).toFloat())
            val dx = side * 0.13f
            canvas.drawLine(cx - dx, cy - h1, cx - dx, cy + h1, symbolPaint)
            canvas.drawLine(cx, cy - h2, cx, cy + h2, symbolPaint)
            canvas.drawLine(cx + dx, cy - h3, cx + dx, cy + h3, symbolPaint)
            canvas.restoreToCount(save)
        }
    }
}
