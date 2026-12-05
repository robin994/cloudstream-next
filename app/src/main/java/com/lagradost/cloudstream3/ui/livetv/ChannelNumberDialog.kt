package com.lagradost.cloudstream3.ui.livetv

import android.content.Context
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.lagradost.cloudstream3.R

/** An on-screen keypad instead of an IME: every key, including OK, accepts D-pad focus. */
internal object ChannelNumberDialog {
    fun show(context: Context, findNumber: (Int) -> Boolean): AlertDialog =
        show(context, R.string.next_tv_search, R.string.next_tv_number_hint, R.string.next_tv_number_not_found, findNumber)

    fun show(context: Context, title: Int, hint: Int, notFound: Int, findNumber: (Int) -> Boolean): AlertDialog {
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        var digits = ""
        val number = TextView(context).apply {
            textSize = 30f; gravity = Gravity.CENTER; isFocusable = false
            setText(hint)
        }
        val error = TextView(context).apply { gravity = Gravity.CENTER; isFocusable = false }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20),dp(8),dp(20),dp(8))
            addView(number, LinearLayout.LayoutParams(-1, dp(54)))
            addView(error, LinearLayout.LayoutParams(-1, -2))
        }
        fun update() {
            number.text = digits.ifEmpty { context.getString(hint) }
            error.text = ""
        }
        fun digit(value: String) { if (digits.length < 6) { digits += value; update() } }
        val dialog = AlertDialog.Builder(context).setTitle(title).setView(root)
            .setNegativeButton(android.R.string.cancel,null).create()
        fun submit() {
            val value = digits.toIntOrNull()
            if (value != null && findNumber(value)) dialog.dismiss()
            else error.setText(notFound)
        }
        val labels = listOf("1","2","3","4","5","6","7","8","9","\u232b","0",context.getString(android.R.string.ok))
        val keys = labels.mapIndexed { i, label ->
            Button(context).apply {
                id = View.generateViewId(); text = label; isFocusable = true; isFocusableInTouchMode = true
                if (i == 9) contentDescription = context.getString(R.string.next_tv_number_delete)
                setOnClickListener {
                    when (i) {
                        9 -> { digits = digits.dropLast(1); update() }
                        11 -> submit()
                        else -> digit(label)
                    }
                }
            }
        }
        repeat(4) { row ->
            root.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                repeat(3) { column -> addView(keys[row*3+column],LinearLayout.LayoutParams(0,dp(54),1f)) }
            })
        }
        keys.forEachIndexed { index, key ->
            if (index % 3 > 0) key.nextFocusLeftId = keys[index-1].id
            if (index % 3 < 2) key.nextFocusRightId = keys[index+1].id
            if (index >= 3) key.nextFocusUpId = keys[index-3].id
            if (index < 9) key.nextFocusDownId = keys[index+3].id
        }
        dialog.setOnKeyListener { _, code, event ->
            if (event.action != KeyEvent.ACTION_DOWN) false
            else when (code) {
                in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> { digit((code-KeyEvent.KEYCODE_0).toString()); true }
                in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> { digit((code-KeyEvent.KEYCODE_NUMPAD_0).toString()); true }
                KeyEvent.KEYCODE_DEL -> { digits = digits.dropLast(1); update(); true }
                KeyEvent.KEYCODE_NUMPAD_ENTER -> { submit(); true }
                else -> false
            }
        }
        dialog.show()
        keys.first().requestFocus()
        return dialog
    }
}
