package com.figurinhas.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.content.res.ResourcesCompat
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Fontes do texto; as do sistema não aumentam o app. */
enum class LayerFont(val label: Int) {
    ROUND(R.string.font_round), HEAVY(R.string.font_heavy), SCRIPT(R.string.font_script), SERIF(R.string.font_serif);

    fun typeface(context: Context): Typeface = when (this) {
        ROUND -> ResourcesCompat.getFont(context, R.font.bricolage_bold) ?: Typeface.DEFAULT_BOLD
        HEAVY -> Typeface.create("sans-serif-black", Typeface.NORMAL)
        SCRIPT -> Typeface.create("cursive", Typeface.BOLD)
        SERIF -> Typeface.create(Typeface.SERIF, Typeface.BOLD)
    }
}

/**
 * Texto ou emoji solto sobre a figurinha. As medidas são da figurinha final (512x512), então o que
 * aparece na tela é o que é salvo, em qualquer tamanho de tela.
 */
class Layer(val emoji: Boolean, val text: String, val color: Int, val outline: Boolean, val font: LayerFont) {
    var x = OverlayView.SIDE / 2
    var y = OverlayView.SIDE / 2
    var scale = 1f
    var angle = 0f

    /** Mesma posição, tamanho e giro, com outro conteúdo. */
    fun placedAs(other: Layer) = apply {
        x = other.x
        y = other.y
        scale = other.scale
        angle = other.angle
    }
}

/**
 * Camada de textos e emojis por cima do recorte. Arrastar move, dois dedos mudam o tamanho e giram, tocar
 * edita. Toques fora dos itens passam para o recorte que está embaixo.
 */
