package com.qingzhang.ledger.service

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.qingzhang.ledger.QingZhangApp
import com.qingzhang.ledger.engine.SmartTransactionParser

/**
 * Precision Android AccessibilityService (v1.4.0):
 * 1) Prioritizes rootInActiveWindow, event.source root, and top-layer windows (sorted by layer descending) so
 *    WeChat foreground dialogs/wallet pages are never truncated by background LauncherUI ViewPager tabs.
 * 2) Collects visible tokens first (up to 260) + hidden fallback tokens (up to 80) and prevents debounce starvation.
 * 3) Supports WeChat transfer OUT ("待XXX确认收款" / "待XXX收款" / "支付成功" / "红包已发出"),
 *    WeChat transfer IN ("已收钱" / "你已收款" / "已收款" + "已存入零钱" / "查看零钱"),
 *    WeChat wallet balance sync on 服务 ("钱包 ¥XXX"), 钱包 ("零钱 ¥XXX"), and 我的零钱 pages.
 * 4) Blocks Alipay home-feed preview cards ("消息盒子" / "X分钟前") and WeChat chat-list bubbles,
 *    while logging throttled diagnostics into SQLite raw_signals so every WeChat/balance scan is observable.
 */
class TransactionAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingScanRunnable: Runnable? = null
    private var lastScheduledAtMs = 0L
    private var lastLatchedKey = ""
    private var lastLatchedAtMs = 0L
    private var lastDiagKey = ""
    private var lastDiagAtMs = 0L

    // Real-time completion screen triggers ONLY (no historical bill/order list triggers)
    private val completionTriggerRegex = Regex(
        "支付成功|支付完成|付款成功|转账成功|转账完成|转入成功|转出成功|充值成功|提现成功|" +
            "下单成功|购买成功|买家已付款|您已成功付款|拼单成功|待对方收款|待(?!你|确认).{1,20}(?:确认)?收款|已发起转账|红包已发出|" +
            "已存入零钱|已存入你的零钱|已存入余额|已存入余额宝|你已收款|已收钱|已收款|成功收款|收款成功|收款到账|支付宝到账|" +
            "退款成功|极速退款|差价退回|买家已确认收货|钱款已打入|已打入您的支付宝|扣款成功"
    )

    // Historical list / Alipay home-feed / pre-payment / unaccepted-incoming screens that must NEVER trigger auto-bookkeeping
    // NOTE: Do NOT put bare "确认收款" here — WeChat transfer OUT literally displays "待张三确认收款"!
    private val blockedScreenRegex = Regex(
        "全部订单|我的订单|订单列表|交易记录|收支明细|账单列表|月账单|全部账单|本月支出|全部交易|账单分类|" +
            "消息盒子|支付宝青春特权|赚豆乐园|最近使用|\\d+分钟前|\\d+小时前|" +
            "待你收款|待你确认收款|待确认收款|点击确认收款|立即退还|退还给对方|重发转账消息|对方已收款|对方已收钱|" +
            "输入支付密码|请输入密码|指纹支付|面容支付|确认支付|立即付款|去支付"
    )

    private val balanceScreenRegex = Regex(
        "我的零钱|零钱明细|零钱通|零钱|钱包|余额宝|总资产|可用余额|活期余额|账户余额|当前余额|卡内余额|账面余额|储蓄卡余额|余额"
    )

    private val wechatChatInputRegex = Regex("切换到按住说话|按住\\s*说话|更多功能按钮")
    private val wechatCompletionContextRegex = Regex(
        "已存入零钱|已存入你的零钱|查看零钱|待对方收款|待(?!你|确认).{1,20}(?:确认)?收款|已发起转账|红包已发出|" +
            "支付成功|支付完成|付款成功|转账成功|转账完成|收款时间|转账时间|完成"
    )
    private val wechatMoneyHintRegex = Regex("转账|零钱|钱包|收款|收钱|付款|支付|红包|[¥￥]\\s*\\d")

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

        // Capture event.source root tokens immediately on window transitions so transient WeChat dialogs are never missed
        val sourceSnapshot: List<String> = if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || pkg == "com.tencent.mm") {
            extractSourceRootTokens(event.source)
        } else {
            emptyList()
        }

        val now = System.currentTimeMillis()
        // Anti-starvation scheduling: never push back an already pending scan indefinitely during busy animations
        if (pendingScanRunnable == null || (now - lastScheduledAtMs) > 380L) {
            pendingScanRunnable?.let { mainHandler.removeCallbacks(it) }
            val scanTask = Runnable {
                pendingScanRunnable = null
                scanForegroundApp(pkg, sourceSnapshot)
            }
            pendingScanRunnable = scanTask
            lastScheduledAtMs = now
            mainHandler.postDelayed(scanTask, 180L)
        }

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            mainHandler.postDelayed({ scanForegroundApp(pkg, emptyList()) }, 750L)
        }
    }

    private fun extractSourceRootTokens(source: AccessibilityNodeInfo?): List<String> {
        if (source == null) return emptyList()
        return try {
            var root: AccessibilityNodeInfo = source
            var guard = 0
            while (guard < 30) {
                val p = root.parent ?: break
                root = p
                guard++
            }
            val visible = mutableListOf<String>()
            val hidden = mutableListOf<String>()
            val seen = LinkedHashSet<String>()
            collectTokens(root, seen, visible, hidden, depth = 0, maxVisible = 140, maxHidden = 40)
            if (visible.isNotEmpty()) visible + hidden else hidden
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun scanForegroundApp(targetPkg: String, extraSourceTokens: List<String>) {
        val repo = QingZhangApp.getRepository(applicationContext)
        val candidateRoots = mutableListOf<AccessibilityNodeInfo>()
        try {
            // 1. Always scan rootInActiveWindow FIRST (the topmost focused foreground Activity/Dialog!)
            rootInActiveWindow?.let { active ->
                val aPkg = active.packageName?.toString().orEmpty()
                if (!SmartTransactionParser.isIgnoredPackage(aPkg) && (aPkg == targetPkg || aPkg.isNotBlank())) {
                    candidateRoots.add(active)
                }
            }
            // 2. Then scan windows belonging to targetPkg sorted by layer DESCENDING (topmost overlay first!)
            val matchingWindows = windows
                ?.filter { w -> w.root?.packageName?.toString() == targetPkg }
                ?.sortedByDescending { it.layer }
                .orEmpty()
            for (w in matchingWindows) {
                val r = w.root ?: continue
                if (candidateRoots.none { it == r }) {
                    candidateRoots.add(r)
                }
            }
        } catch (_: Exception) {
        }

        val visibleTokens = mutableListOf<String>()
        val hiddenTokens = mutableListOf<String>()
        val seen = LinkedHashSet<String>()
        try {
            for (root in candidateRoots) {
                collectTokens(root, seen, visibleTokens, hiddenTokens, depth = 0, maxVisible = 260, maxHidden = 80)
                if (visibleTokens.size >= 260) break
            }
            for (tok in extraSourceTokens) {
                if (visibleTokens.size >= 300) break
                if (tok.isNotBlank() && seen.add(tok)) {
                    visibleTokens.add(tok)
                }
            }
        } catch (_: Exception) {
        }

        val tokens = if (visibleTokens.isNotEmpty()) visibleTokens + hiddenTokens else hiddenTokens
        if (tokens.isEmpty()) return

        val pkg = candidateRoots.firstOrNull()?.packageName?.toString()?.takeIf { it.isNotBlank() && !SmartTransactionParser.isIgnoredPackage(it) }
            ?: targetPkg
        if (SmartTransactionParser.isIgnoredPackage(pkg)) return

        val fullText = SmartTransactionParser.normalizeCurrencyText(tokens.joinToString(" "))
        val appLabel = resolveAppLabel(pkg)

        // Mode 1: Opt-in Balance Sync Window (120s after user taps "同步余额")
        if (repo.isWaitingForBalanceSync(pkg)) {
            if (balanceScreenRegex.containsMatchIn(fullText)) {
                try {
                    if (repo.ingestBalanceScreenText(fullText, pkg, appLabel)) return
                    logDiagThrottled(repo, appLabel ?: pkg, fullText, "余额扫描中(未匹配数字)")
                } catch (_: Exception) {
                }
            } else if (fullText.length >= 6) {
                logDiagThrottled(repo, appLabel ?: pkg, fullText, "等待进入零钱/余额页")
            }
        }

        // Mode 2: Block historical lists, Alipay home-feed preview cards, unaccepted incoming transfers, and password screens
        if (blockedScreenRegex.containsMatchIn(fullText)) {
            if (pkg == "com.tencent.mm" && wechatMoneyHintRegex.containsMatchIn(fullText) && !wechatChatInputRegex.containsMatchIn(fullText)) {
                logDiagThrottled(repo, "微信", fullText, "微信待确认/历史页已过滤")
            }
            return
        }

        // Find exact completion trigger token index so we slice ONLY around the payment result (excluding bottom ads!)
        val triggerIdx = tokens.indexOfFirst { completionTriggerRegex.containsMatchIn(it) }
        val focusedText = if (triggerIdx != -1) {
            val start = maxOf(0, triggerIdx - 8)
            val end = minOf(tokens.size, triggerIdx + 16)
            SmartTransactionParser.normalizeCurrencyText(tokens.subList(start, end).joinToString(" "))
        } else if (completionTriggerRegex.containsMatchIn(fullText)) {
            fullText.take(450)
        } else {
            if (pkg == "com.tencent.mm" && wechatMoneyHintRegex.containsMatchIn(fullText) && !wechatChatInputRegex.containsMatchIn(fullText)) {
                logDiagThrottled(repo, "微信", fullText, "微信页面未命中完成词")
            }
            return
        }

        // Secondary guard: ignore WeChat chat conversation bubbles (has voice/more input bar or lacks transfer/payment completion context)
        if (pkg == "com.tencent.mm") {
            if (wechatChatInputRegex.containsMatchIn(fullText)) return
            if (!wechatCompletionContextRegex.containsMatchIn(fullText)) {
                logDiagThrottled(repo, "微信", fullText, "微信非完成页已忽略")
                return
            }
        }

        // Quick session latch to avoid calling repository repeatedly on the exact same screen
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

    private fun logDiagThrottled(
        repo: com.qingzhang.ledger.data.LedgerRepository,
        appLabel: String,
        fullText: String,
        status: String
    ) {
        val now = System.currentTimeMillis()
        val key = "$appLabel:$status:${fullText.take(45)}"
        if (key == lastDiagKey && (now - lastDiagAtMs) < 4_000L) return
        lastDiagKey = key
        lastDiagAtMs = now
        try {
            repo.recordDiagnosticSignal("无障碍", appLabel, fullText.take(90), status)
        } catch (_: Exception) {
        }
    }

    private fun collectTokens(
        node: AccessibilityNodeInfo?,
        seen: MutableSet<String>,
        visibleOut: MutableList<String>,
        hiddenOut: MutableList<String>,
        depth: Int,
        maxVisible: Int,
        maxHidden: Int
    ) {
        if (node == null || depth > 42 || (visibleOut.size >= maxVisible && hiddenOut.size >= maxHidden)) return
        val visible = try {
            node.isVisibleToUser
        } catch (_: Exception) {
            true
        }
        val targetList = if (visible) visibleOut else hiddenOut
        val cap = if (visible) maxVisible else maxHidden

        if (targetList.size < cap) {
            val t = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            if (t.isNotEmpty() && t.length <= 120 && seen.add(t)) {
                targetList.add(t)
            }
            if (desc.isNotEmpty() && desc != t && desc.length <= 120 && targetList.size < cap && seen.add(desc)) {
                targetList.add(desc)
            }
        }
        val childCount = node.childCount
        for (i in 0 until childCount) {
            if (visibleOut.size >= maxVisible && hiddenOut.size >= maxHidden) break
            collectTokens(node.getChild(i), seen, visibleOut, hiddenOut, depth + 1, maxVisible, maxHidden)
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
