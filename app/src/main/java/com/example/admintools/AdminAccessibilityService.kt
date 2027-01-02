package com.example.admintools

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import com.example.admintools.data.ReportBus

class AdminAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        ReportBus.serviceConnected = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Сюда позже можно подключить парсинг репортов/чата в ReportBus
    }

    override fun onInterrupt() {
        ReportBus.serviceConnected = false
    }

    override fun onDestroy() {
        ReportBus.serviceConnected = false
        super.onDestroy()
    }
}
