package app.phonedive

import android.app.Notification
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class NotifItem(
    val key: String,
    val pkg: String,
    val app: String,
    val title: String,
    val text: String,
    val postedAt: Long,
)

/**
 * Opt-in "Phone Brain" Notification Listener.
 * Keeps a small rolling ring buffer of recent notifications in RAM only (never written to disk).
 */
class PhoneDiveNotificationService : NotificationListenerService() {
    override fun onListenerConnected() {
        PhoneBrain.connected = true
        runCatching {
            activeNotifications?.forEach { record(it) }
        }
    }

    override fun onListenerDisconnected() {
        PhoneBrain.connected = false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn?.let { record(it) }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn?.let { PhoneBrain.remove(it.key) }
    }

    private fun record(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return
        val n = sbn.notification ?: return
        if ((n.flags and Notification.FLAG_ONGOING_EVENT) != 0) return
        val extras = n.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val body = big.ifEmpty { extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty() }
        if (title.isEmpty() && body.isEmpty()) return
        val app = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
        PhoneBrain.add(NotifItem(sbn.key, pkg, app, title.take(80), body.take(260), sbn.postTime))
    }
}

object PhoneBrain {
    @Volatile var connected = false
    private val items = ArrayDeque<NotifItem>()
    private val otpRegex = Regex("""(?<!\d)(\d{4,8})(?!\d)""")
    private val otpHint = Regex("""(?i)\b(code|otp|pin|verify|verification|passcode)\b|رمز|كود|تحقق|تفعيل""")

    @Synchronized fun add(item: NotifItem) {
        items.removeAll { it.key == item.key }
        items.addFirst(item)
        while (items.size > 25) items.removeLast()
    }

    @Synchronized fun remove(key: String) {
        items.removeAll { it.key == key }
    }

    @Synchronized fun recent(limit: Int = 10): List<NotifItem> = items.take(limit)

    fun isEnabled(context: Context): Boolean {
        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
        val me = ComponentName(context, PhoneDiveNotificationService::class.java).flattenToString()
        return flat.split(':').any { it.equals(me, true) || it.contains(context.packageName) }
    }

    /** The real code, for the user's own autofill. It is never sent to the model (see stripCodes). */
    @Synchronized fun latestOtp(): String? {
        val now = System.currentTimeMillis()
        for (n in items) {
            if (now - n.postedAt > 10 * 60_000L) continue
            val combined = "${n.title} ${n.text}"
            if (otpHint.containsMatchIn(combined)) {
                otpRegex.find(combined)?.groupValues?.get(1)?.let { return it }
            }
        }
        return null
    }

    /**
     * One-time codes never reach the model: a code in the context is a code it can be talked into using.
     * [hinted] comes from the whole notification (title and body together), so a code split across the two
     * is still caught, while an order number in a plain notification keeps its digits.
     */
    private fun stripCodes(text: String, hinted: Boolean = false): String {
        if (text.isEmpty()) return text
        // Only what can be a one-time code is masked: five digits or more, or four when the text (or
        // the notification it came from) says code. A year, a price and an order number stay readable,
        // because the assistant needs them.
        val fourOk = hinted || otpHint.containsMatchIn(text)
        return codeRun.replace(text) { m ->
            val digits = m.value
            if (digits.length >= 6 || (fourOk && digits.length in 4..5)) "•".repeat(digits.length) else digits
        }
    }

    /** A run of digits that could be a one-time code. */
    private val codeRun = Regex("\\b\\d{4,8}\\b")

    @Synchronized fun formatNotifications(limit: Int = 10): String {
        val list = items.take(limit)
        if (list.isEmpty()) return if (connected) "(no recent notifications)" else "(notification access is off in PhoneDive settings)"
        val fmt = SimpleDateFormat("HH:mm", Locale.US)
        return list.joinToString("\n") { n ->
            val hinted = otpHint.containsMatchIn("${n.title} ${n.text}")
            "[${fmt.format(Date(n.postedAt))}] ${n.app}: ${stripCodes(n.title, hinted)} — ${stripCodes(n.text, hinted)}"
        }
    }

    fun readClipboard(context: Context): String {
        // Android 10 blocks clipboard reads for an app that is not in front, and PhoneDive lives in an overlay.
        if (android.os.Build.VERSION.SDK_INT < 30) return "(clipboard is not available on Android 10 from the background)"
        return runCatching {
            val cm = context.getSystemService(ClipboardManager::class.java)
            val clip = cm?.primaryClip
            if (clip == null || clip.itemCount == 0) "(clipboard is empty)"
            else stripCodes(clip.getItemAt(0)?.coerceToText(context)?.toString()?.trim()?.take(800).orEmpty()).ifEmpty { "(clipboard is empty)" }
        }.getOrElse { "(could not read clipboard)" }
    }
}
