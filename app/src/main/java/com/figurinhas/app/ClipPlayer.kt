package com.figurinhas.app

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.Log
import android.view.Surface
import android.view.TextureView
import android.view.View
import java.io.File

/** TextureView quadrada, do mesmo tamanho da [CropView] que cobre. */
class SquareTextureView(context: Context, attrs: AttributeSet?) : TextureView(context, attrs) {
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val side = minOf(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec))
        setMeasuredDimension(side, side)
    }
}

/**
 * Toca o trecho escolhido, em loop, por cima da [crop] e com o mesmo recorte e zoom dela (acompanha os
 * gestos enquanto toca). A velocidade dos efeitos vale; reverso e ida e volta, não.
 * [onStopped] avisa quando para sozinho; [onError] quando o arquivo não toca (GIF, codec raro).
 */
class ClipPlayer(
    private val texture: TextureView,
    private val crop: CropView,
    private val onStopped: () -> Unit,
    private val onError: () -> Unit,
) : TextureView.SurfaceTextureListener {
    private class Request(val file: File, val startMs: Int, val endMs: Int, val speed: Float)

    private var player: MediaPlayer? = null
    private var surface: Surface? = null
    private var request: Request? = null
    private var waiting = false // pediu para tocar, esperando a superfície
    private var videoWidth = 0
    private var videoHeight = 0
    private val handler = Handler(Looper.getMainLooper())

    // volta ao início do trecho ao passar do fim
    private val loop = object : Runnable {
        override fun run() {
            val p = player ?: return
            val r = request ?: return
            if (p.currentPosition >= r.endMs) seek(p, r.startMs)
            handler.postDelayed(this, 40)
        }
    }

    val isPlaying get() = request != null

    init {
        texture.surfaceTextureListener = this
        texture.isOpaque = false
        crop.onChange = { syncTransform() }
    }

    fun play(file: File, start: Double, duration: Double, speed: Float) {
        stop(notify = false)
        request = Request(file, (start * 1000).toInt(), ((start + duration) * 1000).toInt(), speed)
        texture.visibility = View.VISIBLE
        if (texture.isAvailable) open() else waiting = true
    }

    /** Muda a velocidade sem recomeçar. */
    fun setSpeed(speed: Float) {
        val r = request ?: return
        request = Request(r.file, r.startMs, r.endMs, speed)
        player?.let { applySpeed(it, speed) }
    }

    fun stop(notify: Boolean = true) {
        val was = request != null
        request = null
        waiting = false
        handler.removeCallbacks(loop)
        player?.release()
        player = null
        surface?.release()
        surface = null
        texture.visibility = View.INVISIBLE
        if (was && notify) onStopped()
    }

    private fun open() {
        waiting = false
        val r = request ?: return
        val st = texture.surfaceTexture ?: return
        val s = Surface(st).also { surface = it }
        val p = MediaPlayer()
        player = p
        try {
            p.setDataSource(r.file.path)
            p.setSurface(s)
            p.setOnVideoSizeChangedListener { _, w, h ->
                videoWidth = w
                videoHeight = h
                syncTransform()
            }
            p.setOnPreparedListener {
                if (player !== p) return@setOnPreparedListener
                syncTransform()
                seek(p, r.startMs)
                p.start()
                applySpeed(p, request?.speed ?: 1f)
                handler.post(loop)
            }
            // terminou o arquivo antes do fim do trecho (trecho até o fim do vídeo)
            p.setOnCompletionListener {
                val now = request ?: return@setOnCompletionListener
                seek(p, now.startMs)
                p.start()
            }
            p.setOnErrorListener { _, what, extra ->
                Log.w("Figurinhas", "player: $what/$extra")
                stop(notify = false)
                onError()
                true
            }
            p.prepareAsync()
        } catch (e: Exception) {
            Log.w("Figurinhas", "player", e)
            stop(notify = false)
            onError()
        }
    }

    private fun seek(p: MediaPlayer, ms: Int) {
        // o modo exato não cai no quadro-chave anterior, que pode estar longe do início escolhido
        if (Build.VERSION.SDK_INT >= 26) p.seekTo(ms.toLong(), MediaPlayer.SEEK_CLOSEST) else p.seekTo(ms)
    }

    private fun applySpeed(p: MediaPlayer, speed: Float) {
        runCatching { p.playbackParams = PlaybackParams().setSpeed(speed) }
    }

    /**
     * O vídeo é esticado até o tamanho da view; daí cada ponto dele corresponde a um pixel do quadro
     * mostrado pela [crop], e a matriz dela leva esse pixel para a tela.
     */
    private fun syncTransform() {
        if (texture.width == 0) return
        val mapping = crop.mapping()
        val m = if (mapping != null) {
            val (cropMatrix, w, h) = mapping
            Matrix(cropMatrix).apply { preScale(w.toFloat() / texture.width, h.toFloat() / texture.height) }
        } else {
            // o quadro de prévia ainda não chegou: centraliza e corta pelas proporções do vídeo
            if (videoWidth == 0 || videoHeight == 0) return
            val side = minOf(videoWidth, videoHeight).toFloat()
            Matrix().apply { setScale(videoWidth / side, videoHeight / side, texture.width / 2f, texture.height / 2f) }
        }
        texture.setTransform(m)
        texture.invalidate()
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        if (waiting) open()
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = syncTransform()

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        stop()
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
}
