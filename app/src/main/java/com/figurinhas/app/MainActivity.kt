package com.figurinhas.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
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

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Theming.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        Theming.applyBackground(this)

        val list = findViewById<ListView>(R.id.list)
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
        findViewById<View>(R.id.appearance).setOnClickListener { askAppearance() }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        sheet?.dismiss()
        super.onDestroy()
    }

    private fun refresh() {
        packs = store.all()
        adapter.notifyDataSetChanged()
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = packs.size
        override fun getItem(position: Int) = packs[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val card = convertView ?: layoutInflater.inflate(R.layout.item_pack, parent, false)
            val pack = packs[position]
            val type = getString(if (pack.animated) R.string.type_animated else R.string.type_static)
            card.findViewById<TextView>(R.id.name).text = pack.name
            card.findViewById<TextView>(R.id.info).text = getString(R.string.pack_info, type, pack.stickers.size)
            card.findViewById<View>(R.id.more).apply {
                contentDescription = getString(R.string.pack_options, pack.name)
                setOnClickListener { showOptions(pack) }
            }
            card.setOnClickListener { open(pack) }
            card.setOnLongClickListener {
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
            refresh()
        }
    }

    private fun askDelete(pack: Pack) = showSheet(R.layout.sheet_delete) {
        title(getString(R.string.delete_pack_title, pack.name))
        onClick(R.id.confirm) {
            store.delete(pack.id)
            refresh()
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
            onClick(id) { if (mode != current) Theming.setMode(this@MainActivity, mode) }
        }
    }

    private fun open(pack: Pack) =
        startActivity(Intent(this, PackActivity::class.java).putExtra("packId", pack.id))
}
