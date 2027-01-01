package com.example.admintools

import android.app.AlertDialog
import android.inputmethodservice.InputMethodService
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class AdminKeyboardService : InputMethodService() {

    private enum class PendingStep { NONE, ID_ONLY, ID_REASON }
    private enum class Mode { COMMANDS, NUMPAD, NAVIGATOR, TELEPORTS }

    private var pendingCommandPrefix: String? = null
    private var pendingStep: PendingStep = PendingStep.NONE
    private var cachedId: String = ""
    private var currentMode: Mode = Mode.COMMANDS

    private var panelCommands: View? = null
    private var panelNumpad: View? = null
    private var panelNavigator: View? = null
    private var panelTeleports: View? = null
    private var numpadBufferView: TextView? = null
    private var numpadHintView: TextView? = null
    private var numpadBuffer: String = ""

    private val quickCommands = listOf(
        "/slap",
        "/spcar",
        "/fixcar",
        "/stats",
        "/tempfrac",
        "/kick",
        "/mute",
        "/jail",
        "/warn",
        "/ban"
    )

    private val navigatorItems = listOf(
        "1. Репорт / Жалобы" to "/pm ",
        "1.1. Оффтоп" to "Оффтоп в репорт.",
        "2. Транспорт" to "/spcar ",
        "3. Нарушения" to "/mute "
    )

    private val teleportPoints = listOf(
        "Спавн 1" to "/pos 0 0 0",
        "Автосалон" to "/pos 550 -1200 15",
        "Мэрия" to "/pos 1480 -1770 14",
        "Больница" to "/pos 1175 -1325 14"
    )

    override fun onCreateInputView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 12, 12, 12)
        }

        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        tabs.addView(makeTabButton("Команды") { switchMode(Mode.COMMANDS) })
        tabs.addView(makeTabButton("ID / Pad") { switchMode(Mode.NUMPAD) })
        tabs.addView(makeTabButton("Навигатор") { switchMode(Mode.NAVIGATOR) })
        tabs.addView(makeTabButton("ТП /pos") { switchMode(Mode.TELEPORTS) })
        tabs.addView(makeTabButton("⌫") { deleteChar() })
        root.addView(tabs)

        panelCommands = buildCommandsPanel()
        panelNumpad = buildNumpadPanel()
        panelNavigator = buildListPanel(navigatorItems)
        panelTeleports = buildListPanel(teleportPoints)

        root.addView(panelCommands)
        root.addView(panelNumpad)
        root.addView(panelNavigator)
        root.addView(panelTeleports)

        switchMode(Mode.COMMANDS)
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        resetPendingState()
    }

    private fun switchMode(mode: Mode) {
        currentMode = mode
        panelCommands?.visibility = if (mode == Mode.COMMANDS) View.VISIBLE else View.GONE
        panelNumpad?.visibility = if (mode == Mode.NUMPAD) View.VISIBLE else View.GONE
        panelNavigator?.visibility = if (mode == Mode.NAVIGATOR) View.VISIBLE else View.GONE
        panelTeleports?.visibility = if (mode == Mode.TELEPORTS) View.VISIBLE else View.GONE
    }

    private fun makeTabButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { onClick() }
        }
    }

    private fun buildCommandsPanel(): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 8, 0, 0)
        }

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("/slap", "/spcar", "/fixcar", "/stats", "/tempfrac").forEach { cmd ->
            row1.addView(makeActionButton(cmd) { onCommandClicked(cmd) })
        }
        container.addView(row1)

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("/spcars 1", "/spcars 2", "/spcars 3").forEach { cmd ->
            row2.addView(makeActionButton(cmd) { onSpcarsClicked(cmd) })
        }
        container.addView(row2)

        val row3 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("/kick", "/mute", "/jail", "/warn", "/ban").forEach { cmd ->
            row3.addView(makeActionButton(cmd) { onPunishmentClicked(cmd) })
        }
        container.addView(row3)

        return container
    }

    private fun buildNumpadPanel(): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 8, 0, 0)
        }

        numpadHintView = TextView(this).apply {
            text = "Введите ID игрока"
            textSize = 13f
        }
        numpadBufferView = TextView(this).apply {
            text = ""
            textSize = 18f
            setPadding(0, 4, 0, 8)
        }
        container.addView(numpadHintView)
        container.addView(numpadBufferView)

        val rows = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf("Очист", "0", "OK")
        )

        rows.forEach { rowKeys ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            rowKeys.forEach { key ->
                row.addView(makeActionButton(key) { onNumpadKey(key) })
            }
            container.addView(row)
        }

        return container
    }

    private fun buildListPanel(items: List<Pair<String, String>>): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 8, 0, 0)
        }
        items.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEach { (title, textToCommit) ->
                row.addView(makeActionButton(title) { commitText(textToCommit) })
            }
            container.addView(row)
        }
        return container
    }

    private fun makeActionButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { onClick() }
        }
    }

    private fun onCommandClicked(cmd: String) {
        when (cmd) {
            "/tempfrac" -> commitText("/tempfrac")
            "/spcar", "/fixcar", "/stats" -> {
                pendingCommandPrefix = cmd
                pendingStep = PendingStep.ID_ONLY
                numpadBuffer = ""
                numpadHintView?.text = "ID для $cmd"
                numpadBufferView?.text = ""
                switchMode(Mode.NUMPAD)
            }
            else -> {
                pendingCommandPrefix = cmd
                pendingStep = PendingStep.ID_ONLY
                numpadBuffer = ""
                numpadHintView?.text = "ID для $cmd"
                numpadBufferView?.text = ""
                switchMode(Mode.NUMPAD)
            }
        }
    }

    private fun onSpcarsClicked(cmd: String) {
        if (cmd.endsWith("3")) {
            val windowToken = window?.window?.attributes?.token
            if (windowToken == null) {
                commitText(cmd)
                return
            }
            val builder = AlertDialog.Builder(this)
                .setTitle("Подтверждение")
                .setMessage("Выполнить /spcars 3 (респавн всего транспорта)?")
                .setPositiveButton("Да") { _, _ -> commitText(cmd) }
                .setNegativeButton("Отмена", null)
            val dialog = builder.create()
            dialog.window?.attributes?.token = windowToken
            dialog.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG)
            dialog.show()
        } else {
            commitText(cmd)
        }
    }

    private fun onPunishmentClicked(cmd: String) {
        pendingCommandPrefix = cmd
        pendingStep = PendingStep.ID_REASON
        cachedId = ""
        numpadBuffer = ""
        numpadHintView?.text = "ID для $cmd"
        numpadBufferView?.text = ""
        switchMode(Mode.NUMPAD)
    }

    private fun onNumpadKey(key: String) {
        when (key) {
            "Очист" -> {
                numpadBuffer = ""
                numpadBufferView?.text = ""
            }
            "OK" -> {
                val value = numpadBuffer.trim()
                if (value.isEmpty()) return
                val prefix = pendingCommandPrefix ?: return
                when (pendingStep) {
                    PendingStep.ID_ONLY -> {
                        commitText("$prefix $value")
                        resetPendingState()
                        switchMode(Mode.COMMANDS)
                    }
                    PendingStep.ID_REASON -> {
                        cachedId = value
                        showReasonInput(prefix, cachedId)
                    }
                    PendingStep.NONE -> {
                        commitText(value)
                        numpadBuffer = ""
                        numpadBufferView?.text = ""
                    }
                }
            }
            else -> {
                numpadBuffer += key
                numpadBufferView?.text = numpadBuffer
            }
        }
    }

    private fun showReasonInput(prefix: String, targetId: String) {
        val windowToken = window?.window?.attributes?.token
        if (windowToken == null) {
            commitText("$prefix $targetId ")
            resetPendingState()
            switchMode(Mode.COMMANDS)
            return
        }
        val input = EditText(this).apply { hint = "Причина" }
        val dialog = AlertDialog.Builder(this)
            .setTitle("$prefix $targetId")
            .setView(input)
            .setPositiveButton("Вставить") { _, _ ->
                val reason = input.text?.toString()?.trim().orEmpty()
                commitText(if (reason.isEmpty()) "$prefix $targetId" else "$prefix $targetId $reason")
                resetPendingState()
                switchMode(Mode.COMMANDS)
            }
            .setNegativeButton("Отмена") { _, _ ->
                resetPendingState()
                switchMode(Mode.COMMANDS)
            }
            .create()
        dialog.window?.attributes?.token = windowToken
        dialog.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG)
        dialog.show()
    }

    private fun commitText(text: String) {
        val ic = currentInputConnection
        if (ic == null) {
            Toast.makeText(this, "Поле ввода не активно", Toast.LENGTH_SHORT).show()
            return
        }
        ic.commitText(text, 1)
    }

    private fun deleteChar() {
        val ic = currentInputConnection ?: return
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
    }

    private fun resetPendingState() {
        pendingCommandPrefix = null
        pendingStep = PendingStep.NONE
        cachedId = ""
        numpadBuffer = ""
        numpadBufferView?.text = ""
        numpadHintView?.text = "Введите ID игрока"
    }
}
