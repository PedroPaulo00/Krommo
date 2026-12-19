package com.figurinhas.app

import android.animation.AnimatorInflater
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.content.Context
import android.content.res.Configuration
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.DecelerateInterpolator
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CompoundButton
import android.widget.GridView
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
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
    private val preview by lazy { findViewById<CropView>(R.id.preview) }
    private val startBar by lazy { findViewById<SeekBar>(R.id.startBar) }
    private val durationBar by lazy { findViewById<SeekBar>(R.id.durationBar) }
    private val trimStatus by lazy { findViewById<TextView>(R.id.trimStatus) }
    private val attempts by lazy { findViewById<AttemptsBar>(R.id.attempts) }
    private val noticeView by lazy { findViewById<TextView>(R.id.notice) }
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

    private var sheet: Sheet? = null
    private var noticeHiding = false
    private val hideNotice = Runnable {
        if (noticeView.visibility != View.VISIBLE || noticeHiding) return@Runnable
        noticeHiding = true
        noticeView.animate().alpha(0f).translationY(-noticeShift).setDuration(180).withEndAction {
            if (noticeHiding) noticeView.visibility = View.GONE
            noticeHiding = false
        }.start()
    }
    private val noticeShift get() = 16 * resources.displayMetrics.density

    /** Tela visível (null = a do pacote); as outras só somem depois do fade. */
    private var current: View? = null
    private val grid by lazy { findViewById<GridView>(R.id.grid) }

    /** Só a prévia pedida por último interessa. */
    @Volatile
    private var previewRequest = 0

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
        updateWhatsApp()
        // só vem preenchido quando o WhatsApp recusa o pacote
        val error = result.data?.getStringExtra("validation_error")
        if (result.resultCode == RESULT_CANCELED && error != null) {
            Log.e("Figurinhas", "validation_error: $error")
            showNotice(getString(R.string.whatsapp_rejected, error))
        }
    }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Theming.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_pack)
        Theming.applyBackground(this)
        Theming.fadeIn(this)
        pack = store.get(intent.getStringExtra("packId") ?: "") ?: return finish()

        onBackPressedDispatcher.addCallback(this, cancelOnBack)
        add.setOnClickListener {
            val type = if (pack.animated) PickVisualMedia.ImageAndVideo else PickVisualMedia.ImageOnly
            picker.launch(PickVisualMediaRequest(type))
        }
        grid.emptyView = findViewById(R.id.empty)
        grid.adapter = adapter
        val topLine = findViewById<View>(R.id.topLine)
        val bottomLine = findViewById<View>(R.id.bottomLine)
        grid.viewTreeObserver.addOnPreDrawListener {
            topLine.visibility = if (grid.isShown && grid.canScrollVertically(-1)) View.VISIBLE else View.INVISIBLE
            bottomLine.visibility = if (grid.isShown && grid.canScrollVertically(1)) View.VISIBLE else View.INVISIBLE
            true
        }
        findViewById<View>(R.id.more).setOnClickListener {
            Haptics.tap(it)
            showOptions()
        }
        findViewById<View>(R.id.whatsapp).setOnClickListener {
            Haptics.tap(it)
            addToWhatsApp()
        }
        findViewById<View>(R.id.cancel).setOnClickListener { closeCrop() }
        findViewById<View>(R.id.save).setOnClickListener { saveSticker() }
        findViewById<View>(R.id.cancelClip).setOnClickListener { closeTrim() }
        saveClip.setOnClickListener { saveAnimation() }
        noticeView.setOnClickListener { hideNotice.run() }
        attempts.total = Converter.maxAttempts
        fitHeaders()

        val onSeek = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) = updateTrim()
            override fun onStartTrackingTouch(bar: SeekBar) {}
            override fun onStopTrackingTouch(bar: SeekBar) = loadPreview()
        }
        findViewById<CompoundButton>(R.id.stretch).setOnCheckedChangeListener { _, checked -> preview.stretch = checked }
        startBar.setOnSeekBarChangeListener(onSeek)
        durationBar.setOnSeekBarChangeListener(onSeek)
        refresh()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        fitHeaders()
    }

    override fun onDestroy() {
        noticeView.removeCallbacks(hideNotice)
        sheet?.dismiss()
        cancelJob()
        worker.shutdown()
        super.onDestroy()
    }

    private fun refresh() {
        val type = getString(if (pack.animated) R.string.type_animated else R.string.type_static)
        findViewById<TextView>(R.id.name).text = pack.name
        findViewById<TextView>(R.id.info).text = getString(R.string.pack_info, type, pack.stickers.size)
        findViewById<View>(R.id.more).contentDescription = getString(R.string.pack_options, pack.name)
        findViewById<TextView>(R.id.emptyHelp)
            .setText(if (pack.animated) R.string.no_stickers_animated else R.string.no_stickers_static)

        val ready = pack.stickers.size >= 3
        updateWhatsApp()
        // um só botão principal: adicionar figurinha até completar 3, depois o do WhatsApp
        add.setBackgroundResource(if (ready) R.drawable.button_secondary else R.drawable.button_primary)
        add.setTextColor(getColorStateList(if (ready) R.color.button_text_secondary else R.color.button_text_primary))
        add.setText(if (pack.animated) R.string.add_video else R.string.add_photo)
        add.visibility = if (pack.stickers.size < 30) View.VISIBLE else View.GONE

        adapter.notifyDataSetChanged()
    }

    /** Executa [change] animando a grade: figurinhas deslizam para o novo lugar e a nova entra com fade. */
    private fun animateGrid(change: () -> Unit) {
        val first = grid.firstVisiblePosition
        val before = HashMap<Long, Pair<Int, Int>>()
        for (i in 0 until grid.childCount) {
            if (first + i >= pack.stickers.size) break
            before[adapter.getItemId(first + i)] = grid.getChildAt(i).let { it.left to it.top }
        }
        change()
        grid.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                grid.viewTreeObserver.removeOnPreDrawListener(this)
                val start = grid.firstVisiblePosition
                for (i in 0 until grid.childCount) {
                    if (start + i >= pack.stickers.size) break
                    val cell = grid.getChildAt(i)
                    val old = before[adapter.getItemId(start + i)]
                    if (old == null) {
                        cell.alpha = 0f
                        cell.animate().alpha(1f).setDuration(200).start()
                    } else if (old.first != cell.left || old.second != cell.top) {
                        cell.translationX = (old.first - cell.left).toFloat()
                        cell.translationY = (old.second - cell.top).toFloat()
                        cell.animate().translationX(0f).translationY(0f).setDuration(240)
                            .setInterpolator(DecelerateInterpolator()).start()
                    }
                }
                return true
            }
        })
    }

    private fun updateWhatsApp() {
        val ready = pack.stickers.size >= 3
        val button = findViewById<Button>(R.id.whatsapp).apply { idle(if (ready) R.string.add_whatsapp else R.string.add_whatsapp_min) }
        button.isEnabled = ready
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = if (::pack.isInitialized) pack.stickers.size else 0
        override fun getItem(position: Int) = pack.stickers[position]
        override fun getItemId(position: Int) = pack.stickers[position].file.hashCode().toLong()
        override fun hasStableIds() = true

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView as ThumbView? ?: newCell()
            val sticker = pack.stickers[position]
            view.show(File(store.dir(pack.id), sticker.file))
            view.contentDescription = getString(R.string.sticker_number, position + 1)
            view.setOnClickListener { askDelete(sticker) }
            view.setOnLongClickListener {
                Haptics.tap(it)
                askDelete(sticker)
                true
            }
            return view
        }
    }

    private fun newCell() = ThumbView(this, null).apply {
        layoutParams = AbsListView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        setBackgroundResource(R.drawable.thumb)
        scaleType = ImageView.ScaleType.FIT_CENTER
        foreground = getDrawable(R.drawable.row_ripple)
        stateListAnimator = AnimatorInflater.loadStateListAnimator(context, R.animator.press)
    }

    // --- opções do pacote ---

    private fun showSheet(layout: Int, setup: Sheet.() -> Unit) {
        sheet?.dismiss()
        sheet = Sheet(this, layout).apply(setup).also { it.show() }
    }

    private fun showOptions() = showSheet(R.layout.sheet_pack) {
        title(pack.name)
        onClick(R.id.rename) { askRename() }
        onClick(R.id.delete) { askDeletePack() }
    }

    private fun askRename() = showSheet(R.layout.sheet_name) {
        rename(pack.name) { name ->
            // o WhatsApp só relê o pacote se a versão mudar
            val updated = pack.copy(name = name, version = pack.version + 1)
            store.save(updated)
            pack = updated
            refresh()
        }
    }

    private fun askDeletePack() = showSheet(R.layout.sheet_delete) {
        title(getString(R.string.delete_pack_title, pack.name))
        onClick(R.id.confirm, Haptics::warn) {
            store.delete(pack.id)
            finish()
        }
    }

    // --- recorte e trecho ---

    /** Mostra o recorte ou o trecho no lugar da tela do pacote; null volta para ela. */
    private fun showScreen(screen: View?) {
        current = screen
        val packScreen = findViewById<View>(R.id.packScreen)
        crossFade(packScreen, screen == null, View.INVISIBLE)
        crossFade(cropScreen, screen == cropScreen, View.GONE)
        crossFade(trimScreen, screen == trimScreen, View.GONE)
        cancelOnBack.isEnabled = screen != null
    }

    private fun crossFade(view: View, visible: Boolean, hidden: Int) {
        view.animate().cancel()
        if (visible) {
            if (view.visibility != View.VISIBLE) view.alpha = 0f
            view.visibility = View.VISIBLE
            view.animate().alpha(1f).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
        } else if (view.visibility == View.VISIBLE) {
            view.animate().alpha(0f).setDuration(150).withEndAction {
                view.visibility = hidden
                view.alpha = 1f
            }.start()
        }
    }

    /** Com o celular deitado os títulos saem, para sobrar espaço para a imagem. */
    private fun fitHeaders() {
        val visibility = if (resources.configuration.screenHeightDp < 500) View.GONE else View.VISIBLE
        findViewById<View>(R.id.cropHeader).visibility = visibility
        findViewById<View>(R.id.trimHeader).visibility = visibility
    }

    // --- foto ---

    private fun openPhoto(uri: Uri) {
        add.busy(R.string.opening)
        worker.execute {
            val image = runCatching { Converter.load(contentResolver, uri) }.getOrNull()
            runOnUiThread {
                add.idle(R.string.add_photo)
                if (image == null) showNotice(getString(R.string.open_error)) else openCrop(image)
            }
        }
    }

    private fun openCrop(image: Bitmap) {
        hideNotice.run()
        cropView.setImage(image)
        showScreen(cropScreen)
    }

    private fun closeCrop() {
        if (current !== cropScreen) return
        showScreen(null)
        cropView.postDelayed({ if (current !== cropScreen) cropView.setImage(null) }, 250)
    }

    private fun saveSticker() {
        if (current !== cropScreen) return // toque duplo
        val image = cropView.crop(Converter.STICKER_SIZE)
        val dir = store.dir(pack.id)
        val name = "${UUID.randomUUID()}.webp"
        try {
            Converter.saveSticker(image, File(dir, name))
            if (pack.stickers.isEmpty()) Converter.saveTrayIcon(image, File(dir, "tray.png"))
            addToPack(name)
        } catch (e: Exception) {
            File(dir, name).delete()
            return showNotice(getString(R.string.save_error))
        }
        Haptics.confirm(cropScreen)
        closeCrop()
        animateGrid { refresh() }
    }

    // --- vídeo/GIF ---

    private fun openVideo(uri: Uri) {
        val mime = contentResolver.getType(uri).orEmpty()
        if (!mime.startsWith("video/") && mime != "image/gif") return showNotice(getString(R.string.pick_video))
        add.busy(R.string.opening)
        worker.execute {
            val total = runCatching {
                // o FFmpeg precisa de um arquivo, não de um content://
                contentResolver.openInputStream(uri)!!.use { source ->
                    input.outputStream().use { source.copyTo(it) }
                }
                Converter.duration(input)
            }.getOrNull()
            runOnUiThread {
                add.idle(R.string.add_video)
                if (total == null) showNotice(getString(R.string.open_error)) else openTrim(total)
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
        preview.setImage(null)
        findViewById<CompoundButton>(R.id.stretch).isChecked = false
        hideNotice.run()
        showScreen(trimScreen)
        loadPreview()
    }

    private fun updateTrim() {
        startBar.max = totalTenths - durationTenths
        startBar.isEnabled = startBar.max > 0 // duração = vídeo inteiro: não há início para escolher
        startBar.alpha = if (startBar.isEnabled) 1f else 0.4f
        findViewById<TextView>(R.id.startValue).text = getString(R.string.seconds_value, startTenths / 10f)
        findViewById<TextView>(R.id.durationValue).text = getString(R.string.seconds_value, durationTenths / 10f)
    }

    private fun loadPreview() {
        val start = startTenths / 10.0
        val request = ++previewRequest
        preview.alpha = 0.45f
        worker.execute {
            if (request != previewRequest) return@execute
            val png = File(cacheDir, "preview.png")
            val frame = runCatching {
                Converter.extractPreview(input, start, png)
                BitmapFactory.decodeFile(png.path)
            }.getOrNull()
            runOnUiThread {
                if (request != previewRequest) return@runOnUiThread
                preview.alpha = 1f
                if (frame != null) {
                    // o primeiro quadro define a imagem; os seguintes mantêm o recorte já escolhido
                    if (preview.region() == null) preview.setImage(frame) else preview.swapImage(frame)
                }
            }
        }
    }

    private fun saveAnimation() {
        val cancelled = AtomicBoolean()
        job = cancelled
        hideNotice.run()
        setConverting(true)
        val start = startTenths / 10.0
        val duration = durationTenths / 10.0
        val region = preview.region()
        val dir = store.dir(pack.id)
        val id = UUID.randomUUID().toString()
        val name = "$id.webp"
        val soundName = "$id.m4a"
        val first = pack.stickers.isEmpty()

        worker.execute {
            var sound: String? = null
            var note = R.string.saved_no_audio
            val failure = runCatching {
                if (first) Converter.extractFrame(input, start, Converter.TRAY_SIZE, File(dir, "tray.png"), region)
                Converter.saveAnimation(input, start, duration, File(dir, name), region, cancelled) { attempt ->
                    runOnUiThread {
                        if (!cancelled.get()) {
                            attempts.current = attempt
                            trimStatus.text = getString(R.string.attempt, attempt, Converter.maxAttempts)
                        }
                    }
                }
                runOnUiThread { if (!cancelled.get()) trimStatus.setText(R.string.converting_sound) }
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
                    Haptics.confirm(trimScreen)
                    closeTrim()
                    animateGrid { refresh() }
                    showNotice(getString(note))
                } else {
                    File(dir, name).delete()
                    File(dir, soundName).delete()
                    // o Converter já explica o motivo nos IllegalStateException
                    showNotice((error as? IllegalStateException)?.message ?: getString(R.string.save_error))
                }
            }
        }
    }

    private fun setConverting(converting: Boolean) {
        findViewById<View>(R.id.trimControls).visibility = if (converting) View.INVISIBLE else View.VISIBLE
        findViewById<View>(R.id.converting).visibility = if (converting) View.VISIBLE else View.INVISIBLE
        // convertendo, o único botão é o de cancelar
        saveClip.visibility = if (converting) View.GONE else View.VISIBLE
        attempts.current = 0
        trimStatus.setText(R.string.preparing)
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
        if (current !== trimScreen) return
        cancelJob()
        setConverting(false)
        showScreen(null)
    }

    // --- excluir ---

    private fun askDelete(sticker: Sticker) = showSheet(R.layout.sheet_sticker) {
        findViewById<ThumbView>(R.id.sticker).show(File(store.dir(pack.id), sticker.file))
        // um pacote já adicionado ao WhatsApp deixa de ser válido com menos de 3
        findViewById<View>(R.id.message).visibility = if (pack.stickers.size == 3) View.VISIBLE else View.GONE
        onClick(R.id.confirm, Haptics::warn) { delete(sticker) }
    }

    /** A figurinha some com fade antes de a grade se reorganizar. */
    private fun delete(sticker: Sticker) {
        val cell = grid.getChildAt(pack.stickers.indexOf(sticker) - grid.firstVisiblePosition)
        if (cell == null) return remove(sticker)
        cell.animate().alpha(0f).setDuration(180).withEndAction {
            cell.alpha = 1f
            animateGrid { remove(sticker) }
        }.start()
    }

    private fun remove(sticker: Sticker) {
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
        refresh()
    }

    // --- WhatsApp ---

    private fun addToWhatsApp() {
        val intent = Intent("com.whatsapp.intent.action.ENABLE_STICKER_PACK")
            .putExtra("sticker_pack_id", pack.id)
            .putExtra("sticker_pack_authority", StickerProvider.authority(this))
            .putExtra("sticker_pack_name", StickerProvider.displayName(pack.name))
        val installed = listOf("com.whatsapp", "com.whatsapp.w4b").filter {
            Intent(intent).setPackage(it).resolveActivity(packageManager) != null
        }
        // com o WhatsApp e o Business instalados, o Android pergunta qual usar
        if (installed.size == 1) intent.setPackage(installed[0])
        findViewById<Button>(R.id.whatsapp).busy(R.string.opening)
        try {
            whatsapp.launch(intent)
        } catch (e: ActivityNotFoundException) {
            updateWhatsApp()
            showNotice(getString(R.string.no_whatsapp))
        }
    }

    // --- comum ---

    private fun addToPack(file: String, sound: String? = null) {
        // o WhatsApp exige de 1 a 3 emojis por figurinha
        // e só relê um pacote já adicionado se a versão mudar
        val updated = pack.copy(
            version = pack.version + 1,
            stickers = pack.stickers + Sticker(file, listOf(StickerProvider.EMOJI), sound),
        )
        store.save(updated)
        pack = updated
    }

    private fun showNotice(text: String) {
        noticeView.removeCallbacks(hideNotice)
        noticeHiding = false
        noticeView.animate().cancel()
        noticeView.text = text
        if (noticeView.visibility != View.VISIBLE) {
            noticeView.alpha = 0f
            noticeView.translationY = -noticeShift
        }
        noticeView.visibility = View.VISIBLE
        noticeView.animate().alpha(1f).translationY(0f).setDuration(220)
            .setInterpolator(DecelerateInterpolator()).start()
        noticeView.postDelayed(hideNotice, 6000)
    }
}
