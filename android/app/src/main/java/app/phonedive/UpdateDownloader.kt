package app.phonedive

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile

/**
 * The update download, done the way his own apps do it (Scouts / Bob ElHaker use the
 * `background_downloader` plugin with WorkManager): one job per version that keeps running
 * after the screen is left, resumes with an HTTP Range request instead of starting over,
 * retries a dropped connection, and only reports ready after the bytes and the signature match.
 *
 * Ported ideas, file by file, from `scouts/app/lib/update_dialog.dart` (_Job) and
 * `scouts/app/lib/bg_dl.dart` (Bg.run).
 */
object UpdateDownloader {
    enum class Phase { IDLE, PAUSED, DOWNLOADING, VERIFYING, READY, FAILED }

    data class State(
        val version: String,
        val phase: Phase,
        val pct: Int = 0,
        val got: Long = 0,
        val total: Long = 0,
        val file: File? = null,
        val error: String? = null,
    )

    /** One job per version, alive as long as the process: re-opening the sheet attaches, never restarts. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = HashMap<String, Job>()
    private val states = HashMap<String, State>()
    private val listeners = ArrayList<(State) -> Unit>()

    private const val MAX_TRIES = 3
    private const val CHANNEL = "updates"
    private const val NOTIFY_ID = 4711

    /** What is on the disk right now, so closing the app does not lose the download. */
    fun stateOf(context: Context, version: String, expectedBytes: Long): State {
        synchronized(states) { states[version] }?.let { live ->
            if (live.phase != Phase.IDLE) return live
        }
        val target = Updates.file(context, version)
        val part = File(target.parentFile, target.name + ".part")
        val total = expectedBytes.takeIf { it > 0 } ?: Prefs(context).updatesTotal(version)
        if (target.exists() && target.length() > 0) {
            if (total <= 0 || target.length() == total) {
                return State(version, Phase.READY, 100, target.length(), total, target)
            }
        }
        if (part.exists() && part.length() > 0) {
            val got = part.length()
            return State(version, Phase.PAUSED, pctOf(got, total), got, total)
        }
        return State(version, Phase.IDLE)
    }

    /**
     * The disk is the truth across restarts: a build that is already installed is deleted with its
     * state, and files of older versions are removed so the folder never grows without a limit.
     */
    fun cleanup(context: Context) {
        val dir = File(context.filesDir, "updates")
        if (!dir.isDirectory) return
        val prefs = Prefs(context)
        val current = BuildConfig.VERSION_NAME
        dir.listFiles()?.forEach { f ->
            val version = f.name.removePrefix("phonedive-").removeSuffix(".apk").removeSuffix(".apk.part")
            val done = version == current
            val older = Updates.isNewer(current, version)
            if (done || older) {
                L.i("Update", "cleaning ${f.name} (installed=$done older=$older)")
                runCatching { f.delete() }
                if (done) prefs.clearUpdate(version)
            }
        }
    }

    fun listen(l: (State) -> Unit) { synchronized(listeners) { listeners += l } }

    fun unlisten(l: (State) -> Unit) { synchronized(listeners) { listeners -= l } }

    /** Drops every listener, for the activity that owns them going away. */
    fun clearListeners() { synchronized(listeners) { listeners.clear() } }

    private fun publish(s: State, context: Context? = null) {
        synchronized(states) { states[s.version] = s }
        if (context != null && s.total > 0) Prefs(context).noteUpdate(s.version, s.got, s.total)
        val copy = synchronized(listeners) { listeners.toList() }
        copy.forEach { runCatching { it(s) } }
    }

    fun running(version: String): Boolean = synchronized(jobs) { jobs[version]?.isActive == true }

    /** Idempotent: a running job is left alone and its progress is reported to the new listener. */
    fun start(context: Context, info: UpdateInfo) {
        val app = context.applicationContext
        synchronized(jobs) {
            if (jobs[info.version]?.isActive == true) return
            jobs[info.version] = scope.launch { run(app, info) }
        }
    }

