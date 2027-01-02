package com.example.admintools

import android.text.TextUtils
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
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Calendar
import java.util.TimeZone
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

enum class ReportPriority {
    EVENT_WINDOW,
    OFFENDER_ID,
    STANDARD
}

enum class ReportCardAction {
    ACCEPT,
    DENY,
    ESCALATE_A,
    CUSTOM_REPLY,
    TRACK_OFFENDER
}

data class EventWindow(
    val id: String,
    val title: String,
    val startMinutesMsk: Int,
    val endMinutesMsk: Int,
    val enabled: Boolean = true
)

data class ReportCard(
    val id: String,
    val timestamp: Long,
    val reporterNick: String?,
    val reporterId: Int?,
    val offenderId: Int?,
    val rawText: String,
    val priority: ReportPriority,
    val activeEventTitle: String? = null
)

sealed interface ReportActionCommand {
    data class CommitText(val text: String, val pressEnter: Boolean = false) : ReportActionCommand
    data class EnterSpecWithPanel(val targetId: Int, val report: ReportCard) : ReportActionCommand
    data class DismissReport(val reportId: String) : ReportActionCommand
}

object ReportActionExecutor {
    fun buildCommands(report: ReportCard, action: ReportCardAction): List<ReportActionCommand> {
        val reporterId = report.reporterId ?: return emptyList()
        val specTargetId = report.offenderId ?: reporterId
        return when (action) {
            ReportCardAction.ACCEPT -> listOf(
                ReportActionCommand.CommitText("/pm $reporterId Приветствую, слежу", pressEnter = true),
                ReportActionCommand.EnterSpecWithPanel(specTargetId, report)
            )
            ReportCardAction.DENY -> listOf(ReportActionCommand.DismissReport(report.id))
            ReportCardAction.ESCALATE_A -> listOf(
                ReportActionCommand.CommitText("/a $reporterId Нужна помощь! ${report.rawText}", pressEnter = true)
            )
            ReportCardAction.CUSTOM_REPLY -> listOf(
                ReportActionCommand.CommitText("/pm $reporterId ", pressEnter = false)
            )
            ReportCardAction.TRACK_OFFENDER -> {
                val target = report.offenderId ?: return emptyList()
                listOf(ReportActionCommand.EnterSpecWithPanel(target, report))
            }
        }
    }
}

object ReportBus {
    private val mskZone: TimeZone = TimeZone.getTimeZone("Europe/Moscow")
    private var reportsList: List<ReportCard> = emptyList()
    private var activeEventWindow: EventWindow? = null
    private var connectedFlag: Boolean = false
    private val seenHashes = LinkedHashMap<String, Long>()
    private const val DEDUP_WINDOW_MS = 5_000L

    private val reporterRegex = Regex("""([A-Za-z0-9_]+)\[(\d+)]""")
    private val offenderRegex = Regex("""(?:ай-?ди|id)\s*(\d+)""", RegexOption.IGNORE_CASE)

    val reports: List<ReportCard> get() = reportsList
    val activeEvent: EventWindow? get() = activeEventWindow
    val serviceConnected: Boolean get() = connectedFlag

    fun setConnected(connected: Boolean) {
        connectedFlag = connected
    }

    fun updateEvents(events: List<EventWindow>, nowMs: Long = System.currentTimeMillis()) {
        val cal = Calendar.getInstance(mskZone).apply { timeInMillis = nowMs }
        val minutes = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        activeEventWindow = events.firstOrNull { evt ->
            evt.enabled && minutes in evt.startMinutesMsk..evt.endMinutesMsk
        }
    }

