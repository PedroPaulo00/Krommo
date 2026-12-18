package com.figurinhas.app

import android.app.Activity
import android.app.Dialog
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
import android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView

/** Folha que sobe do rodapé. Se o layout tiver o botão `cancel`, ele já fecha a folha. */
class Sheet(activity: Activity, layout: Int) : Dialog(activity, R.style.Sheet) {
    init {
        setContentView(layout)
        setCanceledOnTouchOutside(true)
        window!!.setLayout(MATCH_PARENT, WRAP_CONTENT)
        window!!.setGravity(Gravity.BOTTOM)
        findViewById<View>(R.id.cancel)?.setOnClickListener { dismiss() }
    }

    fun title(text: String) {
        findViewById<TextView>(R.id.title).text = text
    }

    /** Fecha a folha e executa a ação, com o toque [haptic] (feito antes de fechar, enquanto a janela existe). */
    fun onClick(id: Int, haptic: (View) -> Unit = Haptics::tap, action: () -> Unit) =
        findViewById<View>(id).setOnClickListener {
        if (!isShowing) return@setOnClickListener // toque duplo
        haptic(it)
        dismiss()
        action()
    }

    /** Campo de nome da sheet_name: teclado aberto e botão ligado só quando há texto. */
    fun nameField(initial: String, onConfirm: (String) -> Unit) {
        val field = findViewById<EditText>(R.id.nameField)
        val confirm = findViewById<View>(R.id.confirm)
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable) {
                confirm.isEnabled = s.isNotBlank()
            }
        })
        field.setText(initial)
        field.setSelection(field.length())
        field.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE && confirm.isEnabled) confirm.performClick()
            true
        }
        onClick(R.id.confirm, Haptics::confirm) { onConfirm(field.text.toString().trim()) }
        field.requestFocus()
        window!!.setSoftInputMode(SOFT_INPUT_ADJUST_RESIZE or SOFT_INPUT_STATE_VISIBLE)
    }

    /** A sheet_name usada para renomear; só chama de volta se o nome mudou. */
    fun rename(current: String, onRename: (String) -> Unit) {
        title(context.getString(R.string.rename_pack))
        findViewById<View>(R.id.typeGroup).visibility = View.GONE
        findViewById<TextView>(R.id.confirm).setText(R.string.save)
        nameField(current) { if (it != current) onRename(it) }
    }
}