    private suspend fun run(context: Context, info: UpdateInfo) {
        val target = Updates.file(context, info.version)
        val part = File(target.parentFile, target.name + ".part")
        try {
            target.parentFile?.mkdirs()
            // A copy of another version, or a broken copy of this one, is never reused.
            target.parentFile?.listFiles()?.forEach { f ->
                if (f.isFile && f.name != target.name && f.name != part.name) runCatching { f.delete() }
            }
            if (target.exists()) {
                if (info.sizeBytes <= 0 || target.length() == info.sizeBytes) {
                    publish(State(info.version, Phase.VERIFYING, 100, target.length(), info.sizeBytes, target))
                    if (Updates.signatureOk(context, target)) {
                        publish(State(info.version, Phase.READY, 100, target.length(), info.sizeBytes, target))
                        return
                    }
                }
                runCatching { target.delete() }
            }

            var lastError: String? = null
            for (attempt in 1..MAX_TRIES) {
                val res = attempt(context, info, part) { got, total ->
                    publish(State(info.version, Phase.DOWNLOADING, pctOf(got, total), got, total), context)
                }
                if (res == null) {
                    val total = info.sizeBytes.takeIf { it > 0 } ?: part.length()
                    val got = part.length()
                    if (total <= 0 || got == total) {
                        publish(State(info.version, Phase.VERIFYING, 100, got, total, part))
                        // Rename first: the package parser is given a real .apk path, not a .part one.
                        if (!part.renameTo(target)) {
                            part.copyTo(target, overwrite = true)
                            runCatching { part.delete() }
                        }
                        if (Updates.checkSignature(context, target) != Updates.Sig.OK) {
                            // A file that cannot be read is not a file we can install: drop it and let
                            // the next attempt download it again.
                            runCatching { target.delete() }
                            lastError = context.getString(R.string.update_unreadable)
                            continue
                        }
                        if (Updates.signatureOk(context, target)) {
                            Prefs(context).clearUpdate(info.version)
                            publish(State(info.version, Phase.READY, 100, target.length(), total, target))
                            notifyDone(context, info.version)
                            return
                        }
                        lastError = context.getString(R.string.update_bad_signature)
                        runCatching { target.delete() }
                    } else {
                        lastError = context.getString(R.string.update_failed)
                    }
                } else {
                    lastError = res
                }
                if (attempt < MAX_TRIES) {
                    publish(State(info.version, Phase.DOWNLOADING, pctOf(part.length(), info.sizeBytes), part.length(), info.sizeBytes), context)
                    delay(1200L * attempt)
                }
            }
            publish(State(info.version, Phase.FAILED, error = lastError ?: context.getString(R.string.update_failed)))
            notifyFailed(context)
        } catch (e: Exception) {
            L.w("Update", "download failed: ${e.javaClass.simpleName} ${e.message.orEmpty()}")
            publish(State(info.version, Phase.FAILED, error = reason(context, e)))
            notifyFailed(context)
        }
    }

