package com.qingzhang.ledger.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.qingzhang.ledger.MainActivity
import com.qingzhang.ledger.engine.BalanceScanResult
import com.qingzhang.ledger.engine.SmartTransactionParser
import com.qingzhang.ledger.model.AccountEntity
import com.qingzhang.ledger.model.AppCatalog
import com.qingzhang.ledger.model.CaptureLogEntity
import com.qingzhang.ledger.model.CustomRuleEntity
import com.qingzhang.ledger.model.DiscoveredAppEntity
import com.qingzhang.ledger.model.TransactionEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.charset.Charset
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

data class RawSignalEvent(
    val id: String,
    val time: String,
    val source: String, // "通知" | "无障碍" | "短信"
    val appLabel: String,
    val preview: String,
    val status: String // "已自动入账" | "已同步余额" | "已去重跳过" | "已合并防重" | "已过滤/非收支"
)

data class PendingBalanceSync(
    val accountId: String,
    val accountName: String,
    val targetPackages: List<String>,
    val expiresAtMs: Long
)

data class LedgerUiState(
    val accounts: List<AccountEntity> = emptyList(),
    val transactions: List<TransactionEntity> = emptyList(),
    val captureLogs: List<CaptureLogEntity> = emptyList(),
    val customRules: List<CustomRuleEntity> = emptyList(),
    val discoveredApps: List<DiscoveredAppEntity> = emptyList(),
    val monthlyBudget: Double = 4500.0,
    val privacyMode: Boolean = false,
    val autoDiscoverEnabled: Boolean = true,
    val enabledApps: Map<String, Boolean> = AppCatalog.BUILTIN_PLATFORMS.associate { it.id to true },
    val lastAutoBanner: AutoBannerInfo? = null,
    val pendingBalanceSync: PendingBalanceSync? = null,
    val recentRawEvents: List<RawSignalEvent> = emptyList(),
    val notificationServiceBound: Boolean = false,
    val accessibilityServiceBound: Boolean = false
) {
    val totalBalance: Double get() = round2(accounts.sumOf { it.balance })
    val totalAssets: Double get() = round2(accounts.filter { it.balance >= 0 }.sumOf { it.balance })
    val totalLiabilities: Double get() = round2(accounts.filter { it.balance < 0 }.sumOf { abs(it.balance) })
}

data class AutoBannerInfo(
    val txId: String,
    val appName: String,
    val appBgHex: Long,
    val appFgHex: Long,
    val type: String,
    val amount: Double,
    val categoryName: String,
    val accountName: String,
    val merchant: String,
    val reason: String,
    val timestamp: Long = System.currentTimeMillis()
)

private fun round2(v: Double): Double = (v * 100.0).roundToInt() / 100.0

class LedgerRepository(private val appContext: Context) {

    companion object {
        private const val PREFS_NAME = "qingzhang_prefs"
        private const val KEY_INITIALIZED = "initialized_v1"
        private const val KEY_BUDGET = "monthly_budget"
        private const val KEY_PRIVACY = "privacy_mode"
        private const val KEY_AUTO_DISCOVER = "auto_discover_enabled"
        private const val KEY_ENABLED_PREFIX = "app_enabled_"
        const val CHANNEL_ID = "qingzhang_auto_capture"

        // 4-Layer Deduplication Windows
        private const val EXACT_SIGNAL_DEDUP_MS = 30 * 60_000L // 30 min exact notification/text dedup
        private const val CROSS_APP_MERGE_MS = 120_000L        // 2 min cross-app (e.g. Meituan + WeChat) merge
        private const val A11Y_REPEAT_GUARD_MS = 3 * 60_000L   // 3 min guard against lingering/revisiting completion screen
        private const val BALANCE_SYNC_WINDOW_MS = 120_000L    // 120s window for bank/wallet app login + balance page
    }

    private val db = LedgerDatabaseHelper(appContext)
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()
    private var pendingSync: PendingBalanceSync? = null
    private var lastMaskedHintAtMs = 0L
    @Volatile private var notifBound = false
    @Volatile private var a11yBound = false

    private val _uiState = MutableStateFlow(LedgerUiState())
    val uiState: StateFlow<LedgerUiState> = _uiState.asStateFlow()

    init {
        ensureNotificationChannel()
        synchronized(lock) {
            if (!prefs.getBoolean(KEY_INITIALIZED, false)) {
                seedInitialData()
                prefs.edit().putBoolean(KEY_INITIALIZED, true).apply()
            }
            refreshStateLocked()
        }
    }

    fun setNotificationConnected(connected: Boolean) = synchronized(lock) {
        if (notifBound != connected) {
            notifBound = connected
            refreshStateLocked()
        }
    }

