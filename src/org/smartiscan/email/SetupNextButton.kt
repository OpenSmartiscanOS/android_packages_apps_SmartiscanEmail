package org.smartiscan.email

import android.content.Context
import android.text.Layout
import android.view.View
import org.smartiscan.ui.widget.SmallButton
import kotlin.math.ceil

/** AccountSetupBasics keeps the complete label inside its 185 design-pixel title button. */
internal class SetupNextButton(context: Context) : SmallButton(context) {
    init {
        text = "下一步"
        buttonStyle = Style.HIGHLIGHT
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (View.MeasureSpec.getMode(widthMeasureSpec) == View.MeasureSpec.EXACTLY) {
            val width = View.MeasureSpec.getSize(widthMeasureSpec)
            val textWidth = ceil(Layout.getDesiredWidth(text, paint).toDouble()).toInt()
            // The theme's 9-patch padding can round up on both sides. Preserve the title-bar
            // bounds and text size while reserving room for all three characters. The theme
            // reapplies its original padding before measuring after a theme change.
            val (left, right) = setupButtonPadding(width, textWidth, paddingLeft, paddingRight)
            if (left != paddingLeft || right != paddingRight)
                setPadding(left, paddingTop, right, paddingBottom)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

internal fun setupButtonPadding(width: Int, textWidth: Int, left: Int, right: Int): Pair<Int, Int> {
    require(width >= 0 && textWidth >= 0 && left >= 0 && right >= 0)
    val padding = left.toLong() + right
    val available = (width - textWidth).coerceAtLeast(0)
    if (padding <= available) return left to right
    val fittedLeft = (left.toLong() * available / padding).toInt()
    return fittedLeft to available - fittedLeft
}
