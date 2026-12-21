package com.figurinhas.app

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.Log
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Velocidade (0,5x a 2x), reverso e ida e volta aplicados ao trecho. */
data class Effects(val speed: Float = 1f, val reverse: Boolean = false, val boomerang: Boolean = false) {
    private val loops get() = if (boomerang) 2 else 1

    /** Quanto dura a figurinha para [input] segundos de vídeo. */
    fun outputSeconds(input: Double) = input / speed * loops

    /** Maior trecho de vídeo cuja saída ainda cabe nos 9,9 s do WhatsApp. */
    fun maxInputSeconds() = floor(Converter.MAX_CLIP_TENTHS * speed / loops.toDouble()) / 10.0

    /** Quantas vezes o trecho é tocado (para contar quadros). */
    val repeats get() = loops
}

/**
 * Cancela só a conversão dona dela: [FFmpegKit.cancel] sem id pararia também as outras (a fila e a prévia
 * do trecho rodam ao mesmo tempo).
 */
class Cancel {
    @Volatile var cancelled = false
        private set
    @Volatile private var session: Long? = null

    fun cancel() {
        cancelled = true
        session?.let { FFmpegKit.cancel(it) }
    }

    /** Chamado pelo [Converter] antes de cada comando. */
    fun attach(id: Long) {
        session = id
        // cancelou entre a checagem e o começo do comando
        if (cancelled) FFmpegKit.cancel(id)
    }
}

object Converter {
    const val STICKER_SIZE = 512
    const val TRAY_SIZE = 96

    /**
     * Maior trecho, em décimos de segundo. O WhatsApp recusa o pacote se o vídeo ou o som passar
     * de 10 s, e o AAC sai ~0,02 s mais longo que o pedido; por isso 9,9 e não 10.
     */
    const val MAX_CLIP_TENTHS = 99
    private const val STICKER_MAX_BYTES = 100 * 1024
    private const val ANIMATION_MAX_BYTES = 500 * 1024
    private const val SOUND_MAX_BYTES = 256 * 1024
    private const val MAX_SOURCE_SIDE = 2048

    // recorte quadrado central
    private const val CENTER = "crop='min(iw,ih)':'min(iw,ih)'"

    /** Filtro do recorte escolhido (frações da imagem, então vale para qualquer resolução); null = centro. */
    private fun square(region: CropRegion?): String {
        if (region == null) return CENTER
        fun f(v: Float) = String.format(Locale.US, "%.5f", v)
        return "crop='max(2,round(iw*${f(region.w)}))':'max(2,round(ih*${f(region.h)}))'" +
            ":'iw*${f(region.x)}':'ih*${f(region.y)}'"
    }

    // (fps, qualidade, resolução interna), da melhor para a pior
    private val ATTEMPTS = listOf(
        Triple(15, 70, 512), Triple(15, 40, 512), Triple(12, 30, 512), Triple(12, 20, 448),
        Triple(10, 15, 448), Triple(10, 12, 400), Triple(8, 15, 384), Triple(8, 10, 384),
        Triple(8, 5, 320), Triple(6, 8, 320), Triple(5, 0, 256), Triple(5, 0, 160), Triple(4, 0, 112),
    )

    /** Quantas vezes [saveAnimation] pode converter antes de desistir. */
    val maxAttempts get() = ATTEMPTS.size