    fun ingestRawTexts(texts: List<String>, nowMs: Long = System.currentTimeMillis()) {
        val it = seenHashes.entries.iterator()
        while (it.hasNext()) {
            if (nowMs - it.next().value > DEDUP_WINDOW_MS * 2) it.remove()
        }
        val currentEvent = activeEventWindow
        val additions = mutableListOf<ReportCard>()

        for (raw in texts) {
            val cleaned = raw.trim().replace(Regex("""\s+"""), " ")
            if (cleaned.length < 6) continue
            val lower = cleaned.lowercase()
            if (lower.startsWith("<adm") || lower.startsWith("[античит-warning]") || lower.startsWith("объявление:")) continue

            val reporterMatch = reporterRegex.find(cleaned)
            val offenderMatch = offenderRegex.find(cleaned)
            if (reporterMatch == null && offenderMatch == null && !lower.contains("к-во репорта:")) continue

            val hash = sha256(cleaned)
            val prev = seenHashes[hash]
            if (prev != null && nowMs - prev < DEDUP_WINDOW_MS) continue
            seenHashes[hash] = nowMs

            val reporterId = reporterMatch?.groupValues?.get(2)?.toIntOrNull()
            val offenderId = offenderMatch?.groupValues?.get(1)?.toIntOrNull()
            val priority = when {
                currentEvent != null -> ReportPriority.EVENT_WINDOW
                offenderId != null -> ReportPriority.OFFENDER_ID
                else -> ReportPriority.STANDARD
            }

            additions += ReportCard(
                id = hash.take(12),
                timestamp = nowMs,
                reporterNick = reporterMatch?.groupValues?.get(1),
                reporterId = reporterId,
                offenderId = offenderId,
                rawText = cleaned,
                priority = priority,
                activeEventTitle = currentEvent?.title
            )
        }

        if (additions.isNotEmpty()) {
            reportsList = (reportsList + additions)
                .distinctBy { it.id }
                .sortedWith(compareBy<ReportCard> { it.priority.ordinal }.thenByDescending { it.timestamp })
                .take(100)
        }
    }

    fun removeReport(id: String) {
        reportsList = reportsList.filterNot { it.id == id }
    }

    private fun sha256(input: String): String =
        MessageDigest.getInstance("SHA-256").digest(input.toByteArray()).joinToString("") { "%02x".format(it) }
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

private fun Context.dpPx(value: Int): Int = (value * resources.displayMetrics.density).toInt()

private fun Context.marginLp(start: Int = 0, top: Int = 0, end: Int = 0, bottom: Int = 0) =
    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        setMargins(dpPx(start), dpPx(top), dpPx(end), dpPx(bottom))
    }

private fun Context.weightLp(end: Int = 0) =
    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
        setMargins(0, 0, dpPx(end), 0)
    }

private fun Context.pillDrawable(fill: Int, stroke: Int): GradientDrawable = GradientDrawable().apply {
    setColor(fill)
    if (stroke != Color.TRANSPARENT) setStroke(dpPx(1), stroke)
    cornerRadius = dpPx(10).toFloat()
}

private fun withAlphaColor(color: Int, alpha: Int): Int =
    Color.argb(max(0, min(255, alpha)), Color.red(color), Color.green(color), Color.blue(color))

private fun parseColorSafe(value: String?, fallback: Int): Int =
    runCatching { Color.parseColor(value) }.getOrDefault(fallback)

private fun defaultClassicTheme() = ThemePalette(
    panelBg = Color.parseColor("#0A1024"),
    panelBorder = Color.parseColor("#3B82F6"),
    keyboardBg = Color.parseColor("#0E152C"),
    keyBg = Color.parseColor("#182240"),
    keyAccentBg = Color.parseColor("#2563EB"),
    keyText = Color.WHITE,
    subText = Color.LTGRAY
)

class AdminKeyboardService : InputMethodService() {

