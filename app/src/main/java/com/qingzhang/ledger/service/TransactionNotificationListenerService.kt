package com.qingzhang.ledger.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.qingzhang.ledger.QingZhangApp
import com.qingzhang.ledger.engine.SmartTransactionParser

/**
 * Real Android NotificationListenerService capturing notifications across
 * 美团、京东、拼多多、淘宝、淘宝闪购、抖音、抖音商城、闲鱼、盒马、Sam's Club、微信、支付宝、银行
 * AND any newly auto-discovered app that emits a qualifying expense/income notification.
 */
class TransactionNotificationListenerService : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val notification = sbn?.notification ?: return
        val pkg = sbn.packageName ?: return
        if (SmartTransactionParser.isIgnoredPackage(pkg)) return
        // Skip ongoing persistent media/navigation notifications
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()

        val body = if (bigText.length > text.length) bigText else text
        val combined = listOf(title, body, subText).filter { it.isNotBlank() }.joinToString(" ")
        if (combined.length < 4) return

        val appLabel = resolveAppLabel(pkg)
        try {
            QingZhangApp.getRepository(applicationContext).ingestAutoCapturedText(
                rawText = combined,
                packageName = pkg,
                appLabel = appLabel,
                sourceTag = "auto_notif",
                strictMode = true,
                showSystemNotification = true
            )
        } catch (_: Exception) {
            // Never crash background listener service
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
