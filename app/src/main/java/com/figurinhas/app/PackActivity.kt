package com.figurinhas.app

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.GridView
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import com.arthenica.ffmpegkit.FFmpegKit
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

class PackActivity : ComponentActivity() {
    private val store by lazy { PackStore(this) }
    private lateinit var pack: Pack

    private val cropView by lazy { findViewById<CropView>(R.id.cropView) }
    private val cropScreen by lazy { findViewById<View>(R.id.cropScreen) }
    private val trimScreen by lazy { findViewById<View>(R.id.trimScreen) }
    private val preview by lazy { findViewById<ImageView>(R.id.preview) }
    private val startBar by lazy { findViewById<SeekBar>(R.id.startBar) }
    private val durationBar by lazy { findViewById<SeekBar>(R.id.durationBar) }
    private val trimInfo by lazy { findViewById<TextView>(R.id.trimInfo) }
    private val saveClip by lazy { findViewById<Button>(R.id.saveClip) }
    private val add by lazy { findViewById<Button>(R.id.add) }

    // copiar e converter são lentos; uma tarefa por vez
    private val worker = Executors.newSingleThreadExecutor()
    private val input by lazy { File(cacheDir, "input") }

    // trecho escolhido, em décimos de segundo (as barras usam essa unidade)
    private var totalTenths = 0
    private var minTenths = 0
    private val startTenths get() = startBar.progress
    private val durationTenths get() = minTenths + durationBar.progress

    /** Conversão em andamento; ligar a flag cancela. */
    private var job: AtomicBoolean? = null

