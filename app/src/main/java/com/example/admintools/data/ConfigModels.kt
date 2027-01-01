package com.example.admintools.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class PunishmentType(val label: String, val defaultCmd: String, val needsDuration: Boolean) {
    KICK("Кик", "/kick", false),
    BAN("Бан", "/ban", true),
    WARN("Варн", "/warn", false),
    JAIL("Джаил", "/jail", true),
    MUTE("Мут", "/mute", true),
    UNBAN("Унбан", "/unban", false),
    UNWARN("Унварн", "/unwarn", false),
    UNJAIL("Унджаил", "/unjail", false),
    UNMUTE("Унмут", "/unmute", false),
    RMUTE("Рмут", "/rmute", true),
    UNRMUTE("Унрмут", "/unrmute", false)
}

enum class EditorSection(val title: String) {
    PUNISHMENTS("Редактор наказаний"),
    QUICK_REPLY("Редактор быстрый ответ"),
    EVENTS("Редактор события"),
    NAVIGATOR("Редактор навигатора"),
    TRIGGERS("Редактор триггер-слова"),
    FAMWAR("Редактор FamWar")
}

data class AdminPresetCard(
    val id: String,
    val section: EditorSection,
    val title: String,
    val command: String,
    val duration: String = "",
    val reason: String = "",
    val minLevel: Int = 1,
    val punishmentType: PunishmentType? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("section", section.name)
        put("title", title)
        put("command", command)
        put("duration", duration)
        put("reason", reason)
        put("minLevel", minLevel)
        put("punishmentType", punishmentType?.name ?: "")
    }

    companion object {
        fun fromJson(obj: JSONObject): AdminPresetCard {
            val section = runCatching {
                EditorSection.valueOf(obj.optString("section", EditorSection.PUNISHMENTS.name))
            }.getOrDefault(EditorSection.PUNISHMENTS)

            val pTypeRaw = obj.optString("punishmentType", "")
            val pType = if (pTypeRaw.isBlank()) null else runCatching {
                PunishmentType.valueOf(pTypeRaw)
            }.getOrNull()

            return AdminPresetCard(
                id = obj.optString("id", UUID.randomUUID().toString()),
                section = section,
                title = obj.optString("title", ""),
                command = obj.optString("command", ""),
                duration = obj.optString("duration", ""),
                reason = obj.optString("reason", ""),
                minLevel = obj.optInt("minLevel", 1).coerceIn(1, 4),
                punishmentType = pType
            )
        }
    }
}

data class AdminConfig(
    val adminLevel: Int = 1,
    val keyboardAlpha: Int = 100,
    val keyboardScale: Int = 100,
    val t9Enabled: Boolean = true,
    val autoReportToggle: Boolean = false,
    val autoFormToggle: Boolean = false,
    val playerHelpToggle: Boolean = false,
    val adminChatPunishments: List<String> = listOf(
        "/ban [id] [дни] [причина]",
        "/mute [id] [минуты] [причина]",
        "/jail [id] [минуты] [причина]",
        "/warn [id] [причина]"
    ),
    val cards: List<AdminPresetCard> = defaultCards()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("adminLevel", adminLevel)
        put("keyboardAlpha", keyboardAlpha)
        put("keyboardScale", keyboardScale)
        put("t9Enabled", t9Enabled)
        put("autoReportToggle", autoReportToggle)
        put("autoFormToggle", autoFormToggle)
        put("playerHelpToggle", playerHelpToggle)
        put("adminChatPunishments", JSONArray(adminChatPunishments))
        put("cards", JSONArray().apply { cards.forEach { put(it.toJson()) } })
    }

    companion object {
        fun fromJson(raw: String): AdminConfig {
            val obj = JSONObject(raw)
            val chatList = mutableListOf<String>()
            obj.optJSONArray("adminChatPunishments")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i, "")
                    if (s.isNotBlank()) chatList.add(s)
                }
            }

            val cardList = mutableListOf<AdminPresetCard>()
            obj.optJSONArray("cards")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { cardList.add(AdminPresetCard.fromJson(it)) }
                }
            }

            return AdminConfig(
                adminLevel = obj.optInt("adminLevel", 1).coerceIn(1, 4),
                keyboardAlpha = obj.optInt("keyboardAlpha", 100).coerceIn(30, 100),
                keyboardScale = obj.optInt("keyboardScale", 100).coerceIn(50, 200),
                t9Enabled = obj.optBoolean("t9Enabled", true),
                autoReportToggle = obj.optBoolean("autoReportToggle", false),
                autoFormToggle = obj.optBoolean("autoFormToggle", false),
                playerHelpToggle = obj.optBoolean("playerHelpToggle", false),
                adminChatPunishments = if (chatList.isEmpty()) AdminConfig().adminChatPunishments else chatList,
                cards = if (cardList.isEmpty()) defaultCards() else cardList
            )
        }

        fun defaultCards(): List<AdminPresetCard> = listOf(
            AdminPresetCard(
                id = "p-ban-52",
                section = EditorSection.PUNISHMENTS,
                title = "BAN 3 5.2 ОП",
                command = "/ban",
                duration = "3",
                reason = "5.2 ОП",
                minLevel = 2,
                punishmentType = PunishmentType.BAN
            ),
            AdminPresetCard(
                id = "qr-service",
                section = EditorSection.QUICK_REPLY,
                title = "Не предоставляем услугу",
                command = "/pm",
                reason = "Не предоставляем данную услугу.",
                minLevel = 1
            ),
            AdminPresetCard(
                id = "qr-tow",
                section = EditorSection.QUICK_REPLY,
                title = "Эвакуатор",
                command = "/pm",
                reason = "Ожидайте, вызову эвакуатор.",
                minLevel = 1
            ),
            AdminPresetCard(
                id = "qr-rp",
                section = EditorSection.QUICK_REPLY,
                title = "РП процесс",
                command = "/pm",
                reason = "РП процесс, не вмешиваемся.",
                minLevel = 1
            ),
            AdminPresetCard(
                id = "fw-1",
                section = EditorSection.FAMWAR,
                title = "FW Нарушение",
                command = "/jail",
                duration = "60",
                reason = "FW",
                minLevel = 1,
                punishmentType = PunishmentType.JAIL
            )
        )
    }
}
