package com.qingzhang.ledger.service

import android.app.Notification
import android.content.ComponentName
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.qingzhang.ledger.QingZhangApp
import com.qingzhang.ledger.engine.SmartTransactionParser

/**
 * Upgraded real Android NotificationListenerService:
 * - Tracks live bound status via onListenerConnected / onListenerDisconnected + auto requestRebind().
 * - Reads EXTRA_TITLE, EXTRA_TEXT, EXTRA_BIG_TEXT, EXTRA_SUB_TEXT, EXTRA_TEXT_LINES, AND notification.tickerText.
 */
class TransactionNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        try {
            QingZhangApp.getRepository(applicationContext).setNotificationConnected(true)
        } catch (_: Exception) {
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        try {
            QingZhangApp.getRepository(applicationContext).setNotificationConnected(false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                requestRebind(ComponentName(this, TransactionNotificationListenerService::class.java))
            }
        } catch (_: Exception) {
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn?.notification ?: return
        val pkg = sbn.packageName ?: return
        if (SmartTransactionParser.isIgnoredPackage(pkg)) return
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return

        val repo = QingZhangApp.getRepository(applicationContext)
        repo.setNotificationConnected(true)

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val ticker = notification.tickerText?.toString().orEmpty()
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

        val candidates = if (lines.isNotEmpty()) {
            lines.map { "$title $it".trim() }
        } else {
            val primaryBody = listOf(bigText, text, ticker).maxByOrNull { it.length }.orEmpty()
            val combined = listOf(title, primaryBody, subText)
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" ")
            listOf(combined)
        }

        // Skip empty group-summary placeholders like "2条新消息"
        val isSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        if (isSummary && lines.isEmpty() && candidates.all { Regex("^.{0,12}\\d+条新?消息$").matches(it.trim()) }) {
            return
        }

        val appLabel = resolveAppLabel(pkg)
        for (combined in candidates) {
            if (combined.length < 4) continue
            try {
                repo.ingestAutoCapturedText(
                    rawText = combined,
                    packageName = pkg,
                    appLabel = appLabel,
                    sourceTag = "auto_notif",
                    strictMode = true,
                    showSystemNotification = true
                )
            } catch (_: Exception) {
            }
        }
    }

    private fun resolveAppLabel(pkg: String): String? {
        return try {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        } catch (_: Exception) {
            null
        }
    }
}