    /** Abre a foto já na orientação certa, reduzida para no máximo ~2048 px. */
    fun load(resolver: ContentResolver, uri: Uri): Bitmap {
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val side = max(info.size.width, info.size.height)
                if (side > MAX_SOURCE_SIDE) decoder.setTargetSampleSize((side + MAX_SOURCE_SIDE - 1) / MAX_SOURCE_SIDE)
            }
        }
        // Android 7/8: o BitmapFactory ignora a rotação do EXIF
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, options) }
        options.inSampleSize = (max(options.outWidth, options.outHeight) + MAX_SOURCE_SIDE - 1) / MAX_SOURCE_SIDE
        options.inJustDecodeBounds = false
        val bitmap = resolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, options) }!!

        val orientation = resolver.openInputStream(uri)!!.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(-90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    /** WebP 512x512, baixando a qualidade até caber em 100 KB. */
    fun saveSticker(bitmap: Bitmap, file: File) {
        @Suppress("DEPRECATION")
        val format = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        val out = ByteArrayOutputStream()
        for (quality in 90 downTo 0 step 10) {
            out.reset()
            check(bitmap.compress(format, quality, out))
            if (out.size() <= STICKER_MAX_BYTES) return file.writeBytes(out.toByteArray())
        }
        error("Figurinha acima de 100 KB")
    }

    /** Ícone de bandeja: PNG 96x96 (sempre abaixo dos 50 KB, pois são 36 KB sem compressão). */
    fun saveTrayIcon(bitmap: Bitmap, file: File) {
        file.outputStream().use {
            val small = Bitmap.createScaledBitmap(bitmap, TRAY_SIZE, TRAY_SIZE, true)
            check(small.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    // --- vídeo/GIF (FFmpeg) ---

    /** Duração em segundos; 0 se o arquivo não informar. */
    fun duration(input: File): Double {
        val info = checkNotNull(FFprobeKit.getMediaInformation(input.path).mediaInformation)
        return info.duration?.toDoubleOrNull() ?: 0.0
    }

    /** O quadro inteiro no instante [start], com no máximo 1024 px de lado, para escolher o recorte. */
    fun extractPreview(input: File, start: Double, png: File) {
        png.delete()
        ffmpeg(
            "-ss", seconds(start), "-i", input.path,
            "-frames:v", "1", "-update", "1",
            "-vf", "scale='min(1024,iw)':'min(1024,ih)':force_original_aspect_ratio=decrease:force_divisible_by=2",
            png.path,
        )
        check(png.length() > 0)
    }

    /** Cópia que o player do Android sabe tocar, para assistir ao trecho (GIF e codecs raros). */
    fun playable(input: File, mp4: File) {
        mp4.delete()
        ffmpeg(
            "-i", input.path,
            "-vf", "scale='trunc(min(720,iw)/2)*2':-2,format=yuv420p",
            "-c:v", "mpeg4", "-q:v", "4", "-c:a", "aac", "-b:a", "96k", "-movflags", "+faststart", mp4.path,
        )
        check(mp4.length() > 0)
    }

    /** Filtros de vídeo dos efeitos, depois do corte e da escala (o reverso guarda todos os quadros). */
    private fun effectFilter(fx: Effects, fps: Int): String {
        var f = ""
        if (fx.reverse) f += ",reverse"
        if (fx.boomerang) f += ",split[a][b];[b]reverse[r];[a][r]concat=n=2:v=1:a=0"
        if (fx.speed != 1f) f += ",setpts=PTS/${factor(fx.speed)}"
        if (fx.speed > 1f) f += ",fps=$fps" // acelerado: descarta o excesso de quadros
        return f
    }

    private fun audioEffects(fx: Effects): String {
        var f = ""
        if (fx.reverse) f += ",areverse,asetpts=N/SR/TB"
        if (fx.boomerang) f += ",asplit[a][b];[b]areverse,asetpts=N/SR/TB[r];[a][r]concat=n=2:v=0:a=1"
        if (fx.speed != 1f) f += ",atempo=${factor(fx.speed)}"
        return f
    }

    private fun factor(value: Float) = String.format(Locale.US, "%.2f", value)

    /**
     * WebP animado 512x512 (o som vai à parte, em [saveSound]), piorando fps/qualidade até caber em 500 KB.
     * [layers] é um PNG 512x512 transparente com os textos e emojis, desenhado por cima de todos os quadros.
     * Demora: chamar fora da thread principal.
     */
    fun saveAnimation(
        input: File, start: Double, wanted: Double, file: File, region: CropRegion?, fx: Effects, layers: File?,
        cancel: Cancel, onAttempt: (Int) -> Unit,
    ) {
        val duration = min(wanted, fx.maxInputSeconds())
        var step = 0
        var attempt = 0
        while (step < ATTEMPTS.size) {
            val (fps, quality, side) = ATTEMPTS[step]
            check(!cancel.cancelled) { "Cancelada" }
            onAttempt(++attempt)
            var filter = "fps=$fps,${square(region)},scale=$side:$side"
            // com resolução interna menor a imagem fica mais suave, mas a saída continua 512x512
            if (side != STICKER_SIZE) filter += ",scale=$STICKER_SIZE:$STICKER_SIZE"
            filter += effectFilter(fx, fps) + ",format=yuva420p"
            // depois dos efeitos e da escala: o texto fica parado, e nítido mesmo em resolução menor
            if (layers != null) filter = "[0:v]$filter[v];[v][1:v]overlay=0:0,format=yuva420p"
            val overlay = if (layers != null) arrayOf("-i", layers.path) else emptyArray()
            // O libwebp_anim guarda só o que muda entre quadros: ótimo para GIF e fundo parado, mas em
            // qualidade baixa deixa blocos "fantasma". Por isso só na primeira tentativa; nas outras,
            // quadros inteiros.
            val whole = step > 0
            ffmpeg(
                cancel,
                "-ss", seconds(start), "-t", seconds(duration), "-i", input.path, *overlay,
                "-an", if (layers != null) "-filter_complex" else "-vf", filter,
                // nunca arredonda para além do trecho pedido
                "-frames:v", "${max(2, (duration * fps * fx.repeats / max(1f, fx.speed)).toInt())}",
                "-c:v", if (whole) "libwebp" else "libwebp_anim", "-quality", "$quality",
                "-compression_level", if (whole) "6" else "4", "-loop", "0", file.path,
            )
            if (whole) replaceFrames(file)
            // quadros iguais viram um só, e o WhatsApp recusa figurinha parada em pacote animado
            check(isAnimated(file)) { "O trecho não tem movimento" }
            Log.i("Figurinhas", "$duration s, $fps fps, q$quality, $side px: ${file.length() / 1024} KB")
            if (file.length() <= ANIMATION_MAX_BYTES) return
            // muito acima do limite: pula um degrau para não converter à toa
            step += if (file.length() > 2 * ANIMATION_MAX_BYTES && step < ATTEMPTS.size - 2) 2 else 1
        }
        error("Não coube em 500 KB; tente um trecho menor")
    }

    /**
     * O áudio do mesmo trecho em .m4a mono, com volume normalizado e sem edit list
     * (o WhatsApp recusa o pacote inteiro se houver). Devolve false se não houver faixa de áudio.
     */
    fun saveSound(input: File, start: Double, wanted: Double, file: File, fx: Effects, cancel: Cancel): Boolean {
        val duration = min(wanted, fx.maxInputSeconds())
        val info = checkNotNull(FFprobeKit.getMediaInformation(input.path).mediaInformation)
        if (info.streams.none { it.type == "audio" }) return false
        ffmpeg(
            cancel,
            "-ss", seconds(start), "-t", seconds(duration), "-i", input.path,
            "-vn", "-sn", "-dn", "-ac", "1",
            // os efeitos vêm por último: depois do atempo o loudnorm perde o fim do som
            // o aresample preenche buracos que o loudnorm pode deixar no começo
            "-af", "loudnorm,aresample=48000:async=1:first_pts=0${audioEffects(fx)}",
            "-c:a", "aac", "-b:a", "64k", "-use_editlist", "0", "-map_metadata", "-1", file.path,
        )
        // 10 s a 64 kbps dão ~80 KB; a checagem só barra uma saída inesperada
        check(file.length() in 1..SOUND_MAX_BYTES)
        return true
    }

    private fun ffmpeg(vararg args: String) = ffmpeg(null, *args)

    private fun ffmpeg(cancel: Cancel?, vararg args: String) {
        val session = FFmpegSession.create(arrayOf("-y", *args))
        cancel?.attach(session.sessionId)
        FFmpegKitConfig.ffmpegExecute(session)
        check(cancel?.cancelled != true) { "Cancelada" }
        check(ReturnCode.isSuccess(session.returnCode)) { "Falha ao converter o vídeo" }
    }

    // Locale.US: o FFmpeg não aceita vírgula decimal
    private fun seconds(value: Double) = String.format(Locale.US, "%.1f", value)

    /**
     * Marca cada quadro (bloco ANMF) para substituir o anterior em vez de ser desenhado por cima,
     * o que deixaria rastro em GIF transparente.
     */
    private fun replaceFrames(webp: File) = RandomAccessFile(webp, "rw").use { f ->
        var pos = 12L // depois de "RIFF", tamanho e "WEBP"
        val tag = ByteArray(4)
        while (pos + 8 <= f.length()) {
            f.seek(pos)
            f.readFully(tag)
            val size = Integer.reverseBytes(f.readInt())
            if (String(tag) == "ANMF") {
                f.seek(pos + 8 + 15)
                val flags = f.read()
                f.seek(pos + 8 + 15)
                f.write(flags or 0x02)
            }
            pos += 8L + size + (size and 1)
        }
    }

    /** Cabeçalho VP8X com o bit de animação ligado. */
    fun isAnimated(webp: File): Boolean {
        val header = ByteArray(21)
        webp.inputStream().use { if (it.read(header) < header.size) return false }
        return String(header, 12, 4) == "VP8X" && header[20].toInt() and 0x02 != 0
    }

    /**
     * Largura e altura de um WebP com cabeçalho VP8X (todo animado tem), lidas do próprio cabeçalho:
     * o BitmapFactory do Android 7/8 pode não abrir WebP animado. null se não for VP8X.
     */
    fun canvasSize(webp: File): Pair<Int, Int>? {
        val header = ByteArray(30)
        webp.inputStream().use { if (it.read(header) < header.size) return null }
        if (String(header, 12, 4) != "VP8X") return null
        fun int24(at: Int) = (header[at].toInt() and 0xFF) or
            ((header[at + 1].toInt() and 0xFF) shl 8) or ((header[at + 2].toInt() and 0xFF) shl 16)
        return int24(24) + 1 to int24(27) + 1
    }
}
