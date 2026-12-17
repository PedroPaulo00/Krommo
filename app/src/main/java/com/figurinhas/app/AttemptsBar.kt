package com.figurinhas.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/** Uma fatia por tentativa possível da conversão; a tentativa em andamento pulsa. */
class AttemptsBar(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val filled = context.getColor(R.color.accent)
    private val empty = context.getColor(R.color.outline)
    private var glow = 1f

    private val pulse = ValueAnimator.ofFloat(1f, 0.35f).apply {
        duration = 700
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        addUpdateListener {
            glow = it.animatedValue as Float
            invalidate()
        }
    }

    var total = 1

    /** Tentativa em andamento, a partir de 1; 0 antes de começar. */
    var current = 0
        set(value) {
            field = value
            if (value == 0) pulse.cancel() else if (!pulse.isStarted) pulse.start()
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        val gap = 3 * resources.displayMetrics.density
        val slice = (width - gap * (total - 1)) / total
        val radius = height / 2f
        for (i in 0 until total) {
            paint.color = if (i < current) filled else empty
            if (i == current - 1) paint.alpha = (glow * 255).toInt()
            val left = i * (slice + gap)
            canvas.drawRoundRect(left, 0f, left + slice, height.toFloat(), radius, radius, paint)
        }
    }

    override fun onDetachedFromWindow() {
        pulse.cancel()
        super.onDetachedFromWindow()
    }
}
