package com.figurinhas.app

import android.animation.AnimatorInflater
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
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
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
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
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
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
    private val noticeView by lazy { findViewById<TextView>(R.id.notice) }
    private val saveClip by lazy { findViewById<Button>(R.id.saveClip) }
    private val add by lazy { findViewById<Button>(R.id.add) }
    private val save by lazy { findViewById<Button>(R.id.save) }
    private val cutButton by lazy { findViewById<Button>(R.id.photoCut) }
    private val outlineButton by lazy { findViewById<Button>(R.id.photoOutline) }
    private val cropLayers by lazy { findViewById<OverlayView>(R.id.cropLayers) }
    private val clipLayers by lazy { findViewById<OverlayView>(R.id.clipLayers) }

    // copiar e converter são lentos; uma tarefa por vez
    private val worker = Executors.newSingleThreadExecutor()
    private val input by lazy { File(cacheDir, "input") }

    // assistir ao trecho; [playable] é o [input] ou, se o player não o abre (GIF), uma cópia convertida
    private val player by lazy {
        ClipPlayer(findViewById(R.id.player), preview, onStopped = { updatePlayButton() }, onError = { playFallback() })
    }
    // som da figurinha aberta na folha de opções
    private var stickerSound: MediaPlayer? = null

    private var playable: File? = null
    private var resumePlay = false

    // trecho escolhido, em décimos de segundo (as barras usam essa unidade)
    private var totalTenths = 0
    private var minTenths = 0
    private val startTenths get() = startBar.progress
    private val durationTenths get() = minTenths + durationBar.progress

    // foto em edição, com o fundo; isCut = a tela mostra a versão sem fundo
    private var photo: Bitmap? = null
    private var isCut = false
    private var outlined = true
    private var cutRequest = 0
    private val cutout by lazy { Cutout(applicationContext) }

    private var sheet: Sheet? = null
    private var effects = Effects()
    // criado já aqui: o seletor de arquivo precisa ser registrado antes de a tela abrir
    private val archive = ArchiveHelper(this, { store }, { showNotice(it) }, {})

    // figurinha excluída que ainda pode voltar (ver remove)
    private class Undo(val sticker: Sticker, val index: Int, val wasFirst: Boolean)
    private var undo: Undo? = null
    private val commitUndo = Runnable { commitDelete() }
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

    // uma figurinha terminou, falhou ou avançou de tentativa
    private val onJobs: () -> Unit = jobs@{
        val fresh = store.get(pack.id) ?: return@jobs finish()
        if (fresh != pack) {
            pack = fresh
            refresh()
        } else {
            adapter.notifyDataSetChanged() // só o andamento mudou
            updateWhatsApp()
        }
        updateJobSheet()
        // avisa uma vez por falha nova (não a cada atualização)
        val failed = failedStickers().map { it.file }.toSet()
        if ((failed - knownFailed).isNotEmpty()) showNotice(getString(R.string.job_failed_notice))
        knownFailed = failed
    }
    private var knownFailed = emptySet<String>()

    // folha aberta de uma figurinha em preparo: acompanha o andamento dela
    private var jobSheet: Pair<Sheet, Sticker>? = null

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
        Jobs.start(this)
        Jobs.addListener(onJobs)
        knownFailed = failedStickers().map { it.file }.toSet()

        onBackPressedDispatcher.addCallback(this, cancelOnBack)
        add.setOnClickListener {
            val type = if (pack.animated) PickVisualMedia.ImageAndVideo else PickVisualMedia.ImageOnly
            picker.launch(PickVisualMediaRequest(type))
        }
        grid.emptyView = findViewById(R.id.empty)
        grid.adapter = adapter
        ThumbView.pauseWhileScrolling(grid)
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
        save.setOnClickListener { saveSticker() }
        findViewById<View>(R.id.cancelClip).setOnClickListener { closeTrim() }
        saveClip.setOnClickListener { saveAnimation(again = false) }
        findViewById<View>(R.id.saveAgain).setOnClickListener {
            Haptics.confirm(it)
            saveAnimation(again = true)
        }
        noticeView.setOnClickListener { if (undo != null) undoDelete() else hideNotice.run() }
        fitScreen()

        val onSeek = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) = updateTrim()
            // tocando, para enquanto arrasta e recomeça do novo trecho ao soltar
            override fun onStartTrackingTouch(bar: SeekBar) {
                resumePlay = player.isPlaying
                player.stop()
            }
            override fun onStopTrackingTouch(bar: SeekBar) {
                loadPreview()
                if (resumePlay) startPlay()
                resumePlay = false
            }
        }
        findViewById<View>(R.id.playClip).setOnClickListener {
            Haptics.tap(it)
            if (player.isPlaying) player.stop() else startPlay()
        }
        findViewById<CompoundButton>(R.id.stretch).setOnCheckedChangeListener { _, checked -> preview.stretch = checked }
        startBar.setOnSeekBarChangeListener(onSeek)
        durationBar.setOnSeekBarChangeListener(onSeek)
        findViewById<View>(R.id.effectsButton).setOnClickListener {
            Haptics.tap(it)
            showEffects()
        }
        cutButton.setOnClickListener {
            Haptics.tap(it)
            toggleBackground()
        }
        outlineButton.setOnClickListener {
            Haptics.tap(it)
            outlined = !outlined
            cropView.setOutline(outlined)
            updateOutlineButton()
        }
        bindLayerTools(cropLayers, R.id.photoText, R.id.photoEmoji)
        bindLayerTools(clipLayers, R.id.clipText, R.id.clipEmoji)
        refresh()
        // aberto pelo "Compartilhar" de outro app: já vai para o recorte ou para o trecho
        intent.data?.let { uri ->
            intent.data = null
            if (savedInstanceState == null) if (pack.animated) openVideo(uri) else openPhoto(uri)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        fitScreen()
    }

    override fun onPause() {
        if (current === trimScreen) player.stop()
        stickerSound?.let { if (it.isPlaying) it.pause() }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        // voltou com a folha da figurinha aberta
        if (sheet?.isShowing == true) stickerSound?.start()
    }

    override fun onStop() {
        ThumbView.scrollEnded(grid)
        super.onStop()
    }

    override fun onDestroy() {
        noticeView.removeCallbacks(hideNotice)
        sheet?.dismiss()
        archive.close()
        commitDelete()
        stickerSound?.release()
        stickerSound = null
        Jobs.removeListener(onJobs)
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

    /** Só com todas prontas: o WhatsApp lê o pacote uma vez, e as que faltassem ficariam de fora. */
    private fun updateWhatsApp() {
        val waiting = pack.pendingCount
        val failed = failedStickers().size
        val ready = pack.stickers.size >= 3 && waiting == 0
        val button = findViewById<Button>(R.id.whatsapp)
        when {
            failed > 0 -> button.idle(resources.getQuantityString(R.plurals.failed_stickers, failed, failed))
            waiting > 0 -> button.idle(resources.getQuantityString(R.plurals.waiting_stickers, waiting, waiting))
            else -> button.idle(if (pack.stickers.size >= 3) R.string.add_whatsapp else R.string.add_whatsapp_min)
        }
        button.isEnabled = ready
    }

    private fun failedStickers() = pack.stickers.filter { it.pending && Jobs.state(it)?.status == Jobs.Status.FAILED }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = if (::pack.isInitialized) pack.stickers.size else 0
        override fun getItem(position: Int) = pack.stickers[position]
        override fun getItemId(position: Int) = pack.stickers[position].file.hashCode().toLong()
        override fun hasStableIds() = true

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView as ThumbView? ?: newCell()
            val sticker = pack.stickers[position]
            val state = Jobs.state(sticker)
            view.show(store.thumb(pack.id, sticker), sticker.sound != null)
            view.setJob(sticker.pending, state)
            view.contentDescription = getString(
                when {
                    state?.status == Jobs.Status.FAILED -> R.string.sticker_number_failed
                    sticker.pending -> R.string.sticker_number_waiting
                    sticker.sound != null -> R.string.sticker_number_sound
                    else -> R.string.sticker_number
                },
                position + 1,
            )
            val open = { if (sticker.pending) showJob(sticker) else askDelete(sticker) }
            view.setOnClickListener { open() }
            view.setOnLongClickListener {
                Haptics.tap(it)
                open()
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
        onClick(R.id.export) { archive.export(pack) }
        onClick(R.id.delete) { askDeletePack() }
    }

    private fun askRename() = showSheet(R.layout.sheet_name) {
        rename(pack.name) { name ->
            // o WhatsApp só relê o pacote se a versão mudar
            pack = store.update(pack.id) { it.copy(name = name, version = it.version + 1) } ?: return@rename finish()
            refresh()
        }
    }

    private fun askDeletePack() = showSheet(R.layout.sheet_delete) {
        title(getString(R.string.delete_pack_title, pack.name))
        onClick(R.id.confirm, Haptics::warn) {
            Jobs.cancelPack(pack.id)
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

    /** Com o celular deitado os títulos saem e os controles do vídeo vão para o lado dele. */
    private fun fitScreen() {
        val short = resources.configuration.screenHeightDp < 500
        val visibility = if (short) View.GONE else View.VISIBLE
        findViewById<View>(R.id.cropHeader).visibility = visibility
        findViewById<View>(R.id.trimHeader).visibility = visibility

        val match = LinearLayout.LayoutParams.MATCH_PARENT
        val wrap = LinearLayout.LayoutParams.WRAP_CONTENT
        findViewById<LinearLayout>(R.id.trimBody).orientation =
            if (short) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        findViewById<View>(R.id.trimFrame).layoutParams =
            if (short) LinearLayout.LayoutParams(0, match, 1f) else LinearLayout.LayoutParams(match, 0, 1f)
        findViewById<View>(R.id.trimSide).layoutParams =
            if (short) LinearLayout.LayoutParams(0, match, 1.2f) else LinearLayout.LayoutParams(match, wrap)
        findViewById<View>(R.id.trimScroll).layoutParams =
            if (short) LinearLayout.LayoutParams(match, 0, 1f) else LinearLayout.LayoutParams(match, wrap)
    }

    private fun bindLayerTools(layers: OverlayView, text: Int, emoji: Int) {
        val editor = LayerEditor(layers, ::showSheet)
        findViewById<View>(text).setOnClickListener {
            Haptics.tap(it)
            editor.askText()
        }
        findViewById<View>(emoji).setOnClickListener {
            Haptics.tap(it)
            editor.askEmoji()
        }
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
        photo = image
        showPhoto(null)
        cropLayers.clear()
        showScreen(cropScreen)
    }

    private fun closeCrop() {
        if (current !== cropScreen) return
        showScreen(null)
        cropView.postDelayed({
            if (current !== cropScreen) {
                cropView.setImage(null)
                photo = null
            }
        }, 250)
    }

    /** Mostra a foto original ou, com [cut], só o assunto dela, sem o fundo. */
    private fun showPhoto(cut: Bitmap?) {
        cutRequest++ // um recorte em andamento não vale mais
        isCut = cut != null
        if (cut != null) cropView.setCutout(cut, outlined) else cropView.setImage(photo)
        cutButton.idle(if (isCut) R.string.cut_restore else R.string.cut_background)
        save.isEnabled = true
        updateOutlineButton()
    }

    private fun updateOutlineButton() {
        outlineButton.visibility = if (isCut) View.VISIBLE else View.GONE
        outlineButton.setText(if (outlined) R.string.outline_off else R.string.outline_on)
    }

    private fun toggleBackground() {
        if (isCut) return showPhoto(null)
        val source = photo ?: return
        val request = ++cutRequest
        cutButton.busy(R.string.cut_working)
        save.isEnabled = false // senão salvaria com o fundo
        cutout.remove(
            source, worker,
            onDownload = {
                if (request == cutRequest && current === cropScreen) {
                    cutButton.busy(R.string.cut_downloading)
                    showNotice(getString(R.string.cut_download_help))
                }
            },
            onDone = done@{ image, failure ->
                // fechou a tela ou trocou de foto enquanto isso
                if (request != cutRequest || current !== cropScreen || isDestroyed) return@done
                showPhoto(image)
                when (failure) {
                    Cutout.Failure.NO_SUBJECT -> showNotice(getString(R.string.cut_no_subject))
                    Cutout.Failure.UNAVAILABLE -> showNotice(getString(R.string.cut_unavailable))
                    null -> hideNotice.run()
                }
            },
        )
    }

    private fun saveSticker() {
        if (current !== cropScreen || !save.isEnabled) return // toque duplo
        val image = cropView.crop(Converter.STICKER_SIZE)
        cropLayers.drawOn(image)
        save.busy(R.string.preparing)
        worker.execute {
            val file = File(cacheDir, "draft.webp")
            val ok = runCatching { Converter.saveSticker(image, file) }.isSuccess
            runOnUiThread {
                save.idle(R.string.save)
                if (current !== cropScreen || isDestroyed) return@runOnUiThread // cancelou enquanto salvava
                if (ok) showPreview(file, R.string.preview_static) else showNotice(getString(R.string.save_error))
            }
        }
    }

    // --- prévia final ---

    /**
     * Mostra a figurinha pronta nos fundos claro e escuro do WhatsApp. Só ao confirmar ela entra no pacote;
     * "Ajustar", voltar ou tocar fora retorna à edição como estava.
     */
    private fun showPreview(file: File, info: Int) = showSheet(R.layout.sheet_preview) {
        for (id in listOf(R.id.onLight, R.id.onDark)) {
            val view = findViewById<ImageView>(id)
            if (Build.VERSION.SDK_INT >= 28) {
                val image = runCatching { ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) }.getOrNull()
                view.setImageDrawable(image)
                (image as? AnimatedImageDrawable)?.start()
            } else {
                view.setImageBitmap(BitmapFactory.decodeFile(file.path)) // antes do Android 9, só o primeiro quadro
            }
        }
        findViewById<TextView>(R.id.message).text = getString(info, file.length() / 1024)
        onClick(R.id.confirm, Haptics::confirm) { if (keep(file)) finishEdit() }
    }

    /** Leva o rascunho (foto) do cache para o pacote. */
    private fun keep(draft: File): Boolean {
        val dir = store.dir(pack.id)
        val file = File(dir, "${UUID.randomUUID()}.webp")
        try {
            draft.copyTo(file)
            // o WhatsApp exige de 1 a 3 emojis por figurinha
            // e só relê um pacote já adicionado se a versão mudar
            val sticker = Sticker(file.name, listOf(StickerProvider.EMOJI))
            // o WhatsApp recusa pacote com mais de 30
            pack = checkNotNull(store.update(pack.id) {
                if (it.stickers.size >= 30) null else it.copy(version = it.version + 1, stickers = it.stickers + sticker)
            })
            if (pack.stickers.first() == sticker) refreshTray(dir, sticker)
        } catch (e: Exception) {
            Log.e("Figurinhas", "falha ao salvar", e)
            file.delete()
            showNotice(getString(R.string.save_error))
            return false
        }
        return true
    }

    private fun finishEdit() {
        closeCrop()
        closeTrim()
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
                // apagar antes: a fila pode estar usando o anterior pelo mesmo arquivo (link), e
                // escrever por cima trocaria o vídeo dela
                input.delete()
                playable = null
                File(cacheDir, PLAY_COPY).delete()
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

    private fun startPlay() {
        val file = playable ?: input.also { playable = it }
        player.play(file, startTenths / 10.0, durationTenths / 10.0, effects.speed)
        updatePlayButton()
    }

    private fun updatePlayButton() {
        val button = findViewById<Button>(R.id.playClip)
        val playing = player.isPlaying
        button.idle(if (playing) R.string.stop_clip else R.string.play_clip)
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(if (playing) R.drawable.ic_stop else R.drawable.ic_play, 0, 0, 0)
    }

    /** O player não abriu o arquivo: converte uma cópia que ele toca (uma vez por vídeo) e tenta de novo. */
    private fun playFallback() {
        val button = findViewById<Button>(R.id.playClip)
        if (playable !== input) {
            button.idle(R.string.play_clip)
            return showNotice(getString(R.string.play_error))
        }
        button.busy(R.string.play_preparing)
        val copy = File(cacheDir, PLAY_COPY)
        val source = input
        worker.execute {
            val ok = runCatching { Converter.playable(source, copy) }.isSuccess
            runOnUiThread {
                if (current !== trimScreen || isDestroyed) return@runOnUiThread
                if (ok) {
                    playable = copy
                    startPlay()
                } else {
                    playable = copy // não adianta tentar de novo
                    button.idle(R.string.play_clip)
                    showNotice(getString(R.string.play_error))
                }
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
        effects = Effects()
        clipLayers.clear()
        player.stop(notify = false)
        updatePlayButton()
        updateSaveAgain()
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
        val used = min(durationTenths / 10.0, effects.maxInputSeconds())
        findViewById<TextView>(R.id.resultInfo).text = getString(R.string.result_seconds, effects.outputSeconds(used))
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

    /**
     * A conversão vai para a fila ([Jobs]) e a figurinha aparece já no pacote, ainda carregando.
     * Com [again], o trecho continua aberto para cortar outro pedaço do mesmo vídeo.
     */
    private fun saveAnimation(again: Boolean) {
        if (current !== trimScreen) return // toque duplo
        val size = Converter.STICKER_SIZE
        // o que se vê agora, com textos e emojis: fica no lugar da figurinha até ela ficar pronta
        val frame = if (preview.hasImage) preview.crop(size).also { clipLayers.drawOn(it) } else null
        val updated = runCatching {
            Jobs.enqueue(
                this, pack.id, input, startTenths / 10.0, durationTenths / 10.0,
                preview.region(), effects, clipLayers.render(size), frame,
            )
        }.onFailure { Log.e("Figurinhas", "falha ao pôr na fila", it) }.getOrNull()
            ?: return showNotice(getString(R.string.save_error))
        if (again) {
            pack = updated
            refresh()
            updateSaveAgain()
            showNotice(getString(R.string.sticker_queued))
            return
        }
        hideNotice.run()
        closeTrim()
        animateGrid { pack = updated; refresh() }
    }

    /** Só se ainda couber outra depois desta. */
    private fun updateSaveAgain() {
        findViewById<View>(R.id.saveAgain).visibility = if (pack.stickers.size < 29) View.VISIBLE else View.GONE
    }

    // --- figurinha em preparo ---

    private fun showJob(sticker: Sticker) {
        showSheet(R.layout.sheet_job) {
            findViewById<View>(R.id.remove).setOnClickListener {
                if (!isShowing) return@setOnClickListener
                Haptics.warn(it)
                dismiss()
                pack = Jobs.cancel(pack.id, sticker) ?: return@setOnClickListener finish()
                animateGrid { refresh() }
            }
            findViewById<View>(R.id.retry).setOnClickListener {
                Haptics.confirm(it)
                Jobs.retry(sticker) // a folha continua aberta, agora mostrando o andamento
            }
            setOnDismissListener { if (jobSheet?.first === this) jobSheet = null }
        }
        jobSheet = sheet!! to sticker
        updateJobSheet()
    }

    private fun updateJobSheet() {
        val (sheet, sticker) = jobSheet ?: return
        val current = pack.stickers.find { it.file == sticker.file }
        // ficou pronta (ou saiu do pacote): a folha não tem mais o que mostrar
        if (current == null || !current.pending) {
            sheet.dismiss()
            if (current != null) showNotice(getString(R.string.sticker_saved))
            return
        }
        val state = Jobs.state(current)
        val failed = state?.status == Jobs.Status.FAILED
        with(sheet) {
            findViewById<ThumbView>(R.id.sticker).apply {
                show(store.thumb(pack.id, current))
                setJob(true, state)
            }
            findViewById<TextView>(R.id.title).setText(if (failed) R.string.job_title_failed else R.string.job_title)
            findViewById<TextView>(R.id.status).text = when {
                failed -> null
                state?.status == Jobs.Status.RUNNING && state.attempt > 0 ->
                    getString(R.string.attempt, state.attempt, Converter.maxAttempts)
                state?.status == Jobs.Status.RUNNING -> getString(R.string.job_starting)
                else -> getString(R.string.job_waiting)
            }
            findViewById<View>(R.id.status).visibility = if (failed) View.GONE else View.VISIBLE
            findViewById<TextView>(R.id.message).text =
                if (failed) getString(R.string.job_failed_message, state?.error.orEmpty()) else getString(R.string.job_help)
            findViewById<View>(R.id.cancel).visibility = if (failed) View.GONE else View.VISIBLE
            findViewById<View>(R.id.retry).visibility = if (failed) View.VISIBLE else View.GONE
            // na fila ainda não há o que parar
            val running = state?.status == Jobs.Status.RUNNING
            findViewById<TextView>(R.id.remove).setText(if (running) R.string.job_stop else R.string.job_remove)
        }
    }

    private fun showEffects() = showSheet(R.layout.sheet_effects) {
        val speedBar = findViewById<SeekBar>(R.id.speedBar)
        val speedValue = findViewById<TextView>(R.id.speedValue)
        val reverse = findViewById<CompoundButton>(R.id.reverse)
        val boomerang = findViewById<CompoundButton>(R.id.boomerang)
        speedBar.progress = Math.round((effects.speed - 0.5f) / 0.25f)
        speedValue.text = getString(R.string.speed_value, effects.speed)
        reverse.isChecked = effects.reverse
        boomerang.isChecked = effects.boomerang
        speedBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                effects = effects.copy(speed = 0.5f + 0.25f * progress)
                player.setSpeed(effects.speed)
                speedValue.text = getString(R.string.speed_value, effects.speed)
                updateTrim()
            }
            override fun onStartTrackingTouch(bar: SeekBar) {}
            override fun onStopTrackingTouch(bar: SeekBar) {}
        })
        reverse.setOnCheckedChangeListener { _, on ->
            effects = effects.copy(reverse = on)
            updateTrim()
        }
        boomerang.setOnCheckedChangeListener { _, on ->
            effects = effects.copy(boomerang = on)
            updateTrim()
        }
    }

    private fun closeTrim() {
        if (current !== trimScreen) return
        player.stop(notify = false)
        showScreen(null)
    }

    // --- excluir ---
    // O pacote em [pack] pode estar velho (a fila grava por fora): as mudanças relêem o disco por [PackStore.update]
    // e acham a figurinha pelo arquivo, não por igualdade (o `pending` dela pode ter mudado).

    private fun indexOf(sticker: Sticker) = pack.stickers.indexOfFirst { it.file == sticker.file }

    private fun askDelete(sticker: Sticker) = showSheet(R.layout.sheet_sticker) {
        val view = findViewById<ThumbView>(R.id.sticker)
        sticker.sound?.let { playStickerSound(File(store.dir(pack.id), it), view, this) }
        view.show(store.thumb(pack.id, sticker), sticker.sound != null)
        // seletor de emoji: tocar troca e fecha a folha
        val dialog = this
        val row = findViewById<LinearLayout>(R.id.emojis)
        val current = sticker.emojis.firstOrNull()
        for (emoji in StickerProvider.EMOJI_CHOICES) {
            row.addView(TextView(context).apply {
                text = emoji
                textSize = 24f
                gravity = Gravity.CENTER
                alpha = if (emoji == current) 1f else 0.45f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    Haptics.tap(it)
                    dialog.dismiss()
                    setEmoji(sticker, emoji)
                }
            })
        }
        val index = indexOf(sticker)
        findViewById<View>(R.id.moveBack).visibility = if (index > 0) View.VISIBLE else View.GONE
        findViewById<View>(R.id.moveForward).visibility = if (index in 0 until pack.stickers.lastIndex) View.VISIBLE else View.GONE
        onClick(R.id.moveBack) { move(sticker, -1) }
        onClick(R.id.moveForward) { move(sticker, +1) }
        // só pacotes do mesmo tipo e com espaço; e só figurinha pronta, que já tem arquivo
        val targets = store.all().filter { it.id != pack.id && it.animated == pack.animated && it.stickers.size < 30 }
        if (targets.isEmpty() || sticker.pending) findViewById<View>(R.id.moveTo).visibility = View.GONE
        else onClick(R.id.moveTo) { askMoveTo(sticker, targets) }
        // um pacote já adicionado ao WhatsApp deixa de ser válido com menos de 3
        findViewById<View>(R.id.message).visibility = if (pack.stickers.size == 3) View.VISIBLE else View.GONE
        onClick(R.id.confirm, Haptics::warn) { delete(sticker) }
    }

    /** Toca o som em loop, junto com a animação, até a folha [sheet] fechar. */
    private fun playStickerSound(file: File, view: ThumbView, sheet: Sheet) {
        val sound = MediaPlayer()
        val ready = runCatching {
            sound.setDataSource(file.path)
            sound.isLooping = true
            sound.prepare()
        }.onFailure { Log.w("Figurinhas", "som ilegível", it) }.isSuccess
        if (!ready) return sound.release()
        stickerSound = sound
        var closed = false
        view.onShown = { if (!closed) sound.start() }
        sheet.setOnDismissListener {
            closed = true
            sound.release()
            if (stickerSound === sound) stickerSound = null
        }
    }

    /** A figurinha some com fade antes de a grade se reorganizar. */
    private fun delete(sticker: Sticker) {
        val cell = grid.getChildAt(indexOf(sticker) - grid.firstVisiblePosition)
        if (cell == null) return remove(sticker)
        cell.animate().alpha(0f).setDuration(180).withEndAction {
            cell.alpha = 1f
            animateGrid { remove(sticker) }
        }.start()
    }

    /** Tira a figurinha do pacote e mostra o aviso para desfazer; os arquivos só saem depois dele. */
    private fun remove(sticker: Sticker) {
        commitDelete()
        val fresh = store.get(pack.id) ?: return finish()
        // ainda convertendo: para a conversão e some de vez (não há arquivo para guardar no desfazer)
        if (fresh.stickers.find { it.file == sticker.file }?.pending == true) {
            pack = Jobs.cancel(pack.id, sticker) ?: return finish()
            refresh()
            return
        }
        val index = fresh.stickers.indexOfFirst { it.file == sticker.file }
        if (index < 0) return refresh()
        val gone = fresh.stickers[index]
        pack = store.update(pack.id) { p ->
            p.copy(version = p.version + 1, stickers = p.stickers.filter { it.file != sticker.file })
        } ?: return finish()
        undo = Undo(gone, index, wasFirst = index == 0)
        refresh()
        showText(getString(R.string.sticker_deleted))
        noticeView.postDelayed(commitUndo, 6000)
    }

    /** Apaga de vez os arquivos da figurinha excluída e refaz o ícone, se ela era a primeira. */
    private fun commitDelete() {
        val gone = undo ?: return
        undo = null
        noticeView.removeCallbacks(commitUndo)
        val dir = store.dir(pack.id)
        File(dir, gone.sticker.file).delete()
        gone.sticker.sound?.let { File(dir, it).delete() }
        // o ícone do pacote vinha da figurinha apagada: refaz a partir da nova primeira
        if (gone.wasFirst) refreshTray(dir, store.get(pack.id)?.stickers?.firstOrNull())
    }

    private fun undoDelete() {
        val gone = undo ?: return
        undo = null
        noticeView.removeCallbacks(commitUndo)
        pack = store.update(pack.id) { p ->
            val stickers = p.stickers.toMutableList().apply { add(gone.index.coerceIn(0, size), gone.sticker) }
            p.copy(version = p.version + 1, stickers = stickers)
        } ?: return finish()
        refresh()
        hideNotice.run()
    }

    private fun move(sticker: Sticker, delta: Int) {
        commitDelete()
        animateGrid {
            var first: Sticker? = null
            var touchedFirst = false
            pack = store.update(pack.id) { p ->
                val from = p.stickers.indexOfFirst { it.file == sticker.file }
                val to = from + delta
                if (from < 0 || to !in p.stickers.indices) return@update null
                val stickers = p.stickers.toMutableList().apply { add(to, removeAt(from)) }
                touchedFirst = from == 0 || to == 0
                first = stickers.first()
                p.copy(version = p.version + 1, stickers = stickers)
            } ?: store.get(pack.id) ?: return@animateGrid finish()
            // o ícone do pacote é o da primeira figurinha
            if (touchedFirst) refreshTray(store.dir(pack.id), first)
            refresh()
        }
    }

    /** Ícone a partir de [first]; ainda convertendo, fica o atual até a fila refazer ao terminar. */
    private fun refreshTray(dir: File, first: Sticker?) {
        first?.takeIf { !it.pending } ?: return
        BitmapFactory.decodeFile(File(dir, first.file).path)
            ?.let { Converter.saveTrayIcon(it, File(dir, StickerProvider.TRAY_ICON)) }
    }

    private fun askMoveTo(sticker: Sticker, targets: List<Pack>) = showSheet(R.layout.sheet_move) {
        title(getString(R.string.move_title))
        val list = findViewById<LinearLayout>(R.id.list)
        for (target in targets) {
            val row = layoutInflater.inflate(R.layout.row_choice, list, false) as TextView
            row.text = getString(R.string.move_row, target.name, target.stickers.size)
            row.setOnClickListener {
                Haptics.tap(it)
                dismiss()
                moveToPack(sticker, target)
            }
            list.addView(row)
        }
    }

    private fun moveToPack(sticker: Sticker, target: Pack) {
        commitDelete()
        val current = store.get(pack.id)?.stickers?.find { it.file == sticker.file }
        if (current == null || current.pending) return
        val source = store.dir(pack.id)
        val dest = store.dir(target.id)
        runCatching {
            for (name in listOfNotNull(current.file, current.sound)) {
                val from = File(source, name)
                val to = File(dest, name)
                if (!from.renameTo(to)) {
                    from.copyTo(to, overwrite = true)
                    from.delete()
                }
            }
        }.onFailure { return showNotice(getString(R.string.save_error)) }

        val moved = store.update(target.id) { t ->
            if (t.stickers.size >= 30) null else t.copy(version = t.version + 1, stickers = t.stickers + current)
        }
        if (moved == null) {
            // o destino encheu ou sumiu nesse meio-tempo: os arquivos voltam
            for (name in listOfNotNull(current.file, current.sound)) File(dest, name).renameTo(File(source, name))
            return showNotice(getString(R.string.save_error))
        }
        if (moved.stickers.first().file == current.file) refreshTray(dest, current)

        animateGrid {
            var wasFirst = false
            pack = store.update(pack.id) { p ->
                wasFirst = p.stickers.firstOrNull()?.file == current.file
                p.copy(version = p.version + 1, stickers = p.stickers.filter { it.file != current.file })
            } ?: return@animateGrid finish()
            if (wasFirst) refreshTray(source, pack.stickers.firstOrNull())
            refresh()
        }
        showNotice(getString(R.string.moved_to, target.name))
    }

    /** Troca o emoji de uma figurinha; a versão sobe para o WhatsApp reler o pacote. */
    private fun setEmoji(sticker: Sticker, emoji: String) {
        pack = store.update(pack.id) { p ->
            p.copy(
                version = p.version + 1,
                stickers = p.stickers.map { if (it.file == sticker.file) it.copy(emojis = listOf(emoji)) else it },
            )
        } ?: return finish()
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

    private fun showNotice(text: String) {
        commitDelete()
        showText(text)
    }

    private fun showText(text: String) {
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

    private companion object {
        const val PLAY_COPY = "play.mp4"
    }
}
