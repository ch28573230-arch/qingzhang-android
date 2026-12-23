package com.qingzhang.ledger.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.qingzhang.ledger.QingZhangApp
import com.qingzhang.ledger.engine.SmartTransactionParser

/**
 * Real Android AccessibilityService that detects payment-success & refund-success screens
 * even in apps that do not post push notifications (e.g. 淘宝闪购、抖音商城、闲鱼、盒马、山姆、微信支付页).
 */
class TransactionAccessibilityService : AccessibilityService() {

    private var lastScanTime = 0L
    private var lastCapturedFingerprint = ""

    private val screenTriggerRegex = Regex("支付成功|付款成功|交易成功|已付款|实付款|已收款|退款成功|收款成功|买家已确认收货")

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return
        if (SmartTransactionParser.isIgnoredPackage(pkg)) return

        val now = System.currentTimeMillis()
        if (now - lastScanTime < 900L) return
        lastScanTime = now

        val root = rootInActiveWindow ?: return
        val collected = StringBuilder()
        try {
            collectVisibleText(root, collected, depth = 0)
        } catch (_: Exception) {
            return
        }

        val snapshot = collected.toString().trim()
        if (snapshot.length < 6 || !screenTriggerRegex.containsMatchIn(snapshot)) return

        val fingerprint = "$pkg:${snapshot.take(80)}"
        if (fingerprint == lastCapturedFingerprint) return
        lastCapturedFingerprint = fingerprint

        val appLabel = try {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        } catch (_: Exception) {
            null
        }

        try {
            QingZhangApp.getRepository(applicationContext).ingestAutoCapturedText(
                rawText = snapshot.take(360),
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
        if (node == null || depth > 12 || out.length > 420) return
        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let {
            if (out.isNotEmpty()) out.append(' ')
            out.append(it)
        }
        val childCount = node.childCount
        for (i in 0 until childCount) {
            if (out.length > 420) break
            collectVisibleText(node.getChild(i), out, depth + 1)
        }
    }

    override fun onInterrupt() = Unit
}
