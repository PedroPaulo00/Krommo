package com.figurinhas.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.DecelerateInterpolator
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import java.io.File

class MainActivity : Activity() {
    private val store by lazy { PackStore(this) }
    private var packs = emptyList<Pack>()
    private var sheet: Sheet? = null
    private val list by lazy { findViewById<ListView>(R.id.list) }
    private var shown = false

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Theming.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        Theming.applyBackground(this)
        Theming.fadeIn(this)

        list.emptyView = findViewById(R.id.empty)
        list.adapter = adapter
        // a cada quadro: cobre rolagem, exclusão e giro da tela
        val topLine = findViewById<View>(R.id.topLine)
        val bottomLine = findViewById<View>(R.id.bottomLine)
        list.viewTreeObserver.addOnPreDrawListener {
            topLine.visibility = if (list.isShown && list.canScrollVertically(-1)) View.VISIBLE else View.INVISIBLE
            bottomLine.visibility = if (list.isShown && list.canScrollVertically(1)) View.VISIBLE else View.INVISIBLE
            true
        }
        findViewById<View>(R.id.newPack).setOnClickListener { askNewPack() }
        findViewById<View>(R.id.appearance).setOnClickListener {
            Haptics.tap(it)
            askAppearance()
        }
    }

    override fun onResume() {
        super.onResume()
        // ao voltar de outra tela, pacote novo entra com fade; na primeira vez, sem animação
        if (shown) animateChange { refresh() } else refresh()
        shown = true
    }

    override fun onDestroy() {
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
            val dir = store.dir(pack.id)
            for (i in 0 until thumbs.childCount) {
                (thumbs.getChildAt(i) as ThumbView).show(pack.stickers.getOrNull(i)?.let { File(dir, it.file) })
            }
            return card
        }
    }

    // --- folhas ---

    private fun showSheet(layout: Int, setup: Sheet.() -> Unit) {
        sheet?.dismiss()
        sheet = Sheet(this, layout).apply(setup).also { it.show() }
    }

    private fun askNewPack() = showSheet(R.layout.sheet_name) {
        val animated = findViewById<RadioButton>(R.id.typeAnimated)
        nameField("") { open(store.create(it, animated.isChecked)) }
    }

    private fun showOptions(pack: Pack) = showSheet(R.layout.sheet_pack) {
        title(pack.name)
        onClick(R.id.rename) { askRename(pack) }
        onClick(R.id.delete) { askDelete(pack) }
    }

    private fun askRename(pack: Pack) = showSheet(R.layout.sheet_name) {
        rename(pack.name) { name ->
            // o WhatsApp só relê o pacote se a versão mudar
            store.save(pack.copy(name = name, version = pack.version + 1))
            animateChange { refresh() }
        }
    }

    private fun askDelete(pack: Pack) = showSheet(R.layout.sheet_delete) {
        title(getString(R.string.delete_pack_title, pack.name))
        onClick(R.id.confirm, Haptics::warn) {
            animateRemoval(pack) {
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

    private fun open(pack: Pack) =
        startActivity(Intent(this, PackActivity::class.java).putExtra("packId", pack.id))
}
