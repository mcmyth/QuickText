package com.quicktext

import android.app.Activity
import android.os.Bundle
import android.widget.EditText

/** 仅 Debug 提供，用于验证真实输入框和悬浮窗的交互。 */
class FillTestActivity : Activity() {
    lateinit var editor: EditText
    lateinit var focusSink: android.widget.Button
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        editor = EditText(this).apply { id = android.R.id.edit; setText("甲乙"); setSelection(1) }
        focusSink = android.widget.Button(this).apply { text = "测试非输入焦点"; isFocusableInTouchMode = true }
        setContentView(android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            addView(focusSink)
            addView(editor)
        })
        editor.requestFocus()
    }
}