    fun setAccessibilityConnected(connected: Boolean) = synchronized(lock) {
        if (a11yBound != connected) {
            a11yBound = connected
            refreshStateLocked()
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Ledger 自动记账与余额提醒",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "当 Ledger 自动识别到收支或同步账户余额时发出提醒"
            }
            mgr?.createNotificationChannel(ch)
        }
    }

    private fun todayStr(): String = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date())
    private fun nowTimeStr(): String = SimpleDateFormat("HH:mm", Locale.CHINA).format(Date())

    private fun seedInitialData() {
        val today = todayStr()
        val accounts = listOf(
            AccountEntity("acc_wechat", "wechat", "微信零钱", "点击同步余额 · 零钱与零钱通", 2684.50, false, "", true),
            AccountEntity("acc_alipay", "alipay", "支付宝 / 余额宝", "点击同步余额 · 实名账户", 8420.80, false, "", true),
            AccountEntity("acc_cmb", "cmb", "招商银行储蓄卡", "尾号 8821 · 短信/App同步余额", 26530.00, false, "8821", true),
            AccountEntity("acc_icbc", "icbc", "工商银行储蓄卡", "尾号 3409 · 短信/App同步余额", 14200.00, false, "3409", true),
            AccountEntity("acc_cash", "cash", "随身现金", "手动记账账户", 360.00, false, "", false)
        )
        accounts.forEach { db.upsertAccount(it) }

        val seedRules = listOf(
            CustomRuleEntity("rule_1", "霸王茶姬", "expense", "food"),
            CustomRuleEntity("rule_2", "美团买药", "expense", "health"),
            CustomRuleEntity("rule_3", "瑞士卷", "expense", "food")
        )
        seedRules.forEach { db.upsertRule(it) }

        fun seedTx(
            id: String, type: String, amount: Double, cat: String, appId: String,
            accId: String, time: String, merchant: String, note: String
        ) {
            val p = AppCatalog.getBuiltinPlatform(appId) ?: AppCatalog.MANUAL_PLATFORM
            db.upsertTransaction(
                TransactionEntity(
                    id = id, type = type, amount = amount, categoryId = cat,
                    appId = p.id, appName = p.name, appBgHex = p.bgHex, appFgHex = p.fgHex,
                    accountId = accId, date = today, time = time,
                    merchant = merchant, note = note, source = "auto_notif"
                )
            )
        }

        seedTx("tx_seed_1", "expense", 34.50, "food", "meituan", "acc_wechat", "12:20", "轻食沙拉（美团外卖）", "示例记录 · 可随时清空")
        seedTx("tx_seed_2", "expense", 64.20, "food", "hema", "acc_alipay", "11:05", "盒马鲜生配送", "鲜奶与水果")
        seedTx("tx_seed_3", "expense", 18.90, "food", "taobao_flash", "acc_alipay", "09:40", "瑞幸咖啡（淘宝闪购）", "生椰拿铁小时达")
        seedTx("tx_seed_4", "expense", 268.00, "daily", "samsclub", "acc_cmb", "09:10", "Sam's Club 山姆采购", "烤鸡、牛奶与抽纸")
        seedTx("tx_seed_5", "income", 460.00, "side", "xianyu", "acc_alipay", "08:50", "闲鱼出售机械键盘", "买家确认收货到账")
        seedTx("tx_seed_6", "expense", 159.00, "shopping", "douyin_mall", "acc_wechat", "08:30", "抖音商城服饰下单", "冬季加绒运动裤")
    }

    private fun loadEnabledAppsMap(): Map<String, Boolean> {
        val map = mutableMapOf<String, Boolean>()
        for (p in AppCatalog.BUILTIN_PLATFORMS) {
            map[p.id] = prefs.getBoolean(KEY_ENABLED_PREFIX + p.id, true)
        }
        return map
    }

    private fun refreshStateLocked(banner: AutoBannerInfo? = _uiState.value.lastAutoBanner) {
        val activePending = pendingSync?.takeIf { System.currentTimeMillis() <= it.expiresAtMs }
        if (activePending == null) pendingSync = null
        _uiState.value = LedgerUiState(
            accounts = db.getAllAccounts(),
            transactions = db.getAllTransactions(),
            captureLogs = db.getAllLogs(),
            customRules = db.getAllCustomRules(),
            discoveredApps = db.getAllDiscoveredApps(),
            monthlyBudget = prefs.getFloat(KEY_BUDGET, 4500f).toDouble(),
            privacyMode = prefs.getBoolean(KEY_PRIVACY, false),
            autoDiscoverEnabled = prefs.getBoolean(KEY_AUTO_DISCOVER, true),
            enabledApps = loadEnabledAppsMap(),
            lastAutoBanner = banner,
            pendingBalanceSync = activePending,
            recentRawEvents = db.getRecentRawSignals(),
            notificationServiceBound = notifBound,
            accessibilityServiceBound = a11yBound
        )
    }

    private fun pushRawSignalLocked(source: String, appLabel: String, preview: String, status: String) {
        db.insertRawSignal(
            RawSignalEvent(
                id = "raw_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(4)}",
                time = nowTimeStr(),
                source = source,
                appLabel = appLabel.ifBlank { "系统" },
                preview = preview.take(90),
                status = status
            )
        )
    }

    fun recordDiagnosticSignal(source: String, appLabel: String, preview: String, status: String) = synchronized(lock) {
        pushRawSignalLocked(source, appLabel, preview, status)
        refreshStateLocked()
    }

    fun armBalanceSync(accountId: String, targetPackages: List<String>) = synchronized(lock) {
        val acc = db.getAllAccounts().find { it.id == accountId } ?: return
        pendingSync = PendingBalanceSync(
            accountId = acc.id,
            accountName = acc.name,
            targetPackages = targetPackages,
            expiresAtMs = System.currentTimeMillis() + BALANCE_SYNC_WINDOW_MS
        )
        lastMaskedHintAtMs = 0L
        refreshStateLocked()
    }

    fun cancelBalanceSync() = synchronized(lock) {
        pendingSync = null
        refreshStateLocked()
    }

    fun isWaitingForBalanceSync(packageName: String): Boolean = synchronized(lock) {
        val p = pendingSync ?: return false
        if (System.currentTimeMillis() > p.expiresAtMs) {
            pendingSync = null
            return false
        }
        // Match target packages, OR if targetPackages is empty (regional/custom bank), allow any non-ignored app
        p.targetPackages.isEmpty() || packageName in p.targetPackages
    }

    fun ingestBalanceScreenText(rawText: String, packageName: String, appLabel: String?): Boolean = synchronized(lock) {
        val p = pendingSync ?: return false
        if (System.currentTimeMillis() > p.expiresAtMs) {
            pendingSync = null
            refreshStateLocked()
            return false
        }
        if (p.targetPackages.isNotEmpty() && packageName !in p.targetPackages) return false

        when (val result = SmartTransactionParser.extractBalanceResult(rawText)) {
            is BalanceScanResult.Found -> {
                val acc = db.getAllAccounts().find { it.id == p.accountId } ?: return false
                val signedBal = if (acc.isCredit && result.amount > 0) -result.amount else result.amount
                val updated = acc.copy(
                    balance = round2(signedBal),
                    subLabel = "已同步(${result.label}) · ${todayStr().substring(5)} ${nowTimeStr()}",
                    autoLinked = true
                )
                db.upsertAccount(updated)
                pendingSync = null
                pushRawSignalLocked(
                    "无障碍",
                    appLabel ?: updated.name,
                    "同步${result.label} ¥${String.format(Locale.CHINA, "%.2f", updated.balance)}",
                    "已同步余额"
                )
                refreshStateLocked()
                postSimpleNotification(
                    title = "Ledger 已同步「${updated.name}」余额",
                    body = "当前账户余额 ¥${String.format(Locale.CHINA, "%.2f", updated.balance)} · 总余额 ¥${String.format(Locale.CHINA, "%.2f", _uiState.value.totalBalance)}"
                )
                true
            }
            is BalanceScanResult.Masked -> {
                val now = System.currentTimeMillis()
                if (now - lastMaskedHintAtMs > 15_000L) {
                    lastMaskedHintAtMs = now
                    pushRawSignalLocked("无障碍", appLabel ?: p.accountName, "检测到余额处于 **** 隐藏状态", "请点小眼睛显示")
                    refreshStateLocked()
                    postSimpleNotification(
                        title = "Ledger 提示：余额处于隐藏状态 (****)",
                        body = "请在「${p.accountName}」页面点击小眼睛图标显示真实余额，Ledger 将自动完成同步"
                    )
                }
                false
            }
            is BalanceScanResult.NotFound -> false
        }
    }

    fun dismissBanner() {
        _uiState.value = _uiState.value.copy(lastAutoBanner = null)
    }

    fun togglePrivacy() = synchronized(lock) {
        val next = !prefs.getBoolean(KEY_PRIVACY, false)
        prefs.edit().putBoolean(KEY_PRIVACY, next).apply()
        refreshStateLocked()
    }

    fun updateBudget(budget: Double) = synchronized(lock) {
        prefs.edit().putFloat(KEY_BUDGET, budget.toFloat().coerceAtLeast(100f)).apply()
        refreshStateLocked()
    }

    fun setAutoDiscoverEnabled(enabled: Boolean) = synchronized(lock) {
        prefs.edit().putBoolean(KEY_AUTO_DISCOVER, enabled).apply()
        refreshStateLocked()
    }

    fun setPlatformEnabled(appId: String, enabled: Boolean) = synchronized(lock) {
        prefs.edit().putBoolean(KEY_ENABLED_PREFIX + appId, enabled).apply()
        refreshStateLocked()
    }

    fun setDiscoveredAppEnabled(appId: String, enabled: Boolean) = synchronized(lock) {
        val found = db.getAllDiscoveredApps().find { it.id == appId } ?: return
        db.upsertDiscoveredApp(found.copy(enabled = enabled))
        refreshStateLocked()
    }

    fun addCustomRule(keyword: String, type: String, categoryId: String) = synchronized(lock) {
        if (keyword.isBlank()) return
        db.upsertRule(CustomRuleEntity("rule_${System.currentTimeMillis()}", keyword.trim(), type, categoryId))
        refreshStateLocked()
    }

    fun deleteCustomRule(id: String) = synchronized(lock) {
        db.deleteRule(id)
        refreshStateLocked()
    }

    fun addAccount(channel: String, name: String, balance: Double, cardLast4: String, isCredit: Boolean) = synchronized(lock) {
        val finalBal = if (isCredit && balance > 0) -balance else balance
        val ch = AppCatalog.getChannel(channel)
        val sub = when {
            ch.group == "bank" -> "尾号 ${cardLast4.ifBlank { "0000" }} · 短信/App同步余额"
            ch.group == "cash" -> "手动记账账户"
            else -> "点击同步余额 · 通知自动联动"
        }
        db.upsertAccount(
            AccountEntity(
                id = "acc_${System.currentTimeMillis()}",
                channel = channel,
                name = name.ifBlank { ch.name },
                subLabel = sub,
                balance = round2(finalBal),
                isCredit = isCredit,
                cardLast4 = cardLast4.trim(),
                autoLinked = ch.group != "cash"
            )
        )
        refreshStateLocked()
    }

    fun calibrateAccountBalance(accountId: String, newBalance: Double) = synchronized(lock) {
        val acc = db.getAllAccounts().find { it.id == accountId } ?: return
        db.upsertAccount(acc.copy(balance = round2(newBalance)))
        refreshStateLocked()
    }

    fun deleteAccount(accountId: String): Boolean = synchronized(lock) {
        val all = db.getAllAccounts()
        if (all.size <= 1) return false
        db.deleteAccount(accountId)
        refreshStateLocked()
        return true
    }

    private fun applyBalanceDeltaLocked(
        type: String,
        amount: Double,
        accountId: String,
        toAccountId: String?,
        sign: Double
    ) {
        val accounts = db.getAllAccounts().associateBy { it.id }
        val delta = amount * sign
        when (type) {
            "expense" -> accounts[accountId]?.let { db.upsertAccount(it.copy(balance = round2(it.balance - delta))) }
            "income" -> accounts[accountId]?.let { db.upsertAccount(it.copy(balance = round2(it.balance + delta))) }
            "transfer" -> {
                accounts[accountId]?.let { db.upsertAccount(it.copy(balance = round2(it.balance - delta))) }
                if (toAccountId != null) {
                    accounts[toAccountId]?.let { db.upsertAccount(it.copy(balance = round2(it.balance + delta))) }
                }
            }
        }
    }

    fun addManualTransaction(
        type: String,
        amount: Double,
        categoryId: String,
        appId: String,
        accountId: String,
        toAccountId: String?,
        date: String,
        merchant: String,
        note: String,
        source: String = "manual"
    ): TransactionEntity = synchronized(lock) {
        val builtIn = AppCatalog.getBuiltinPlatform(appId)
        val discovered = db.getAllDiscoveredApps().find { it.id == appId }
        val appName = builtIn?.name ?: discovered?.appName ?: AppCatalog.MANUAL_PLATFORM.name
        val appBg = builtIn?.bgHex ?: discovered?.bgHex ?: AppCatalog.MANUAL_PLATFORM.bgHex
        val appFg = builtIn?.fgHex ?: 0xFFFFFFFF

        val tx = TransactionEntity(
            id = "tx_${UUID.randomUUID().toString().take(12)}",
            type = type,
            amount = round2(amount),
            categoryId = if (type == "transfer") "transfer" else categoryId,
            appId = appId,
            appName = appName,
            appBgHex = appBg,
            appFgHex = appFg,
            accountId = accountId,
            toAccountId = if (type == "transfer") toAccountId else null,
            date = date.ifBlank { todayStr() },
            time = nowTimeStr(),
            merchant = merchant.ifBlank { AppCatalog.getCategory(type, categoryId).name },
            note = note,
            source = source,
            createdAt = System.currentTimeMillis()
        )
        db.upsertTransaction(tx)
        applyBalanceDeltaLocked(tx.type, tx.amount, tx.accountId, tx.toAccountId, 1.0)
        refreshStateLocked()
        tx
    }

    fun updateTransaction(updated: TransactionEntity) = synchronized(lock) {
        val old = db.getAllTransactions().find { it.id == updated.id } ?: return
        applyBalanceDeltaLocked(old.type, old.amount, old.accountId, old.toAccountId, -1.0)
        val clean = updated.copy(amount = round2(updated.amount))
        db.upsertTransaction(clean)
        applyBalanceDeltaLocked(clean.type, clean.amount, clean.accountId, clean.toAccountId, 1.0)
        refreshStateLocked()
    }

    fun deleteTransaction(txId: String) = synchronized(lock) {
        val old = db.getAllTransactions().find { it.id == txId } ?: return
        applyBalanceDeltaLocked(old.type, old.amount, old.accountId, old.toAccountId, -1.0)
        db.deleteTransaction(txId)
        refreshStateLocked()
    }

    /**
     * 4-Layer Persistent Anti-Duplicate Ingestion Engine:
     * Layer 1: Permanent order-ID lock (`order:<id>`) in SQLite.
     * Layer 2: 30-min exact notification/text fingerprint lock (`exact:<key>`).
     * Layer 3: 3-min Accessibility screen-repeat guard (`a11y:<appId>:<type>:<amount>`).
     * Layer 4: 2-min cross-app smart merge (merges Meituan + WeChat or Taobao + Alipay into 1 record!).
     */
    fun ingestAutoCapturedText(
        rawText: String,
        packageName: String? = null,
        appLabel: String? = null,
        sourceTag: String = "auto_notif",
        strictMode: Boolean = true,
        showSystemNotification: Boolean = true,
        externalDedupKey: String? = null,
        skipDedupForManualTest: Boolean = false
    ): AutoBannerInfo? = synchronized(lock) {
        val sourceLabel = when (sourceTag) {
            "auto_a11y" -> "无障碍"
            "auto_sms" -> "短信"
            else -> "通知"
        }

        // Layer 2a: Fast external notification key check (e.g. Android SBN update re-posts)
        if (!skipDedupForManualTest && !externalDedupKey.isNullOrBlank()) {
            if (db.hasDedupFingerprint(externalDedupKey, EXACT_SIGNAL_DEDUP_MS)) {
                return null
            }
        }

        val accounts = db.getAllAccounts()
        val rules = db.getAllCustomRules()
        val enabledMap = loadEnabledAppsMap()
        val autoDiscover = prefs.getBoolean(KEY_AUTO_DISCOVER, true)

        val parsed = SmartTransactionParser.parse(
            rawText = rawText,
            packageName = packageName,
            appLabel = appLabel,
            accounts = accounts,
            customRules = rules,
            enabledApps = enabledMap,
            autoDiscoverEnabled = autoDiscover,
            strictMode = strictMode
        )

        if (parsed == null) {
            pushRawSignalLocked(sourceLabel, appLabel ?: packageName.orEmpty(), rawText, "已过滤/非收支")
            refreshStateLocked()
            return null
        }

        if (parsed.isAutoDiscovered) {
            val existingDisc = db.getAllDiscoveredApps().find { it.id == parsed.appId }
            if (existingDisc != null && !existingDisc.enabled) {
                pushRawSignalLocked(sourceLabel, parsed.appName, rawText, "该App开关已关闭")
                refreshStateLocked()
                return null
            }
            if (existingDisc == null) {
                db.upsertDiscoveredApp(
                    DiscoveredAppEntity(
                        id = parsed.appId,
                        packageName = packageName ?: "auto.discovered",
                        appName = parsed.appName,
                        shortLabel = parsed.appShort,
                        bgHex = parsed.appBgHex,
                        enabled = true
                    )
                )
            }
        }

        // Layer 1: Permanent Order/Trade ID lock (never record the same order ID twice EVER!)
        val orderKey = parsed.orderId?.let { "order:$it" }
        val exactTextKey = "text:${parsed.appId}:${parsed.type}:${String.format(Locale.US, "%.2f", parsed.amount)}:${parsed.rawText.replace(Regex("\\d{1,2}:\\d{2}"), "").hashCode()}"
        val a11yLatchKey = "a11y:${parsed.appId}:${parsed.type}:${String.format(Locale.US, "%.2f", parsed.amount)}:${parsed.merchant}"

        if (!skipDedupForManualTest) {
            if (orderKey != null && db.hasDedupFingerprint(orderKey, maxAgeMs = null)) {
                pushRawSignalLocked(sourceLabel, parsed.appName, rawText, "同订单号已去重")
                refreshStateLocked()
                return null
            }
            if (db.hasDedupFingerprint(exactTextKey, EXACT_SIGNAL_DEDUP_MS)) {
                pushRawSignalLocked(sourceLabel, parsed.appName, rawText, "重复推送已去重")
                refreshStateLocked()
                return null
            }
            if (sourceTag == "auto_a11y" && db.hasDedupFingerprint(a11yLatchKey, A11Y_REPEAT_GUARD_MS)) {
                pushRawSignalLocked(sourceLabel, parsed.appName, rawText, "同页面已防重跳过")
                refreshStateLocked()
                return null
            }

            // Layer 4: 2-Minute Cross-App Smart Merge (e.g. Meituan + WeChat, or Bank SMS + Alipay)
            val now = System.currentTimeMillis()
            val recentSame = db.getAllTransactions().firstOrNull { tx ->
                tx.type == parsed.type &&
                    abs(tx.amount - parsed.amount) < 0.005 &&
                    abs(now - tx.createdAt) <= CROSS_APP_MERGE_MS &&
                    tx.source.startsWith("auto")
            }

            if (recentSame != null) {
                val prevIsGeneric = AppCatalog.getBuiltinPlatform(recentSame.appId)?.isGenericWallet == true
                val newIsGeneric = parsed.isGenericWallet
                if (prevIsGeneric && !newIsGeneric) {
                    val upgraded = recentSame.copy(
                        appId = parsed.appId,
                        appName = parsed.appName,
                        appBgHex = parsed.appBgHex,
                        appFgHex = parsed.appFgHex,
                        categoryId = parsed.categoryId,
                        merchant = parsed.merchant,
                        note = "${recentSame.note} | 合并自${parsed.appName}"
                    )
                    db.upsertTransaction(upgraded)
                    orderKey?.let { db.insertDedupFingerprint(it, upgraded.id) }
                    externalDedupKey?.let { db.insertDedupFingerprint(it, upgraded.id) }
                    db.insertDedupFingerprint(exactTextKey, upgraded.id)
                    pushRawSignalLocked(sourceLabel, parsed.appName, rawText, "已合并防重")
                    refreshStateLocked()
                    return null
                }
                if (!prevIsGeneric && newIsGeneric && recentSame.accountId != parsed.accountId) {
                    applyBalanceDeltaLocked(recentSame.type, recentSame.amount, recentSame.accountId, null, -1.0)
                    val enriched = recentSame.copy(accountId = parsed.accountId)
                    db.upsertTransaction(enriched)
                    if (parsed.reportedBalance != null) {
                        db.getAllAccounts().find { it.id == parsed.accountId }?.let {
                            db.upsertAccount(it.copy(balance = round2(parsed.reportedBalance)))
                        }
                    } else {
                        applyBalanceDeltaLocked(enriched.type, enriched.amount, enriched.accountId, null, 1.0)
                    }
                    orderKey?.let { db.insertDedupFingerprint(it, enriched.id) }
                    externalDedupKey?.let { db.insertDedupFingerprint(it, enriched.id) }
                    db.insertDedupFingerprint(exactTextKey, enriched.id)
                    pushRawSignalLocked(sourceLabel, parsed.appName, rawText, "已补充扣款账户")
                    refreshStateLocked()
                    return null
                }
                // Same order detected by second channel (e.g. Notification + Accessibility) -> skip duplicate!
                orderKey?.let { db.insertDedupFingerprint(it, recentSame.id) }
                externalDedupKey?.let { db.insertDedupFingerprint(it, recentSame.id) }
                db.insertDedupFingerprint(exactTextKey, recentSame.id)
                pushRawSignalLocked(sourceLabel, parsed.appName, rawText, "2分钟内已去重跳过")
                refreshStateLocked()
                return null
            }
        }

        val now = System.currentTimeMillis()
        val timeNow = nowTimeStr()
        val tx = TransactionEntity(
            id = "tx_${UUID.randomUUID().toString().take(12)}",
            type = parsed.type,
            amount = parsed.amount,
            categoryId = parsed.categoryId,
            appId = parsed.appId,
            appName = parsed.appName,
            appBgHex = parsed.appBgHex,
            appFgHex = parsed.appFgHex,
            accountId = parsed.accountId,
            toAccountId = null,
            date = todayStr(),
            time = timeNow,
            merchant = parsed.merchant,
            note = parsed.note,
            source = sourceTag,
            createdAt = now
        )
        db.upsertTransaction(tx)

        // Record all dedup fingerprints in SQLite so this order can never be recorded a second time
        orderKey?.let { db.insertDedupFingerprint(it, tx.id) }
        externalDedupKey?.let { db.insertDedupFingerprint(it, tx.id) }
        db.insertDedupFingerprint(exactTextKey, tx.id)
        if (sourceTag == "auto_a11y") db.insertDedupFingerprint(a11yLatchKey, tx.id)

        if (parsed.reportedBalance != null) {
            db.getAllAccounts().find { it.id == tx.accountId }?.let { acc ->
                val signed = if (acc.isCredit && parsed.reportedBalance > 0) -parsed.reportedBalance else parsed.reportedBalance
                db.upsertAccount(acc.copy(balance = round2(signed), subLabel = "动账实时同步 · ${todayStr().substring(5)} $timeNow"))
            }
        } else {
            applyBalanceDeltaLocked(tx.type, tx.amount, tx.accountId, null, 1.0)
        }

        val accName = db.getAllAccounts().find { it.id == tx.accountId }?.name ?: ""
        val log = CaptureLogEntity(
            id = "log_${UUID.randomUUID().toString().take(10)}",
            time = timeNow,
            appId = parsed.appId,
            appName = parsed.appName,
            appBgHex = parsed.appBgHex,
            appFgHex = parsed.appFgHex,
            type = parsed.type,
            amount = parsed.amount,
            categoryId = parsed.categoryId,
            accountName = accName,
            rawText = parsed.rawText,
            reason = parsed.reason,
            txId = tx.id
        )
        db.insertLog(log)
        pushRawSignalLocked(sourceLabel, parsed.appName, rawText, "已自动入账")

        val catName = AppCatalog.getCategory(tx.type, tx.categoryId).name
        val banner = AutoBannerInfo(
            txId = tx.id,
            appName = tx.appName,
            appBgHex = tx.appBgHex,
            appFgHex = tx.appFgHex,
            type = tx.type,
            amount = tx.amount,
            categoryName = catName,
            accountName = accName,
            merchant = tx.merchant,
            reason = parsed.reason
        )
        refreshStateLocked(banner = banner)

        if (showSystemNotification) {
            val sign = if (banner.type == "income") "+" else "-"
            val dirLabel = if (banner.type == "income") "收入" else "支出"
            postSimpleNotification(
                title = "⚡ Ledger 已自动记账：${banner.appName}$dirLabel $sign¥${String.format(Locale.CHINA, "%.2f", banner.amount)}",
                body = "${banner.categoryName} · ${banner.merchant}（${banner.accountName}）｜总余额 ¥${String.format(Locale.CHINA, "%.2f", _uiState.value.totalBalance)}"
            )
        }
        banner
    }

    private fun postSimpleNotification(title: String, body: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val mgr = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val intent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            appContext,
            title.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        mgr.notify(System.currentTimeMillis().toInt(), notif)
    }

    fun importCsvBytes(bytes: ByteArray, targetAccountId: String): Int = synchronized(lock) {
        var text = String(bytes, Charsets.UTF_8)
        if (!text.contains("交易时间")) {
            text = try { String(bytes, Charset.forName("GB18030")) } catch (_: Exception) { text }
        }
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val headerIdx = lines.indexOfFirst { it.contains("交易时间") && (it.contains("金额") || it.contains("收/支")) }
        if (headerIdx == -1) return 0

        fun splitCsv(line: String): List<String> {
            val out = mutableListOf<String>()
            val cur = StringBuilder()
            var inQ = false
            for (c in line) {
                when {
                    c == '"' -> inQ = !inQ
                    c == ',' && !inQ -> { out.add(cur.toString().trim()); cur.clear() }
                    else -> cur.append(c)
                }
            }
            out.add(cur.toString().trim())
            return out
        }

        val headers = splitCsv(lines[headerIdx])
        val idxTime = headers.indexOfFirst { it.contains("交易时间") }
        val idxParty = headers.indexOfFirst { it.contains("交易对方") }
        val idxGoods = headers.indexOfFirst { it.contains("商品") }
        val idxDir = headers.indexOfFirst { it.contains("收/支") }
        val idxAmt = headers.indexOfFirst { it.contains("金额") }
        val idxNote = headers.indexOfFirst { it.contains("备注") }

        val accounts = db.getAllAccounts()
        val rules = db.getAllCustomRules()
        var imported = 0

        for (i in (headerIdx + 1) until lines.size) {
            val cols = splitCsv(lines[i])
            if (cols.size < 4) continue
            val dir = cols.getOrNull(idxDir) ?: continue
            if (!dir.contains("支出") && !dir.contains("收入")) continue
            val type = if (dir.contains("收入")) "income" else "expense"
            val amt = (cols.getOrNull(idxAmt) ?: "").replace(Regex("[¥￥,\\s]"), "").toDoubleOrNull() ?: continue
            if (amt <= 0.0) continue

            val rawTime = cols.getOrNull(idxTime) ?: todayStr()
            val dm = Regex("(\\d{4})[-/](\\d{1,2})[-/](\\d{1,2})").find(rawTime)
            val tm = Regex("(\\d{1,2}:\\d{2})").find(rawTime)
            val date = if (dm != null) "${dm.groupValues[1]}-${dm.groupValues[2].padStart(2, '0')}-${dm.groupValues[3].padStart(2, '0')}" else todayStr()
            val time = tm?.groupValues?.getOrNull(1) ?: "12:00"
            val merchant = cols.getOrNull(idxParty)?.ifBlank { null } ?: cols.getOrNull(idxGoods) ?: "导入账单"
            val note = listOfNotNull(cols.getOrNull(idxGoods), cols.getOrNull(idxNote))
                .filter { it.isNotBlank() && it != "/" && it != merchant }
                .joinToString(" · ")

            val parsed = SmartTransactionParser.parse(
                rawText = "$merchant $note ${if (type == "income") "收到退款" else "支付"} ¥$amt",
                accounts = accounts,
                customRules = rules,
                autoDiscoverEnabled = true,
                strictMode = false
            )
            val tx = TransactionEntity(
                id = "tx_imp_${UUID.randomUUID().toString().take(10)}",
                type = type,
                amount = round2(amt),
                categoryId = parsed?.categoryId ?: if (type == "income") "other_inc" else "other_exp",
                appId = parsed?.appId ?: "other_app",
                appName = parsed?.appName ?: "导入账单",
                appBgHex = parsed?.appBgHex ?: AppCatalog.MANUAL_PLATFORM.bgHex,
                appFgHex = parsed?.appFgHex ?: 0xFFFFFFFF,
                accountId = targetAccountId,
                date = date,
                time = time,
                merchant = merchant,
                note = note,
                source = "import"
            )
            db.upsertTransaction(tx)
            applyBalanceDeltaLocked(tx.type, tx.amount, tx.accountId, null, 1.0)
            imported++
        }
        refreshStateLocked()
        imported
    }

    fun buildExportCsv(): String = synchronized(lock) {
        val sb = StringBuilder("\uFEFF日期,时间,方向,来源App,收支类型,商家/商品,金额,资金账户,备注,记录方式\n")
        val accMap = db.getAllAccounts().associateBy { it.id }
        for (tx in db.getAllTransactions()) {
            val dir = when (tx.type) { "expense" -> "支出"; "income" -> "收入"; else -> "转账" }
            val cat = AppCatalog.getCategory(tx.type, tx.categoryId).name
            val acc = accMap[tx.accountId]?.name ?: ""
            val src = when (tx.source) {
                "auto_notif" -> "通知自动记账"
                "auto_a11y" -> "页面无障碍识别"
                "auto_sms" -> "银行短信识别"
                "import" -> "CSV导入"
                else -> "手动记账"
            }
            val cols = listOf(tx.date, tx.time, dir, tx.appName, cat, tx.merchant, String.format(Locale.CHINA, "%.2f", tx.amount), acc, tx.note, src)
            sb.append(cols.joinToString(",") { "\"${it.replace("\"", "\"\"")}\"" }).append("\n")
        }
        sb.toString()
    }

    fun resetToDemoData() = synchronized(lock) {
        db.clearAllTables()
        seedInitialData()
        prefs.edit().putFloat(KEY_BUDGET, 4500f).putBoolean(KEY_AUTO_DISCOVER, true).apply()
        for (p in AppCatalog.BUILTIN_PLATFORMS) {
            prefs.edit().putBoolean(KEY_ENABLED_PREFIX + p.id, true).apply()
        }
        refreshStateLocked(banner = null)
    }

    fun clearAllTransactionsKeepAccounts() = synchronized(lock) {
        val existingAccs = db.getAllAccounts()
        val existingRules = db.getAllCustomRules()
        db.clearAllTables()
        existingAccs.forEach { db.upsertAccount(it) }
        existingRules.forEach { db.upsertRule(it) }
        refreshStateLocked(banner = null)
    }
}
