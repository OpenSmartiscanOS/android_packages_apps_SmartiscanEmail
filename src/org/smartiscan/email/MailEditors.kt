package org.smartiscan.email

import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.LinearLayout
import org.smartiscan.ui.widget.TextField

// LabelEditor and SimpleEditor use editor_bg_*, including their own internal seams.
internal fun MailActivity.editorStyle(line: LinearLayout, position: String, right: Int = 15) {
    bind {
        val top = position == "top" || position == "single"
        val bottom = position == "bottom" || position == "single"
        val radius = px(18).toFloat()
        line.background =
            theme.getDrawable("app.email.editor_" + position)
                ?: GradientDrawable().apply {
                    setColor(-1)
                    setStroke(px(1), 0xffdddddd.toInt())
                    cornerRadii = FloatArray(8) { if (if (it < 4) top else bottom) radius else 0f }
                }
        line.setPadding(
            px(45),
            if (position == "single") px(2) else 0,
            px(right),
            if (bottom) px(2) else 0,
        )
    }
}

internal fun MailActivity.clearButton(line: LinearLayout, field: TextField) {
    val clear =
        label("⊗", 42f, 0xffaaaaaa.toInt()).apply {
            gravity = android.view.Gravity.CENTER
            contentDescription = "清空"
            setOnClickListener { field.text?.clear() }
        }
    line.addView(clear, px(80), px(52))
    fun update() {
        clear.visibility = if (field.hasFocus() && field.length() > 0) View.VISIBLE else View.GONE
    }
    field.onFocusChangeListener = View.OnFocusChangeListener { _, _ -> update() }
    field.changed { update() }
    update()
}
