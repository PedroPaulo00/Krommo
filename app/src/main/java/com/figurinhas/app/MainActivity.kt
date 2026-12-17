package com.figurinhas.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

class MainActivity : Activity() {
    private val store by lazy { PackStore(this) }
    private var packs = emptyList<Pack>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val list = findViewById<ListView>(R.id.list)
        list.emptyView = findViewById<TextView>(R.id.empty)
        list.setOnItemClickListener { _, _, position, _ -> open(packs[position]) }
        list.setOnItemLongClickListener { _, _, position, _ ->
            askDelete(packs[position])
            true
        }
        findViewById<View>(R.id.newPack).setOnClickListener { askNewPack() }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        packs = store.all()
        val labels = packs.map {
            val type = getString(if (it.animated) R.string.type_animated else R.string.type_static)
            "${it.name}\n" + getString(R.string.pack_info, type, it.stickers.size)
        }
        findViewById<ListView>(R.id.list).adapter =
            ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
        findViewById<TextView>(R.id.hint).visibility = if (packs.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun askDelete(pack: Pack) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.delete_pack_title, pack.name))
            .setMessage(R.string.delete_pack_message)
            .setPositiveButton(R.string.delete) { _, _ ->
                store.delete(pack.id)
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun askNewPack() {
        val name = EditText(this).apply { setHint(R.string.pack_name); isSingleLine = true }
        val animated = CheckBox(this).apply { setText(R.string.animated) }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 0)
            addView(name)
            addView(animated)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.new_pack)
            .setView(form)
            .setPositiveButton(R.string.create) { _, _ ->
                val text = name.text.toString().trim().take(128)
                if (text.isNotEmpty()) open(store.create(text, animated.isChecked))
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun open(pack: Pack) =
        startActivity(Intent(this, PackActivity::class.java).putExtra("packId", pack.id))
}
