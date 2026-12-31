package app.worktime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View

/** Полоса одного дня: синим время на работе, светлым отсутствие. */
class DayBar @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private var work: Pair<Float, Float>? = null
    private var gaps: List<Pair<Float, Float>> = emptyList()

    private var weekend = false

    /** Доли ширины от 0 до 1 */
    fun set(work: Pair<Float, Float>?, gaps: List<Pair<Float, Float>>, weekend: Boolean) {
        this.weekend = weekend
        this.work = work
        this.gaps = gaps
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = h / 2
        clip.reset()
        clip.addRoundRect(0f, 0f, w, h, r, r, Path.Direction.CW)
        canvas.clipPath(clip)
        paint.color = context.getColor(if (weekend) R.color.weekend_track else R.color.divider)
        canvas.drawRect(0f, 0f, w, h, paint)
        val (a, b) = work ?: return
        paint.color = context.getColor(if (weekend) R.color.weekend else R.color.accent)
        canvas.drawRoundRect(a * w, 0f, maxOf(b * w, a * w + h), h, r, r, paint)
        paint.color = context.getColor(if (weekend) R.color.weekend_away else R.color.accent_disabled)
        for ((s, e) in gaps) canvas.drawRect(s * w, 0f, e * w, h, paint)
    }
}
