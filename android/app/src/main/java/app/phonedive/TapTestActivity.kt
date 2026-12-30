package app.phonedive

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * On-device check that a tap lands where it was computed.
 *
 * Four targets sit at known distances from the four screen corners. For each one the service
 * taps the centre of that target in screen pixels, and the target reports the real touch point
 * it received (rawX/rawY). The card shows the requested point, the point that arrived, and the
 * error in pixels, and the same numbers go to the log.
 */
class TapTestActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val targets = ArrayList<Pair<String, View>>()
    private val got = HashMap<String, FloatArray>()
    private lateinit var result: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = FrameLayout(this).apply {
            setBackgroundColor(DivePalette.SKY_TOP)
            // The corner targets sit 12dp in; on a phone with a status bar they must not land under it.
            fitsSystemWindows = true
            // A window follows the phone locale; this screen follows the app language, like the rest.
            layoutDirection = if (Strings.isRtl(Prefs(this@TapTestActivity).appLanguage))
                View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

        result = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(dp(16f), dp(16f), dp(16f), dp(16f))
            gravity = Gravity.CENTER
            text = getString(R.string.tap_test_running)
        }
        root.addView(result, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))

        fun target(name: String, gx: Int, gy: Int, left: Int, top: Int, right: Int, bottom: Int) {
            val v = TextView(this).apply {
                text = name
                setTextColor(Color.WHITE)
                textSize = 18f
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    cornerRadius = dp(16f).toFloat()
                    setColor(Color.parseColor("#0B7BB8"))
                }
                setOnTouchListener { _, e ->
                    if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                        got[name] = floatArrayOf(e.rawX, e.rawY, SystemClock.uptimeMillis().toFloat())
                    }
                    false
                }
            }
            val lp = FrameLayout.LayoutParams(dp(96f), dp(96f), gx or gy)
            lp.leftMargin = dp(left.toFloat()); lp.topMargin = dp(top.toFloat())
            lp.rightMargin = dp(right.toFloat()); lp.bottomMargin = dp(bottom.toFloat())
            root.addView(v, lp)
            targets += name to v
        }
        // Known distances from the four corners, so a shifted or scaled mapping shows up at once.
        target("A", Gravity.START, Gravity.TOP, 12, 12, 0, 0)
        target("B", Gravity.END, Gravity.TOP, 0, 12, 12, 0)
        target("C", Gravity.START, Gravity.BOTTOM, 12, 0, 0, 12)
        target("D", Gravity.END, Gravity.BOTTOM, 0, 0, 12, 12)

        setContentView(root)

        root.postDelayed(startRun, 900)
    }

    private lateinit var root: FrameLayout
    private val startRun = Runnable { run() }

    private fun run() {
        val svc = AgentService.instance
        if (svc == null) {
            result.text = getString(R.string.tap_test_needs_service)
            L.i("TapTest", "aborted: accessibility service is not running")
            return
        }
        scope.launch {
            val lines = ArrayList<String>()
            for ((name, v) in targets) {
                got.remove(name)
                val loc = IntArray(2).also { v.getLocationOnScreen(it) }
                val x = loc[0] + v.width / 2f
                val y = loc[1] + v.height / 2f
                val ok = svc.executor.tapScreenPoint(x, y)
                delay(320)
                val hit = got[name]
                val line = if (hit == null) {
                    L.i("TapTest", "target $name requested=(${x.roundToInt()},${y.roundToInt()}) result=no touch arrived dispatched=$ok")
                    getString(R.string.tap_test_none_fmt, name, x.roundToInt(), y.roundToInt())
                } else {
                    val dx = abs(hit[0] - x).roundToInt()
                    val dy = abs(hit[1] - y).roundToInt()
                    L.i(
                        "TapTest",
                        "target $name requested=(${x.roundToInt()},${y.roundToInt()}) " +
                            "arrived=(${hit[0].roundToInt()},${hit[1].roundToInt()}) dx=$dx dy=$dy",
                    )
                    getString(R.string.tap_test_hit_fmt, name, x.roundToInt(), y.roundToInt(),
                        hit[0].roundToInt(), hit[1].roundToInt(), dx, dy)
                }
                lines += line
                // A line appears as its target is measured: four seconds of a still screen told nobody
                // whether the run was working or stuck.
                result.text = getString(R.string.tap_test_report_title) + "\n\n" + lines.joinToString("\n")
            }
        }
    }

    override fun onDestroy() {
        root.removeCallbacks(startRun)
        scope.cancel()
        super.onDestroy()
    }
}
