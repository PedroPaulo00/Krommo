package com.figurinhas.app

import android.animation.ObjectAnimator
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Button

/** Toque leve do sistema (respeita a configuração de vibração ao tocar do aparelho). */
object Haptics {
    /** Toque comum: abrir uma opção, escolher. */
    fun tap(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
    }

    /** Algo foi concluído: criar, salvar, converter, trocar tema. */
    fun confirm(view: View) {
        view.performHapticFeedback(
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.CONTEXT_CLICK,
        )
    }

    /** Ação destrutiva: excluir. */
    fun warn(view: View) {
        view.performHapticFeedback(
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS,
        )
    }
}

/** Botão ocupado: desabilitado (estilo único) com o texto pulsando até [Button.idle]. */
fun Button.busy(text: Int) {
    isEnabled = false
    setText(text)
    val pulse = (getTag(R.id.busy_pulse) as ObjectAnimator?) ?: ObjectAnimator.ofFloat(this, View.ALPHA, 1f, 0.55f).apply {
        duration = 700
        repeatCount = ObjectAnimator.INFINITE
        repeatMode = ObjectAnimator.REVERSE
        setTag(R.id.busy_pulse, this)
    }
    if (!pulse.isStarted) pulse.start()
}

/** Volta do estado ocupado: habilitado e com o texto [text]. */
fun Button.idle(text: Int) = idle(context.getString(text))

fun Button.idle(text: CharSequence) {
    (getTag(R.id.busy_pulse) as ObjectAnimator?)?.cancel()
    alpha = 1f
    isEnabled = true
    setText(text)
}
