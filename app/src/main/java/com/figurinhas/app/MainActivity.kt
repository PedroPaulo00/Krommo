package com.figurinhas.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.DecelerateInterpolator
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity

class MainActivity : ComponentActivity() {
    private val store by lazy { PackStore(this) }
    // criado já aqui: os seletores de arquivo precisam ser registrados antes de a tela abrir
    private val archive = ArchiveHelper(
        this, { store },
        { Toast.makeText(this, it, Toast.LENGTH_LONG).show() },
        { animateChange { refresh() } },
    )
    private var packs = emptyList<Pack>()
    private var sheet: Sheet? = null
    private val list by lazy { findViewById<ListView>(R.id.list) }
    private var shown = false

    // figurinha que terminou de converter troca o quadro de prévia pela de verdade
    // e o andamento das que ainda convertem aparece nas miniaturas
    private val onJobs: () -> Unit = {
        packs = store.all()
        adapter.notifyDataSetChanged()
    }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Theming.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        Theming.applyBackground(this)
        Theming.fadeIn(this)
        Jobs.start(this)
        Jobs.addListener(onJobs)

        list.emptyView = findViewById(R.id.empty)
        list.adapter = adapter
        ThumbView.pauseWhileScrolling(list)
        // a cada quadro: cobre rolagem, exclusão e giro da tela
        val topLine = findViewById<View>(R.id.topLine)
        val bottomLine = findViewById<View>(R.id.bottomLine)
        list.viewTreeObserver.addOnPreDrawListener {
            topLine.visibility = if (list.isShown && list.canScrollVertically(-1)) View.VISIBLE else View.INVISIBLE
            bottomLine.visibility = if (list.isShown && list.canScrollVertically(1)) View.VISIBLE else View.INVISIBLE
            true
        }
        findViewById<View>(R.id.newPack).setOnClickListener { askNewPack() }
        findViewById<View>(R.id.menu).setOnClickListener {
            Haptics.tap(it)
            showMenu()
        }
        findViewById<View>(R.id.appearance).setOnClickListener {
            Haptics.tap(it)
            askAppearance()
        }
        if (savedInstanceState == null) handleShare(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    // --- "Compartilhar" de outros apps ---

    private fun handleShare(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND) return
        val uri = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION") intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        } ?: return
        intent.action = null // não reabrir ao girar a tela
        val mime = contentResolver.getType(uri) ?: intent.type.orEmpty()
        if (mime.startsWith("image/") || mime.startsWith("video/")) {
            askSharedPack(uri, animated = mime.startsWith("video/") || mime == "image/gif")
        } else {
            archive.import(uri) // .wastickers ou backup compartilhado
        }
    }

    private fun showMenu() = showSheet(R.layout.sheet_move) {
        title(getString(R.string.menu))
        val rows = findViewById<LinearLayout>(R.id.list)
        addRow(rows, getString(R.string.import_pack)) { archive.pickImport() }
        if (packs.isNotEmpty()) addRow(rows, getString(R.string.backup_all)) { archive.exportAll(store.all()) }
        addRow(rows, getString(R.string.about_title)) { About.show(this@MainActivity, ::showSheet) }
    }

    private fun askSharedPack(uri: Uri, animated: Boolean) = showSheet(R.layout.sheet_move) {
        title(getString(R.string.share_title))
        val rows = findViewById<LinearLayout>(R.id.list)
        store.all().filter { it.animated == animated && it.stickers.size < 30 }.forEach { pack ->
            addRow(rows, getString(R.string.move_row, pack.name, pack.stickers.size)) { open(pack, uri) }
        }
        addRow(rows, getString(R.string.share_new)) { askNewPack(uri, animated) }
    }

    private fun Sheet.addRow(rows: ViewGroup, text: String, action: () -> Unit) {
        val row = layoutInflater.inflate(R.layout.row_choice, rows, false) as TextView
        row.text = text
        row.setOnClickListener {
            if (!isShowing) return@setOnClickListener
            Haptics.tap(it)
            dismiss()
            action()
        }
        rows.addView(row)
    }

    override fun onResume() {
        super.onResume()
        // ao voltar de outra tela, pacote novo entra com fade; na primeira vez, sem animação
        if (shown) animateChange { refresh() } else refresh()
        shown = true
    }

    override fun onStop() {
        ThumbView.scrollEnded(list)
        super.onStop()
    }

    override fun onDestroy() {
        Jobs.removeListener(onJobs)
        archive.close()
        sheet?.dismiss()
        super.onDestroy()
    }

    private fun refresh() {
        packs = store.all()
        adapter.notifyDataSetChanged()
    }

