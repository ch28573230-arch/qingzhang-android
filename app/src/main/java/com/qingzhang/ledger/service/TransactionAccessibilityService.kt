package com.qingzhang.ledger.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.qingzhang.ledger.QingZhangApp
import com.qingzhang.ledger.engine.SmartTransactionParser

/**
 * Real Android AccessibilityService that:
 * 1) Reads BOTH node.text AND node.contentDescription (critical for WeChat Pay, Alipay, Taobao, Douyin).
 * 2) Captures payment-success and refund-success screens across all monitored & auto-discovered apps.
 * 3) During an explicit user-triggered 60s balance sync window, reads displayed balance text locally on-device.
 */
class TransactionAccessibilityService : AccessibilityService() {

    private var lastScanTime = 0L
    private var lastCapturedFingerprint = ""

    private val screenTriggerRegex = Regex(
        "支付成功|付款成功|交易成功|已付款|实付款|已收款|退款成功|收款成功|买家已确认收货|微信支付凭证|已支付|扣款成功"
    )
    private val balanceTriggerRegex = Regex(
        "我的零钱|零钱通|余额宝|可用余额|活期余额|账户余额|当前余额|总资产|零钱"
    )

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return
        if (SmartTransactionParser.isIgnoredPackage(pkg)) return

        val now = System.currentTimeMillis()
        if (now - lastScanTime < 750L) return
        lastScanTime = now

        val root = rootInActiveWindow ?: return
        val collected = StringBuilder()
        try {
            collectVisibleText(root, collected, depth = 0)
        } catch (_: Exception) {
            return
        }

        val snapshot = collected.toString().trim()
        if (snapshot.length < 4) return

        val appLabel = try {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        } catch (_: Exception) {
            null
        }

        val repo = QingZhangApp.getRepository(applicationContext)

        // Mode 1: Opt-in Balance Sync Window (user explicitly tapped "跳转同步余额")
        if (repo.isWaitingForBalanceSync(pkg) && balanceTriggerRegex.containsMatchIn(snapshot)) {
            try {
                if (repo.ingestBalanceScreenText(snapshot, pkg, appLabel)) {
                    return
                }
            } catch (_: Exception) {
            }
        }

        // Mode 2: Automatic Payment / Refund Screen Capture
        if (!screenTriggerRegex.containsMatchIn(snapshot)) return

        val fingerprint = "$pkg:${snapshot.take(90)}"
        if (fingerprint == lastCapturedFingerprint) return
        lastCapturedFingerprint = fingerprint

        try {
            repo.ingestAutoCapturedText(
                rawText = snapshot.take(400),
                packageName = pkg,
                appLabel = appLabel,
                sourceTag = "auto_a11y",
                strictMode = true,
                showSystemNotification = true
            )
        } catch (_: Exception) {
        }
    }

    private fun collectVisibleText(node: AccessibilityNodeInfo?, out: StringBuilder, depth: Int) {
        if (node == null || depth > 14 || out.length > 520) return
        val t = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        if (t.isNotEmpty()) {
            if (out.isNotEmpty()) out.append(' ')
            out.append(t)
        }
        if (desc.isNotEmpty() && desc != t) {
            if (out.isNotEmpty()) out.append(' ')
            out.append(desc)
        }
        val childCount = node.childCount
        for (i in 0 until childCount) {
            if (out.length > 520) break
            collectVisibleText(node.getChild(i), out, depth + 1)
        }
    }

    override fun onInterrupt() = Unit
}
