package ru.kotovsk.iptvremote

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View

/** Круглый индикатор «лампочка»: вкл — зелёная со свечением, выкл — красная с чётким контуром */
class LedView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var on: Boolean? = null
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    /** null — состояние пока неизвестно (нейтрально-серый) */
    fun setState(value: Boolean?) {
        if (on != value) {
            on = value
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 4f
        when (on) {
            true -> {
                val halo = r * 2.2f
                glow.shader = RadialGradient(cx, cy, halo,
                    0x9900E05A.toInt(), 0x0000E05A.toInt(), Shader.TileMode.CLAMP)
                canvas.drawCircle(cx, cy, halo, glow)
                fill.color = 0xFF35E05A.toInt()
                canvas.drawCircle(cx, cy, r, fill)
                stroke.color = 0xB3FFFFFF.toInt()
                stroke.strokeWidth = 1.5f * resources.displayMetrics.density
                canvas.drawCircle(cx, cy, r, stroke)
            }
            false -> {
                fill.color = 0xFFB3261E.toInt()
                canvas.drawCircle(cx, cy, r, fill)
                stroke.color = 0xFFFF5A47.toInt()
                stroke.strokeWidth = 1.5f * resources.displayMetrics.density
                canvas.drawCircle(cx, cy, r, stroke)
            }
            else -> {
                fill.color = 0xFF8A8A8A.toInt()
                canvas.drawCircle(cx, cy, r, fill)
            }
        }
    }
}