    /**
     * Executa [change] (que atualiza a lista) animando o resultado: cards que já existiam deslizam
     * da posição antiga, os novos entram com fade e o nome renomeado faz fade. Só alpha/translation.
     */
    private fun animateChange(change: () -> Unit) {
        val firstId = list.firstVisiblePosition
        val before = HashMap<Long, Pair<Int, String>>()
        for (i in 0 until list.childCount) {
            val pack = packs.getOrNull(firstId + i) ?: continue
            before[adapter.getItemId(firstId + i)] = list.getChildAt(i).top to pack.name
        }
        change()
        val empty = findViewById<View>(R.id.empty)
        if (packs.isEmpty() && before.isNotEmpty()) {
            empty.alpha = 0f
            empty.animate().alpha(1f).setDuration(220).start()
        }
        list.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                list.viewTreeObserver.removeOnPreDrawListener(this)
                val start = list.firstVisiblePosition
                for (i in 0 until list.childCount) {
                    val pack = packs.getOrNull(start + i) ?: continue
                    val card = list.getChildAt(i)
                    val old = before[adapter.getItemId(start + i)]
                    when {
                        old == null -> {
                            card.alpha = 0f
                            card.animate().alpha(1f).setDuration(200).start()
                        }
                        old.first != card.top -> {
                            card.translationY = (old.first - card.top).toFloat()
                            card.animate().translationY(0f).setDuration(240)
                                .setInterpolator(DecelerateInterpolator()).start()
                        }
                    }
                    if (old != null && old.second != pack.name) {
                        card.findViewById<View>(R.id.name).apply {
                            alpha = 0f
                            animate().alpha(1f).setDuration(200).start()
                        }
                    }
                }
                return true
            }
        })
    }

    /** O card sai com fade antes de [change] remover a linha. */
    private fun animateRemoval(pack: Pack, change: () -> Unit) {
        val index = packs.indexOf(pack) - list.firstVisiblePosition
        val card = list.getChildAt(index)
        if (card == null) return change()
        card.animate().alpha(0f).setDuration(180).withEndAction {
            card.alpha = 1f
            animateChange(change)
        }.start()
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = packs.size
        override fun getItem(position: Int) = packs[position]
        override fun getItemId(position: Int) = packs[position].id.hashCode().toLong()
        override fun hasStableIds() = true

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val card = convertView ?: layoutInflater.inflate(R.layout.item_pack, parent, false)
            val pack = packs[position]
            val type = getString(if (pack.animated) R.string.type_animated else R.string.type_static)
            card.findViewById<TextView>(R.id.name).text = pack.name
            card.findViewById<TextView>(R.id.info).text = getString(R.string.pack_info, type, pack.stickers.size)
            card.findViewById<View>(R.id.more).apply {
                contentDescription = getString(R.string.pack_options, pack.name)
                setOnClickListener {
                    Haptics.tap(it)
                    showOptions(pack)
                }
            }
            card.setOnClickListener { open(pack) }
            card.setOnLongClickListener {
                Haptics.tap(it)
                showOptions(pack)
                true
            }

            val thumbs = card.findViewById<ViewGroup>(R.id.thumbs)
            thumbs.visibility = if (pack.stickers.isEmpty()) View.GONE else View.VISIBLE
            for (i in 0 until thumbs.childCount) {
                val sticker = pack.stickers.getOrNull(i)
                (thumbs.getChildAt(i) as ThumbView).apply {
                    show(sticker?.let { store.thumb(pack.id, it) }, sticker?.sound != null)
                    setJob(sticker?.pending == true, sticker?.let { Jobs.state(it) })
                }
            }
            return card
        }
    }

    // --- folhas ---

    private fun showSheet(layout: Int, setup: Sheet.() -> Unit) {
        sheet?.dismiss()
        sheet = Sheet(this, layout).apply(setup).also { it.show() }
    }

    private fun askNewPack(shared: Uri? = null, animatedHint: Boolean = false) = showSheet(R.layout.sheet_name) {
        val animated = findViewById<RadioButton>(R.id.typeAnimated)
        if (animatedHint) animated.isChecked = true
        // compartilhado: o tipo vem do arquivo (foto num pacote animado ou vídeo num estático não abriria)
        if (shared != null) findViewById<View>(R.id.typeGroup).visibility = View.GONE
        nameField("") { open(store.create(it, animated.isChecked), shared) }
    }

    private fun showOptions(pack: Pack) = showSheet(R.layout.sheet_pack) {
        title(pack.name)
        onClick(R.id.rename) { askRename(pack) }
        onClick(R.id.export) { archive.export(pack) }
        onClick(R.id.delete) { askDelete(pack) }
    }

    private fun askRename(pack: Pack) = showSheet(R.layout.sheet_name) {
        rename(pack.name) { name ->
            // o WhatsApp só relê o pacote se a versão mudar
            store.update(pack.id) { it.copy(name = name, version = it.version + 1) }
            animateChange { refresh() }
        }
    }

    private fun askDelete(pack: Pack) = showSheet(R.layout.sheet_delete) {
        title(getString(R.string.delete_pack_title, pack.name))
        onClick(R.id.confirm, Haptics::warn) {
            animateRemoval(pack) {
                Jobs.cancelPack(pack.id)
                store.delete(pack.id)
                refresh()
            }
        }
    }

    private fun askAppearance() = showSheet(R.layout.sheet_appearance) {
        val ids = mapOf(
            Theming.SYSTEM to R.id.modeSystem,
            Theming.LIGHT to R.id.modeLight,
            Theming.DARK to R.id.modeDark,
        )
        val current = Theming.mode(this@MainActivity)
        findViewById<RadioGroup>(R.id.modes).check(ids.getValue(current))
        ids.forEach { (mode, id) ->
            onClick(id, Haptics::confirm) { if (mode != current) Theming.setMode(this@MainActivity, mode) }
        }
    }

    /** Com [shared], o pacote já abre no recorte ou na escolha do trecho. */
    private fun open(pack: Pack, shared: Uri? = null) {
        val intent = Intent(this, PackActivity::class.java).putExtra("packId", pack.id)
        // a permissão de leitura recebida vale para o app todo; repassá-la derrubaria o app se não houver
        if (shared != null) intent.data = shared
        startActivity(intent)
    }
}
