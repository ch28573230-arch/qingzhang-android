package com.qingzhang.ledger.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.qingzhang.ledger.QingZhangApp
import com.qingzhang.ledger.engine.SmartTransactionParser

/**
 * Real Android NotificationListenerService capturing notifications across all 13 built-in platforms
 * and any newly auto-discovered app, including InboxStyle multi-line WeChat/Alipay notifications.
 */
class TransactionNotificationListenerService : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn?.notification ?: return
        val pkg = sbn.packageName ?: return
        if (SmartTransactionParser.isIgnoredPackage(pkg)) return
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

        val candidates = if (lines.isNotEmpty()) {
            lines.map { "$title $it".trim() }
        } else {
            val body = if (bigText.length > text.length) bigText else text
            listOf(listOf(title, body, subText).filter { it.isNotBlank() }.joinToString(" "))
        }

        val appLabel = resolveAppLabel(pkg)
        val repo = QingZhangApp.getRepository(applicationContext)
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
