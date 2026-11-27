package ly.anoma.hex.overlay

import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import ly.anoma.hex.R
import ly.anoma.hex.keyboard.hexClip

internal object FloatingTextInserter {
    internal data class SplicedText(val text: String, val cursor: Int)

    internal enum class Outcome { Inserted, Copied, Blocked }

    private const val OPENING_CHARS = "([{\"'“‘/-"
    private const val CLOSING_CHARS = ".,!?:;)]}\"'”’"

    /**
     * Splices [inserted] into [existing] at [selectionStart]..[selectionEnd], adding a separating
     * space when needed so consecutive dictations or mid-sentence insertions read naturally.
     */
    fun splice(
        existing: String,
        showingHintText: Boolean,
        selectionStart: Int,
        selectionEnd: Int,
        inserted: String,
    ): SplicedText {
        val base = if (showingHintText) "" else existing
        val start = if (selectionStart < 0) base.length else selectionStart.coerceIn(0, base.length)
        val end = if (selectionEnd < 0) start else selectionEnd.coerceIn(0, base.length)
        val from = minOf(start, end)
        val to = maxOf(start, end)

        val before = base.substring(0, from)
        val after = base.substring(to)

        val leadSpace = if (
            before.isNotEmpty() &&
            !before.last().isWhitespace() &&
            before.last() !in OPENING_CHARS &&
            inserted.isNotEmpty() &&
            !inserted.first().isWhitespace() &&
            inserted.first() !in CLOSING_CHARS
        ) " " else ""

        val trailSpace = if (
            after.isNotEmpty() &&
            !after.first().isWhitespace() &&
            after.first() !in CLOSING_CHARS &&
            inserted.isNotEmpty() &&
            !inserted.last().isWhitespace()
        ) " " else ""

        val full = buildString(before.length + leadSpace.length + inserted.length + trailSpace.length + after.length) {
            append(before)
            append(leadSpace)
            append(inserted)
            append(trailSpace)
            append(after)
        }
        val cursor = before.length + leadSpace.length + inserted.length
        return SplicedText(full, cursor)
    }

    /**
     * Inserts [text] into [node] if it is an editable non-password field. Falls back to
     * clipboard + ACTION_PASTE when ACTION_SET_TEXT is unsupported by the target editor.
     */
    fun insert(context: Context, node: AccessibilityNodeInfo?, text: String): Outcome {
        if (text.isEmpty()) return Outcome.Blocked
        if (node == null || !node.isEditable || node.isPassword) {
            copyToClipboard(context, text)
            return Outcome.Copied
        }

        val current = node.text?.toString().orEmpty()
        val spliced = splice(
            existing = current,
            showingHintText = node.isShowingHintText,
            selectionStart = node.textSelectionStart,
            selectionEnd = node.textSelectionEnd,
            inserted = text,
        )

        val setArgs = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, spliced.text)
        }
        if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setArgs)) {
            val selArgs = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, spliced.cursor)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, spliced.cursor)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
            return Outcome.Inserted
        }

        // Fallback for WebViews / custom editors that reject ACTION_SET_TEXT.
        copyToClipboard(context, text)
        if (node.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
            return Outcome.Inserted
        }
        return Outcome.Copied
    }

    private fun copyToClipboard(context: Context, text: String) {
        context.getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(hexClip(context.getString(R.string.app_name), text))
    }
}