    companion object {
        const val ACTION_REPORTS_UPDATED = "com.example.admintools.ACTION_REPORTS_UPDATED"
    }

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
            if (intent?.action == ACTION_REPORTS_UPDATED && ::rootContainer.isInitialized) {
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

        val filter = IntentFilter(ACTION_REPORTS_UPDATED)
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

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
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
        return ThemePalette(bg, border, kb, keyBg, keyAccent, keyText, subText)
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

    private fun commitCommand(text: String, pressEnter: Boolean) {
        val ic = currentInputConnection ?: return
        ic.commitText(text, 1)
        if (pressEnter) sendEnterKey()
    }

    private fun sendEnterKey() {
        val ic = currentInputConnection ?: return
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
    }

    private fun captureClipboardItem() {
        val clip = clipboardManager.primaryClip ?: return
        if (clip.itemCount == 0) return
        val text = clip.getItemAt(0).coerceToText(this)?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        clipboardHistory.remove(text)
        clipboardHistory.addFirst(text)
        while (clipboardHistory.size > 20) clipboardHistory.removeLast()
    }

    private fun keyButton(
        text: String,
        bgColor: Int,
        scale: Float,
        miniTopRight: String? = null,
        onClick: () -> Unit
    ): View = Button(this).apply {
        this.text = if (miniTopRight != null) "$text $miniTopRight" else text
        isAllCaps = false
        textSize = 13f * scale
        minWidth = 0
        minimumWidth = 0
        setPadding(dpPx(4), dpPx(8), dpPx(4), dpPx(8))
        setTextColor(activeTheme.keyText)
        background = pillDrawable(bgColor, Color.TRANSPARENT)
        setOnClickListener { onClick() }
    }

    private fun actionBtn(text: String, bgColor: Int, scale: Float, onClick: () -> Unit): Button = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 12f * scale
        setTextColor(Color.WHITE)
        background = pillDrawable(bgColor, activeTheme.panelBorder)
        setOnClickListener { onClick() }
    }

    private fun executeReportAction(report: ReportCard, action: ReportCardAction) {
        ReportActionExecutor.buildCommands(report, action).forEach { cmd ->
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

    private fun onClassicKey(key: String) {
        when (key) {
            "⇧" -> {
                shiftEnabled = !shiftEnabled
                renderUi()
            }
            "⌫" -> currentInputConnection?.deleteSurroundingText(1, 0)
            "=\\<" -> {
                classicMode = ClassicMode.EXTRA_SYMBOLS
                renderUi()
            }
            "?123" -> {
                classicMode = ClassicMode.SYMBOLS
                renderUi()
            }
            else -> {
                val out = if (shiftEnabled && key.length == 1 && key[0].isLetter()) key.uppercase() else key
                currentInputConnection?.commitText(out, 1)
                if (shiftEnabled) {
                    shiftEnabled = false
                    renderUi()
                }
            }
        }
    }

    private fun renderUi() {
        rootContainer.removeAllViews()
        val scale = scalePercent / 100f
        val alpha = (opacityPercent / 100f * 255f).toInt().coerceIn(0, 255)

        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(8), dpPx(8), dpPx(8), dpPx(8))
            background = GradientDrawable().apply {
                setColor(withAlphaColor(activeTheme.panelBg, alpha))
                setStroke(dpPx(2), activeTheme.panelBorder)
                cornerRadius = dpPx(14).toFloat()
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
        val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dpPx(6))
        }

        val repCount = ReportBus.reports.size
        row.addView(TextView(this).apply {
            text = "РЕП. $repCount"
            setTextColor(activeTheme.keyText)
            textSize = 11f * scale
            setPadding(dpPx(8), dpPx(6), dpPx(8), dpPx(6))
            background = pillDrawable(activeTheme.keyAccentBg, activeTheme.panelBorder)
        }, marginLp(end = 6))
    
        AdminTab.entries.forEach { tab ->
            val selected = (tab == AdminTab.ADMIN && showAdminPanelOverlay) || (activeTab == tab)
            row.addView(Button(this).apply {
                text = tab.label
                isAllCaps = false
                textSize = 11f * scale
                setTextColor(activeTheme.keyText)
                setPadding(dpPx(10), dpPx(4), dpPx(10), dpPx(4))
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
            }, marginLp(end = 6))
        }

        scroll.addView(row)
        return scroll
    }

