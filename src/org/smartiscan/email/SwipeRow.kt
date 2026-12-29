package org.smartiscan.email

import android.view.*
import android.widget.FrameLayout
import kotlin.math.abs

internal class SwipeRow(
    private val host: MailActivity,
    private val front: View,
    private val enabled: () -> Boolean,
    private val select: (SwipeRow?) -> Unit,
) : FrameLayout(host) {
    private val left = FrameLayout(host)
    private val right = FrameLayout(host)
    private var opened = 0
    private val slop = ViewConfiguration.get(host).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f
    private var initial = 0f
    private var dragging = false
    private var vertical = false

    init {
        setBackgroundColor(0xfff1f1f1.toInt())
        addView(left, -1, -1)
        addView(right, -1, -1)
        addView(front, -1, -1)
        show(0)
        front.setOnTouchListener { v, e ->
            if (!enabled()) return@setOnTouchListener false
            val dx = e.rawX - startX
            val dy = e.rawY - startY
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (opened == 0) select(null)
                    v.animate().cancel()
                    initial = v.translationX
                    startX = e.rawX
                    startY = e.rawY
                    dragging = false
                    vertical = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && !vertical && maxOf(abs(dx), abs(dy)) > slop) {
                        vertical = abs(dy) >= abs(dx)
                        if (!vertical) {
                            dragging = true
                            v.cancelLongPress()
                            v.isPressed = false
                            parent.requestDisallowInterceptTouchEvent(true)
                        }
                    }
                    if (dragging) {
                        v.translationX =
                            (initial + dx).coerceIn(-host.px(200).toFloat(), host.px(665).toFloat())
                        show(v.translationX.toInt())
                        return@setOnTouchListener true
                    }
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    if (dragging || opened != 0 || initial != 0f) {
                        v.cancelLongPress()
                        v.isPressed = false
                        val target =
                            if (dragging && e.actionMasked == MotionEvent.ACTION_UP)
                                swipeTarget(v.translationX, host.px(200), host.px(665))
                            else 0
                        if (target == 0) {
                            close()
                            select(null)
                        } else {
                            select(this)
                            settle(target)
                        }
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }
    }

    fun button(key: String, desc: String, x: Int, size: Int = 90, go: () -> Unit) {
        val panel = if (x < 665) left else right
        panel.addView(
            host.icon(key, desc) {
                if (opened != 0) {
                    select(null)
                    go()
                }
            },
            LayoutParams(host.px(size), host.px(size), Gravity.CENTER_VERTICAL or Gravity.START)
                .apply { leftMargin = host.px(x) },
        )
    }

    private fun show(offset: Int) {
        // The original right swipe leaves a five-pixel inset inside the row at x665.
        val inset = if (offset > 0) host.px(5) else 0
        if (front.paddingLeft != inset) front.setPadding(inset, 0, 0, 0)
        left.visibility = if (offset > 0) VISIBLE else INVISIBLE
        right.visibility = if (offset < 0) VISIBLE else INVISIBLE
    }

    private fun settle(target: Int) {
        opened = target
        if (target != 0) show(target)
        front
            .animate()
            .translationX(target.toFloat())
            .setDuration(if (target == 0) 350L else 200L)
            .withEndAction { show(opened) }
            .start()
    }

    fun close() = settle(0)
}

internal fun swipeTarget(offset: Float, muteWidth: Int, actionsWidth: Int) =
    when {
        offset < -muteWidth / 2f -> -muteWidth
        offset > actionsWidth / 2f -> actionsWidth
        else -> 0
    }
