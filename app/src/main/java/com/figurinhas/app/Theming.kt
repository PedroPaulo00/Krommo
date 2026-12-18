package com.figurinhas.app

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.max

/** Aparência: claro, escuro ou igual ao sistema, e a imagem de fundo das telas. */
object Theming {
    const val SYSTEM = 0
    const val LIGHT = 1
    const val DARK = 2

    private fun prefs(context: Context) = context.getSharedPreferences("aparencia", Context.MODE_PRIVATE)

    fun mode(context: Context) = prefs(context).getInt("modo", SYSTEM)

    // a troca recria as telas; o conteúdo some e volta em fade para não haver piscada do fundo
    private var fadeUntil = 0L

    private fun content(activity: Activity) = activity.findViewById<View>(android.R.id.content)

    /** Chamar no onCreate das telas, depois do fundo: faz o conteúdo reaparecer se a troca de tema acabou de acontecer. */
    fun fadeIn(activity: Activity) {
        if (SystemClock.uptimeMillis() > fadeUntil) return
        content(activity).apply {
            alpha = 0f
            animate().alpha(1f).setDuration(240).setInterpolator(DecelerateInterpolator()).start()
        }
    }

    fun setMode(activity: Activity, mode: Int) {
        val root = content(activity)
        root.animate().alpha(0f).setDuration(120).withEndAction {
            fadeUntil = SystemClock.uptimeMillis() + 2000
            applyMode(activity, mode)
            // se o sistema não recriar a tela, ela não pode ficar apagada
            root.postDelayed({ root.animate().alpha(1f).setDuration(200).start() }, 800)
        }.start()
    }

    private fun applyMode(activity: Activity, mode: Int) {
        prefs(activity).edit().putInt("modo", mode).apply()
        if (Build.VERSION.SDK_INT >= 31) {
            // o Android guarda a escolha e recria as telas sozinho
            val night = when (mode) {
                LIGHT -> UiModeManager.MODE_NIGHT_NO
                DARK -> UiModeManager.MODE_NIGHT_YES
                else -> UiModeManager.MODE_NIGHT_AUTO
            }
            activity.getSystemService(UiModeManager::class.java).setApplicationNightMode(night)
        } else {
            activity.recreate()
        }
    }

    /** Antes do Android 12 a escolha é aplicada na Configuration, em attachBaseContext. */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= 31) return base
        val night = when (mode(base)) {
            LIGHT -> Configuration.UI_MODE_NIGHT_NO
            DARK -> Configuration.UI_MODE_NIGHT_YES
            else -> return base
        }
        val config = Configuration(base.resources.configuration)
        config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        return base.createConfigurationContext(config)
    }

    fun applyBackground(activity: Activity) {
        activity.window.setBackgroundDrawable(Backdrop(activity))
    }

    /** A imagem de fundo cobrindo a tela sem distorcer, com um véu liso para o texto ter contraste. */
    private class Backdrop(context: Context) : Drawable() {
        private val image = BitmapFactory.decodeResource(context.resources, R.drawable.bg)
        private val veil = context.getColor(R.color.veil)
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)

        override fun draw(canvas: Canvas) {
            val scale = max(bounds.width().toFloat() / image.width, bounds.height().toFloat() / image.height)
            canvas.save()
            canvas.translate(bounds.exactCenterX(), bounds.exactCenterY())
            canvas.scale(scale, scale)
            canvas.drawBitmap(image, -image.width / 2f, -image.height / 2f, paint)
            canvas.restore()
            canvas.drawColor(veil)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}

        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.OPAQUE
    }
}