    private fun buildSpecControlBar(scale: Float): View {
        val id = specTargetId ?: return View(this)
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(8), dpPx(6), dpPx(8), dpPx(6))
            background = pillDrawable(Color.parseColor("#1E1B4B"), Color.parseColor("#8B5CF6"))
            layoutParams = marginLp(bottom = 6)
        }
        bar.addView(TextView(this).apply {
            text = "СПЕК ID $id"
            setTextColor(Color.WHITE)
            textSize = 12f * scale
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        bar.addView(Button(this).apply {
            text = "Приветствую, "
            isAllCaps = false
            textSize = 11f * scale
            setOnClickListener {
                val repId = specTargetReport?.reporterId ?: id
                commitCommand("/pm $repId Приветствую, ", pressEnter = false)
            }
        }, marginLp(end = 6))
        bar.addView(Button(this).apply {
            text = "Выйти"
            isAllCaps = false
            textSize = 11f * scale
            setOnClickListener {
                commitCommand("/spoff", pressEnter = true)
                specTargetId = null
                specTargetReport = null
                renderUi()
            }
        })
        return bar
    }

    private fun buildTabContent(tab: AdminTab, scale: Float): View = when (tab) {
        AdminTab.AUTOREPORT -> buildAutoReportPanel(scale)
        AdminTab.EVENT -> buildEventPanel(scale)
        AdminTab.TELEPORT -> buildTeleportPanel(scale)
        AdminTab.QUICK_REPLY -> buildQuickReplyPanel(scale)
        AdminTab.FAMWAR -> buildFamWarPanel(scale)
        AdminTab.ADMIN -> buildAdminTabContent(scale)
    }

    private fun buildAdminTabContent(scale: Float): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dpPx(8), dpPx(8), dpPx(8), dpPx(8))
        addView(TextView(this@AdminKeyboardService).apply {
            text = "Уровень: $adminLevel | Масштаб: $scalePercent% | Прозрачность: $opacityPercent%"
            setTextColor(activeTheme.keyText)
            textSize = 13f * scale
        })
        addView(TextView(this@AdminKeyboardService).apply {
            val connected = ReportBus.serviceConnected
            text = "Спецвозможности (СОБЫТИЕ): ${if (connected) "активны" else "отключены"}"
            setTextColor(if (connected) Color.parseColor("#34D399") else Color.parseColor("#F87171"))
            textSize = 12f * scale
        })
    }

    private fun buildEventPanel(scale: Float): View {
        val active = ReportBus.activeEvent
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(8), dpPx(8), dpPx(8), dpPx(8))
            addView(TextView(this@AdminKeyboardService).apply {
                text = if (active != null) {
                    "Активное окно (МСК): ${active.title}"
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
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpPx(250))
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val reports = ReportBus.reports
        if (reports.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "Очередь репортов пуста"
                setTextColor(activeTheme.subText)
                textSize = 13f * scale
                setPadding(dpPx(8), dpPx(16), dpPx(8), dpPx(16))
            })
        } else {
            reports.take(10).forEach { list.addView(buildReportCard(it, scale)) }
        }
        scroll.addView(list)
        return scroll
    }

    private fun buildReportCard(report: ReportCard, scale: Float): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(8), dpPx(8), dpPx(8), dpPx(8))
            background = pillDrawable(activeTheme.keyBg, activeTheme.panelBorder)
            layoutParams = marginLp(bottom = 8)
        }
        card.addView(TextView(this).apply {
            val nickPart = report.reporterNick?.let { "$it[${report.reporterId ?: "?"}]" } ?: "ID ${report.reporterId ?: "?"}"
            text = "$nickPart: ${report.rawText}"
            setTextColor(activeTheme.keyText)
            textSize = 12f * scale
        }, marginLp(bottom = 6))

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(actionBtn("Принять", Color.parseColor("#16A34A"), scale) {
            executeReportAction(report, ReportCardAction.ACCEPT)
        }, weightLp(end = 4))
        row1.addView(actionBtn("Отказать", Color.parseColor("#DC2626"), scale) {
            executeReportAction(report, ReportCardAction.DENY)
        }, weightLp(end = 4))
        row1.addView(actionBtn("/a", Color.parseColor("#EA580C"), scale) {
            executeReportAction(report, ReportCardAction.ESCALATE_A)
        }, weightLp())
        card.addView(row1, marginLp(bottom = 4))

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(actionBtn("Свой ответ", Color.parseColor("#DB2777"), scale) {
            executeReportAction(report, ReportCardAction.CUSTOM_REPLY)
        }, weightLp(end = 4))
        if (report.offenderId != null) {
            row2.addView(actionBtn("Следить за ${report.offenderId}", Color.parseColor("#9333EA"), scale) {
                executeReportAction(report, ReportCardAction.TRACK_OFFENDER)
            }, weightLp())
        }
        card.addView(row2)
        return card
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
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpPx(220))
            addView(LinearLayout(this@AdminKeyboardService).apply {
                orientation = LinearLayout.VERTICAL
                replies.forEach { phrase ->
                    addView(actionBtn(phrase, activeTheme.keyBg, scale) {
                        commitCommand(phrase, pressEnter = false)
                    }, marginLp(bottom = 6))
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
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpPx(220))
            addView(LinearLayout(this@AdminKeyboardService).apply {
                orientation = LinearLayout.VERTICAL
                items.forEach { (title, cmd) ->
                    addView(actionBtn(title, activeTheme.keyBg, scale) {
                        commitCommand(cmd, pressEnter = true)
                    }, marginLp(bottom = 6))
                }
            })
        }
    }

        private fun buildTeleportPanel(scale: Float): View {
        val points = listOf(
            "Церковь" to "/pos 1482.1 -1742.5 13.5",
            "Мэрия (Gov)" to "/pos 1481.0 -1771.2 18.8",
            "Вокзал LS" to "/pos 1765.2 -1894.1 13.6",
            "Лесопилка" to "/pos -524.8 -187.4 78.4",
            "Спавн" to "/pos 1154.2 -1770.5 16.6",
            "Больница" to "/pos 2032.4 -1415.2 17.1"
        )

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dpPx(220)
            )
        }

        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(4), dpPx(6), dpPx(4), dpPx(4))
        }

        points.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dpPx(8)
                }
            }

            pair.forEachIndexed { index, (name, posCmd) ->
                val btn = Button(this).apply {
                    text = name
                    isAllCaps = false
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    textSize = 12.5f * scale
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    setPadding(dpPx(10), dpPx(12), dpPx(10), dpPx(12))
                    background = pillDrawable(
                        Color.parseColor("#131C3A"),
                        Color.parseColor("#3B82F6")
                    )
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1f
                    ).apply {
                        if (pair.size == 2 && index == 0) rightMargin = dpPx(8)
                    }
                    setOnClickListener {
                        commitCommand(posCmd, pressEnter = true)
                    }
                }
                row.addView(btn)
            }

            if (pair.size == 1) {
                row.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
                })
            }

            grid.addView(row)
        }

        scroll.addView(grid)
        return scroll
    }


    private fun buildClassicKeyboard(scale: Float, alpha: Int): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(4), dpPx(6), dpPx(4), dpPx(4))
            background = GradientDrawable().apply {
                setColor(withAlphaColor(activeTheme.keyboardBg, alpha))
                cornerRadius = dpPx(12).toFloat()
            }
        }

        val utilityRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        utilityRow.addView(
            keyButton("Буфер", activeTheme.keyAccentBg, scale) {
                classicMode = if (classicMode == ClassicMode.CLIPBOARD) ClassicMode.RU else ClassicMode.CLIPBOARD
                renderUi()
            },
            marginLp(end = 6)
        )
        utilityRow.addView(TextView(this).apply {
            text = when (classicMode) {
                ClassicMode.RU -> "RU · 1–0"
                ClassicMode.EN -> "EN · 1–0"
                ClassicMode.SYMBOLS -> "?123"
                ClassicMode.EXTRA_SYMBOLS -> "=\\<"
                ClassicMode.CLIPBOARD -> "Буфер обмена (${clipboardHistory.size})"
            }
            setTextColor(activeTheme.subText)
            textSize = 11f * scale
        })
        container.addView(utilityRow, marginLp(bottom = 6))

        if (classicMode == ClassicMode.CLIPBOARD) {
            container.addView(buildClipboardView(scale))
            return container
        }

        val rows: List<List<String>> = when (classicMode) {
            ClassicMode.RU -> listOf(
                listOf("й", "ц", "у", "к", "е", "н", "г", "ш", "щ", "з", "х"),
                listOf("ф", "ы", "в", "а", "п", "р", "о", "л", "д", "ж", "э"),
                listOf("⇧", "я", "ч", "с", "м", "и", "т", "ь", "б", "ю", "⌫")
            )
            ClassicMode.EN -> listOf(
                listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p"),
                listOf("a", "s", "d", "f", "g", "h", "j", "k", "l"),
                listOf("⇧", "z", "x", "c", "v", "b", "n", "m", "⌫")
            )
            ClassicMode.SYMBOLS -> listOf(
                listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
                listOf("@", "#", "£", "_", "&", "-", "+", "(", ")", "/"),
                listOf("=\\<", "*", "\"", "'", ":", ";", "!", "?", "⌫")
            )
            ClassicMode.EXTRA_SYMBOLS -> listOf(
                listOf("~", "`", "|", "•", "√", "π", "÷", "×", "§", "∆"),
                listOf("€", "¥", "$", "¢", "^", "°", "=", "{", "}", "\\"),
                listOf("?123", "%", "©", "®", "™", "✓", "[", "]", "⌫")
            )
            ClassicMode.CLIPBOARD -> emptyList()
        }

        val numSupRow = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
        rows.forEachIndexed { idx, rowKeys ->
            val rowLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            rowKeys.forEachIndexed { kIdx, key ->
                val sup = if (idx == 0 && (classicMode == ClassicMode.RU || classicMode == ClassicMode.EN) && kIdx < numSupRow.size) {
                    numSupRow[kIdx]
                } else null
                val isSpecial = key in setOf("⇧", "⌫", "=\\<", "?123")
                rowLayout.addView(
                    keyButton(
                        text = key,
                        bgColor = if (isSpecial) activeTheme.keyAccentBg else activeTheme.keyBg,
                        scale = scale,
                        miniTopRight = sup
                    ) { onClassicKey(key) },
                    weightLp(end = 3)
                )
            }
            container.addView(rowLayout, marginLp(bottom = 4))
        }

        val symToggleLabel = if (classicMode == ClassicMode.SYMBOLS || classicMode == ClassicMode.EXTRA_SYMBOLS) "ABC" else "?123"
        val spaceLabel = if (classicMode == ClassicMode.EN) "English" else "Русский"
        val bottomRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bottomRow.addView(
            keyButton(symToggleLabel, activeTheme.keyAccentBg, scale) {
                classicMode = if (classicMode == ClassicMode.SYMBOLS || classicMode == ClassicMode.EXTRA_SYMBOLS) {
                    ClassicMode.RU
                } else {
                    ClassicMode.SYMBOLS
                }
                renderUi()
            },
            marginLp(end = 4)
        )
        bottomRow.addView(
            keyButton("🌐", activeTheme.keyBg, scale) {
                classicMode = if (classicMode == ClassicMode.EN) ClassicMode.RU else ClassicMode.EN
                renderUi()
            },
            marginLp(end = 4)
        )
        bottomRow.addView(
            keyButton(spaceLabel, activeTheme.keyBg, scale) {
                currentInputConnection?.commitText(" ", 1)
            },
            weightLp(end = 4)
        )
        bottomRow.addView(
            keyButton(".", activeTheme.keyBg, scale) {
                currentInputConnection?.commitText(".", 1)
            },
            marginLp(end = 4)
        )
        bottomRow.addView(
            keyButton("↵", activeTheme.keyAccentBg, scale) { sendEnterKey() }
        )

        container.addView(bottomRow)
        return container
    }

    private fun buildClipboardView(scale: Float): View = ScrollView(this).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpPx(190))
        addView(LinearLayout(this@AdminKeyboardService).apply {
            orientation = LinearLayout.VERTICAL
            if (clipboardHistory.isEmpty()) {
                addView(TextView(this@AdminKeyboardService).apply {
                    text = "Буфер обмена пуст"
                    setTextColor(activeTheme.subText)
                    textSize = 12f * scale
                    setPadding(dpPx(8), dpPx(12), dpPx(8), dpPx(12))
                })
            } else {
                clipboardHistory.forEach { item ->
                    addView(actionBtn(item, activeTheme.keyBg, scale) {
                        currentInputConnection?.commitText(item, 1)
                        classicMode = ClassicMode.RU
                        renderUi()
                    }, marginLp(bottom = 6))
                }
            }
        })
    }

    private fun buildReturnToKeyboardButton(scale: Float): View = Button(this).apply {
        text = "← Назад к клавиатуре"
        isAllCaps = false
        textSize = 12f * scale
        setTextColor(activeTheme.keyText)
        background = pillDrawable(activeTheme.keyAccentBg, activeTheme.panelBorder)
        layoutParams = marginLp(top = 6)
        setOnClickListener {
            activeTab = null
            showAdminPanelOverlay = false
            renderUi()
        }
    }
}
