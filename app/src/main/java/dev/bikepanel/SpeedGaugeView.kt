package dev.bikepanel

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Big round speedometer: a 240° arc with the speed as a large number in the middle. */
class SpeedGaugeView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    var maxSpeed = 160f
    /** Above this the arc and number turn red. */
    var warnSpeed = 100f

    private var speed = 0f          // what is drawn (smoothed)
    private var target = 0f         // latest reading

    private val startAngle = 150f
    private val sweep = 240f

    private val accent = Color.parseColor("#FFB020")
    private val warn = Color.parseColor("#FF5A4E")
    private val track = Color.parseColor("#262C35")
    private val text = Color.parseColor("#ECEFF3")
    private val dim = Color.parseColor("#7D8794")

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = dim; strokeCap = Paint.Cap.ROUND }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = dim; textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
    }
    private val speedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = text; textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = dim; textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val oval = RectF()

    fun setSpeed(kmh: Float) {
        target = kmh.coerceIn(0f, maxSpeed)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        // Ease toward the target so the needle doesn't jump between GPS fixes.
        speed += (target - speed) * 0.25f
        if (kotlin.math.abs(target - speed) > 0.05f) postInvalidateOnAnimation() else speed = target

        val w = width.toFloat()
        val h = height.toFloat() - 30f * resources.displayMetrics.density   // leave room for lean bar
        val size = min(w, h * 1.12f)
        val stroke = size * 0.06f
        val r = size / 2f - stroke
        val cx = w / 2f
        val cy = h / 2f + size * 0.06f
        oval.set(cx - r, cy - r, cx + r, cy + r)

        arcPaint.strokeWidth = stroke
        arcPaint.color = track
        canvas.drawArc(oval, startAngle, sweep, false, arcPaint)

        val over = speed >= warnSpeed
        arcPaint.color = if (over) warn else accent
        canvas.drawArc(oval, startAngle, sweep * (speed / maxSpeed), false, arcPaint)

        // Ticks and labels.
        labelPaint.textSize = size * 0.065f
        val steps = (maxSpeed / 10).toInt()
        for (i in 0..steps) {
            val v = i * 10f
            val a = Math.toRadians((startAngle + sweep * v / maxSpeed).toDouble())
            val major = i % 2 == 0
            val r1 = r - stroke * 0.9f
            val r2 = r1 - if (major) stroke * 0.8f else stroke * 0.4f
            tickPaint.strokeWidth = if (major) stroke * 0.18f else stroke * 0.1f
            canvas.drawLine(
                cx + r1 * cos(a).toFloat(), cy + r1 * sin(a).toFloat(),
                cx + r2 * cos(a).toFloat(), cy + r2 * sin(a).toFloat(), tickPaint
            )
            if (major) {
                val rl = r2 - labelPaint.textSize * 0.9f
                canvas.drawText(
                    v.roundToInt().toString(),
                    cx + rl * cos(a).toFloat(),
                    cy + rl * sin(a).toFloat() + labelPaint.textSize * 0.35f,
                    labelPaint
                )
            }
        }

        speedPaint.textSize = size * 0.30f
        speedPaint.color = if (over) warn else text
        canvas.drawText(target.roundToInt().toString(), cx, cy + speedPaint.textSize * 0.32f, speedPaint)
        unitPaint.textSize = size * 0.065f
        canvas.drawText("km/h", cx, cy + speedPaint.textSize * 0.32f + unitPaint.textSize * 1.6f, unitPaint)
    }
}