    /** One attempt. Returns null when the bytes are all there, or a reason when the attempt failed. */
    private suspend fun attempt(
        context: Context,
        info: UpdateInfo,
        part: File,
        onProgress: (Long, Long) -> Unit,
    ): String? {
        val have = if (part.exists()) part.length() else 0L
        val builder = Request.Builder()
            .url(info.apkUrl)
            .header("Accept", "application/octet-stream")
            .header("Accept-Encoding", "identity")
            .header("User-Agent", "PhoneDive/" + BuildConfig.VERSION_NAME)
        if (have > 0) builder.header("Range", "bytes=$have-")
        return try {
            Http.download.newCall(builder.build()).execute().use { res ->
                if (res.code != 200 && res.code != 206) {
                    L.w("Update", "HTTP ${res.code} from ${info.apkUrl}")
                    if (res.code == 416 && have > 0) runCatching { part.delete() }
                    return context.getString(R.string.update_failed) + " (HTTP ${res.code})"
                }
                // A server that ignores Range answers 200 with the whole file: start clean.
                val append = res.code == 206 && have > 0
                val body = res.body ?: return context.getString(R.string.update_failed)
                val remaining = body.contentLength()
                val total = if (remaining > 0) remaining + if (append) have else 0 else info.sizeBytes
                // A broken or hostile server must not be able to fill the phone's storage.
                val cap = info.sizeBytes.takeIf { it > 0 } ?: 120L * 1024 * 1024
                if (append) {
                    val range = res.header("Content-Range").orEmpty()
                    val start = range.substringAfter("bytes ", "").substringBefore('-').toLongOrNull()
                    if (start != null && start != have) {
                        L.w("Update", "resume mismatch: asked $have, server sent $start; starting over")
                        runCatching { part.delete() }
                        return context.getString(R.string.update_failed)
                    }
                }
                notifyProgress(context, info.version, pctOf(if (append) have else 0, total))
                RandomAccessFile(part, "rw").use { out ->
                    if (!append) out.setLength(0)
                    out.seek(if (append) have else 0L)
                    var done = if (append) have else 0L
                    var lastPublish = 0L
                    body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            done += n
                            if (done > cap) {
                                L.w("Update", "download passed the $cap byte cap; stopped")
                                runCatching { part.delete() }
                                return context.getString(R.string.update_failed)
                            }
                            out.write(buf, 0, n)
                            // Five percent, or 8MB when the server sends no length: each publish writes
                            // prefs and updates a notification, so it cannot be every chunk.
                            val step = if (total > 0) minOf(total / 20, 8L * 1024 * 1024) else 8L * 1024 * 1024
                            if (done - lastPublish >= step) {
                                lastPublish = done
                                onProgress(done, total)
                                notifyProgress(context, info.version, pctOf(done, total))
                            }
                        }
                    }
                    onProgress(done, total)
                }
                null
            }
        } catch (e: Exception) {
            L.w("Update", "attempt failed: ${e.javaClass.simpleName} ${e.message.orEmpty()}")
            reason(context, e)
        }
    }

    private fun pctOf(got: Long, total: Long): Int =
        if (total > 0) ((got * 100) / total).toInt().coerceIn(0, 100) else 0

    /** The same wording his other apps use, so a failure reads like a sentence and not like a stack trace. */
    private fun reason(context: Context, e: Exception): String {
        val s = (e.message ?: e.javaClass.simpleName).lowercase()
        val res = Strings.of(context, Prefs(context))
        return when {
            "space" in s || "enospc" in s -> res.getString(R.string.update_err_space)
            "timeout" in s || "timed out" in s || "socket" in s || "connect" in s ||
                "unreachable" in s || "unknownhost" in s || "eof" in s -> res.getString(R.string.update_err_network)
            else -> res.getString(R.string.update_failed)
        }
    }

    // ---- Notification: the same progress the sheet shows, so leaving the screen is safe ----

    private fun channel(context: Context): NotificationManager? {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "التحديث", NotificationManager.IMPORTANCE_LOW))
        }
        return nm
    }

    private fun openApp(context: Context): PendingIntent? = runCatching {
        val i = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        PendingIntent.getActivity(context, 0, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }.getOrNull()

    private fun notifyProgress(context: Context, version: String, pct: Int) {
        val nm = channel(context) ?: return
        val res = Strings.of(context, Prefs(context))
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(res.getString(R.string.update_notify_title, version))
            .setContentText("$pct%")
            .setProgress(100, pct, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(context))
            .build()
        runCatching { nm.notify(NOTIFY_ID, n) }
    }

    private fun notifyDone(context: Context, version: String) {
        val nm = channel(context) ?: return
        val res = Strings.of(context, Prefs(context))
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(res.getString(R.string.update_notify_done, version))
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()
        runCatching { nm.notify(NOTIFY_ID, n) }
    }

    private fun notifyFailed(context: Context) {
        val nm = channel(context) ?: return
        val res = Strings.of(context, Prefs(context))
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(res.getString(R.string.update_failed))
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .build()
        runCatching { nm.notify(NOTIFY_ID, n) }
    }
}
