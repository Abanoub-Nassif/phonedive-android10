package app.phonedive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Home-screen widget tap only. It is not exported: the widget's own PendingIntent still reaches it,
 * but another app can no longer broadcast WIDGET_TAP to open a session with the microphone.
 */
class WidgetTapReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != PhoneDiveWidget.ACTION_TAP) return
        val svc = AgentService.instance
        if (svc != null) svc.startSession(listenNow = true)
        else context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
