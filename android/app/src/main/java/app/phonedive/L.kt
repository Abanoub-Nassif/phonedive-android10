package app.phonedive

import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Log lines go to logcat and to files/phonedive.log. Some phones (vivo) drop an app's logcat lines
 * after a while, so the tests read the file: adb shell run-as app.phonedive cat files/phonedive.log
 */
object L {
    private val io = Executors.newSingleThreadExecutor()
    private val time = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    @Volatile private var file: File? = null

    fun init(dir: File) { file = File(dir, "phonedive.log") }

    fun i(tag: String, msg: String) { Log.i(tag, msg); write("I", msg) }
    fun d(tag: String, msg: String) { Log.d(tag, msg); write("D", msg) }
    fun w(tag: String, msg: String) { Log.w(tag, msg); write("W", msg) }

    /**
     * Speech, model output and screen text. A debug build keeps the words for testing; a release build
     * keeps only their length, so the log is never an archive of the user's conversations.
     */
    fun content(tag: String, label: String, text: String) {
        val shown = if (BuildConfig.DEBUG) "\"" + text + "\"" else "${text.length} chars"
        i(tag, "$label: $shown")
    }

    /** Empties the log file (Settings -> مسح السجل). */
    fun clear() {
        val f = file ?: return
        io.execute { runCatching { f.writeText("") } }
    }

    private fun write(level: String, msg: String) {
        val f = file ?: return
        val stamp = synchronized(time) { time.format(Date()) }
        val line = "$stamp $level PhoneDive : $msg\n"
        io.execute {
            runCatching {
                if (f.length() > 2_000_000) f.writeText("")
                f.appendText(line)
            }
        }
    }
}
