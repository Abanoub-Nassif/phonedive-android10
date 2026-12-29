package app.phonedive

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.util.Log
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps the exact stack trace of any crash in a file, so a crash can be read and sent back
 * instead of guessed at. The trace is shown inside the app on the next launch.
 */
object CrashLog {
    private const val TAG = "PhoneDiveCrash"
    private const val LAST = "crash-last.txt"
    private const val HISTORY = "crash-history.txt"

    @Volatile private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { save(app, thread, error) }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun save(context: Context, thread: Thread, error: Throwable) {
        val trace = StringWriter()
        PrintWriter(trace).use { error.printStackTrace(it) }
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        val head = buildString {
            append("PhoneDive ").append(BuildConfig.VERSION_NAME)
            append(" (versionCode ").append(BuildConfig.VERSION_CODE).append(")")
            append("\nTime: ").append(now)
            append("\nAndroid: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")")
            append("\nDevice: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            append("\nThread: ").append(thread.name)
            append("\n\n")
            append(trace.toString())
        }
        Log.e(TAG, head)
        for (f in files(context)) runCatching {
            f.parentFile?.mkdirs()
            f.writeText(head)
        }
        runCatching {
            val history = File(context.filesDir, HISTORY)
            if (history.length() > 400_000) history.writeText("")
            history.appendText("===== " + now + " =====\n" + head + "\n\n")
        }
    }

    private fun files(context: Context): List<File> = listOf(File(context.filesDir, LAST))

    fun last(context: Context): String? = files(context).firstNotNullOfOrNull { f ->
        runCatching { if (f.exists() && f.length() > 0L) f.readText() else null }.getOrNull()
    }

    fun clear(context: Context) {
        for (f in files(context)) runCatching { f.delete() }
        runCatching { File(context.filesDir, HISTORY).delete() }
    }

    /** Shows the previous crash once, with a copy button, then retires it so it does not nag. */
    fun showIfAny(activity: Activity) {
        val text = last(activity) ?: return
        runCatching {
            val view = TextView(activity).apply {
                this.text = text
                textSize = 11f
                setTextIsSelectable(true)
                setPadding(28, 18, 28, 18)
            }
            val box = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(ScrollView(activity).apply { addView(view) }, LinearLayout.LayoutParams(-1, 0, 1f))
            }
            AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(activity.getString(R.string.crash_title))
                .setView(box)
                .setPositiveButton(activity.getString(R.string.crash_copy)) { _, _ ->
                    val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("PhoneDive crash", text))
                    Toast.makeText(activity, activity.getString(R.string.crash_copied), Toast.LENGTH_SHORT).show()
                }
                .setNeutralButton(activity.getString(R.string.crash_clear)) { _, _ -> clear(activity) }
                .setNegativeButton(activity.getString(R.string.action_done), null)
                .show()
            for (f in files(activity)) runCatching { f.delete() }
        }
    }
}
