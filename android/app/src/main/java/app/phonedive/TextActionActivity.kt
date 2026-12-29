package app.phonedive

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * Android Text Selection Menu handler ("Ask PhoneDive").
 * Highlight any text in any app -> tap "Ask PhoneDive" -> offline math/conversion OR a live AI answer.
 *
 * The selected text arrives from another app, so it is data only: nothing reaches the agent and no
 * session starts until the user confirms on this card. A malicious app can invoke this activity,
 * but it cannot make PhoneDive act on its text without the user's own tap.
 */
class TextActionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val selected = intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.trim().orEmpty()
        if (selected.isEmpty()) { finish(); return }

        val res = Strings.of(this, Prefs(this))
        val preview = if (selected.length > 320) selected.take(320) + "…" else selected
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.text_action_confirm_title)
            .setMessage(res.getString(R.string.text_action_confirm_body, preview))
            .setPositiveButton(R.string.text_action_ask) { _, _ -> runSelection(selected) }
            .setNegativeButton(R.string.btn_cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .create()
        // A tap-through overlay must not be able to press "Ask" for the user.
        dialog.window?.decorView?.filterTouchesWhenObscured = true
        dialog.show()
    }

    private fun runSelection(selected: String) {
        val prefs = Prefs(this)
        val res = Strings.of(this, prefs)
        val local = LocalTools.answer(this, selected)
        val svc = AgentService.instance
        if (svc != null) {
            if (!svc.sessionOn) svc.startSession(listenNow = false)
            if (local != null) {
                svc.overlay.showAnswer("$selected\n$local", anchorBounds = null, onFollowUp = { svc.agent.sendFollowUp(it) })
            } else {
                val promptLang = when (prefs.languageMode) {
                    "ar" -> Strings.LANG_AR
                    "en" -> Strings.LANG_EN
                    else -> if (Words.hasArabic(selected)) Strings.LANG_AR else Strings.LANG_EN
                }
                val prompt = Strings.localizedContext(this, promptLang)
                    .getString(R.string.text_action_explain_fmt, selected)
                svc.agent.handle(prompt)
            }
        } else {
            Toast.makeText(this, local ?: res.getString(R.string.toast_turn_on_controls_first), Toast.LENGTH_LONG).show()
        }
        finish()
    }
}
