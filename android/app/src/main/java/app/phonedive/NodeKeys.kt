package app.phonedive

import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.text.BreakIterator

/** The text of a field and its selection. */
data class FieldText(val text: String, val start: Int, val end: Int)

/**
 * Keyboard keys for Android 11 and 12, which give an accessibility service no direct connection to the keyboard.
 * Each key changes the text, the caret, or the focus of the field itself.
 */
object NodeKeys {
    /** The field after [key], or null when the key does not edit text. Emoji and accents are removed as one character. */
    fun edit(field: FieldText, key: String): FieldText? {
        val length = field.text.length
        // An unknown caret is at the end, where typing leaves it.
        val known = field.start in 0..length && field.end in 0..length
        val start = if (known) minOf(field.start, field.end) else length
        val end = if (known) maxOf(field.start, field.end) else length
        val selected = start != end
        fun remove(from: Int, to: Int) = FieldText(field.text.removeRange(from, to), from, from)
        fun caret(at: Int) = FieldText(field.text, at, at)
        return when (key) {
            "backspace", "del" -> remove(if (selected) start else before(field.text, start), end)
            "delete", "forward_delete" -> remove(start, if (selected) end else after(field.text, end))
            "left" -> caret(if (selected) start else before(field.text, start))
            "right" -> caret(if (selected) end else after(field.text, end))
            "home" -> caret(field.text.lastIndexOf('\n', start - 1) + 1)
            "end" -> caret(field.text.indexOf('\n', end).let { if (it < 0) length else it })
            "select_all", "ctrl+a" -> FieldText(field.text, 0, length)
            else -> null
        }
    }

    private fun breaks(text: String) = BreakIterator.getCharacterInstance().apply { setText(text) }

    private fun before(text: String, at: Int): Int = if (at <= 0) 0 else breaks(text).preceding(at)

    private fun after(text: String, at: Int): Int = if (at >= text.length) text.length else breaks(text).following(at)

    fun read(node: AccessibilityNodeInfo): FieldText =
        FieldText(if (node.isShowingHintText) "" else node.text?.toString().orEmpty(), node.textSelectionStart, node.textSelectionEnd)

    fun setText(node: AccessibilityNodeInfo, text: String): Boolean = node.performAction(
        AccessibilityNodeInfo.ACTION_SET_TEXT,
        Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) },
    )

    fun select(node: AccessibilityNodeInfo, start: Int, end: Int): Boolean = node.performAction(
        AccessibilityNodeInfo.ACTION_SET_SELECTION,
        Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, start)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, end)
        },
    )

    fun moveLine(node: AccessibilityNodeInfo, up: Boolean): Boolean = node.performAction(
        if (up) AccessibilityNodeInfo.ACTION_PREVIOUS_AT_MOVEMENT_GRANULARITY
        else AccessibilityNodeInfo.ACTION_NEXT_AT_MOVEMENT_GRANULARITY,
        Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_MOVEMENT_GRANULARITY_INT, AccessibilityNodeInfo.MOVEMENT_GRANULARITY_LINE)
        },
    )

    /** The visible text fields under [root], in screen order. */
    fun editable(root: AccessibilityNodeInfo?, maxDepth: Int = 80): List<AccessibilityNodeInfo> {
        val fields = ArrayList<AccessibilityNodeInfo>()
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > maxDepth || fields.size > 60) return
            if (node.isEditable && node.isVisibleToUser) fields += node
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                val mark = fields.size
                walk(child, depth + 1)
                // A kept field must stay alive for the caller, so only the empty branches are recycled.
                if (Build.VERSION.SDK_INT < 33 && fields.size == mark) runCatching { child.recycle() }
            }
        }
        walk(root, 0)
        return fields
    }

    /** Moves to the next field on the screen. It never submits the form. */
    fun focusNext(root: AccessibilityNodeInfo?, current: AccessibilityNodeInfo): Boolean {
        val fields = editable(root)
        val next = fields.getOrNull(fields.indexOf(current).takeIf { it >= 0 }?.plus(1) ?: return false) ?: return false
        return next.performAction(AccessibilityNodeInfo.ACTION_FOCUS) || next.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    fun keyboardOpen(windows: List<AccessibilityWindowInfo>): Boolean =
        windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }

    private val actionKeyIds = listOf("key_pos_ime_action", "ime_action", "key_enter", "key_action", "action")
    private val actionKeyWords = Regex(
        """(?i)^(send|search|go|done|next|enter|ok|إرسال|ارسال|بحث|تم|التالي|إدخال|موافق)$"""
    )
    /** Keys that must never be pressed by a fallback: a wrong guess there deletes the user's text. */
    private val destructiveKey = Regex(
        """(?i)(delete|backspace|back|clear|حذف|مسح|رجوع|تراجع)"""
    )

    /**
     * The enter/send key of the keyboard, for a field that has no enter action of its own.
     * Android 10 has no ACTION_IME_ENTER, and only Gboard uses `key_pos_ime_action`, so a Samsung or
     * SwiftKey keyboard needs the label search and, as a last resort, the bottom-right key.
     */
    fun enterKey(windows: List<AccessibilityWindowInfo>): Rect? {
        val win = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } ?: return null
        val root = win.root ?: return null
        val pkg = root.packageName?.toString().orEmpty()
        for (id in actionKeyIds) {
            val key = runCatching { root.findAccessibilityNodeInfosByViewId("$pkg:id/$id") }.getOrNull()
                ?.firstOrNull { it.isVisibleToUser }
            if (key != null) Rect().also(key::getBoundsInScreen).takeIf { !it.isEmpty }?.let { return it }
        }
        val window = Rect().also(win::getBoundsInScreen)
        val labelled = ArrayList<Rect>()
        val bottomRow = ArrayList<Rect>()
        fun scan(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 40) return
            if (node.isClickable && node.isVisibleToUser) {
                val r = Rect().also(node::getBoundsInScreen)
                if (!r.isEmpty) {
                    val label = (node.text?.toString() ?: node.contentDescription?.toString()).orEmpty().trim()
                    if (actionKeyWords.containsMatchIn(label) && !destructiveKey.containsMatchIn(label)) labelled += Rect(r)
                    // A key in the bottom row that is wide enough to be a key and not a suggestion chip.
                    if (r.bottom >= window.bottom - window.height() / 5 && r.width() >= window.width() / 16 &&
                        !destructiveKey.containsMatchIn(label)) bottomRow += Rect(r)
                }
            }
            for (i in 0 until node.childCount) scan(node.getChild(i), depth + 1)
        }
        scan(root, 0)
        labelled.maxByOrNull { it.bottom * 10_000L + it.right }?.let { return it }
        // The blind bottom-row guess only fires when exactly one candidate is left; two means we cannot tell.
        return bottomRow.singleOrNull()
    }
}
