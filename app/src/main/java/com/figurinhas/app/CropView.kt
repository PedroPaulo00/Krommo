package com.figurinhas.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Recorte quadrado: a própria view é a área recortada. Arrastar move, pinça dá zoom. */
class CropView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private var bitmap: Bitmap? = null
    private val matrix = Matrix()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    // posição da imagem em pixels da view
    private var scale = 1f
    private var x = 0f
    private var y = 0f
    private var lastSide = 0

    private val zoom = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val min = minScale()
            val next = (scale * d.scaleFactor).coerceIn(min, min * if (loose) 16 else 8)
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

    // recortada do fundo: pode ficar menor que o quadrado, com transparência em volta
    private var loose = false

    // contorno branco: a silhueta da imagem desenhada em volta dela
    private var silhouette: Bitmap? = null
    private val white = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    fun setImage(image: Bitmap?) {
        bitmap = image
        loose = false
        silhouette = null
        reset()
    }

    /** Imagem com o fundo já removido; entra inteira, com folga em volta. */
    fun setCutout(image: Bitmap, outline: Boolean) {
        bitmap = image
        loose = true
        setOutline(outline)
        reset()
    }

    /** Contorno branco, só para imagem sem fundo. */
    fun setOutline(on: Boolean) {
        silhouette = if (on && loose) bitmap?.extractAlpha() else null
        invalidate()
    }

    /** Troca a imagem por outra de mesma proporção (outro quadro do vídeo), mantendo o recorte. */
    fun swapImage(image: Bitmap) {
        val keep = cropRegion()
        bitmap = image
        reset()
        if (keep != null) {
            scale = (width / (keep.w * image.width)).coerceAtLeast(minScale())
            x = -keep.x * image.width * scale
            y = -keep.y * image.height * scale
            update()
        }
    }

    val hasImage get() = bitmap != null

    /** Chamado a cada mudança de posição, zoom ou imagem (o player acompanha). */
    var onChange: (() -> Unit)? = null

    /** Como a imagem é desenhada: matriz (pixels dela -> view) e o tamanho dela; null sem imagem. */
    fun mapping(): Triple<Matrix, Int, Int>? {
        val b = bitmap ?: return null
        return Triple(Matrix(matrix), b.width, b.height)
    }

    /** Esticar: a imagem inteira é achatada até virar um quadrado, sem cortar nada. */
    var stretch = false
        set(value) {
            field = value
            update()
        }

    /** A área que vai para a figurinha, em frações da imagem (0..1), independente da resolução do bitmap. */
    fun region(): CropRegion? {
        if (stretch && bitmap != null) return CropRegion(0f, 0f, 1f, 1f)
        return cropRegion()
    }

    private fun cropRegion(): CropRegion? {
        val b = bitmap ?: return null
        if (width == 0) return null
        val side = width / scale
        val w = (side / b.width).coerceAtMost(1f)
        val h = (side / b.height).coerceAtMost(1f)
        return CropRegion(
            (-x / scale / b.width).coerceIn(0f, 1f - w),
            (-y / scale / b.height).coerceIn(0f, 1f - h),
            w, h,
        )
    }

    /** O que está visível, em size x size. */
    fun crop(size: Int): Bitmap {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.scale(size.toFloat() / width, size.toFloat() / width)
        drawImage(canvas)
        return out
    }

    private fun drawImage(canvas: Canvas) {
        silhouette?.let { mask ->
            val radius = width * OUTLINE
            for (i in 0 until OUTLINE_STEPS) {
                val angle = 2 * Math.PI * i / OUTLINE_STEPS
                canvas.save()
                canvas.translate((radius * cos(angle)).toFloat(), (radius * sin(angle)).toFloat())
                canvas.drawBitmap(mask, matrix, white)
                canvas.restore()
            }
        }
        bitmap?.let { canvas.drawBitmap(it, matrix, paint) }
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val side = min(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec))
        setMeasuredDimension(side, side)
    }

    /** Girar a tela ou abrir o teclado muda o tamanho, não o recorte escolhido. */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (w == 0) return
        if (lastSide == 0) reset() else {
            val ratio = w.toFloat() / lastSide
            scale *= ratio
            x *= ratio
            y *= ratio
            update()
        }
        lastSide = w
    }

    override fun onDraw(canvas: Canvas) = drawImage(canvas)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (stretch) return true
        zoom.onTouchEvent(event)
        drag.onTouchEvent(event)
        return true
    }

    // com fundo a imagem sempre cobre o quadrado inteiro; sem fundo pode encolher até 40% dele
    private fun minScale(): Float {
        val b = bitmap ?: return 1f
        val w = width.toFloat() / b.width
        val h = height.toFloat() / b.height
        return if (loose) min(w, h) * 0.4f else max(w, h)
    }

    private fun reset() {
        val b = bitmap
        if (b != null) {
            scale = if (loose) minScale() / 0.4f * 0.9f else minScale()
            x = (width - b.width * scale) / 2
            y = (height - b.height * scale) / 2
            update()
        } else invalidate()
    }

    private fun update() {
        val b = bitmap ?: return
        if (stretch) {
            matrix.setScale(width.toFloat() / b.width, height.toFloat() / b.height)
            invalidate()
            onChange?.invoke()
            return
        }
        if (loose) {
            // o centro da imagem não sai do quadrado
            x = x.coerceIn(-b.width * scale / 2, width - b.width * scale / 2)
            y = y.coerceIn(-b.height * scale / 2, height - b.height * scale / 2)
        } else {
            x = x.coerceIn(min(0f, width - b.width * scale), 0f)
            y = y.coerceIn(min(0f, height - b.height * scale), 0f)
        }
        matrix.setScale(scale, scale)
        matrix.postTranslate(x, y)
        invalidate()
        onChange?.invoke()
    }

    private companion object {
        // espessura do contorno em relação ao lado da figurinha (~10 px em 512)
        const val OUTLINE = 0.02f
        const val OUTLINE_STEPS = 24
    }
}

/** Recorte quadrado em frações da imagem: canto (x, y) e lados w (da largura) e h (da altura). */
data class CropRegion(val x: Float, val y: Float, val w: Float, val h: Float)
