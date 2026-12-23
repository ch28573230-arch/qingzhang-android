package com.qingzhang.ledger.service

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.qingzhang.ledger.QingZhangApp
import com.qingzhang.ledger.engine.SmartTransactionParser

/**
 * Precision Android AccessibilityService (v1.3.0):
 * 1) Strict foreground-app window filtering (never hijacked by Samsung SystemUI / Edge Panel).
 * 2) Explicitly blocks order-list / bill-history / pre-payment screens so scrolling old records NEVER re-triggers.
 * 3) Structured token collection + trigger-neighborhood slicing ([idx-6..idx+12]) so bottom "猜你喜欢 ¥199" ads are excluded.
 * 4) Full WeChat transfer out ("待对方收款"), WeChat transfer in ("已收款+已存入零钱"), WeChat red packet, Alipay transfer/income,
 *    and 90s opt-in balance sync (handling split "¥"+"2684.50", "余额(元)", and masked "****" guidance).
 */
class TransactionAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingScanRunnable: Runnable? = null
    private var lastLatchedKey = ""
    private var lastLatchedAtMs = 0L

    // Real-time completion screen triggers ONLY (removed historical "账单详情" to eliminate repeat captures!)
    private val completionTriggerRegex = Regex(
        "支付成功|支付完成|付款成功|转账成功|转账完成|转入成功|转出成功|充值成功|提现成功|" +
            "下单成功|购买成功|买家已付款|您已成功付款|拼单成功|待对方收款|待.{1,10}确认收款|已发起转账|" +
            "已存入零钱|已存入你的零钱|已存入余额|已存入余额宝|你已收款|成功收款|收款成功|收款到账|支付宝到账|" +
            "退款成功|极速退款|差价退回|买家已确认收货|钱款已打入|已打入您的支付宝|扣款成功"
    )

    // Historical list / pre-payment screens that must NEVER trigger auto-bookkeeping
    private val blockedScreenRegex = Regex(
        "全部订单|我的订单|订单列表|交易记录|收支明细|账单列表|月账单|全部账单|本月支出|全部交易|账单分类|" +
            "待你收款|确认收款|对方已收款|对方已收钱|输入支付密码|请输入密码|确认支付|立即付款|去支付"
    )

    private val balanceScreenRegex = Regex(
        "我的零钱|零钱通|零钱|余额宝|总资产|可用余额|活期余额|账户余额|当前余额|卡内余额|账面余额|储蓄卡余额|余额"
    )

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

        // Backup channel: capture toast / notification banner text directly
        if (event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            val notifText = event.text?.mapNotNull { it?.toString()?.trim() }?.filter { it.isNotEmpty() }?.joinToString(" ").orEmpty()
            if (notifText.length >= 4) {
                try {
                    QingZhangApp.getRepository(applicationContext).ingestAutoCapturedText(
                        rawText = notifText.take(450),
                        packageName = pkg,
                        appLabel = resolveAppLabel(pkg),
                        sourceTag = "auto_a11y",
                        strictMode = true,
                        showSystemNotification = true,
                        externalDedupKey = "a11y_notif:$pkg:${notifText.hashCode()}"
                    )
                } catch (_: Exception) {
                }
            }
            return
        }

        pendingScanRunnable?.let { mainHandler.removeCallbacks(it) }
        val scanTask = Runnable { scanForegroundApp(pkg) }
        pendingScanRunnable = scanTask
        mainHandler.postDelayed(scanTask, 220L)

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            mainHandler.postDelayed({ scanForegroundApp(pkg) }, 750L)
        }
    }

    private fun scanForegroundApp(targetPkg: String) {
        val repo = QingZhangApp.getRepository(applicationContext)
        val candidateRoots = mutableListOf<AccessibilityNodeInfo>()
        try {
            // Prefer windows actually belonging to targetPkg (avoids Samsung SystemUI / Edge Panel hijacking pkg!)
            windows?.forEach { w ->
                val r = w.root ?: return@forEach
                val rPkg = r.packageName?.toString().orEmpty()
                if (rPkg == targetPkg) candidateRoots.add(r)
            }
            rootInActiveWindow?.let { active ->
                val aPkg = active.packageName?.toString().orEmpty()
                if (!SmartTransactionParser.isIgnoredPackage(aPkg) && candidateRoots.none { it == active }) {
                    candidateRoots.add(active)
                }
            }
        } catch (_: Exception) {
        }
        if (candidateRoots.isEmpty()) return

        val pkg = candidateRoots.firstOrNull()?.packageName?.toString()?.takeIf { it.isNotBlank() && !SmartTransactionParser.isIgnoredPackage(it) }
            ?: targetPkg
        if (SmartTransactionParser.isIgnoredPackage(pkg)) return

        val tokens = mutableListOf<String>()
        val seen = LinkedHashSet<String>()
        try {
            for (root in candidateRoots) {
                collectTokens(root, seen, tokens, depth = 0)
                if (tokens.size >= 140) break
            }
        } catch (_: Exception) {
            return
        }
        if (tokens.isEmpty()) return

        val fullText = SmartTransactionParser.normalizeCurrencyText(tokens.joinToString(" "))
        val appLabel = resolveAppLabel(pkg)

        // Mode 1: Opt-in Balance Sync Window (90s after user taps "跳转同步余额")
        if (repo.isWaitingForBalanceSync(pkg) && balanceScreenRegex.containsMatchIn(fullText)) {
            try {
                if (repo.ingestBalanceScreenText(fullText, pkg, appLabel)) return
            } catch (_: Exception) {
            }
        }

        // Mode 2: Block historical lists, chat-list overviews, and pre-payment screens
        if (blockedScreenRegex.containsMatchIn(fullText)) return

        // Find exact completion trigger token index so we slice ONLY around the payment result (excluding bottom ads!)
        val triggerIdx = tokens.indexOfFirst { completionTriggerRegex.containsMatchIn(it) }
        val focusedText = if (triggerIdx != -1) {
            val start = maxOf(0, triggerIdx - 6)
            val end = minOf(tokens.size, triggerIdx + 14)
            SmartTransactionParser.normalizeCurrencyText(tokens.subList(start, end).joinToString(" "))
        } else if (completionTriggerRegex.containsMatchIn(fullText)) {
            fullText.take(450)
        } else {
            return
        }

        // Secondary guard: WeChat "已收款" without "已存入零钱" or "收款时间" can appear on chat bubble previews -> require completion context!
        if (pkg == "com.tencent.mm") {
            val isWeChatChatBubbleOnly = !Regex("已存入零钱|已存入你的零钱|待对方收款|支付成功|支付完成|付款成功|收款时间|转账时间|完成").containsMatchIn(fullText)
            if (isWeChatChatBubbleOnly) return
        }

        // Quick session latch to avoid calling repository 5 times on the exact same screen
        val now = System.currentTimeMillis()
        val latchKey = "$pkg:${focusedText.take(80)}"
        if (latchKey == lastLatchedKey && (now - lastLatchedAtMs) < 90_000L) return
        lastLatchedKey = latchKey
        lastLatchedAtMs = now

        try {
            repo.ingestAutoCapturedText(
                rawText = focusedText,
                packageName = pkg,
                appLabel = appLabel,
                sourceTag = "auto_a11y",
                strictMode = true,
                showSystemNotification = true
            )
        } catch (_: Exception) {
        }
    }

    private fun collectTokens(
        node: AccessibilityNodeInfo?,
        seen: MutableSet<String>,
        out: MutableList<String>,
        depth: Int
    ) {
        if (node == null || depth > 40 || out.size >= 140) return
        val t = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        if (t.isNotEmpty() && t.length <= 120 && seen.add(t)) {
            out.add(t)
        }
        if (desc.isNotEmpty() && desc != t && desc.length <= 120 && seen.add(desc)) {
            out.add(desc)
        }
        val childCount = node.childCount
        for (i in 0 until childCount) {
            if (out.size >= 140) break
            collectTokens(node.getChild(i), seen, out, depth + 1)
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
