package com.figurinhas.app

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import android.widget.CheckedTextView
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.TextView

/** Folhas de texto e de emoji que criam ou editam os itens de uma [OverlayView]. */
class LayerEditor(
    private val layers: OverlayView,
    private val showSheet: (layout: Int, setup: Sheet.() -> Unit) -> Unit,
) {
    // o próximo texto começa com o estilo do último
    private var color = COLORS[0].first
    private var outline = true
    private var font = LayerFont.ROUND

    init {
        layers.onEdit = { if (it.emoji) askEmoji(it) else askText(it) }
    }

    /** [old] null = texto novo. */
    fun askText(old: Layer? = null) = showSheet(R.layout.sheet_text) {
        if (old != null) {
            color = old.color
            outline = old.outline
            font = old.font
            findViewById<View>(R.id.remove).visibility = View.VISIBLE
            onClick(R.id.remove, Haptics::warn) { layers.remove(old) }
        }
        pickFont(findViewById(R.id.fonts), findViewById(R.id.nameField))
        pickColor(findViewById(R.id.colors))
        findViewById<CompoundButton>(R.id.outline).apply {
            isChecked = outline
            setOnCheckedChangeListener { _, on -> outline = on }
        }
        nameField(old?.text.orEmpty()) { text ->
            val layer = Layer(false, text, color, outline, font)
            if (old == null) layers.add(layer) else layers.replace(old, layer)
        }
    }

    private fun pickFont(row: LinearLayout, field: EditText) {
        field.typeface = font.typeface(row.context)
        for (option in LayerFont.entries) {
            val view = CheckedTextView(row.context).apply {
                setText(option.label)
                typeface = option.typeface(context)
                textSize = 15f
                gravity = Gravity.CENTER
                maxLines = 1
                setTextColor(context.getColor(R.color.text))
                setBackgroundResource(R.drawable.choice)
                isChecked = option == font
                setOnClickListener { picked ->
                    Haptics.tap(picked)
                    font = option
                    field.typeface = typeface
                    for (i in 0 until row.childCount) {
                        (row.getChildAt(i) as CheckedTextView).isChecked = row.getChildAt(i) === picked
                    }
                }
            }
            val params = LayoutParams(0, row.dp(48), 1f)
            if (row.childCount > 0) params.marginStart = row.dp(6)
            row.addView(view, params)
        }
    }

    private fun pickColor(row: LinearLayout) {
        fun paint() = COLORS.forEachIndexed { i, (value, _) ->
            row.getChildAt(i).apply {
                isSelected = value == color
                val circle = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(value)
                    if (isSelected) setStroke(dp(4), context.getColor(R.color.accent))
                    else setStroke(dp(1), context.getColor(R.color.text_secondary))
                }
                val size = dp(if (isSelected) 40 else 32)
                background = LayerDrawable(arrayOf(circle)).apply {
                    setLayerGravity(0, Gravity.CENTER)
                    setLayerSize(0, size, size)
                }
            }
        }
        for ((value, name) in COLORS) {
            val swatch = View(row.context).apply {
                contentDescription = context.getString(name)
                setOnClickListener {
                    Haptics.tap(it)
                    color = value
                    paint()
                }
            }
            row.addView(swatch, LayoutParams(0, row.dp(48), 1f))
        }
        paint()
    }

    /** [old] null = emoji novo. */
    fun askEmoji(old: Layer? = null) = showSheet(R.layout.sheet_emoji) {
        if (old != null) {
            findViewById<View>(R.id.remove).visibility = View.VISIBLE
            onClick(R.id.remove, Haptics::warn) { layers.remove(old) }
        }
        val grid = findViewById<LinearLayout>(R.id.emojis)
        for (line in EMOJIS.chunked(EMOJI_COLUMNS)) {
            val row = LinearLayout(context)
            for (emoji in line) {
                val view = TextView(context).apply {
                    text = emoji
                    textSize = 28f
                    gravity = Gravity.CENTER
                    setBackgroundResource(R.drawable.row_ripple)
                    setOnClickListener {
                        if (!isShowing) return@setOnClickListener // toque duplo
                        Haptics.tap(it)
                        dismiss()
                        val layer = Layer(true, emoji, Color.BLACK, false, LayerFont.ROUND)
                        if (old == null) layers.add(layer) else layers.replace(old, layer)
                    }
                }
                row.addView(view, LayoutParams(0, grid.dp(52), 1f))
            }
            grid.addView(row)
        }
    }

    private fun View.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val EMOJI_COLUMNS = 7
        val COLORS = listOf(
            Color.WHITE to R.string.color_white,
            Color.BLACK to R.string.color_black,
            0xFFFFD60A.toInt() to R.string.color_yellow,
            0xFFFF3B30.toInt() to R.string.color_red,
            0xFFFF6FB5.toInt() to R.string.color_pink,
            0xFF2F80FF.toInt() to R.string.color_blue,
            0xFF34C759.toInt() to R.string.color_green,
        )
        val EMOJIS = listOf(
            "👻", "😂", "🤣", "😍", "🥰", "😎", "🤔",
            "😭", "😡", "😱", "🥳", "😴", "🤡", "💀",
            "👍", "👎", "👏", "🙏", "💪", "👀", "🤝",
            "❤️", "💔", "🔥", "✨", "💯", "💢", "💤",
            "🎉", "🍺", "☕", "⚽", "🎵", "👑", "💩",
        )
    }
}
