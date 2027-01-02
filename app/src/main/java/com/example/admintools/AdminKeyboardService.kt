package com.example.admintools

import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.admin.keyboard.automation.EventAccessibilityService
import com.admin.keyboard.automation.ReportActionCommand
import com.admin.keyboard.automation.ReportActionExecutor
import com.admin.keyboard.automation.ReportBus
import com.admin.keyboard.automation.ReportCard
import com.admin.keyboard.automation.ReportCardAction
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

enum class AdminTab(val label: String) {
    ADMIN("АДМИН"),
    EVENT("СОБЫТИЕ"),
    FAMWAR("FamWar"),
    AUTOREPORT("АВТОРЕПОРТ"),
    QUICK_REPLY("БЫСТРЫЙ ОТВЕТ"),
    TELEPORT("ТЕЛЕПОРТ")
}

enum class ClassicMode {
    RU, EN, SYMBOLS, EXTRA_SYMBOLS, CLIPBOARD
}

data class ThemePalette(
    val panelBg: Int,
    val panelBorder: Int,
    val keyboardBg: Int,
    val keyBg: Int,
    val keyAccentBg: Int,
    val keyText: Int,
    val subText: Int
)

class AdminKeyboardService : InputMethodService() {

    private var activeTab: AdminTab? = null
    private var showAdminPanelOverlay: Boolean = false
    private var classicMode: ClassicMode = ClassicMode.RU
    private var shiftEnabled: Boolean = false

    private var adminLevel: Int = 4
    private var scalePercent: Int = 100
    private var opacityPercent: Int = 92
    private var autoButtonColorsFromBg: Boolean = true
    private var customBgColor: Int = Color.parseColor("#0B1020")
    private var customKbColor: Int = Color.parseColor("#141A2E")
    private var activeTheme: ThemePalette = defaultClassicTheme()

    private val clipboardHistory = ArrayDeque<String>(25)
    private var specTargetReport: ReportCard? = null
    private var specTargetId: Int? = null

    private lateinit var rootContainer: LinearLayout
    private lateinit var clipboardManager: ClipboardManager

