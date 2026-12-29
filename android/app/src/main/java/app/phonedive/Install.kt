package app.phonedive

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import java.io.File

/**
 * Hands a downloaded APK to the system installer through a PackageInstaller session.
 *
 * The old path was an implicit `ACTION_VIEW` intent, which any app registered for
 * `application/vnd.android.package-archive` could receive, together with a read grant on the file.
 * A session has exactly one receiver: this app's own non-exported [InstallResultReceiver].
 */
object Install {
    /** The system installer packages, in the order Android uses them. */
    private val INSTALLERS = listOf("com.google.android.packageinstaller", "com.android.packageinstaller")

    fun system(context: Context, apk: File): Boolean {
        if (!apk.exists() || apk.length() == 0L) return false
        val pm = context.packageManager
        var id = -1
        return runCatching {
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setSize(apk.length())
            id = pm.packageInstaller.createSession(params)
            pm.packageInstaller.openSession(id).use { session ->
            session.openWrite("base.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { input -> input.copyTo(out) }
                session.fsync(out)
            }
            val result = Intent(context, InstallResultReceiver::class.java).setPackage(context.packageName)
            // The system fills the result in (EXTRA_STATUS / EXTRA_INTENT) through fill-in, which an
            // immutable PendingIntent blocks: the receiver would get no status and the installer would
            // never open. The intent is explicit and pinned to this package, so there is nothing to hijack.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            val pi = PendingIntent.getBroadcast(context, id, result, flags)
                session.commit(pi.intentSender)
            }
            L.i("Update", "install session $id committed")
            true
        }.getOrElse { e ->
            L.w("Update", "install session failed: ${e.javaClass.simpleName} ${e.message.orEmpty()}")
            // A session that was opened and never committed stays on the disk: drop it.
            if (id >= 0) runCatching { pm.packageInstaller.abandonSession(id) }
            false
        }
    }

    /** A notification the user can tap: the install confirmation, or the reason the install stopped. */
    fun notify(context: Context, status: Int, message: String, confirm: Intent? = null) {
        runCatching {
            val nm = context.getSystemService(android.app.NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(
                    android.app.NotificationChannel(CHANNEL, "تثبيت التحديث", android.app.NotificationManager.IMPORTANCE_HIGH),
                )
            }
            val res = Strings.of(context, Prefs(context))
            val tap = confirm?.let {
                PendingIntent.getActivity(
                    context, 7, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }
            val n = androidx.core.app.NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(res.getString(R.string.update_install))
                .setContentText(if (confirm != null) res.getString(R.string.install_tap_to_confirm) else message.take(120))
                .setAutoCancel(true)
                .apply { if (tap != null) setContentIntent(tap) }
                .build()
            nm.notify(NOTIFY_ID, n)
            L.i("Update", "install notification shown (status=$status)")
        }
    }

    private const val CHANNEL = "updates_install"
    private const val NOTIFY_ID = 4712

    /** The package that owns the system installer, so a fallback intent is never implicit either. */
    fun installerPackage(context: Context): String? = INSTALLERS.firstOrNull { pkg ->
        runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
    }
}

/** Non-exported: the only receiver of an install session's result. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Int.MIN_VALUE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        L.i("Update", "install status=$status $message")
        if (status != PackageInstaller.STATUS_PENDING_USER_ACTION) {
            if (status != PackageInstaller.STATUS_SUCCESS) Install.notify(context, status, message)
            return
        }
        // The system asks the user to confirm: open its own screen, never ours.
        @Suppress("DEPRECATION")
        val confirm = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_INTENT)
        } ?: return
        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Android 10 refuses a background activity start without throwing, so success of startActivity
        // says nothing. When the app is not in the foreground the notification goes out first, and the
        // start is still attempted for the case where the system allows it.
        val foreground = runCatching {
            val am = context.getSystemService(android.app.ActivityManager::class.java) ?: return@runCatching false
            @Suppress("DEPRECATION")
            val procs = am.runningAppProcesses.orEmpty()
            val me = procs.firstOrNull { it.processName == context.packageName }
            me != null && me.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
        }.getOrDefault(false)
        if (!foreground) Install.notify(context, status, "confirmation needs a tap", confirm)
        runCatching { context.startActivity(confirm) }
    }
}
