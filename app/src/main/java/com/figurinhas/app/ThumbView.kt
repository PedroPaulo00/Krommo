package com.figurinhas.app

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.min

/** Miniatura quadrada de uma figurinha; pulsa (skeleton) enquanto a imagem é lida do disco. */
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

    /** Sem figurinha o espaço fica vazio, para as outras manterem o tamanho. */
    fun show(sticker: File?) {
        visibility = if (sticker == null) INVISIBLE else VISIBLE
        if (sticker == file) return
        file = sticker
        val cached = sticker?.let { cache.get(it.path) }
        loaded(cached, animate = false)
        if (sticker == null || cached != null) return

        loading()
        worker.execute {
            if (file != sticker) return@execute // a linha já foi reaproveitada
            // nas animadas sai o primeiro quadro
            val options = BitmapFactory.Options().apply { inSampleSize = 2 }
            val image = BitmapFactory.decodeFile(sticker.path, options)
            if (image != null) cache.put(sticker.path, image)
            main.post { if (file == sticker) loaded(image, animate = true) }
        }
    }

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

    private companion object {
        val worker = Executors.newSingleThreadExecutor()
        val main = Handler(Looper.getMainLooper())
        val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
            override fun sizeOf(key: String, value: Bitmap) = value.byteCount
        }
    }
}
