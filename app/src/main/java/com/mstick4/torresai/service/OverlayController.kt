package com.mstick4.torresai.service

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.mstick4.torresai.R
import kotlin.math.abs

/**
 * 화면 위에 떠 있는 드래그 가능한 마이크 버튼.
 * - 짧게 누르기: 바로 듣기
 * - 길게 누르기(0.6초): 깨우기 대기 일시정지/재개
 * - 상태별 색상/라벨: 대기(파랑) / 듣는중(초록) / 생각중(주황) / 말하는중(보라) / 정지(회색) / 오류(빨강)
 */
class OverlayController(
    private val context: Context,
    private val onTap: () -> Unit,
    private val onLongPress: () -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var root: View? = null
    private var icon: ImageView? = null
    private var label: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var added = false
    private var lastState: AssistantState = AssistantState.IDLE

    fun canOverlay(): Boolean = Settings.canDrawOverlays(context)

    fun show() {
        if (added || !canOverlay()) return
        val view = LayoutInflater.from(context).inflate(R.layout.overlay_mic_button, null)
        val density = context.resources.displayMetrics.density
        val size = (76 * density).toInt()
        val screenWidth = context.resources.displayMetrics.widthPixels
        val screenHeight = context.resources.displayMetrics.heightPixels
        val lp = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screenWidth - size - (16 * density).toInt()).coerceAtLeast(0)
            y = (screenHeight * 0.35f).toInt()
        }
        params = lp
        root = view
        icon = view.findViewById(R.id.ivOverlayIcon)
        label = view.findViewById(R.id.tvOverlayState)
        applyState(lastState)
        setupTouch(view, lp)
        try {
            windowManager.addView(view, lp)
            added = true
            applyState(lastState)
        } catch (t: Throwable) {
            added = false
            root = null
        }
    }

    @Suppress("ClickableViewAccessibility")
    private fun setupTouch(view: View, lp: WindowManager.LayoutParams) {
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        val handler = Handler(Looper.getMainLooper())
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var longFired = false
        var longPressRunnable: Runnable? = null

        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    moved = false
                    longFired = false
                    val runnable = Runnable {
                        if (!moved) {
                            longFired = true
                            onLongPress()
                        }
                    }
                    longPressRunnable = runnable
                    handler.postDelayed(runnable, 600)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (abs(dx) > slop || abs(dy) > slop) {
                        moved = true
                        longPressRunnable?.let { handler.removeCallbacks(it) }
                        lp.x = startX + dx.toInt()
                        lp.y = startY + dy.toInt()
                        runCatching { windowManager.updateViewLayout(view, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    longPressRunnable?.let { handler.removeCallbacks(it) }
                    if (!moved && event.actionMasked == MotionEvent.ACTION_UP && !longFired) {
                        onTap()
                    }
                    true
                }
                else -> false
            }
        }
    }

    fun updateState(state: AssistantState) {
        lastState = state
        if (Looper.myLooper() == Looper.getMainLooper()) {
            applyState(state)
        } else {
            Handler(Looper.getMainLooper()).post { applyState(state) }
        }
    }

    private fun applyState(state: AssistantState) {
        val view = root ?: return
        if (!added) return
        val colorRes = when (state) {
            AssistantState.IDLE -> R.color.state_idle
            AssistantState.LISTENING -> R.color.state_listening
            AssistantState.THINKING -> R.color.state_thinking
            AssistantState.SPEAKING -> R.color.state_speaking
            AssistantState.PAUSED -> R.color.state_paused
            AssistantState.ERROR -> R.color.state_error
        }
        val iconRes = when (state) {
            AssistantState.SPEAKING -> R.drawable.ic_volume
            AssistantState.PAUSED, AssistantState.ERROR -> R.drawable.ic_mic_off
            else -> R.drawable.ic_mic
        }
        val density = context.resources.displayMetrics.density
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(ContextCompat.getColor(context, colorRes))
            setStroke((2 * density).toInt(), ContextCompat.getColor(context, R.color.overlay_stroke))
        }
        icon?.setImageResource(iconRes)
        label?.text = when (state) {
            AssistantState.IDLE -> "대기"
            AssistantState.LISTENING -> "듣는중"
            AssistantState.THINKING -> "생각중"
            AssistantState.SPEAKING -> "말하는중"
            AssistantState.PAUSED -> "정지"
            AssistantState.ERROR -> "오류"
        }
    }

    fun release() {
        val view = root
        root = null
        icon = null
        label = null
        if (added && view != null) {
            runCatching { windowManager.removeView(view) }
        }
        added = false
    }
}
