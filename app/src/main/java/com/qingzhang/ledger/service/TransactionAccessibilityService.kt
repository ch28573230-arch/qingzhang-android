package com.qingzhang.ledger.service

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.qingzhang.ledger.QingZhangApp
import com.qingzhang.ledger.engine.SmartTransactionParser

/**
 * Upgraded real Android AccessibilityService:
 * - Captures TYPE_NOTIFICATION_STATE_CHANGED (toast/notification bar text) as backup to NotificationListener.
 * - Uses debounced + delayed re-scan (180ms + 700ms) instead of hard-dropping frames during Alipay/WeChat async render.
 * - Traverses up to depth 40 across rootInActiveWindow AND interactive windows, reading both text and contentDescription.
 * - Recognizes Alipay/WeChat transfer-out, transfer-in, QR receipts, bill detail screens, and opt-in balance screens.
 */
class TransactionAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingScanRunnable: Runnable? = null
    private var lastCapturedFingerprint = ""
    private var lastCapturedAtMs = 0L

    private val screenTriggerRegex = Regex(
        "支付成功|支付完成|付款成功|交易成功|转账成功|转入成功|转出成功|提现成功|充值成功|" +
            "已付款|实付款|已收钱|已收款|已存入余额|已存入零钱|退款成功|成功收款|收款成功|收款到账|支付宝到账|" +
            "买家已确认收货|微信支付凭证|已支付|扣款成功|向你付款|向你转账|给你转账|账单详情"
    )
    private val signedWalletRegex = Regex("(?<![0-9])[+-]\\s*[¥￥]?\\s*[0-9][0-9,]*\\.[0-9]{2}")
    private val walletContextRegex = Regex("转账|收款|付款|余额宝|零钱|红包|交易|支付宝|微信")
    private val balanceTriggerRegex = Regex("我的零钱|零钱通|余额宝|可用余额|活期余额|账户余额|当前余额|总资产|零钱")

    override fun onServiceConnected() {
        super.onServiceConnected()
        try {
            QingZhangApp.getRepository(applicationContext).setAccessibilityConnected(true)
        } catch (_: Exception) {
        }
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        try {
            QingZhangApp.getRepository(applicationContext).setAccessibilityConnected(false)
        } catch (_: Exception) {
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        pendingScanRunnable?.let { mainHandler.removeCallbacks(it) }
        try {
            QingZhangApp.getRepository(applicationContext).setAccessibilityConnected(false)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return
        if (SmartTransactionParser.isIgnoredPackage(pkg)) return

        // Backup channel: capture notification bar / toast text directly if NotificationListener is delayed
        if (event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            val notifText = event.text?.mapNotNull { it?.toString()?.trim() }?.filter { it.isNotEmpty() }?.joinToString(" ").orEmpty()
            if (notifText.length >= 4) {
                val appLabel = resolveAppLabel(pkg)
                try {
                    QingZhangApp.getRepository(applicationContext).ingestAutoCapturedText(
                        rawText = notifText.take(450),
                        packageName = pkg,
                        appLabel = appLabel,
                        sourceTag = "auto_a11y",
                        strictMode = true,
                        showSystemNotification = true
                    )
                } catch (_: Exception) {
                }
            }
            return
        }

        // Schedule debounced scan so rapid UI updates settle and we never drop the post-render frame!
        pendingScanRunnable?.let { mainHandler.removeCallbacks(it) }
        val scanTask = Runnable { scanCurrentWindows(pkg) }
        pendingScanRunnable = scanTask
        mainHandler.postDelayed(scanTask, 200L)

        // When a brand-new window opens (e.g., Alipay Transfer Success activity), also do a second check at 750ms
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            mainHandler.postDelayed({ scanCurrentWindows(pkg) }, 750L)
        }
    }

    private fun scanCurrentWindows(fallbackPkg: String) {
        val repo = QingZhangApp.getRepository(applicationContext)
        val roots = mutableListOf<AccessibilityNodeInfo>()
        try {
            rootInActiveWindow?.let { roots.add(it) }
            windows?.forEach { w ->
                w.root?.let { r ->
                    if (roots.none { it == r }) roots.add(r)
                }
            }
        } catch (_: Exception) {
        }
        if (roots.isEmpty()) return

        val pkg = roots.firstOrNull()?.packageName?.toString()?.takeIf { it.isNotBlank() } ?: fallbackPkg
        if (SmartTransactionParser.isIgnoredPackage(pkg)) return

        val collected = StringBuilder()
        val seen = LinkedHashSet<String>()
        try {
            for (r in roots) {
                collectVisibleText(r, seen, collected, depth = 0)
                if (collected.length >= 2200) break
            }
        } catch (_: Exception) {
            return
        }

        val snapshot = collected.toString().trim()
        if (snapshot.length < 4) return

        val appLabel = resolveAppLabel(pkg)

        // Mode 1: Opt-in Balance Sync Window
        if (repo.isWaitingForBalanceSync(pkg) && balanceTriggerRegex.containsMatchIn(snapshot)) {
            try {
                if (repo.ingestBalanceScreenText(snapshot, pkg, appLabel)) return
            } catch (_: Exception) {
            }
        }

        // Mode 2: Payment / Transfer / Income / Bill Detail Screen Capture
        val isTriggerScreen = screenTriggerRegex.containsMatchIn(snapshot) ||
            ((pkg == "com.eg.android.AlipayGphone" || pkg == "com.tencent.mm") &&
                signedWalletRegex.containsMatchIn(snapshot) &&
                walletContextRegex.containsMatchIn(snapshot))
        if (!isTriggerScreen) return

        val now = System.currentTimeMillis()
        val fingerprint = "$pkg:${snapshot.take(120)}"
        if (fingerprint == lastCapturedFingerprint && (now - lastCapturedAtMs) < 15_000L) return
        lastCapturedFingerprint = fingerprint
        lastCapturedAtMs = now

        try {
            repo.ingestAutoCapturedText(
                rawText = snapshot.take(650),
                packageName = pkg,
                appLabel = appLabel,
                sourceTag = "auto_a11y",
                strictMode = true,
                showSystemNotification = true
            )
        } catch (_: Exception) {
        }
    }

    private fun collectVisibleText(
        node: AccessibilityNodeInfo?,
        seen: MutableSet<String>,
        out: StringBuilder,
        depth: Int
    ) {
        if (node == null || depth > 40 || out.length >= 2200) return
        val t = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        if (t.isNotEmpty() && seen.add(t)) {
            if (out.isNotEmpty()) out.append(' ')
            out.append(t)
        }
        if (desc.isNotEmpty() && desc != t && seen.add(desc)) {
            if (out.isNotEmpty()) out.append(' ')
            out.append(desc)
        }
        val childCount = node.childCount
        for (i in 0 until childCount) {
            if (out.length >= 2200) break
            collectVisibleText(node.getChild(i), seen, out, depth + 1)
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

    override fun onInterrupt() = Unit
}
