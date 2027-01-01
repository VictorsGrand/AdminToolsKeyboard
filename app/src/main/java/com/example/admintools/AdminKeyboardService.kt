package com.example.admintools

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class AdminKeyboardService : InputMethodService() {

    private enum class PendingStep { NONE, ID_ONLY, ID_REASON }
    private enum class AdminSubMode { COMMANDS, NUMPAD, NAVIGATOR, TELEPORTS }

    private var pendingCommandPrefix: String? = null
    private var pendingStep: PendingStep = PendingStep.NONE
    private var cachedId: String = ""

    private var isAdminPanelOpen: Boolean = false
    private var isRussian: Boolean = true
    private var isShift: Boolean = false
    private var currentAdminSubMode: AdminSubMode = AdminSubMode.COMMANDS

    private var adminDrawer: LinearLayout? = null
    private var panelCommands: View? = null
    private var panelNumpad: View? = null
    private var panelNavigator: View? = null
    private var panelTeleports: View? = null
    private var panelRu: View? = null
    private var panelEn: View? = null
    private var adminToggleButton: Button? = null
    private var langToggleButton: Button? = null
    private var shiftButtons = mutableListOf<Button>()

    private var numpadBufferView: TextView? = null
    private var numpadHintView: TextView? = null
    private var numpadBuffer: String = ""

    private val ruRows = listOf(
        listOf("й", "ц", "у", "к", "е", "н", "г", "ш", "щ", "з", "х", "ъ"),
        listOf("ф", "ы", "в", "а", "п", "р", "о", "л", "д", "ж", "э"),
        listOf("я", "ч", "с", "м", "и", "т", "ь", "б", "ю")
    )

    private val enRows = listOf(
        listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
        listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
        listOf("z", "x", "c", "v", "b", "n", "m")
    )

    private val navigatorItems = listOf(
        "1. Репорт / Жалобы" to "/pm ",
        "1.1. Оффтоп" to "Оффтоп в репорт.",
        "2. Транспорт" to "/spcar ",
        "3. Нарушения" to "/mute ",
        "Чат админов" to "/a ",
        "Ответ игроку" to "/pm "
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
            setPadding(10, 10, 10, 10)
            setBackgroundColor(Color.parseColor("#FF8C00"))
            isClickable = true
        }

        // Верхняя строка: кнопка "Админ панель", язык RU/EN и Backspace
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        adminToggleButton = makeStyledButton(
            label = "Админ панель",
            bgColor = "#B84A00",
            textColor = Color.WHITE,
            weight = 2f
        ) {
            isAdminPanelOpen = !isAdminPanelOpen
            updateAdminPanelVisibility()
        }

        langToggleButton = makeStyledButton(
            label = "EN",
            bgColor = "#D96B00",
            textColor = Color.WHITE,
            weight = 0.8f
        ) {
            isRussian = !isRussian
            updateLanguageVisibility()
        }

        val backspaceBtn = makeStyledButton(
            label = "⌫",
            bgColor = "#D96B00",
            textColor = Color.WHITE,
            weight = 0.8f
        ) {
            deleteChar()
        }

        topBar.addView(adminToggleButton)
        topBar.addView(langToggleButton)
        topBar.addView(backspaceBtn)
        root.addView(topBar)

        // Раскрывающаяся админ-панель (по умолчанию скрыта)
        adminDrawer = buildAdminDrawer().apply {
            visibility = View.GONE
        }
        root.addView(adminDrawer)

        // Обычные клавиатуры: RU и EN
        panelRu = buildQwertyPanel(ruRows)
        panelEn = buildQwertyPanel(enRows).apply {
            visibility = View.GONE
        }
        root.addView(panelRu)
        root.addView(panelEn)

        updateLanguageVisibility()
        updateAdminPanelVisibility()
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        resetPendingState()
    }

    private fun updateAdminPanelVisibility() {
        adminDrawer?.visibility = if (isAdminPanelOpen) View.VISIBLE else View.GONE
        adminToggleButton?.text = if (isAdminPanelOpen) "Скрыть админ панель" else "Админ панель"
        adminToggleButton?.background = makeButtonDrawable(
            if (isAdminPanelOpen) "#7A2E00" else "#B84A00"
        )
    }

    private fun updateLanguageVisibility() {
        panelRu?.visibility = if (isRussian) View.VISIBLE else View.GONE
        panelEn?.visibility = if (!isRussian) View.VISIBLE else View.GONE
        langToggleButton?.text = if (isRussian) "EN" else "RU"
    }

    private fun buildAdminDrawer(): LinearLayout {
        val drawer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 8, 0, 8)
            background = makeButtonDrawable("#E67300")
        }

        val subTabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        subTabs.addView(makeStyledButton("Команды", "#B84A00", Color.WHITE, 1f) {
            switchAdminSubMode(AdminSubMode.COMMANDS)
        })
        subTabs.addView(makeStyledButton("ID / Pad", "#B84A00", Color.WHITE, 1f) {
            switchAdminSubMode(AdminSubMode.NUMPAD)
        })
        subTabs.addView(makeStyledButton("Навигатор", "#B84A00", Color.WHITE, 1f) {
            switchAdminSubMode(AdminSubMode.NAVIGATOR)
        })
        subTabs.addView(makeStyledButton("ТП /pos", "#B84A00", Color.WHITE, 1f) {
            switchAdminSubMode(AdminSubMode.TELEPORTS)
        })
        drawer.addView(subTabs)

        panelCommands = buildCommandsPanel()
        panelNumpad = buildNumpadPanel()
        panelNavigator = buildListPanel(navigatorItems)
        panelTeleports = buildListPanel(teleportPoints)

        drawer.addView(panelCommands)
        drawer.addView(panelNumpad)
        drawer.addView(panelNavigator)
        drawer.addView(panelTeleports)

        switchAdminSubMode(AdminSubMode.COMMANDS)
        return drawer
    }

    private fun switchAdminSubMode(mode: AdminSubMode) {
        currentAdminSubMode = mode
        panelCommands?.visibility = if (mode == AdminSubMode.COMMANDS) View.VISIBLE else View.GONE
        panelNumpad?.visibility = if (mode == AdminSubMode.NUMPAD) View.VISIBLE else View.GONE
        panelNavigator?.visibility = if (mode == AdminSubMode.NAVIGATOR) View.VISIBLE else View.GONE
        panelTeleports?.visibility = if (mode == AdminSubMode.TELEPORTS) View.VISIBLE else View.GONE
    }

    private fun buildCommandsPanel(): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(4, 6, 4, 4)
        }

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("/slap", "/spcar", "/fixcar", "/stats", "/tempfrac").forEach { cmd ->
            row1.addView(makeStyledButton(cmd, "#FFA733", Color.BLACK, 1f) {
                onCommandClicked(cmd)
            })
        }
        container.addView(row1)

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("/spcars 1", "/spcars 2", "/spcars 3").forEach { cmd ->
            val bg = if (cmd.endsWith("3")) "#C62828" else "#FFA733"
            val fg = if (cmd.endsWith("3")) Color.WHITE else Color.BLACK
            row2.addView(makeStyledButton(cmd, bg, fg, 1f) {
                onSpcarsClicked(cmd)
            })
        }
        container.addView(row2)

        val row3 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("/kick", "/mute", "/jail", "/warn", "/ban").forEach { cmd ->
            row3.addView(makeStyledButton(cmd, "#FFA733", Color.BLACK, 1f) {
                onPunishmentClicked(cmd)
            })
        }
        container.addView(row3)

        return container
    }

    private fun buildNumpadPanel(): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(4, 6, 4, 4)
        }

        numpadHintView = TextView(this).apply {
            text = "Введите ID игрока"
            textSize = 13f
            setTextColor(Color.WHITE)
        }
        numpadBufferView = TextView(this).apply {
            text = ""
            textSize = 18f
            setTextColor(Color.WHITE)
            setPadding(0, 2, 0, 6)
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
                row.addView(makeStyledButton(key, "#FFB84D", Color.BLACK, 1f) {
                    onNumpadKey(key)
                })
            }
            container.addView(row)
        }
        return container
    }

    private fun buildListPanel(items: List<Pair<String, String>>): View {
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                220
            )
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(4, 6, 4, 4)
        }
        items.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEach { (title, textToCommit) ->
                row.addView(makeStyledButton(title, "#FFB84D", Color.BLACK, 1f) {
                    commitText(textToCommit)
                })
            }
            container.addView(row)
        }
        scroll.addView(container)
        return scroll
    }

    private fun buildQwertyPanel(rows: List<List<String>>): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 6, 0, 0)
        }

        rows.forEachIndexed { index, chars ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }

            if (index == 2) {
                val shiftBtn = makeStyledButton("⇧", "#D96B00", Color.WHITE, 1.4f) {
                    isShift = !isShift
                    refreshShiftLabels()
                }
                shiftButtons.add(shiftBtn)
                row.addView(shiftBtn)
            }

            chars.forEach { ch ->
                val btn = makeStyledButton(ch, "#FFB84D", Color.BLACK, 1f) {
                    val out = if (isShift) ch.uppercase() else ch
                    commitText(out)
                    if (isShift) {
                        isShift = false
                        refreshShiftLabels()
                    }
                }
                btn.tag = ch
                row.addView(btn)
            }

            if (index == 2) {
                row.addView(makeStyledButton("?", "#D96B00", Color.WHITE, 1.2f) {
                    commitText("?")
                })
            }

            container.addView(row)
        }

        val bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 4, 0, 0)
        }
        bottomRow.addView(makeStyledButton("/", "#D96B00", Color.WHITE, 0.8f) { commitText("/") })
        bottomRow.addView(makeStyledButton(",", "#D96B00", Color.WHITE, 0.8f) { commitText(", ") })
        bottomRow.addView(makeStyledButton("Пробел", "#FFA733", Color.BLACK, 3.2f) { commitText(" ") })
        bottomRow.addView(makeStyledButton(".", "#D96B00", Color.WHITE, 0.8f) { commitText(".") })
        bottomRow.addView(makeStyledButton("Enter", "#B84A00", Color.WHITE, 1.3f) { sendEnter() })
        container.addView(bottomRow)

        refreshShiftLabels()
        return container
    }

    private fun refreshShiftLabels() {
        shiftButtons.forEach { btn ->
            btn.background = makeButtonDrawable(if (isShift) "#7A2E00" else "#D96B00")
        }
        listOfNotNull(panelRu, panelEn).forEach { panel ->
            if (panel is LinearLayout) {
                updateButtonsCaseRecursive(panel)
            }
        }
    }

    private fun updateButtonsCaseRecursive(view: View) {
        if (view is Button && view.tag is String) {
            val base = view.tag as String
            view.text = if (isShift) base.uppercase() else base.lowercase()
        } else if (view is LinearLayout) {
            for (i in 0 until view.childCount) {
                updateButtonsCaseRecursive(view.getChildAt(i))
            }
        }
    }

    private fun makeStyledButton(
        label: String,
        bgColor: String,
        textColor: Int,
        weight: Float,
        onClick: () -> Unit
    ): Button {
        return Button(this).apply {
            text = label
            textSize = 12f
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(4, 14, 4, 14)
            setTextColor(textColor)
            background = makeButtonDrawable(bgColor)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight).apply {
                setMargins(3, 3, 3, 3)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun makeButtonDrawable(hexColor: String): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(hexColor))
            cornerRadius = 14f
        }
    }

    private fun onCommandClicked(cmd: String) {
        when (cmd) {
            "/tempfrac" -> commitText("/tempfrac")
            else -> {
                pendingCommandPrefix = cmd
                pendingStep = PendingStep.ID_ONLY
                numpadBuffer = ""
                numpadHintView?.text = "ID для $cmd"
                numpadBufferView?.text = ""
                switchAdminSubMode(AdminSubMode.NUMPAD)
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
            val dialog = AlertDialog.Builder(this)
                .setTitle("Подтверждение")
                .setMessage("Выполнить /spcars 3 (респавн всего транспорта)?")
                .setPositiveButton("Да") { _, _ -> commitText(cmd) }
                .setNegativeButton("Отмена", null)
                .create()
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
        switchAdminSubMode(AdminSubMode.NUMPAD)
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
                        switchAdminSubMode(AdminSubMode.COMMANDS)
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
            switchAdminSubMode(AdminSubMode.COMMANDS)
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
                switchAdminSubMode(AdminSubMode.COMMANDS)
            }
            .setNegativeButton("Отмена") { _, _ ->
                resetPendingState()
                switchAdminSubMode(AdminSubMode.COMMANDS)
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

    private fun sendEnter() {
        val ic = currentInputConnection ?: return
        val imeAction = currentInputEditorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION) ?: 0
        if (imeAction != EditorInfo.IME_ACTION_NONE && imeAction != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(imeAction)
            return
        }
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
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
