package com.figurinhas.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * "Sobre": versão, autoria, código-fonte e as licenças do que vai dentro do app. O FFmpeg é LGPL 3.0, que
 * pede o aviso, o texto da licença (a LGPL completa a GPL, então vão as duas) e onde achar o código.
 */
object About {
    private const val SOURCE = "https://github.com/PedroPaulo00/Krommo"
    private const val FFMPEG_SOURCE = "https://github.com/ffmpegkit-maintained/ffmpeg"
    private const val MLKIT_TERMS = "https://developers.google.com/ml-kit/terms"

    // bibliotecas que vêm dentro do FFmpeg; o texto de cada uma está no próprio pacote dele
    private val FFMPEG_LIBRARIES = listOf(
        "cpu_features", "dav1d", "expat", "fontconfig", "freetype", "fribidi", "giflib", "harfbuzz", "jpeg",
        "kvazaar", "libass", "libiconv", "libogg", "libpng", "libtheora", "libuuid", "libvorbis", "libvpx",
        "libwebp", "snappy", "tiff", "zimg",
    )

    fun show(activity: Activity, showSheet: (Int, Sheet.() -> Unit) -> Unit): Unit = showSheet(R.layout.sheet_about) {
        val version = activity.packageManager.getPackageInfo(activity.packageName, 0).versionName
        title(activity.getString(R.string.about_title))
        findViewById<TextView>(R.id.message).text = activity.getString(R.string.about_message, version)
        val rows = findViewById<LinearLayout>(R.id.list)
        fun row(label: Int, action: () -> Unit) = addRow(rows, activity.getString(label), action)

        row(R.string.about_source) { open(activity, SOURCE) }
        row(R.string.about_ffmpeg) {
            text(activity, showSheet, R.string.about_ffmpeg, activity.getString(R.string.about_ffmpeg_notice, FFMPEG_SOURCE) +
                "\n\n" + raw(activity, "license") + "\n\n" + raw(activity, "license_gpl3"))
        }
        row(R.string.about_ffmpeg_libs) {
            val all = FFMPEG_LIBRARIES.joinToString("\n\n") { "=== $it ===\n\n" + raw(activity, "license_$it") }
            text(activity, showSheet, R.string.about_ffmpeg_libs, all)
        }
        row(R.string.about_android) {
            text(activity, showSheet, R.string.about_android,
                activity.getString(R.string.about_android_notice) + "\n\n" + raw(activity, "license_apache2"))
        }
        row(R.string.about_font) { text(activity, showSheet, R.string.about_font, raw(activity, "license_ofl_bricolage")) }
        row(R.string.about_mlkit) { open(activity, MLKIT_TERMS) }
    }

    private fun Sheet.addRow(rows: ViewGroup, label: String, action: () -> Unit) {
        val row = layoutInflater.inflate(R.layout.row_choice, rows, false) as TextView
        row.text = label
        row.setOnClickListener {
            Haptics.tap(it)
            action()
        }
        rows.addView(row)
    }

    private fun text(activity: Activity, showSheet: (Int, Sheet.() -> Unit) -> Unit, title: Int, body: String): Unit =
        showSheet(R.layout.sheet_license) {
            title(activity.getString(title))
            findViewById<TextView>(R.id.message).text = body
            // deitado, a folha precisa caber na tela
            val scroll = findViewById<View>(R.id.scroll)
            val max = (activity.resources.displayMetrics.heightPixels * 0.55f).toInt()
            scroll.layoutParams = scroll.layoutParams.apply { height = minOf(height, max) }
            // fechar volta para o "Sobre"
            findViewById<View>(R.id.cancel).setOnClickListener { show(activity, showSheet) }
        }

    // por nome: parte dos textos vem do pacote do FFmpeg
    private fun raw(activity: Activity, name: String): String {
        val id = activity.resources.getIdentifier(name, "raw", activity.packageName)
        return if (id == 0) "" else activity.resources.openRawResource(id).bufferedReader().use { it.readText() }
    }

    private fun open(activity: Activity, url: String) {
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(activity, url, Toast.LENGTH_LONG).show()
        }
    }
}
