package org.smartiscan.email

import android.app.Dialog
import android.graphics.drawable.ColorDrawable
import android.view.*
import android.widget.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import org.smartiscan.ui.widget.NumberPicker
import org.smartiscan.ui.widget.TitleBar

internal fun deliveryTime(day: LocalDate, hour: Int, minute: Int, zone: ZoneId, now: Long): Long? {
    if (day.year > 2037) return null
    val local = day.atTime(hour, minute)
    return zone.rules
        .getValidOffsets(local)
        .map { local.toInstant(it).toEpochMilli() }
        .firstOrNull { it > now }
}

internal fun MailActivity.delayPicker(previous: Long, done: (Long) -> Unit) {
    val zone = ZoneId.systemDefault()
    val initial = Instant.ofEpochMilli(maxOf(previous, System.currentTimeMillis())).atZone(zone)
    val today = LocalDate.now(zone)
    val days = ChronoUnit.DAYS.between(today, LocalDate.of(2037, 12, 31)).toInt()
    if (days < 0) return tip("已超过定时发送日期范围")
    val dialog = Dialog(this, android.R.style.Theme_DeviceDefault_Light_Dialog_NoActionBar)
    val panel = vertical()
    val title = TitleBar(this)
    title.setTitle("定时发送")
    panel.addView(title, -1, px(120))
    val wheels = horizontal()
    bindWhileAttached(wheels) {
        wheels.background = theme.getDrawable("widget.picker.bg") ?: ColorDrawable(-1)
    }
    panel.addView(wheels, -1, px(550))
    val dateFormat = DateTimeFormatter.ofPattern("yyyy/MM/dd")
    fun picker(label: String, max: Int, start: Int, date: Boolean = false): NumberPicker {
        if (wheels.childCount > 0) {
            val divider = View(this)
            bindWhileAttached(divider) {
                divider.setBackgroundColor(theme.getColor("widget.picker.divider", 0x0c000000))
            }
            wheels.addView(divider, org.smartiscan.ui.Design.px(this, 2.5f), -1)
        }
        val wheel = NumberPicker(this)
        wheel.contentDescription = label
        wheel.maxValue = max
        wheel.wrapSelectorWheel = !date
        if (date)
            wheel.setFormatter(
                object : NumberPicker.Formatter {
                    override fun format(value: Int) =
                        today.plusDays(value.toLong()).format(dateFormat)
                }
            )
        else wheel.setTwoDigitFormat()
        wheel.setTextSize(px(40), px(45))
        wheel.setValue(start)
        wheels.addView(wheel, LinearLayout.LayoutParams(0, -1, 1f))
        return wheel
    }
    val day =
        picker("日期", days, ChronoUnit.DAYS.between(today, initial.toLocalDate()).toInt(), true)
    val hour = picker("小时", 23, initial.hour)
    val minute = picker("分钟", 59, initial.minute)
    title.addLeftIcon("widget.menu.cancel").apply {
        contentDescription = "取消"
        setOnClickListener { dialog.dismiss() }
    }
    title.addRightIcon("widget.titlebar.complete").apply {
        contentDescription = "完成"
        setOnClickListener {
            val picked =
                deliveryTime(
                    today.plusDays(day.getValue().toLong()),
                    hour.getValue(),
                    minute.getValue(),
                    zone,
                    System.currentTimeMillis(),
                )
            if (picked == null) tip("定时发送时间需晚于当前时间")
            else {
                dialog.dismiss()
                done(picked)
            }
        }
    }
    dialog.setContentView(panel)
    dialog.window?.apply {
        setGravity(Gravity.BOTTOM)
        setBackgroundDrawable(ColorDrawable(0))
        setWindowAnimations(android.R.style.Animation_InputMethod)
    }
    dialog.show()
    dialog.window?.setLayout(-1, -2)
}

internal fun MailActivity.delayTrigger(send: View, choose: () -> Unit) {
    var window: PopupWindow? = null
    var held = false
    val pos = IntArray(2)
    fun hit(e: MotionEvent) =
        e.rawX - pos[0] in 0f..px(90).toFloat() &&
            e.rawY - pos[1] in px(75).toFloat()..px(218).toFloat()
    fun release(e: MotionEvent) {
        val pick = e.actionMasked == MotionEvent.ACTION_UP && hit(e)
        window?.dismiss()
        if (pick) choose()
    }
    send.setOnLongClickListener {
        held = true
        send.getLocationOnScreen(pos)
        val target =
            label("定时", 30f).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                setPadding(0, 0, 0, px(35))
                contentDescription = "定时发送"
            }
        target.background =
            theme.getDrawable("app.email.timer_long")?.also { target.text = "" }
                ?: ColorDrawable(-1)
        val popup = PopupWindow(target, px(90), px(218), true)
        window = popup
        popup.isOutsideTouchable = true
        popup.setBackgroundDrawable(ColorDrawable(0))
        popup.setOnDismissListener { window = null }
        target.setOnClickListener {
            popup.dismiss()
            choose()
        }
        target.setOnTouchListener { _, e ->
            target.isPressed = hit(e)
            if (
                e.actionMasked == MotionEvent.ACTION_UP ||
                    e.actionMasked == MotionEvent.ACTION_CANCEL
            )
                release(e)
            true
        }
        popup.showAtLocation(send, Gravity.TOP or Gravity.START, pos[0], pos[1])
        true
    }
    send.setOnTouchListener { v, e ->
        if (e.actionMasked == MotionEvent.ACTION_DOWN) held = false
        if (!held) return@setOnTouchListener false
        window?.contentView?.isPressed = hit(e)
        if (
            e.actionMasked == MotionEvent.ACTION_CANCEL || e.actionMasked == MotionEvent.ACTION_UP
        ) {
            v.isPressed = false
            // Leaving the finger at the original button keeps the lower target tappable.
            if (e.actionMasked == MotionEvent.ACTION_UP && e.rawY - pos[1] >= px(75)) release(e)
            else if (
                e.actionMasked == MotionEvent.ACTION_UP &&
                    (e.rawY < pos[1] || e.rawX - pos[0] !in 0f..v.width.toFloat())
            )
                window?.dismiss()
        }
        true
    }
    send.addOnAttachStateChangeListener(
        object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}

            override fun onViewDetachedFromWindow(v: View) {
                window?.dismiss()
            }
        }
    )
}
