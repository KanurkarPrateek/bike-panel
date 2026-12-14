package dev.bikepanel

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.roundToInt

/** Horizontal lean bar: centre is upright, left/right fill shows the current lean, with the ride's max at each end. */
class LeanView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var lean = 0f       // degrees, negative = left
    private var maxLeft = 0f
    private var maxRight = 0f
    private val range = 50f

    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#262C35") }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFB020") }
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#7D8794") }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#ECEFF3")
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }
    private val rect = RectF()

    fun set(leanDeg: Float, maxL: Float, maxR: Float) {
        lean = leanDeg; maxLeft = maxL; maxRight = maxR
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val w = width.toFloat()
        val h = height.toFloat()
        textPaint.textSize = h * 0.5f
        val labelW = textPaint.measureText("R 00°") + 8 * d
        val left = labelW
        val right = w - labelW
        val cx = (left + right) / 2f
        val barH = h * 0.28f
        val top = (h - barH) / 2f

        rect.set(left, top, right, top + barH)
        canvas.drawRoundRect(rect, barH / 2, barH / 2, track)

        val half = (right - left) / 2f
        val x = cx + (lean / range).coerceIn(-1f, 1f) * half
        rect.set(minOf(cx, x), top, maxOf(cx, x), top + barH)
        canvas.drawRoundRect(rect, barH / 2, barH / 2, fill)

        // Max-lean markers.
        val ml = cx - (maxLeft / range).coerceIn(0f, 1f) * half
        val mr = cx + (maxRight / range).coerceIn(0f, 1f) * half
        canvas.drawRect(ml - 1.5f * d, top - 4 * d, ml + 1.5f * d, top + barH + 4 * d, mark)
        canvas.drawRect(mr - 1.5f * d, top - 4 * d, mr + 1.5f * d, top + barH + 4 * d, mark)
        canvas.drawRect(cx - 1f * d, top - 2 * d, cx + 1f * d, top + barH + 2 * d, mark)

        val ty = h / 2f + textPaint.textSize * 0.35f
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("L ${maxLeft.roundToInt()}°", 2 * d, ty, textPaint)
        textPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("R ${maxRight.roundToInt()}°", w - 2 * d, ty, textPaint)

        // Current angle above the bar centre when leaning noticeably.
        if (abs(lean) >= 3f) {
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.textSize = h * 0.42f
            canvas.drawText("${abs(lean).roundToInt()}°", x, top - 3 * d, textPaint)
        }
    }
}
