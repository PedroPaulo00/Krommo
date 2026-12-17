package com.figurinhas.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.max
import kotlin.math.min

/** Recorte quadrado: a própria view é a área recortada. Arrastar move, pinça dá zoom. */
class CropView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private var bitmap: Bitmap? = null
    private val matrix = Matrix()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    // posição da imagem em pixels da view
    private var scale = 1f
    private var x = 0f
    private var y = 0f

    private val zoom = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val min = minScale()
            val next = (scale * d.scaleFactor).coerceIn(min, min * 8)
            // mantém fixo o ponto entre os dedos
            x = d.focusX - (d.focusX - x) * next / scale
            y = d.focusY - (d.focusY - y) * next / scale
            scale = next
            update()
            return true
        }
    })

    private val drag = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            x -= dx
            y -= dy
            update()
            return true
        }
    })

    fun setImage(image: Bitmap?) {
        bitmap = image
        reset()
    }

    /** O que está visível, em size x size. */
    fun crop(size: Int): Bitmap {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.scale(size.toFloat() / width, size.toFloat() / width)
        bitmap?.let { canvas.drawBitmap(it, matrix, paint) }
        return out
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val side = min(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec))
        setMeasuredDimension(side, side)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = reset()

    override fun onDraw(canvas: Canvas) {
        bitmap?.let { canvas.drawBitmap(it, matrix, paint) }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        zoom.onTouchEvent(event)
        drag.onTouchEvent(event)
        return true
    }

    // a imagem sempre cobre o quadrado inteiro
    private fun minScale() = bitmap?.let { max(width.toFloat() / it.width, height.toFloat() / it.height) } ?: 1f

    private fun reset() {
        val b = bitmap
        if (b != null) {
            scale = minScale()
            x = (width - b.width * scale) / 2
            y = (height - b.height * scale) / 2
            update()
        } else invalidate()
    }

    private fun update() {
        val b = bitmap ?: return
        x = x.coerceIn(min(0f, width - b.width * scale), 0f)
        y = y.coerceIn(min(0f, height - b.height * scale), 0f)
        matrix.setScale(scale, scale)
        matrix.postTranslate(x, y)
        invalidate()
    }
}
