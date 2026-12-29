package org.smartiscan.email

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import android.widget.RelativeLayout

internal fun MailActivity.divider() =
    View(this).apply { setBackgroundColor(0xfff1f1f1.toInt()) }.also { append(it, 3, 0) }

internal enum class MailSymbol {
    EDIT,
    PLUS,
    COLLAPSE,
    SEND,
    DOWN,
    TASK,
    TOOLS,
}

// Fallback artwork uses the same 90 design pixel target as the title bar.
internal fun MailActivity.symbol(symbol: MailSymbol, description: String, click: () -> Unit): View =
    object : View(this) {
        private val ink =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                strokeWidth = 4f
                color = 0xff929292.toInt()
            }
        private val path = Path()

        init {
            layoutParams = RelativeLayout.LayoutParams(px(90), px(90))
            contentDescription = description
            setOnClickListener { click() }
        }

        private var themed = false

        init {
            val key =
                when (symbol) {
                    MailSymbol.PLUS -> "bubble_add"
                    MailSymbol.SEND -> "light_send"
                    MailSymbol.TASK -> "calendar"
                    MailSymbol.TOOLS -> "boom"
                    MailSymbol.COLLAPSE -> "minimize"
                    else -> null
                }
            if (key != null)
                bindWhileAttached(this) {
                    background = theme.getDrawable("app.email." + key)
                    themed = background != null
                    invalidate()
                }
        }

        override fun onDraw(canvas: Canvas) {
            if (themed) return
            canvas.save()
            canvas.translate(width / 2f, height / 2f)
            val unit = px(90) / 90f
            canvas.scale(unit, unit)
            ink.alpha = if (isPressed) 145 else 255
            when (symbol) {
                MailSymbol.EDIT ->
                    for (y in listOf(-14f, 0f, 14f)) {
                        canvas.drawLine(-5f, y, 19f, y, ink)
                        canvas.drawLine(-19f, y, -16f, y + 3f, ink)
                        canvas.drawLine(-16f, y + 3f, -11f, y - 3f, ink)
                    }
                MailSymbol.PLUS -> {
                    ink.strokeWidth = 2f
                    ink.color = 0xffe0e0e0.toInt()
                    canvas.drawCircle(0f, 0f, 36f, ink)
                    ink.strokeWidth = 5f
                    ink.color = 0xff929292.toInt()
                    canvas.drawLine(-14f, 0f, 14f, 0f, ink)
                    canvas.drawLine(0f, -14f, 0f, 14f, ink)
                }
                MailSymbol.DOWN -> {
                    ink.color = 0xffcccccc.toInt()
                    ink.strokeWidth = 5f
                    canvas.drawLine(-9f, -4f, 0f, 5f, ink)
                    canvas.drawLine(0f, 5f, 9f, -4f, ink)
                }
                MailSymbol.COLLAPSE -> {
                    canvas.drawRect(-20f, -15f, 20f, 15f, ink)
                    canvas.drawLine(0f, 15f, 0f, 0f, ink)
                    canvas.drawLine(0f, 0f, 18f, 0f, ink)
                    canvas.drawLine(7f, 0f, 12f, 6f, ink)
                    canvas.drawLine(12f, 6f, 17f, 0f, ink)
                }
                MailSymbol.SEND -> {
                    ink.style = Paint.Style.FILL
                    ink.color = 0xffe7edfd.toInt()
                    canvas.drawRoundRect(-45f, -38f, 45f, 38f, 15f, 15f, ink)
                    ink.style = Paint.Style.STROKE
                    ink.strokeWidth = 3.5f
                    ink.color = 0xff5c89f2.toInt()
                    path.reset()
                    path.moveTo(-20f, -5f)
                    path.lineTo(20f, -16f)
                    path.lineTo(10f, 17f)
                    path.lineTo(-3f, 6f)
                    path.lineTo(-7f, 14f)
                    path.lineTo(-7f, 2f)
                    path.close()
                    path.moveTo(-7f, 2f)
                    path.lineTo(20f, -16f)
                    canvas.drawPath(path, ink)
                }
                MailSymbol.TASK -> {
                    canvas.drawRect(-18f, -15f, 18f, 18f, ink)
                    canvas.drawLine(-18f, -6f, 18f, -6f, ink)
                    for (x in listOf(-9f, 0f, 9f)) {
                        canvas.drawLine(x, -19f, x, -12f, ink)
                        canvas.drawPoint(x, 5f, ink)
                    }
                }
                MailSymbol.TOOLS -> {
                    ink.color = 0xffc7c7c7.toInt()
                    ink.strokeWidth = 3f
                    ink.style = Paint.Style.FILL
                    canvas.drawCircle(0f, 0f, 13f, ink)
                    repeat(12) {
                        canvas.rotate(30f)
                        canvas.drawLine(17f, 0f, 20f, 0f, ink)
                    }
                }
            }
            canvas.restore()
        }
    }

internal fun MailActivity.boomButton() = symbol(MailSymbol.TOOLS, "大爆炸") { tip("未安装大爆炸") }
