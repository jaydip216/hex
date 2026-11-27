package ly.anoma.hex.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt
import ly.anoma.hex.R
import ly.anoma.hex.keyboard.DotScopeView
import ly.anoma.hex.speech.SpeechPhase
import ly.anoma.hex.useInter

/**
 * Floating Hex button + expanded recording pill rendered by [FloatingDictationService].
 * Idle: compact circular Hex button supporting tap (hands-free), hold (hold-to-talk), and drag.
 * Active: compact pill with DotScopeView waveform, status/note, ✓ finish, and ✕ cancel.
 */
@SuppressLint("ViewConstructor")
internal class FloatingButtonView(
    context: Context,
    private val onTapIdle: () -> Unit,
    private val onHoldStart: () -> Unit,
    private val onHoldEnd: () -> Unit,
    private val onFinish: () -> Unit,
    private val onCancel: () -> Unit,
    private val onDrag: (dx: Int, dy: Int) -> Unit,
    private val onDragEnd: () -> Unit,
) : FrameLayout(context) {

    private val density = resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).roundToInt()

    private val ink = context.getColor(R.color.ink)
    private val page = context.getColor(R.color.page)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val mainHandler = Handler(Looper.getMainLooper())

    private val idleButton = FrameLayout(context)
    private val pill = LinearLayout(context)
    private val scope = DotScopeView(context)
    private val statusText = TextView(context)
    private val check = ImageView(context)
    private val spinner = ProgressBar(context, null, 0, android.R.style.Widget_Material_ProgressBar_Small)

    private var expanded = false

    init {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        clipChildren = false
        clipToPadding = false

        setupIdleButton()
        setupPill()

        addView(idleButton, LayoutParams(dp(48), dp(48)))
        addView(pill, LayoutParams(LayoutParams.WRAP_CONTENT, dp(48)))
        showIdle()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupIdleButton() {
        idleButton.apply {
            contentDescription = context.getString(R.string.floating_button)
            isFocusable = true
            elevation = dp(6).toFloat()
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ink)
                setStroke(dp(1), context.getColor(R.color.rule))
            }
            val icon = ImageView(context).apply {
                setImageResource(R.drawable.hex_mark)
                imageTintList = ColorStateList.valueOf(page)
            }
            addView(icon, LayoutParams(dp(22), dp(22), Gravity.CENTER))
        }

        var downRawX = 0f
        var downRawY = 0f
        var lastRawX = 0f
        var lastRawY = 0f
        var dragging = false
        var holding = false

        val holdRunnable = Runnable {
            if (!dragging) {
                holding = true
                onHoldStart()
            }
        }

        idleButton.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    dragging = false
                    holding = false
                    mainHandler.postDelayed(holdRunnable, 220L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val totalDx = event.rawX - downRawX
                    val totalDy = event.rawY - downRawY
                    if (!dragging && !holding && (abs(totalDx) > touchSlop || abs(totalDy) > touchSlop)) {
                        dragging = true
                        mainHandler.removeCallbacks(holdRunnable)
                    }
                    if (dragging) {
                        val stepDx = (event.rawX - lastRawX).roundToInt()
                        val stepDy = (event.rawY - lastRawY).roundToInt()
                        lastRawX = event.rawX
                        lastRawY = event.rawY
                        if (stepDx != 0 || stepDy != 0) onDrag(stepDx, stepDy)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(holdRunnable)
                    when {
                        holding -> onHoldEnd()
                        dragging -> onDragEnd()
                        event.actionMasked == MotionEvent.ACTION_UP -> onTapIdle()
                    }
                    dragging = false
                    holding = false
                    true
                }
                else -> false
            }
        }
    }

    private fun setupPill() {
        val pillRadius = dp(24).toFloat()
        val keySize = dp(36)

        pill.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            elevation = dp(6).toFloat()
            background = GradientDrawable().apply {
                setColor(context.getColor(R.color.keyboard))
                cornerRadius = pillRadius
                setStroke(dp(1), context.getColor(R.color.rule))
            }
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }

        val cancelKey = FrameLayout(context).apply {
            contentDescription = context.getString(R.string.home_cancel)
            isFocusable = true
            addView(View(context).apply {
                isDuplicateParentStateEnabled = true
                background = ovalPressable(R.color.modifier)
            }, LayoutParams(keySize, keySize, Gravity.CENTER))
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_cancel)
                imageTintList = ColorStateList.valueOf(ink)
            }, LayoutParams(dp(17), dp(17), Gravity.CENTER))
            setOnClickListener { onCancel() }
        }

        statusText.apply {
            useInter(500)
            setTextColor(context.getColor(R.color.quiet))
            textSize = 13f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(6), 0)
        }

        val well = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(context.getColor(R.color.sheet))
                cornerRadius = dp(18).toFloat()
            }
            clipToOutline = true
        }
        well.addView(statusText, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT))
        well.addView(scope, LinearLayout.LayoutParams(dp(84), LinearLayout.LayoutParams.MATCH_PARENT).apply { marginEnd = dp(6) })

        val doneKey = FrameLayout(context).apply {
            contentDescription = context.getString(R.string.keyboard_finish_dictation)
            isFocusable = true
            addView(View(context).apply {
                isDuplicateParentStateEnabled = true
                background = ovalPressable(R.color.key)
            }, LayoutParams(keySize, keySize, Gravity.CENTER))
            check.setImageResource(R.drawable.ic_check)
            check.imageTintList = ColorStateList.valueOf(ink)
            addView(check, LayoutParams(dp(17), dp(17), Gravity.CENTER))
            spinner.indeterminateTintList = ColorStateList.valueOf(ink)
            spinner.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            spinner.visibility = GONE
            addView(spinner, LayoutParams(dp(16), dp(16), Gravity.CENTER))
            setOnClickListener { onFinish() }
        }

        pill.addView(cancelKey, LinearLayout.LayoutParams(keySize, keySize))
        pill.addView(well, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, keySize).apply {
            marginStart = dp(6)
            marginEnd = dp(6)
        })
        pill.addView(doneKey, LinearLayout.LayoutParams(keySize, keySize))
    }

    fun showIdle() {
        expanded = false
        scope.clear()
        idleButton.visibility = VISIBLE
        pill.visibility = GONE
    }

    fun showStatus(phase: SpeechPhase, message: String) {
        if (phase == SpeechPhase.Idle && message.isEmpty()) {
            showIdle()
            return
        }
        expanded = true
        idleButton.visibility = GONE
        pill.visibility = VISIBLE
        statusText.text = message
        val recording = phase == SpeechPhase.Opening || phase == SpeechPhase.Listening
        scope.visibility = if (recording) VISIBLE else GONE
        if (!recording) scope.clear()
        check.visibility = if (phase == SpeechPhase.Transcribing || phase == SpeechPhase.Idle) GONE else VISIBLE
        spinner.visibility = if (phase == SpeechPhase.Transcribing) VISIBLE else GONE
    }

    fun setLevel(value: Float) {
        if (expanded) scope.push(value)
    }

    private fun ovalPressable(fill: Int) = StateListDrawable().apply {
        addState(
            intArrayOf(android.R.attr.state_pressed),
            GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(context.getColor(R.color.pressed)) },
        )
        addState(
            intArrayOf(),
            GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(context.getColor(fill)) },
        )
    }
}
