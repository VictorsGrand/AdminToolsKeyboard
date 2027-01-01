package com.example.admintools

import android.inputmethodservice.InputMethodService
import android.view.View
import android.widget.Button

class AdminKeyboardService : InputMethodService() {

    override fun onCreateInputView(): View {
        val view = layoutInflater.inflate(R.layout.keyboard_view, null)

        view.findViewById<Button>(R.id.btn_ok).setOnClickListener {
            currentInputConnection?.commitText("Принято, работаю по жалобе.", 1)
        }

        view.findViewById<Button>(R.id.btn_warn).setOnClickListener {
            currentInputConnection?.commitText("Уточните, пожалуйста, ID игрока и суть нарушения.", 1)
        }

        view.findViewById<Button>(R.id.btn_backspace).setOnClickListener {
            currentInputConnection?.deleteSurroundingText(1, 0)
        }

        return view
    }
}