    private val cancelOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            closeCrop()
            closeTrim()
        }
    }

    private val picker = registerForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) if (pack.animated) openVideo(uri) else openPhoto(uri)
    }

    private val whatsapp = registerForActivityResult(StartActivityForResult()) { result ->
        // só vem preenchido quando o WhatsApp recusa o pacote
        val error = result.data?.getStringExtra("validation_error")
        if (result.resultCode == RESULT_CANCELED && error != null) {
            Log.e("Figurinhas", "validation_error: $error")
            toast(getString(R.string.whatsapp_rejected, error))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_pack)
        pack = store.get(intent.getStringExtra("packId") ?: "") ?: return finish()

        onBackPressedDispatcher.addCallback(this, cancelOnBack)
        add.setOnClickListener {
            val type = if (pack.animated) PickVisualMedia.ImageAndVideo else PickVisualMedia.ImageOnly
            picker.launch(PickVisualMediaRequest(type))
        }
        findViewById<GridView>(R.id.grid).setOnItemLongClickListener { _, _, position, _ ->
            askDelete(pack.stickers[position])
            true
        }
        findViewById<View>(R.id.whatsapp).setOnClickListener { addToWhatsApp() }
        findViewById<View>(R.id.cancel).setOnClickListener { closeCrop() }
        findViewById<View>(R.id.save).setOnClickListener { saveSticker() }
        findViewById<View>(R.id.cancelClip).setOnClickListener { closeTrim() }
        saveClip.setOnClickListener { saveAnimation() }

        val onSeek = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) = updateTrim()
            override fun onStartTrackingTouch(bar: SeekBar) {}
            override fun onStopTrackingTouch(bar: SeekBar) = loadPreview()
        }
        startBar.setOnSeekBarChangeListener(onSeek)
        durationBar.setOnSeekBarChangeListener(onSeek)
        show()
    }

    override fun onDestroy() {
        cancelJob()
        worker.shutdown()
        super.onDestroy()
    }

    private fun show() {
        val type = getString(if (pack.animated) R.string.type_animated else R.string.type_static)
        findViewById<TextView>(R.id.name).text = pack.name
        findViewById<TextView>(R.id.info).text = getString(R.string.pack_info, type, pack.stickers.size)
        findViewById<View>(R.id.hint).visibility = if (pack.stickers.isEmpty()) View.GONE else View.VISIBLE
        add.setText(if (pack.animated) R.string.add_video else R.string.add_photo)
        add.visibility = if (pack.stickers.size < 30) View.VISIBLE else View.GONE

        findViewById<Button>(R.id.whatsapp).apply {
            isEnabled = pack.stickers.size >= 3
            setText(if (isEnabled) R.string.add_whatsapp else R.string.add_whatsapp_min)
        }

        val dir = store.dir(pack.id)
        findViewById<GridView>(R.id.grid).adapter =
            object : ArrayAdapter<Sticker>(this, 0, pack.stickers) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val view = convertView as ImageView? ?: ImageView(context).apply {
                        val side = (parent as GridView).columnWidth
                        layoutParams = AbsListView.LayoutParams(side, side)
                    }
                    // nas animadas mostra o primeiro quadro
                    val options = BitmapFactory.Options().apply { inSampleSize = 2 }
                    view.setImageBitmap(
                        BitmapFactory.decodeFile(File(dir, getItem(position)!!.file).path, options)
                    )
                    return view
                }
            }
    }

    // --- foto ---

    private fun openPhoto(uri: Uri) {
        add.isEnabled = false
        worker.execute {
            val image = runCatching { Converter.load(contentResolver, uri) }.getOrNull()
            runOnUiThread {
                add.isEnabled = true
                if (image == null) toast(getString(R.string.open_error)) else openCrop(image)
            }
        }
    }

    private fun openCrop(image: Bitmap) {
        cropView.setImage(image)
        cropScreen.visibility = View.VISIBLE
        cancelOnBack.isEnabled = true
    }

    private fun closeCrop() {
        cropScreen.visibility = View.GONE
        cropView.setImage(null)
        cancelOnBack.isEnabled = false
    }

    private fun saveSticker() {
        if (cropScreen.visibility != View.VISIBLE) return // toque duplo
        val image = cropView.crop(Converter.STICKER_SIZE)
        val dir = store.dir(pack.id)
        val name = "${UUID.randomUUID()}.webp"
        try {
            Converter.saveSticker(image, File(dir, name))
            if (pack.stickers.isEmpty()) Converter.saveTrayIcon(image, File(dir, "tray.png"))
            addToPack(name)
        } catch (e: Exception) {
            File(dir, name).delete()
            return toast(getString(R.string.save_error))
        }
        closeCrop()
        show()
    }

    // --- vídeo/GIF ---

    private fun openVideo(uri: Uri) {
        val mime = contentResolver.getType(uri).orEmpty()
        if (!mime.startsWith("video/") && mime != "image/gif") return toast(getString(R.string.pick_video))
        add.isEnabled = false
        add.setText(R.string.opening)
        worker.execute {
            val total = runCatching {
                // o FFmpeg precisa de um arquivo, não de um content://
                contentResolver.openInputStream(uri)!!.use { source ->
                    input.outputStream().use { source.copyTo(it) }
                }
                Converter.duration(input)
            }.getOrNull()
            runOnUiThread {
                add.isEnabled = true
                add.setText(R.string.add_video)
                if (total == null) toast(getString(R.string.open_error)) else openTrim(total)
            }
        }
    }

    private fun openTrim(seconds: Double) {
        // sem duração conhecida: supõe o máximo
        totalTenths = (seconds * 10).toInt().takeIf { it > 0 } ?: Converter.MAX_CLIP_TENTHS
        minTenths = min(5, totalTenths)
        durationBar.max = min(Converter.MAX_CLIP_TENTHS, totalTenths) - minTenths
        durationBar.progress = durationBar.max
        startBar.progress = 0
        updateTrim()
        preview.setImageDrawable(null)
        trimScreen.visibility = View.VISIBLE
        cancelOnBack.isEnabled = true
        loadPreview()
    }

    private fun updateTrim() {
        startBar.max = totalTenths - durationTenths
        trimInfo.text = getString(R.string.trim_info, startTenths / 10f, durationTenths / 10f)
    }

    private fun loadPreview() {
        val start = startTenths / 10.0
        worker.execute {
            val png = File(cacheDir, "preview.png")
            val frame = runCatching {
                Converter.extractFrame(input, start, Converter.STICKER_SIZE, png)
                BitmapFactory.decodeFile(png.path)
            }.getOrNull()
            runOnUiThread { preview.setImageBitmap(frame) }
        }
    }

    private fun saveAnimation() {
        val cancelled = AtomicBoolean()
        job = cancelled
        setConverting(true)
        val start = startTenths / 10.0
        val duration = durationTenths / 10.0
        val dir = store.dir(pack.id)
        val id = UUID.randomUUID().toString()
        val name = "$id.webp"
        val soundName = "$id.m4a"
        val first = pack.stickers.isEmpty()

        worker.execute {
            var sound: String? = null
            var note = R.string.saved_no_audio
            val failure = runCatching {
                if (first) Converter.extractFrame(input, start, Converter.TRAY_SIZE, File(dir, "tray.png"))
                Converter.saveAnimation(input, start, duration, File(dir, name), cancelled) { attempt ->
                    runOnUiThread {
                        if (!cancelled.get()) trimInfo.text = getString(R.string.converting, attempt)
                    }
                }
                // o som é opcional: se falhar, a figurinha é salva muda e o usuário é avisado
                runCatching { Converter.saveSound(input, start, duration, File(dir, soundName)) }
                    .onSuccess {
                        if (it) {
                            sound = soundName
                            note = R.string.saved_with_sound
                        }
                    }
                    .onFailure {
                        Log.e("Figurinhas", "falha no som", it)
                        note = R.string.saved_sound_failed
                    }
            }.exceptionOrNull()

            runOnUiThread {
                if (cancelled.get()) {
                    File(dir, name).delete()
                    File(dir, soundName).delete()
                    return@runOnUiThread
                }
                job = null
                setConverting(false)
                val error = failure ?: runCatching { addToPack(name, sound) }.exceptionOrNull()
                // não deixa áudio incompleto para trás
                if (sound == null) File(dir, soundName).delete()
                if (error == null) {
                    closeTrim()
                    show()
                    toast(getString(note))
                } else {
                    File(dir, name).delete()
                    File(dir, soundName).delete()
                    // o Converter já explica o motivo nos IllegalStateException
                    toast((error as? IllegalStateException)?.message ?: getString(R.string.save_error))
                }
            }
        }
    }

    private fun setConverting(converting: Boolean) {
        saveClip.isEnabled = !converting
        startBar.isEnabled = !converting
        durationBar.isEnabled = !converting
        trimScreen.keepScreenOn = converting
        if (!converting) updateTrim()
    }

    private fun cancelJob() {
        val running = job ?: return
        running.set(true)
        FFmpegKit.cancel()
        job = null
    }

    private fun closeTrim() {
        if (trimScreen.visibility != View.VISIBLE) return
        cancelJob()
        setConverting(false)
        trimScreen.visibility = View.GONE
        cancelOnBack.isEnabled = false
    }

    // --- excluir ---

    private fun askDelete(sticker: Sticker) {
        AlertDialog.Builder(this)
            .setTitle(R.string.delete_sticker_title)
            // um pacote já adicionado ao WhatsApp deixa de ser válido com menos de 3
            .setMessage(if (pack.stickers.size == 3) getString(R.string.delete_below_min) else null)
            .setPositiveButton(R.string.delete) { _, _ -> delete(sticker) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun delete(sticker: Sticker) {
        val wasFirst = pack.stickers.first() == sticker
        val updated = pack.copy(version = pack.version + 1, stickers = pack.stickers - sticker)
        store.save(updated)
        pack = updated

        val dir = store.dir(pack.id)
        File(dir, sticker.file).delete()
        sticker.sound?.let { File(dir, it).delete() }
        // o ícone do pacote vinha da figurinha apagada: refaz a partir da nova primeira
        if (wasFirst) pack.stickers.firstOrNull()?.let { next ->
            BitmapFactory.decodeFile(File(dir, next.file).path)
                ?.let { Converter.saveTrayIcon(it, File(dir, StickerProvider.TRAY_ICON)) }
        }
        show()
    }

    // --- WhatsApp ---

    private fun addToWhatsApp() {
        val intent = Intent("com.whatsapp.intent.action.ENABLE_STICKER_PACK")
            .putExtra("sticker_pack_id", pack.id)
            .putExtra("sticker_pack_authority", StickerProvider.authority(this))
            .putExtra("sticker_pack_name", pack.name)
        val installed = listOf("com.whatsapp", "com.whatsapp.w4b").filter {
            Intent(intent).setPackage(it).resolveActivity(packageManager) != null
        }
        // com o WhatsApp e o Business instalados, o Android pergunta qual usar
        if (installed.size == 1) intent.setPackage(installed[0])
        try {
            whatsapp.launch(intent)
        } catch (e: ActivityNotFoundException) {
            toast(getString(R.string.no_whatsapp))
        }
    }

    // --- comum ---

    private fun addToPack(file: String, sound: String? = null) {
        // o WhatsApp exige de 1 a 3 emojis por figurinha
        // e só relê um pacote já adicionado se a versão mudar
        val updated = pack.copy(
            version = pack.version + 1,
            stickers = pack.stickers + Sticker(file, listOf("🙂"), sound),
        )
        store.save(updated)
        pack = updated
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
