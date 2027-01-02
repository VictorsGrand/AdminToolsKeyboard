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
        val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(6))
        }

        val repCount = ReportBus.reports.size
        row.addView(TextView(this).apply {
            text = "РЕП. $repCount"
            setTextColor(activeTheme.keyText)
            textSize = 11f * scale
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = pillDrawable(activeTheme.keyAccentBg, activeTheme.panelBorder)
        }, marginParams(end = 6))

        AdminTab.entries.forEach { tab ->
            val selected = (tab == AdminTab.ADMIN && showAdminPanelOverlay) || (activeTab == tab)
            row.addView(Button(this).apply {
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
            }, marginParams(end = 6))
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
            layoutParams = marginParams(bottom = 6)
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
        }, marginParams(end = 6))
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
        setPadding(dp(8), dp(8), dp(8), dp(8))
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
            setPadding(dp(8), dp(8), dp(8), dp(8))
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
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(250))
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val reports = ReportBus.reports
        if (reports.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "Очередь репортов пуста"
                setTextColor(activeTheme.subText)
                t
