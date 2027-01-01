package com.example.admintools.data

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ConfigRepository(private val context: Context) {

    private val configFile: File
        get() = File(context.filesDir, "admin_config.json")

    private val logFile: File
        get() = File(context.filesDir, "error_logs.txt")

    fun loadConfig(): AdminConfig {
        return try {
            if (!configFile.exists()) {
                val initial = AdminConfig()
                saveConfig(initial)
                initial
            } else {
                AdminConfig.fromJson(configFile.readText(Charsets.UTF_8))
            }
        } catch (e: Exception) {
            appendLog("loadConfig error: ${e.message}")
            AdminConfig()
        }
    }

    fun saveConfig(config: AdminConfig) {
        try {
            configFile.writeText(config.toJson().toString(2), Charsets.UTF_8)
        } catch (e: Exception) {
            appendLog("saveConfig error: ${e.message}")
        }
    }

    fun exportConfigJson(): String = loadConfig().toJson().toString(2)

    fun importConfigJson(jsonText: String): Result<AdminConfig> {
        return try {
            val parsed = AdminConfig.fromJson(jsonText)
            saveConfig(parsed)
            Result.success(parsed)
        } catch (e: Exception) {
            appendLog("importConfig error: ${e.message}")
            Result.failure(e)
        }
    }

    fun appendLog(message: String) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        runCatching {
            logFile.appendText("[$stamp] $message\n", Charsets.UTF_8)
        }
    }

    fun readLogs(): String {
        return if (logFile.exists()) logFile.readText(Charsets.UTF_8) else "Логов ошибок пока нет."
    }

    fun clearLogs() {
        runCatching { if (logFile.exists()) logFile.writeText("", Charsets.UTF_8) }
    }
}
