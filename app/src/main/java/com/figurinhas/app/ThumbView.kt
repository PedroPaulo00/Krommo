package com.figurinhas.app

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.LruCache
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.AbsListView
import android.widget.ImageView
import androidx.annotation.RequiresApi
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.min

/**
 * Miniatura quadrada de uma figurinha; pulsa (skeleton) enquanto a imagem é lida do disco. As animadas se
 * mexem (Android 9+, e só se as animações do sistema estiverem ligadas) e as com som levam um selo.
 */
class ThumbView(context: Context, attrs: AttributeSet?) : ImageView(context, attrs) {
    @Volatile private var file: File? = null

    private val pulse = ObjectAnimator.ofFloat(this, ALPHA, 1f, 0.45f).apply {
        duration = 700
        repeatCount = ObjectAnimator.INFINITE
        repeatMode = ObjectAnimator.REVERSE
    }

    // a imagem aparece por cima do fundo (skeleton) em vez de "pular"
    private val fade = ValueAnimator.ofInt(0, 255).apply {
        duration = 200
        addUpdateListener { imageAlpha = it.animatedValue as Int }
    }

    init {
        clipToOutline = true // usa os cantos do fundo
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        var side = MeasureSpec.getSize(widthMeasureSpec)
        // com altura fixa (prévia do vídeo) o quadrado não passa dela
        if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            side = min(side, MeasureSpec.getSize(heightMeasureSpec))
        }
        setMeasuredDimension(side, side)
    }

    private val soundBadge by lazy { context.getDrawable(R.drawable.ic_sound)!! }
    private var hasSound = false

    // --- figurinha ainda convertendo (ver [Jobs]) ---
    private var pending = false
    private var job: Jobs.State? = null // null com [pending] = na fila (a fila ainda retomando)
    private var spin = 0f
    private val spinner = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 1100
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            spin = it.animatedValue as Float
            invalidate()
        }
    }
    private val veil = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        // fonte de recurso só existe no Android 8+; antes, a negrito do sistema
        typeface = if (Build.VERSION.SDK_INT >= 26) resources.getFont(R.font.bricolage_bold) else Typeface.DEFAULT_BOLD
    }
    private val arc = RectF()

    /** Figurinha [pending]: véu com o andamento ([state]) por cima do quadro de prévia. */
    fun setJob(pending: Boolean, state: Jobs.State?) {
        if (this.pending == pending && job == state) return
        this.pending = pending
        job = if (pending) state else null
        updateSpinner()
        invalidate()
    }

    private val running get() = pending && job?.status == Jobs.Status.RUNNING

    private fun updateSpinner() {
        val animations = Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()
        if (running && isAttachedToWindow && animations) {
            if (!spinner.isStarted) spinner.start()
        } else {
            spinner.cancel()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateSpinner()
    }

    override fun onDetachedFromWindow() {
        spinner.cancel()
        super.onDetachedFromWindow()
    }

    private fun drawJob(canvas: Canvas) {
        val density = resources.displayMetrics.density
        val failed = job?.status == Jobs.Status.FAILED
        veil.color = if (failed) Color.argb(160, 110, 20, 20) else Color.argb(120, 0, 0, 0)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), veil)
        val cx = width / 2f
        val cy = height / 2f
        val radius = width * 0.2f
        val small = width < 72 * density // miniaturas do cartão: só o símbolo
        val textSize = (width * 0.13f).coerceIn(10 * density, 14 * density)
        ring.strokeWidth = (width * 0.035f).coerceIn(2 * density, 4 * density)
        arc.set(cx - radius, cy - radius, cx + radius, cy + radius)
        fun centered(text: String, size: Float, y: Float) {
            label.textSize = size
            canvas.drawText(text, cx, y - (label.descent() + label.ascent()) / 2, label)
        }
        val below = cy + radius + textSize * 1.3f
        when {
            failed -> {
                ring.alpha = 255
                canvas.drawOval(arc, ring)
                centered("!", radius * 1.2f, cy)
                if (!small) centered(context.getString(R.string.job_failed_short), textSize, below)
            }
            job?.status == Jobs.Status.RUNNING -> {
                ring.alpha = 70
                canvas.drawOval(arc, ring)
                ring.alpha = 255
                canvas.drawArc(arc, spin - 90, 100f, false, ring)
                val attempt = job?.attempt ?: 0
                if (!small && attempt > 0) {
                    centered(context.getString(R.string.job_attempt_short, attempt, Converter.maxAttempts), textSize, below)
                }
            }
            else -> {
                // na fila: anel parado e tracejado
                ring.alpha = 150
                for (i in 0 until 8) canvas.drawArc(arc, i * 45f, 22f, false, ring)
                if (!small) centered(context.getString(R.string.job_queued), textSize, below)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (pending) drawJob(canvas)
        if (!hasSound) return
        val density = resources.displayMetrics.density
        val size = (width * 0.26f).coerceIn(16 * density, 26 * density).toInt()
        val margin = (width * 0.05f).toInt()
        soundBadge.setBounds(width - margin - size, height - margin - size, width - margin, height - margin)
        soundBadge.draw(canvas)
    }

    /** Chamado quando a figurinha passa a aparecer (e a se mexer, se for animada): a hora de tocar o som. */
    var onShown: (() -> Unit)? = null

    /** Sem figurinha o espaço fica vazio, para as outras manterem o tamanho. */
    fun show(sticker: File?, sound: Boolean = false) {
        visibility = if (sticker == null) INVISIBLE else VISIBLE
        if (hasSound != sound) {
            hasSound = sound
            invalidate()
        }
        if (sticker == file) return
        file = sticker
        val cached = sticker?.let { cache.get(it.path) }
        loaded(cached, animate = false)
        if (sticker == null) return

        if (cached == null) loading()
        worker.execute {
            if (file != sticker) return@execute // a linha já foi reaproveitada
            if (cached == null) {
                // nas animadas sai o primeiro quadro, que aparece antes de a animação carregar
                val options = BitmapFactory.Options().apply { inSampleSize = 2 }
                val image = BitmapFactory.decodeFile(sticker.path, options)
                if (image != null) cache.put(sticker.path, image)
                main.post { if (file == sticker) loaded(image, animate = true) }
            }
            val animation = if (Build.VERSION.SDK_INT >= 28 && ValueAnimator.areAnimatorsEnabled()) animation(sticker) else null
            main.post {
                if (file != sticker) return@post
                if (Build.VERSION.SDK_INT >= 28 && animation != null) {
                    setImageDrawable(animation)
                    if (!scrolling) animation.start() // fora da tela nada é desenhado, e a animação não avança
                }
                onShown?.invoke()
            }
        }
    }

    /** A figurinha animada, já reduzida; null se for parada ou ilegível. */
    @RequiresApi(28)
    private fun animation(sticker: File): AnimatedImageDrawable? = runCatching {
        if (!Converter.isAnimated(sticker)) return null
        val image = ImageDecoder.decodeDrawable(ImageDecoder.createSource(sticker)) { decoder, info, _ ->
            decoder.setTargetSize(info.size.width / 2, info.size.height / 2)
        }
        (image as? AnimatedImageDrawable)?.apply { repeatCount = AnimatedImageDrawable.REPEAT_INFINITE }
    }.getOrNull()

    /** Pulsa até a imagem chegar em [loaded]. */
    fun loading() {
        if (!pulse.isStarted) pulse.start()
    }

    fun loaded(image: Bitmap?, animate: Boolean = true) {
        pulse.cancel()
        fade.cancel()
        alpha = 1f
        setImageBitmap(image)
        if (animate && image != null) {
            imageAlpha = 0
            fade.start()
        } else {
            imageAlpha = 255
        }
    }

    private fun play(on: Boolean) {
        if (Build.VERSION.SDK_INT < 28) return
        val animation = drawable as? AnimatedImageDrawable ?: return
        if (on) animation.start() else animation.stop()
    }

    companion object {
        private var scrolling = false

        /** Pausa as miniaturas de [list] enquanto ela rola, para a rolagem não engasgar. */
        fun pauseWhileScrolling(list: AbsListView) = list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScroll(view: AbsListView, first: Int, visible: Int, total: Int) {}
            override fun onScrollStateChanged(view: AbsListView, state: Int) {
                scrolling = state != AbsListView.OnScrollListener.SCROLL_STATE_IDLE
                playAll(view, !scrolling)
            }
        })

        /** Sair da tela no meio da rolagem não pode deixar as miniaturas paradas. */
        fun scrollEnded(list: AbsListView) {
            scrolling = false
            playAll(list, true)
        }

        private fun playAll(group: ViewGroup, on: Boolean) {
            for (i in 0 until group.childCount) when (val child = group.getChildAt(i)) {
                is ThumbView -> child.play(on)
                is ViewGroup -> playAll(child, on)
            }
        }

        private val worker = Executors.newSingleThreadExecutor()
        private val main = Handler(Looper.getMainLooper())
        private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
            override fun sizeOf(key: String, value: Bitmap) = value.byteCount
        }
    }
}
