package com.qingzhang.ledger.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.qingzhang.ledger.QingZhangApp

/**
 * Real Android BroadcastReceiver capturing bank debit/credit/salary SMS alerts
 * (e.g., 95555 招行, 95588 工行, 95533 建行, 95599 农行, 95566 中行, 95559 交行, 95511 平安, etc.).
 */
class BankSmsReceiver : BroadcastReceiver() {

    private val bankKeywordRegex = Regex(
        "招商银行|工商银行|建设银行|农业银行|中国银行|交通银行|平安银行|广发银行|中信银行|浦发银行|兴业银行|民生银行|邮储银行|银行|尾号\\d{4}"
    )

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (messages.isEmpty()) return

        val fullBody = messages.joinToString("") { it.messageBody.orEmpty() }.trim()
        if (fullBody.length < 8 || !bankKeywordRegex.containsMatchIn(fullBody)) return

        try {
            QingZhangApp.getRepository(context.applicationContext).ingestAutoCapturedText(
                rawText = fullBody,
                packageName = "android.sms.bank",
                appLabel = "银行短信",
                sourceTag = "auto_sms",
                strictMode = true,
                showSystemNotification = true
            )
        } catch (_: Exception) {
        }
    }
}
