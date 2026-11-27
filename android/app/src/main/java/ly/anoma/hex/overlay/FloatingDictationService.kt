package ly.anoma.hex.overlay

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import ly.anoma.hex.MainActivity
import ly.anoma.hex.R
import ly.anoma.hex.keyboard.HexKeyboard
import ly.anoma.hex.keyboard.speechNote
import ly.anoma.hex.speech.DictationPlace
import ly.anoma.hex.speech.LocalSpeech
import ly.anoma.hex.speech.MicCapture
import ly.anoma.hex.speech.Signature
import ly.anoma.hex.speech.SpeechPhase
import ly.anoma.hex.speech.SpeechPreferences

internal object FloatingDictation {
    fun isAccessibilityEnabled(context: Context): Boolean {
        val manager = context.getSystemService(AccessibilityManager::class.java) ?: return false
        val target = ComponentName(context, FloatingDictationService::class.java)
        return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { info ->
                val service = info.resolveInfo?.serviceInfo ?: return@any false
                ComponentName(service.packageName, service.name) == target
            }
    }

    /** Whether the floating button should be shown: active keyboard or editable non-password field,
     * and never while Hex's own keyboard is the active, visible IME. */
    fun shouldShowOverlay(
        labEnabled: Boolean,
        hexImeVisible: Boolean,
        imeWindowVisible: Boolean,
        hasEditableFocus: Boolean,
        isPasswordFocused: Boolean,
        phase: SpeechPhase,
    ): Boolean {
        if (!labEnabled) return false
        if (phase != SpeechPhase.Idle) return true
        if (hexImeVisible || isPasswordFocused) return false
        return imeWindowVisible || hasEditableFocus
    }
}

/**
 * Labs › Dictation › Floating Hex button: renders a floating Hex button over any keyboard
 * when an editable field or non-Hex keyboard is active, and inserts dictated text directly
 * into the focused field.
 */
class FloatingDictationService : AccessibilityService() {

    private val main = Handler(Looper.getMainLooper())
    private val speech by lazy { SpeechPreferences(this) }
    private val windowManager by lazy { getSystemService(WindowManager::class.java) }
    private lateinit var capture: MicCapture

