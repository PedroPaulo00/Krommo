package com.figurinhas.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import com.google.android.gms.common.moduleinstall.InstallStatusListener
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate.InstallState
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenter
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import java.util.concurrent.Executor

/**
 * Tira o fundo de uma foto com o ML Kit. A foto é processada no aparelho; o modelo não vem no APK: o
 * Google Play Services baixa na primeira vez (é ele que usa a internet, o Krommo não tem essa permissão).
 */
class Cutout(private val context: Context) {
    enum class Failure { NO_SUBJECT, UNAVAILABLE }

    private val segmenter: SubjectSegmenter by lazy {
        SubjectSegmentation.getClient(SubjectSegmenterOptions.Builder().enableForegroundBitmap().build())
    }

    /**
     * [worker] faz a parte pesada; os avisos voltam na thread principal. [onDownload] avisa que o modelo
     * ainda está sendo baixado. [onDone] recebe só o assunto, já sem as bordas vazias, ou o motivo da falha.
     */
    fun remove(photo: Bitmap, worker: Executor, onDownload: () -> Unit, onDone: (Bitmap?, Failure?) -> Unit) {
        fun fail(e: Exception) {
            Log.e("Figurinhas", "falha ao remover o fundo", e)
            onDone(null, Failure.UNAVAILABLE)
        }

        fun segment() {
            // o ML Kit só aceita ARGB_8888
            val image = if (photo.config == Bitmap.Config.ARGB_8888) photo else photo.copy(Bitmap.Config.ARGB_8888, false)
            segmenter.process(InputImage.fromBitmap(image, 0))
                .onSuccessTask(worker) { result ->
                    Tasks.forResult(result.foregroundBitmap?.let(::trim))
                }
                .addOnSuccessListener { if (it == null) onDone(null, Failure.NO_SUBJECT) else onDone(it, null) }
                .addOnFailureListener(::fail)
        }

        val installer = ModuleInstall.getClient(context)
        installer.areModulesAvailable(segmenter).addOnFailureListener(::fail).addOnSuccessListener { status ->
            if (status.areModulesAvailable()) return@addOnSuccessListener segment()
            onDownload()
            val listener = object : InstallStatusListener {
                override fun onInstallStatusUpdated(update: ModuleInstallStatusUpdate) {
                    when (update.installState) {
                        InstallState.STATE_COMPLETED -> segment()
                        InstallState.STATE_FAILED, InstallState.STATE_CANCELED ->
                            fail(IllegalStateException("download do modelo: erro ${update.errorCode}"))
                        else -> return
                    }
                    installer.unregisterListener(this)
                }
            }
            installer.installModules(ModuleInstallRequest.newBuilder().addApi(segmenter).setListener(listener).build())
                .addOnSuccessListener { if (it.areModulesAlreadyInstalled()) segment() }
                .addOnFailureListener(::fail)
        }
    }

    /** Corta as bordas transparentes; null se não sobrou nada visível. */
    private fun trim(image: Bitmap): Bitmap? {
        val row = IntArray(image.width)
        var left = image.width
        var right = -1
        var top = -1
        var bottom = -1
        for (y in 0 until image.height) {
            image.getPixels(row, 0, image.width, 0, y, image.width, 1)
            val first = row.indexOfFirst { Color.alpha(it) > VISIBLE }
            if (first < 0) continue
            left = minOf(left, first)
            right = maxOf(right, row.indexOfLast { Color.alpha(it) > VISIBLE })
            if (top < 0) top = y
            bottom = y
        }
        // poucos pixels soltos não são um assunto
        if (right - left < MIN_SIDE || bottom - top < MIN_SIDE) return null
        return Bitmap.createBitmap(image, left, top, right - left + 1, bottom - top + 1)
    }

    private companion object {
        const val VISIBLE = 40
        const val MIN_SIDE = 16
    }
}