    private val reportReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == EventAccessibilityService.ACTION_REPORTS_UPDATED) {
                renderUi()
            }
        }
    }

    private val primaryClipListener = ClipboardManager.OnPrimaryClipChangedListener {
        captureClipboardItem()
        if (classicMode == ClassicMode.CLIPBOARD && ::rootContainer.isInitialized) {
            renderUi()
        }
    }

    override fun onCreate() {
        super.onCreate()
        clipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboardManager.addPrimaryClipChangedListener(primaryClipListener)
        loadConfigFromAssets()
        captureClipboardItem()

        val filter = IntentFilter(EventAccessibilityService.ACTION_REPORTS_UPDATED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(reportReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(reportReceiver, filter)
        }
    }

    override fun onCreateInputView(): View {
        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        renderUi()
        return rootContainer
    }

    override fun onStartInputView(info: android.view.inputmethod.EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        loadConfigFromAssets()
        captureClipboardItem()
        renderUi()
    }

    override fun onDestroy() {
        clipboardManager.removePrimaryClipChangedListener(primaryClipListener)
        runCatching { unregisterReceiver(reportReceiver) }
        super.onDestroy()
    }

    private fun loadConfigFromAssets() {
        runCatching {
            val raw = assets.open("admin_config.json").bufferedReader().use { it.readText() }
            val json = JSONObject(raw)
            adminLevel = json.optInt("adminLevel", 4)
            val ui = json.optJSONObject("ui") ?: return
            scalePercent = ui.optInt("scalePercent", 100).coerceIn(50, 200)
            opacityPercent = ui.optInt("backgroundOpacityPercent", 92).coerceIn(0, 100)
            autoButtonColorsFromBg = ui.optBoolean("autoButtonColorsFromBg", true)

            customBgColor = parseColorSafe(ui.optString("customBackgroundColor", "#0B1020"), Color.parseColor("#0B1020"))
            customKbColor = parseColorSafe(ui.optString("customKeyboardColor", "#141A2E"), Color.parseColor("#141A2E"))

            val themeId = ui.optString("themeId", "classic")
            val themesObj = ui.optJSONObject("themes")
            val themeObj = themesObj?.optJSONObject(themeId) ?: themesObj?.optJSONObject("classic")

            val basePalette = if (themeObj != null) {
                ThemePalette(
                    panelBg = parseColorSafe(themeObj.optString("panelBg"), Color.parseColor("#0A1024")),
                    panelBorder = parseColorSafe(themeObj.optString("panelBorder"), Color.parseColor("#3B82F6")),
                    keyboardBg = parseColorSafe(themeObj.optString("keyboardBg"), Color.parseColor("#0E152C")),
                    keyBg = parseColorSafe(themeObj.optString("keyBg"), Color.parseColor("#182240")),
                    keyAccentBg = parseColorSafe(themeObj.optString("keyAccentBg"), Color.parseColor("#2563EB")),
                    keyText = parseColorSafe(themeObj.optString("keyText"), Color.WHITE),
                    subText = parseColorSafe(themeObj.optString("subText"), Color.LTGRAY)
                )
            } else {
                defaultClassicTheme()
            }

            activeTheme = if (autoButtonColorsFromBg && themeId != "classic") {
                deriveAutoPalette(customBgColor, customKbColor, basePalette.panelBorder)
            } else {
                basePalette
            }
        }
    }

    private fun deriveAutoPalette(bg: Int, kb: Int, border: Int): ThemePalette {
        val keyBg = shiftLuminance(kb, if (isDark(kb)) 0.10f else -0.10f)
        val keyAccent = shiftLuminance(bg, if (isDark(bg)) 0.24f else -0.22f)
        val keyText = if (isDark(keyBg)) Color.parseColor("#F8FAFC") else Color.parseColor("#0F172A")
        val subText = if (isDark(kb)) Color.parseColor("#94A3B8") else Color.parseColor("#475569")
        return ThemePalette(
            panelBg = bg,
            panelBorder = border,
            keyboardBg = kb,
            keyBg = keyBg,
            keyAccentBg = keyAccent,
            keyText = keyText,
            subText = subText
        )
    }

    private fun isDark(color: Int): Boolean {
        val lum = (0.2126 * Color.red(color) + 0.7152 * Color.green(color) + 0.0722 * Color.blue(color)) / 255.0
        return lum < 0.5
    }

    private fun shiftLuminance(color: Int, delta: Float): Int {
        val r = (Color.red(color) + (255 * delta)).toInt().coerceIn(0, 255)
        val g = (Color.green(color) + (255 * delta)).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) + (255 * delta)).toInt().coerceIn(0, 255)
        return Color.argb(Color.alpha(color), r, g, b)
    }

    private fun renderUi() {
        rootContainer.removeAllViews()
        val scale = scalePercent / 100f
        val alpha = (opacityPercent / 100f * 255f).toInt().coerceIn(0, 255)

        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(withAlpha(activeTheme.panelBg, alpha))
                setStroke(dp(2), activeTheme.panelBorder)
                cornerRadius = dp(14).toFloat()
            }
        }

        shell.addView(buildTopTabBar(scale))

        if (specTargetId != null) {
            shell.addView(buildSpecControlBar(scale))
        }

        when {
            showAdminPanelOverlay -> shell.addView(buildAdminTabContent(scale))
            activeTab != null -> shell.addView(buildTabContent(activeTab!!, scale))
            else -> shell.addView(buildClassicKeyboard(scale, alpha))
        }

        if (activeTab != null || showAdminPanelOverlay) {
            shell.addView(buildReturnToKeyboardButton(scale))
        }

        rootContainer.addView(shell)
    }

    private fun buildTopTabBar(scale: Float): View {
        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(6))
        }

        val repCount = ReportBus.reports.value.size
        val badge = TextView(this).apply {
            text = "РЕП. $repCount"
            setTextColor(activeTheme.keyText)
            textSize = 11f * scale
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = pillDrawable(activeTheme.keyAccentBg, activeTheme.panelBorder)
        }
        row.addView(badge, marginParams(end = 6))

        AdminTab.entries.forEach { tab ->
            val selected = (tab == AdminTab.ADMIN && showAdminPanelOverlay) || (activeTab == tab)
            val btn = Button(this).apply {
                text = tab.label
                isAllCaps = false
                textSize = 11f * scale
                setTextColor(activeTheme.keyText)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                background = pillDrawable(
                    if (selected) activeTheme.keyAccentBg else activeTheme.keyBg,
                    activeTheme.panelBorder
                )
                setOnClickListener {
                    if (tab == AdminTab.ADMIN) {
                        showAdminPanelOverlay = !showAdminPanelOverlay
                        activeTab = null
                    } else {
                        showAdminPanelOverlay = false
                        activeTab = if (activeTab == tab) null else tab
                    }
                    renderUi()
                }
            }
            row.addView(btn, marginParams(end = 6))
        }

        scroll.addView(row)
        return scroll
    }

    private fun buildSpecControlBar(scale: Float): View {
        val id = specTargetId ?: return View(this)
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = pillDrawable(Color.parseColor("#1E1B4B"), Color.parseColor("#8B5CF6"))
        }
        val label = TextView(this).apply {
            text = "СПЕК ID $id"
            setTextColor(Color.WHITE)
            textSize = 12f * scale
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val replyBtn = Button(this).apply {
            text = "Приветствую, "
            isAllCaps = false
            textSize = 11f * scale
            setOnClickListener {
                val repId = specTargetReport?.reporterId ?: id
                commitCommand("/pm $repId Приветствую, ", pressEnter = false)
            }
        }
        val exitBtn = Button(this).apply {
            text = "Выйти"
            isAllCaps = false
            textSize = 11f * scale
            setOnClickListener {
                commitCommand("/spoff", pressEnter = true)
                specTargetId = null
                specTargetReport = null
                renderUi()
            }
        }
        bar.addView(label)
        bar.addView(replyBtn, marginParams(end = 6))
        bar.addView(exitBtn)
        return bar.also {
            (it.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin = dp(6)
        }
    }

    private fun buildTabContent(tab: AdminTab, scale: Float): View {
        return when (tab) {
            AdminTab.AUTOREPORT -> buildAutoReportPanel(scale)
            AdminTab.EVENT -> buildEventPanel(scale)
            AdminTab.TELEPORT -> buildTeleportPanel(scale)
            AdminTab.QUICK_REPLY -> buildQuickReplyPanel(scale)
            AdminTab.FAMWAR -> buildFamWarPanel(scale)
            AdminTab.ADMIN -> buildAdminTabContent(scale)
        }
    }

    private fun buildAdminTabContent(scale: Float): View {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            addView(TextView(this@AdminKeyboardService).apply {
                text = "Уровень: $adminLevel | Масштаб: $scalePercent% | Прозрачность: $opacityPercent%"
                setTextColor(activeTheme.keyText)
                textSize = 13f * scale
            })
            addView(TextView(this@AdminKeyboardService).apply {
                val connected = ReportBus.serviceConnected.value
                text = "Спецвозможности (СОБЫТИЕ): ${if (connected) "активны" else "отключены"}"
                setTextColor(if (connected) Color.parseColor("#34D399") else Color.parseColor("#F87171"))
                textSize = 12f * scale
            })
        }
    }

    private fun buildEventPanel(scale: Float): View {
        val active = ReportBus.activeEvent.value
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            addView(TextView(this@AdminKeyboardService).apply {
                text = if (active != null) {
                    "Активное окно (МСК): ${active.title} (${active.startTime}–${active.endTime})"
                } else {
                    "Окно событий (МСК): сейчас нет активного события"
                }
                setTextColor(activeTheme.keyText)
                textSize = 13f * scale
            })
        }
    }

    private fun buildAutoReportPanel(scale: Float): View {
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(250)
            )
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val reports = ReportBus.reports.value

        if (reports.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "Очередь репортов пуста"
                setTextColor(activeTheme.subText)
                textSize = 13f * scale
                setPadding(dp(8), dp(16), dp(8), dp(16))
            })
        } else {
            reports.take(10).forEach { report ->
                list.addView(buildReportCard(report, scale))
            }
        }
        scroll.addView(list)
        return scroll
    }

    private fun buildReportCard(report: ReportCard, scale: Float): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = pillDrawable(activeTheme.keyBg, activeTheme.panelBorder)
            layoutParams = marginParams(bottom = 8)
        }

        val header = TextView(this).apply {
            val nickPart = report.reporterNick?.let { "$it[${report.reporterId ?: "?"}]" } ?: "ID ${report.reporterId ?: "?"}"
            text = "$nickPart: ${report.rawText}"
            setTextColor(activeTheme.keyText)
            textSize = 12f * scale
        }
        card.addView(header, marginParams(bottom = 6))

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(actionBtn("Принять", Color.parseColor("#16A34A"), scale) {
            executeReportAction(report, ReportCardAction.ACCEPT)
        }, weightParams(end = 4))
        row1.addView(actionBtn("Отказать", Color.parseColor("#DC2626"), scale) {
            executeReportAction(report, ReportCardAction.DENY)
        }, weightParams(end = 4))
        row1.addView(actionBtn("/a", Color.parseColor("#EA580C"), scale) {
            executeReportAction(report, ReportCardAction.ESCALATE_A)
        }, weightParams())
        card.addView(row1, marginParams(bottom = 4))

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(actionBtn("Свой ответ", Color.parseColor("#DB2777"), scale) {
            executeReportAction(report, ReportCardAction.CUSTOM_REPLY)
        }, weightParams(end = 4))
        if (report.offenderId != null) {
            row2.addView(actionBtn("Следить за ${report.offenderId}", Color.parseColor("#9333EA"), scale) {
                executeReportAction(report, ReportCardAction.TRACK_OFFENDER)
            }, weightParams())
        }
        card.addView(row2)
        return card
    }

    private fun executeReportAction(report: ReportCard, action: ReportCardAction) {
        val commands = ReportActionExecutor.buildCommands(report, action)
        commands.forEach { cmd ->
            when (cmd) {
                is ReportActionCommand.CommitText -> commitCommand(cmd.text, cmd.pressEnter)
                is ReportActionCommand.EnterSpecWithPanel -> {
                    specTargetId = cmd.targetId
                    specTargetReport = cmd.report
                    commitCommand("/sp ${cmd.targetId}", pressEnter = true)
                    ReportBus.removeReport(report.id)
                }
                is ReportActionCommand.DismissReport -> ReportBus.removeReport(cmd.reportId)
            }
        }
        renderUi()
    }

    private fun buildQuickReplyPanel(scale: Float): View {
        val replies = listOf(
            "Приветствую, слежу",
            "Приветствую, уточните ID нарушителя",
            "Приветствую, передал старшим администраторам",
            "Приветствую, нарушений не выявлено",
            "Приветствую, игрок уже наказан"
        )
        return ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(220))
            addView(LinearLayout(this@AdminKeyboardService).apply {
                orientation = LinearLayout.VERTICAL
                replies.forEach { phrase ->
                    addView(actionBtn(phrase, activeTheme.keyBg, scale) {
                        commitCommand(phrase, pressEnter = false)
                    }, marginParams(bottom = 6))
                }
            })
        }
    }

    private fun buildFamWarPanel(scale: Float): View {
        val items = listOf(
            "FW-01 Начало капта" to "/fw start",
            "FW-02 Стоп капт" to "/fw stop",
            "FW-03 Спавн авто" to "/respcar",
            "FW-04 Слежка за зоной" to "/fw spec"
        )
        return ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(220))
            addView(LinearLayout(this@AdminKeyboardService).apply {
                orientation = LinearLayout.VERTICAL
                items.forEach { (title, cmd) ->
                    addView(actionBtn(title, activeTheme.keyBg, scale) {
                        commitCommand(cmd, pressEnter = true)
                    }, marginParams(bottom = 6))
                }
            })
        }
    }

    private fun buildTeleportPanel(scale: Float): View {
        val points = listOf(
            "Церковь" to "/pos 1482.1 -1742.5 13.5",
            "Мэр