    private var overlayView: FloatingButtonView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var attached = false
    private var phase = SpeechPhase.Idle
    private var transientNote = false
    private val clearNote = Runnable {
        transientNote = false
        overlayView?.showIdle()
        refreshVisibility()
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "floatingButton") {
            if (!speech.floatingButton) {
                if (::capture.isInitialized) capture.cancel()
                detachOverlay()
                disableSelf()
            } else {
                refreshVisibility()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        getSharedPreferences("speech", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(prefListener)
        capture = MicCapture(
            LocalSpeech(applicationContext),
            DictationPlace.FloatingButton,
            update = ::onSpeechStatus,
            meter = { level -> overlayView?.setLevel(level) },
            insert = { text, _, _, _ -> insertDictation(text) },
        )
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (!speech.floatingButton) {
            disableSelf()
            return
        }
        refreshVisibility()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!speech.floatingButton) return
        refreshVisibility()
    }

    override fun onInterrupt() {
        if (::capture.isInitialized) capture.cancel()
    }

    override fun onDestroy() {
        main.removeCallbacks(clearNote)
        getSharedPreferences("speech", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(prefListener)
        if (::capture.isInitialized) capture.close()
        detachOverlay()
        super.onDestroy()
    }

    private fun refreshVisibility() {
        val imeVisible = windows.orEmpty().any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        val hexImeActive = isHexImeSelected() && imeVisible
        val focused = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val editable = focused?.isEditable == true
        val password = focused?.isPassword == true

        val show = transientNote || FloatingDictation.shouldShowOverlay(
            labEnabled = speech.floatingButton,
            hexImeVisible = hexImeActive,
            imeWindowVisible = imeVisible,
            hasEditableFocus = editable,
            isPasswordFocused = password,
            phase = phase,
        )
        if (show) attachOverlay() else detachOverlay()
    }

    private fun isHexImeSelected(): Boolean {
        val current = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: return false
        val hexIme = ComponentName(this, HexKeyboard::class.java).flattenToShortString()
        return current == hexIme
    }

    private fun attachOverlay() {
        if (attached) return
        val metrics = resources.displayMetrics
        val view = overlayView ?: FloatingButtonView(
            context = this,
            onTapIdle = { startDictation() },
            onHoldStart = { startDictation() },
            onHoldEnd = { finishDictation() },
            onFinish = { finishDictation() },
            onCancel = { cancelDictation() },
            onDrag = { dx, dy -> moveOverlay(dx, dy) },
            onDragEnd = { snapToEdge() },
        ).also { overlayView = it }

        val params = layoutParams ?: WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val margin = (12 * metrics.density).toInt()
            x = if (speech.floatingButtonRight) metrics.widthPixels - margin - (48 * metrics.density).toInt() else margin
            y = (metrics.heightPixels * speech.floatingButtonYRatio).toInt()
        }.also { layoutParams = it }

        try {
            windowManager.addView(view, params)
            attached = true
        } catch (_: RuntimeException) {
            attached = false
        }
    }

    private fun detachOverlay() {
        if (!attached) return
        val view = overlayView ?: return
        try {
            windowManager.removeView(view)
        } catch (_: RuntimeException) {
        }
        attached = false
    }

    private fun moveOverlay(dx: Int, dy: Int) {
        val params = layoutParams ?: return
        val view = overlayView ?: return
        val metrics = resources.displayMetrics
        params.x = (params.x + dx).coerceIn(0, (metrics.widthPixels - view.width).coerceAtLeast(0))
        params.y = (params.y + dy).coerceIn(0, (metrics.heightPixels - view.height).coerceAtLeast(0))
        if (attached) windowManager.updateViewLayout(view, params)
    }

    private fun snapToEdge() {
        val params = layoutParams ?: return
        val view = overlayView ?: return
        val metrics = resources.displayMetrics
        val margin = (12 * metrics.density).toInt()
        val maxX = (metrics.widthPixels - view.width - margin).coerceAtLeast(margin)
        val onRight = params.x + view.width / 2 >= metrics.widthPixels / 2
        params.x = if (onRight) maxX else margin
        speech.floatingButtonRight = onRight
        if (metrics.heightPixels > 0) {
            speech.floatingButtonYRatio = params.y.toFloat() / metrics.heightPixels
        }
        if (attached) windowManager.updateViewLayout(view, params)
    }

    private fun startDictation() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
            return
        }
        if (!capture.canStart) return
        main.removeCallbacks(clearNote)
        transientNote = false
        attachOverlay()
        capture.start(speech.options(null))
    }

    private fun finishDictation() {
        if (phase == SpeechPhase.Opening || phase == SpeechPhase.Listening) {
            capture.finish()
        }
    }

    private fun cancelDictation() {
        main.removeCallbacks(clearNote)
        transientNote = false
        capture.cancelLatest()
        overlayView?.showIdle()
        refreshVisibility()
    }

    private fun onSpeechStatus(next: SpeechPhase, reason: String?) {
        phase = next
        updateKeepAwake(next != SpeechPhase.Idle)
        val note = speechNote(reason)
        if (next == SpeechPhase.Idle && note != null) {
            showTransientNote(note)
            return
        }
        if (next == SpeechPhase.Idle) {
            if (!transientNote) {
                overlayView?.showIdle()
                refreshVisibility()
            }
            return
        }
        val text = note ?: when (next) {
            SpeechPhase.Opening, SpeechPhase.Listening -> getString(R.string.voice_only_listening)
            SpeechPhase.Transcribing -> getString(R.string.keyboard_transcribing)
            SpeechPhase.Idle -> ""
        }
        overlayView?.showStatus(next, text)
    }

    private fun insertDictation(text: String) {
        val focused = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val ownApp = focused?.packageName == packageName
        val signed = if (ownApp) null else Signature.append(text, speech.signatureText, speech.signature)
        val outcome = FloatingTextInserter.insert(this, focused, signed ?: text)
        if (outcome == FloatingTextInserter.Outcome.Copied) {
            showTransientNote(getString(R.string.floating_button_copied))
        }
    }

    private fun showTransientNote(note: String) {
        transientNote = true
        attachOverlay()
        overlayView?.showStatus(SpeechPhase.Idle, note)
        main.removeCallbacks(clearNote)
        main.postDelayed(clearNote, NOTE_MS)
    }

    private fun updateKeepAwake(keepOn: Boolean) {
        val params = layoutParams ?: return
        val view = overlayView ?: return
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        val hasFlag = (params.flags and flag) != 0
        if (hasFlag == keepOn) return
        params.flags = if (keepOn) params.flags or flag else params.flags and flag.inv()
        if (attached) windowManager.updateViewLayout(view, params)
    }

    private companion object {
        const val NOTE_MS = 1_400L
    }
}
