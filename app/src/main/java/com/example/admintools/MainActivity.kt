package com.example.admintools

import android.content.Context
import android.view.inputmethod.InputMethodManager
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.example.admintools.data.AdminConfig
import com.example.admintools.data.AdminPresetCard
import com.example.admintools.data.ConfigRepository
import com.example.admintools.data.EditorSection
import com.example.admintools.data.PunishmentType
import java.util.UUID

class MainActivity : AppCompatActivity() {

    private enum class Tab { HOME, EDITOR, SETTINGS }

    private lateinit var repo: ConfigRepository
    private lateinit var config: AdminConfig

    private var currentTab = Tab.EDITOR
    private var currentSection = EditorSection.PUNISHMENTS
    private var selectedPunishmentType = PunishmentType.BAN

    private lateinit var contentContainer: LinearLayout
    private lateinit var tabHomeBtn: Button
    private lateinit var tabEditorBtn: Button
    private lateinit var tabSettingsBtn: Button

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        uri ?: return@registerForActivityResult
        writeUri(uri, repo.exportConfigJson())
        Toast.makeText(this, "CFG экспортирован", Toast.LENGTH_SHORT).show()
    }

    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri ?: return@registerForActivityResult
        val raw = readUri(uri) ?: return@registerForActivityResult
        repo.importConfigJson(raw)
            .onSuccess {
                config = it
                renderCurrentTab()
                Toast.makeText(this, "CFG импортирован", Toast.LENGTH_SHORT).show()
            }
            .onFailure {
                Toast.makeText(this, "Ошибка CFG: ${it.message}", Toast.LENGTH_LONG).show()
            }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = ConfigRepository(this)
        config = repo.loadConfig()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#111318"))
        }

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            setPadding(16, 16, 16, 16)
        }

        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(contentContainer)
        root.addView(scroll)

        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#1A1D24"))
            setPadding(8, 8, 8, 12)
        }

        tabHomeBtn = makeNavButton("Главная") { switchTab(Tab.HOME) }
        tabEditorBtn = makeNavButton("Редактор") { switchTab(Tab.EDITOR) }
        tabSettingsBtn = makeNavButton("Настройки") { switchTab(Tab.SETTINGS) }

        bottomBar.addView(tabHomeBtn)
        bottomBar.addView(tabEditorBtn)
        bottomBar.addView(tabSettingsBtn)
        root.addView(bottomBar)

        setContentView(root)
        switchTab(Tab.EDITOR)
    }

    private fun switchTab(tab: Tab) {
        currentTab = tab
        updateNavStyles()
        renderCurrentTab()
    }

    private fun updateNavStyles() {
        val activeColor = "#2E6BFF"
        val idleColor = "#242934"
        tabHomeBtn.background = cardDrawable(if (currentTab == Tab.HOME) activeColor else idleColor)
        tabEditorBtn.background = cardDrawable(if (currentTab == Tab.EDITOR) activeColor else idleColor)
        tabSettingsBtn.background = cardDrawable(if (currentTab == Tab.SETTINGS) activeColor else idleColor)
    }

    private fun renderCurrentTab() {
        contentContainer.removeAllViews()
        when (currentTab) {
            Tab.HOME -> renderHomeTab()
            Tab.EDITOR -> renderEditorTab()
            Tab.SETTINGS -> renderSettingsTab()
        }
    }

    private fun renderHomeTab() {
        addTitle("AdminTools Keyboard")
        addSubtitle("Уровень админа: ${config.adminLevel} • Карточек: ${config.cards.size}")

        val isEnabled = isKeyboardEnabled()
        addCardButton("1. Включить клавиатуру в системе", if (isEnabled) "#1E6B3A" else "#2E6BFF") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        addCardButton("2. Выбрать AdminTools Keyboard", "#242934") {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
        }
        addCardButton("Открыть редактор карточек", "#242934") {
            switchTab(Tab.EDITOR)
        }
    }

    private fun renderEditorTab() {
        addTitle("РЕДАКТОР")

        val sectionRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val sectionRow2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val sections = EditorSection.entries
        sections.take(3).forEach { sec ->
            sectionRow1.addView(makeChipButton(sec.title.removePrefix("Редактор "), currentSection == sec) {
                currentSection = sec
                renderCurrentTab()
            })
        }
        sections.drop(3).forEach { sec ->
            sectionRow2.addView(makeChipButton(sec.title.removePrefix("Редактор "), currentSection == sec) {
                currentSection = sec
                renderCurrentTab()
            })
        }
        contentContainer.addView(sectionRow1)
        contentContainer.addView(sectionRow2)

        if (currentSection == EditorSection.PUNISHMENTS) {
            addSubtitle("Редактор наказаний — тип:")
            PunishmentType.entries.chunked(4).forEach { chunk ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                chunk.forEach { t ->
                    row.addView(makeChipButton(t.label, selectedPunishmentType == t) {
                        selectedPunishmentType = t
                        renderCurrentTab()
                    })
                }
                contentContainer.addView(row)
            }
        }

        val actionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actionRow.addView(makeActionButton("ДОБАВИТЬ", "#2E6BFF") {
            showCardDialog(existing = null)
        })
        actionRow.addView(makeActionButton("СПИСОК", "#242934") {
            showAllCardsDialog()
        })
        contentContainer.addView(actionRow)

        val filtered = config.cards.filter { it.section == currentSection }
        if (filtered.isEmpty()) {
            addSubtitle("В этом разделе пока нет карточек.")
        } else {
            filtered.forEach { card ->
                contentContainer.addView(buildCardItemView(card))
            }
        }

        addSubtitle("Наказания из админ чата")
        config.adminChatPunishments.forEach { line ->
            contentContainer.addView(TextView(this).apply {
                text = "• $line"
                setTextColor(Color.parseColor("#C8D0E0"))
                setPadding(8, 4, 8, 4)
            })
        }
    }

    private fun renderSettingsTab() {
        addTitle("Настройки")

        addSubtitle("Уровень администратора: ${config.adminLevel}")
        val lvlRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        (1..4).forEach { lvl ->
            lvlRow.addView(makeChipButton("Ур. $lvl", config.adminLevel == lvl) {
                config = config.copy(adminLevel = lvl)
                repo.saveConfig(config)
                renderCurrentTab()
            })
        }
        contentContainer.addView(lvlRow)

        addSubtitle("Прозрачность клавиатуры: ${config.keyboardAlpha}%")
        contentContainer.addView(SeekBar(this).apply {
            max = 70
            progress = config.keyboardAlpha - 30
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) {
                        config = config.copy(keyboardAlpha = p + 30)
                        repo.saveConfig(config)
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { renderCurrentTab() }
            })
        })

        addSubtitle("Размер клавиатуры (Специальные возможности): ${config.keyboardScale}%")
        contentContainer.addView(SeekBar(this).apply {
            max = 150
            progress = config.keyboardScale - 50
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) {
                        config = config.copy(keyboardScale = p + 50)
                        repo.saveConfig(config)
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { renderCurrentTab() }
            })
        })

        contentContainer.addView(makeSwitch("T9 (автокоррекция)", config.t9Enabled) { enabled ->
            config = config.copy(t9Enabled = enabled)
            repo.saveConfig(config)
        })
        contentContainer.addView(makeSwitch("Авторепорт (локальный режим)", config.autoReportToggle) { enabled ->
            config = config.copy(autoReportToggle = enabled)
            repo.saveConfig(config)
        })
        contentContainer.addView(makeSwitch("Автоформа (локальный режим)", config.autoFormToggle) { enabled ->
            config = config.copy(autoFormToggle = enabled)
            repo.saveConfig(config)
        })
        contentContainer.addView(makeSwitch("Помощь игроку (локальный режим)", config.playerHelpToggle) { enabled ->
            config = config.copy(playerHelpToggle = enabled)
            repo.saveConfig(config)
        })

        val cfgRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        cfgRow.addView(makeActionButton("Импорт CFG", "#242934") {
            importLauncher.launch(arrayOf("application/json", "text/*"))
        })
        cfgRow.addView(makeActionButton("Экспорт CFG", "#2E6BFF") {
            exportLauncher.launch("admin_config.json")
        })
        contentContainer.addView(cfgRow)

        val logRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        logRow.addView(makeActionButton("Логи ошибок", "#242934") {
            AlertDialog.Builder(this)
                .setTitle("Логи ошибок")
                .setMessage(repo.readLogs())
                .setPositiveButton("Закрыть", null)
                .show()
        })
        logRow.addView(makeActionButton("Очистить логи", "#5C1E24") {
            repo.clearLogs()
            Toast.makeText(this, "Логи очищены", Toast.LENGTH_SHORT).show()
        })
        contentContainer.addView(logRow)
    }

    private fun buildCardItemView(card: AdminPresetCard): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardDrawable("#1B1F2A")
            setPadding(12, 10, 12, 10)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 8, 0, 0) }
        }

        val header = TextView(this).apply {
            text = "${card.title}  •  Ур. ${card.minLevel}"
            textSize = 15f
            setTextColor(Color.WHITE)
        }
        val meta = TextView(this).apply {
            val durPart = if (card.duration.isNotBlank()) " ${card.duration}" else ""
            val reasonPart = if (card.reason.isNotBlank()) " ${card.reason}" else ""
            text = "${card.command}$durPart$reasonPart"
            textSize = 13f
            setTextColor(Color.parseColor("#9BA6B8"))
        }

        val btns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8, 0, 0)
        }
        btns.addView(makeActionButton("РЕДАКТИРОВАТЬ", "#2B354B") {
            showCardDialog(card)
        })
        btns.addView(makeActionButton("УДАЛИТЬ", "#6E2028") {
            config = config.copy(cards = config.cards.filterNot { it.id == card.id })
            repo.saveConfig(config)
            renderCurrentTab()
        })

        box.addView(header)
        box.addView(meta)
        box.addView(btns)
        return box
    }

    private fun showCardDialog(existing: AdminPresetCard?) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 20, 36, 10)
        }
        val titleInput = EditText(this).apply {
            hint = "Название"
            setText(existing?.title ?: "")
        }
        val cmdInput = EditText(this).apply {
            hint = "Команда (например /ban или /pm)"
            setText(existing?.command ?: selectedPunishmentType.defaultCmd)
        }
        val durInput = EditText(this).apply {
            hint = "Время / дни (опционально)"
            setText(existing?.duration ?: "")
        }
        val reasonInput = EditText(this).apply {
            hint = "Причина / текст"
            setText(existing?.reason ?: "")
        }
        val levelSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("Уровень 1", "Уровень 2", "Уровень 3", "Уровень 4")
            )
            setSelection((existing?.minLevel ?: 1) - 1)
        }

        container.addView(titleInput)
        container.addView(cmdInput)
        container.addView(durInput)
        container.addView(reasonInput)
        container.addView(levelSpinner)

        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Добавить карточку" else "Редактировать карточку")
            .setView(container)
            .setPositiveButton("Сохранить") { _, _ ->
                val title = titleInput.text.toString().trim()
                val cmd = cmdInput.text.toString().trim()
                if (title.isEmpty() || cmd.isEmpty()) {
                    Toast.makeText(this, "Заполни название и команду", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val newCard = AdminPresetCard(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    section = existing?.section ?: currentSection,
                    title = title,
                    command = cmd,
                    duration = durInput.text.toString().trim(),
                    reason = reasonInput.text.toString().trim(),
                    minLevel = levelSpinner.selectedItemPosition + 1,
                    punishmentType = if (currentSection == EditorSection.PUNISHMENTS) selectedPunishmentType else existing?.punishmentType
                )
                val updated = if (existing == null) {
                    config.cards + newCard
                } else {
                    config.cards.map { if (it.id == existing.id) newCard else it }
                }
                config = config.copy(cards = updated)
                repo.saveConfig(config)
                renderCurrentTab()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showAllCardsDialog() {
        val summary = if (config.cards.isEmpty()) {
            "Карточек нет"
        } else {
            config.cards.joinToString("\n") {
                "[${it.section.name}] ${it.title} -> ${it.command} ${it.duration} ${it.reason} (ур.${it.minLevel})"
            }
        }
        AlertDialog.Builder(this)
            .setTitle("Все карточки (${config.cards.size})")
            .setMessage(summary)
            .setPositiveButton("OK", null)
            .show()
    }

        private fun isKeyboardEnabled(): Boolean {
        return try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return false
            imm.enabledInputMethodList.any { it.packageName == packageName }
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
    }


    private fun writeUri(uri: Uri, content: String) {
        runCatching {
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
            }
        }.onFailure { repo.appendLog("export writeUri error: ${it.message}") }
    }

    private fun readUri(uri: Uri): String? {
        return runCatching {
            contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }.getOrElse {
            repo.appendLog("import readUri error: ${it.message}")
            null
        }
    }

    private fun addTitle(text: String) {
        contentContainer.addView(TextView(this).apply {
            this.text = text
            textSize = 20f
            setTextColor(Color.WHITE)
            setPadding(0, 4, 0, 10)
        })
    }

    private fun addSubtitle(text: String) {
        contentContainer.addView(TextView(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(Color.parseColor("#A7B2C5"))
            setPadding(0, 10, 0, 6)
        })
    }

    private fun addCardButton(label: String, bgHex: String, onClick: () -> Unit) {
        contentContainer.addView(Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            background = cardDrawable(bgHex)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 6, 0, 6) }
            setOnClickListener { onClick() }
        })
    }

    private fun makeNavButton(label: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 12f
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(4, 0, 4, 0)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun makeChipButton(label: String, active: Boolean, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 11f
            minWidth = 0
            minimumWidth = 0
            setPadding(10, 10, 10, 10)
            setTextColor(Color.WHITE)
            background = cardDrawable(if (active) "#2E6BFF" else "#242934")
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(3, 3, 3, 3)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun makeActionButton(label: String, bgHex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label

                    textSize = 11f
        setTextColor(Color.WHITE)
        background = cardDrawable(bgHex)
        layoutParams = LinearLayout.LayoutParams(
            0,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            1f
        ).apply { setMargins(4, 4, 4, 4) }
        setOnClickListener { onClick() }
    }
}

private fun makeSwitch(label: String, checked: Boolean, onToggle: (Boolean) -> Unit): Switch {
    return Switch(this).apply {
        text = label
        isChecked = checked
        setTextColor(Color.WHITE)
        setPadding(4, 10, 4, 10)
        setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
    }
}

private fun cardDrawable(hex: String): GradientDrawable = GradientDrawable().apply {
    setColor(Color.parseColor(hex))
    cornerRadius = 16f
}
}