class OverlayView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    /** Item tocado sem arrastar. */
    var onEdit: (Layer) -> Unit = {}

    private class Entry(val layer: Layer, val layout: StaticLayout)

    private val entries = ArrayList<Entry>()
    private var active: Entry? = null
    private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = context.getColor(R.color.accent)
    }

    // gesto em andamento: centro, distância e ângulo dos dedos no último evento
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var moved = false
    private var lastX = 0f
    private var lastY = 0f
    private var lastSpan = 0f
    private var lastTurn = 0f
    private var turn = 0f // giro pedido pelos dedos, antes de grudar nos ângulos retos

    val isEmpty get() = entries.isEmpty()

    fun add(layer: Layer) {
        entries += entry(layer)
        invalidate()
    }

    fun replace(old: Layer, new: Layer) {
        val i = entries.indexOfFirst { it.layer === old }
        if (i >= 0) entries[i] = entry(new.placedAs(old))
        invalidate()
    }

    fun remove(layer: Layer) {
        entries.removeAll { it.layer === layer }
        invalidate()
    }

    fun clear() {
        entries.clear()
        active = null
        invalidate()
    }

    /** Desenha os itens num bitmap quadrado (a figurinha). */
    fun drawOn(bitmap: Bitmap) = drawLayers(Canvas(bitmap), bitmap.width)

    /** Só os itens, com fundo transparente; null se não houver nenhum. */
    fun render(size: Int): Bitmap? {
        if (isEmpty) return null
        return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also(::drawOn)
    }

    private fun entry(layer: Layer): Entry {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = layer.font.typeface(context)
            textSize = if (layer.emoji) EMOJI_SIZE else TEXT_SIZE
            strokeJoin = Paint.Join.ROUND
            strokeWidth = textSize * 0.17f
        }
        // quebra linhas para caber na largura; a caixa tem só a largura do texto
        val limit = SIDE * 0.9f
        val wide = layer.text.split('\n').maxOf { Layout.getDesiredWidth(it, paint) }
        var layout = layout(layer.text, paint, ceil(min(wide, limit)).toInt())
        if (wide > limit) {
            val used = (0 until layout.lineCount).maxOf { layout.getLineWidth(it) }
            layout = layout(layer.text, paint, ceil(used).toInt() + 1)
        }
        // texto muito comprido entra menor, para não nascer maior que a figurinha
        if (layer.scale == 1f && layout.height > limit) layer.scale = limit / layout.height
        return Entry(layer, layout)
    }

    private fun layout(text: String, paint: TextPaint, width: Int) =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, max(1, width))
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .build()

    private fun drawLayers(canvas: Canvas, side: Int) {
        canvas.save()
        canvas.scale(side / SIDE, side / SIDE)
        for (e in entries) {
            canvas.save()
            place(canvas, e)
            val paint = e.layout.paint
            if (e.layer.outline) {
                paint.style = Paint.Style.STROKE
                paint.color = if (isLight(e.layer.color)) Color.BLACK else Color.WHITE
                e.layout.draw(canvas)
            }
            paint.style = Paint.Style.FILL
            paint.color = e.layer.color
            e.layout.draw(canvas)
            canvas.restore()
        }
        canvas.restore()
    }

    private fun place(canvas: Canvas, e: Entry) {
        canvas.translate(e.layer.x, e.layer.y)
        canvas.rotate(e.layer.angle)
        canvas.scale(e.layer.scale, e.layer.scale)
        canvas.translate(-e.layout.width / 2f, -e.layout.height / 2f)
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val side = min(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec))
        setMeasuredDimension(side, side)
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0) return
        drawLayers(canvas, width)
        val e = active ?: return
        // contorno do item enquanto o dedo está nele (não vai para a figurinha)
        canvas.save()
        canvas.scale(width / SIDE, width / SIDE)
        place(canvas, e)
        frame.strokeWidth = 2 * resources.displayMetrics.density * SIDE / width / e.layer.scale
        val pad = PAD / e.layer.scale
        canvas.drawRect(-pad, -pad, e.layout.width + pad, e.layout.height + pad, frame)
        canvas.restore()
    }

    /** O item de cima que contém o ponto (em pixels da view), com folga para itens pequenos. */
    private fun hit(px: Float, py: Float): Entry? {
        val unit = SIDE / width
        val minHalf = 24 * resources.displayMetrics.density * unit
        return entries.lastOrNull { e ->
            val dx = px * unit - e.layer.x
            val dy = py * unit - e.layer.y
            val a = Math.toRadians(-e.layer.angle.toDouble())
            val x = dx * cos(a) - dy * sin(a)
            val y = dx * sin(a) + dy * cos(a)
            abs(x) <= max(minHalf, e.layout.width * e.layer.scale / 2f + PAD) &&
                abs(y) <= max(minHalf, e.layout.height * e.layer.scale / 2f + PAD)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return true // convertendo: nem os itens nem o recorte mudam
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val e = hit(event.x, event.y) ?: return false
                active = e
                // o item tocado vem para a frente
                entries.remove(e)
                entries.add(e)
                downX = event.x
                downY = event.y
                moved = false
                turn = e.layer.angle
                track(event)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                moved = true
                track(event)
            }
            MotionEvent.ACTION_POINTER_UP -> track(event, skip = event.actionIndex)
            MotionEvent.ACTION_MOVE -> {
                if (!moved && hypot(event.x - downX, event.y - downY) > slop) {
                    moved = true
                    track(event) // sem salto ao passar da folga
                }
                if (moved) active?.layer?.let { transform(it, event) }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val e = active
                active = null
                if (e != null && !moved && event.actionMasked == MotionEvent.ACTION_UP) onEdit(e.layer)
            }
        }
        invalidate()
        return true
    }

    private fun transform(layer: Layer, event: MotionEvent) {
        val x = lastX
        val y = lastY
        val span = lastSpan
        val angle = lastTurn
        track(event)
        val unit = SIDE / width
        // o centro não sai da figurinha: sempre dá para pegar o item de volta
        layer.x = (layer.x + (lastX - x) * unit).coerceIn(0f, SIDE)
        layer.y = (layer.y + (lastY - y) * unit).coerceIn(0f, SIDE)
        if (event.pointerCount < 2 || span <= 0f) return
        layer.scale = (layer.scale * lastSpan / span).coerceIn(0.25f, 6f)
        var delta = lastTurn - angle
        if (delta > 180) delta -= 360 else if (delta < -180) delta += 360
        turn += delta
        // gruda nos ângulos retos
        val right = (turn / 90).roundToInt() * 90f
        layer.angle = if (abs(turn - right) < 5) right else turn
    }

    /** Guarda centro, distância e ângulo dos dedos, sem contar o dedo [skip], que está saindo. */
    private fun track(event: MotionEvent, skip: Int = -1) {
        val fingers = (0 until event.pointerCount).filter { it != skip }
        lastX = fingers.map { event.getX(it) }.average().toFloat()
        lastY = fingers.map { event.getY(it) }.average().toFloat()
        if (fingers.size < 2) {
            lastSpan = 0f
            return
        }
        val dx = event.getX(fingers[1]) - event.getX(fingers[0])
        val dy = event.getY(fingers[1]) - event.getY(fingers[0])
        lastSpan = hypot(dx, dy)
        lastTurn = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
    }

    companion object {
        /** Lado da figurinha; todas as medidas dos itens usam essa escala. */
        const val SIDE = 512f
        private const val TEXT_SIZE = 76f
        private const val EMOJI_SIZE = 130f
        private const val PAD = 10f

        fun isLight(color: Int) =
            0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color) > 110
    }
}
