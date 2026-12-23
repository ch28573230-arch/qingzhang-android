package com.qingzhang.ledger.engine

import com.qingzhang.ledger.model.AccountEntity
import com.qingzhang.ledger.model.AppCatalog
import com.qingzhang.ledger.model.CustomRuleEntity
import com.qingzhang.ledger.model.PlatformMeta
import kotlin.math.roundToInt

data class ParsedTransaction(
    val appId: String,
    val appName: String,
    val appShort: String,
    val appBgHex: Long,
    val appFgHex: Long,
    val isAutoDiscovered: Boolean,
    val isGenericWallet: Boolean,
    val type: String, // "expense" | "income"
    val amount: Double,
    val categoryId: String,
    val accountId: String,
    val merchant: String,
    val note: String,
    val rawText: String,
    val reason: String,
    val sourcePackage: String? = null,
    val reportedBalance: Double? = null,
    val orderId: String? = null
)

sealed class BalanceScanResult {
    data class Found(val amount: Double, val label: String) : BalanceScanResult()
    data object Masked : BalanceScanResult()
    data object NotFound : BalanceScanResult()
}

object SmartTransactionParser {

    // 1. Pre-payment / Pending / Historical / Home-feed preview states that must NEVER create a transaction
    // NOTE: Do NOT put bare "确认收款" here — WeChat transfer OUT literally says "待张三确认收款"!
    private val HARD_REJECT_REGEX = Regex(
        "待你收款|待你确认收款|待确认收款|点击确认收款|立即退还|退还给对方|重发转账消息|对方已收款|对方已收钱|已被接收|已退还|已过期|" +
            "输入支付密码|请输入密码|指纹支付|面容支付|确认支付|立即付款|去支付|待付款|" +
            "全部订单|我的订单|订单列表|交易记录|收支明细|账单列表|月账单|全部账单|本月支出|全部交易|账单分类|" +
            "消息盒子|支付宝青春特权|赚豆乐园|最近使用|\\d+分钟前|\\d+小时前"
    )

    private val NOISE_REGEX = Regex(
        "验证码|动态密码|满\\d+减\\d+|优惠券|红包雨|签到领|最高可领|抽奖|秒杀预告|直播间开播|猜你喜欢|点击领取|免息券|限时特惠|即将到期|还差\\d+元"
    )

    // 2. Strong completed-transaction signals across WeChat, Alipay, Banks & all 13+ platforms
    private val STRONG_COMPLETED_TX_REGEX = Regex(
        "支付成功|支付完成|付款成功|扣款成功|交易成功|转账成功|转账完成|转入成功|转出成功|充值成功|提现成功|" +
            "下单成功|购买成功|买家已付款|您已成功付款|拼单成功|待对方收款|待(?!你|确认).{1,20}(?:确认)?收款|已发起转账|已转账|红包已发出|" +
            "成功收款|收款成功|收款到账|支付宝到账|微信支付收款|微信收款|微信收款助手|你已收款|已收钱|已收款|已存入余额|已存入零钱|已存入你的零钱|已存入余额宝|" +
            "钱款已打入|已打入您的支付宝|余额宝昨日收益|收益到账|差价退回|极速退款|" +
            "向你付款|向你转账|给你转账|向你转入|收到转账|收到一笔|发来红包|领取了.{0,10}红包|" +
            "实付|实付款|已支付|已付款|已扣款|退款成功|退货退款|已退回|已退款|确认收货|买家已确认收货|" +
            "微信支付凭证|付款给|支付宝交易提醒|支付宝收款|动账提醒|动账通知|扣费通知|你有一笔|消费(?:人民币|RMB)|快捷支付|自动扣款|网上支付|花呗消费|" +
            "(?:到账|收款|支取|转出|转入|支出|消费|收入|入账|付款|支付|转账|扣款|结息)(?:人民币|RMB)?\\s*[+-]?[¥￥]?\\s*\\d|花了\\s*\\d|买了.{0,12}\\d"
    )

    private val GENERAL_TX_SIGNAL_REGEX = Regex(
        "支付|付款|实付|扣款|消费|下单|退款|退回|收款|收钱|到账|入账|转账|售出|卖出|确认收货|代发|收益|红包|支取|转入|转出|支出|收入|花了|买了"
    )

    // 3. Explicit INCOME signals
    private val EXPLICIT_INCOME_REGEX = Regex(
        "向你付款|向你转账|给你转账|向你转入|通过扫码向你付款|成功收款|收款成功|收款到账|支付宝到账|微信支付收款|微信收款|微信收款助手|" +
            "你已收款|已收钱|已收款|已存入余额|已存入零钱|已存入你的零钱|已存入余额宝|钱款已打入|已打入您的支付宝|" +
            "收到转账|收到一笔|收到好友|你有一笔.{0,16}收入|退款成功|退货退款|极速退款|差价退回|已退回|已退款|退款|" +
            "售后退|确认收货|买家已确认收货|售出|卖出|闲置收款|代发工资|工资入账|收益发放|收益到账|余额宝昨日收益|理财收益|结息|收到红包|发来红包|返现|报销入账|" +
            "转入成功|入账(?:人民币|RMB)?\\s*\\+?\\s*[¥￥]?\\d|\\+\\s*[¥￥]?\\s*[0-9][0-9,]*\\.[0-9]{2}"
    )

    // 4. Explicit EXPENSE signals (strictly excludes "向你付款" / "向你转账")
    private val EXPLICIT_EXPENSE_REGEX = Regex(
        "向(?!你)[^，,。；;\\s]{1,16}(?:付款|支付|转账)|付款给|支付成功|支付完成|付款成功|扣款成功|实付|实付款|扣款|扣费通知|支取|" +
            "转出|消费人民币|快捷支付|自动扣款|网上支付|花呗消费|下单成功|购买成功|下单购买|买家已付款|您已成功付款|拼单成功|购买团购|" +
            "待对方收款|待(?!你|确认).{1,20}(?:确认)?收款|已发起转账|已转账|转账成功|转账完成|红包已发出|微信支付凭证|你有一笔.{0,16}支出|已付款|已支付|" +
            "(?<![0-9])-\\s*[¥￥]?\\s*[0-9][0-9,]*\\.[0-9]{2}"
    )

    private val WEAK_INCOME_REGEX = Regex("收到|到账|入账|收入|工资|收益|转入|红包")

    // Strip promotional/coupon/subsidy/original-price numbers before extracting actual paid amount!
    private val PROMO_AMOUNT_STRIP_REGEX = Regex(
        "(?:优惠立减|立减|优惠|已省|减免|原价|红包抵扣|积分抵扣|优惠券抵扣|折扣|鼓励金|奖励金|返现券|预计可省|运费险|满\\d+减)[：:\\s]*[+-]?[¥￥]?\\s*[0-9][0-9,]*(?:\\.[0-9]{1,2})?\\s*元?"
    )

    private val ORDER_ID_REGEX = Regex(
        "(?:订单号|交易单号|商户单号|转账单号|流水号|单号)[：:\\s#]*([A-Za-z0-9]{10,40})"
    )

    // Priority-ordered amount extractors:
    private val AMOUNT_PATTERNS = listOf(
        // 1. Explicit signed currency amount (+100.00 / -36.80 / +¥200.00)
        Regex("(?<![0-9A-Za-z:])[+-][¥￥]?([0-9][0-9,]{0,9}\\.[0-9]{1,2})(?![0-9])"),
        // 2. Explicit 实付 / 实付款 / 付款金额 / 支付金额 (highest accuracy on shopping screens!)
        Regex("(?:实付款|实付|付款金额|支付金额|转账金额|收款金额|退款金额|入账金额)[：:\\s为]*[+-]?[¥￥]?([0-9][0-9,]{0,9}(?:\\.[0-9]{1,2})?)"),
        // 3. Currency symbol amount (¥36.80 / ￥100.00)
        Regex("[¥￥]([0-9][0-9,]{0,9}(?:\\.[0-9]{1,2})?)(?![0-9])"),
        // 4. Verb-anchored amount (到账100.00 / 支取人民币45.50 / 成功收款88.00 / 付款给星巴克 38.00)
        Regex("(?:支付|付款|付款给.{0,14}|扣款|支取|转出|转入|花费|花了|退款|收到|入账|到账|成功收款|收款成功|收款|已收钱|已收款|待对方收款|款项|转账|消费|支出|收入|结息|你有一笔)(?:人民币|RMB)?[：:\\s为]*[+-]?[¥￥]?([0-9][0-9,]{0,9}(?:\\.[0-9]{1,2})?)"),
        // 5. Unit-suffixed amount (100.00元 / 50元)
        Regex("(?<![0-9])([0-9][0-9,]{0,9}(?:\\.[0-9]{1,2})?)\\s*(?:元|块|RMB)", RegexOption.IGNORE_CASE),
        // 6. Standalone 2-decimal currency amount (100.00)
        Regex("(?<![0-9:./-])([0-9][0-9,]{0,7}\\.[0-9]{2})(?![0-9])"),
        // 7. Plain number fallback
        Regex("(?<![0-9:./-])([0-9]{1,7}(?:\\.[0-9]{1,2})?)(?![0-9:./-])")
    )

    // Strip non-balance interest/yield/coupon numbers on WeChat/Alipay/Bank screens before reading actual balance
    private val BALANCE_NOISE_STRIP_REGEX = Regex(
        "(?:昨日收益|累计收益|七日年化|万份收益|年化收益|近七日|收益率)[：:\\s]*[+-]?[¥￥]?\\s*[0-9][0-9,]*(?:\\.[0-9]{1,4})?[%元]?|" +
            "满\\d+减\\d+"
    )

    // Supports WeChat (服务页: 钱包 ¥1,586.40; 钱包/零钱页: 我的零钱 零钱明细 充值 提现 ¥2,684.50, forward & reverse XML order),
    // Alipay (余额(元) 1,234.56 / 总资产 / 余额宝), and Banks (可用余额 / 活期余额 / 账面余额)
    private val BALANCE_PATTERNS = listOf(
        Pair("可用余额", Regex("(?:可用余额|活期余额|账户余额|当前余额|卡内余额|账面余额|储蓄卡余额)(?:\\s*[（(][^）)]{1,8}[）)])?(?:[^0-9¥￥]{0,24})[¥￥]?\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)\\s*元?")),
        Pair("微信零钱", Regex("(?:我的零钱|零钱通|零钱|钱包)(?:\\s*[（(][^）)]{1,8}[）)])?(?:[^0-9¥￥]{0,28})[¥￥]\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)")),
        Pair("微信零钱", Regex("[¥￥]\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)(?:[^0-9¥￥]{0,18})(?:我的零钱|零钱通|零钱|钱包)")),
        Pair("微信零钱", Regex("(?:我的零钱|零钱通|零钱|钱包)(?:\\s*[（(][^）)]{1,8}[）)])?(?:[^0-9]{0,20})([0-9][0-9,]*\\.[0-9]{2})\\s*元?")),
        Pair("支付宝余额", Regex("(?:余额宝|总资产|账户余额|余额)(?:\\s*[（(][^）)]{1,8}[）)])?(?:[^0-9¥￥]{0,24})[¥￥]?\\s*([0-9][0-9,]*\\.[0-9]{2})\\s*元?")),
        Pair("账户余额", Regex("[¥￥]?\\s*([0-9][0-9,]*\\.[0-9]{2})\\s*元?(?:[^0-9¥￥]{0,16})(?:可用余额|活期余额|账户余额|余额宝|总资产|余额)")),
        Pair("账户余额", Regex("余额[：:\\s为人民币]*[¥￥]?\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)\\s*元?"))
    )

    private val IGNORED_PACKAGES = setOf(
        "com.qingzhang.ledger",
        "com.qingzhang.ledger.debug",
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.deskclock",
        "com.android.calendar"
    )

    fun isIgnoredPackage(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        if (pkg in IGNORED_PACKAGES) return true
        return pkg.contains("launcher", ignoreCase = true) ||
            pkg.contains("inputmethod", ignoreCase = true)
    }

    /**
     * Cleans invisible spaces (NBSP/ZWSP) and merges split currency symbols from Android UI trees
     * (e.g. "￥ 100.00" -> "￥100.00", "- 50.00" -> "-50.00").
     */
    fun normalizeCurrencyText(raw: String): String {
        return raw
            .replace(Regex("[\u200B\u200C\u200D\uFEFF]"), "")
            .replace('\u00A0', ' ')
            .trim()
            .replace(Regex("([¥￥])\\s+([0-9])"), "$1$2")
            .replace(Regex("(?<![0-9A-Za-z])([+-])\\s+([¥￥]?[0-9])"), "$1$2")
    }

    fun extractBalanceResult(rawText: String): BalanceScanResult {
        val normalized = normalizeCurrencyText(rawText)
        if (normalized.length < 3) return BalanceScanResult.NotFound
        // Only abort on OTP screens — do NOT abort on "优惠券" which appears as an icon on WeChat 服务 & Alipay 我的!
        if (Regex("验证码|动态密码").containsMatchIn(normalized)) return BalanceScanResult.NotFound

        val cleaned = normalized.replace(BALANCE_NOISE_STRIP_REGEX, " ")

        for ((label, re) in BALANCE_PATTERNS) {
            val match = re.find(cleaned) ?: continue
            val rawNum = match.groupValues.getOrNull(1)?.replace(",", "") ?: continue
            val value = rawNum.toDoubleOrNull() ?: continue
            if (value >= 0.0 && value < 100_000_000.0) {
                return BalanceScanResult.Found((value * 100.0).roundToInt() / 100.0, label)
            }
        }

        // Fallback for WeChat 服务/钱包/我的零钱 screens when XML order separates label & ¥amount beyond 28 chars
        if (Regex("我的零钱|零钱明细|(?:钱包.{0,120}(?:收付款|银行卡|零钱通|充值|提现))|(?:(?:收付款|银行卡|零钱通|充值|提现).{0,120}钱包)").containsMatchIn(cleaned)) {
            val fallback = Regex("[¥￥]\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)").find(cleaned)
            val value = fallback?.groupValues?.getOrNull(1)?.replace(",", "")?.toDoubleOrNull()
            if (value != null && value >= 0.0 && value < 100_000_000.0) {
                return BalanceScanResult.Found((value * 100.0).roundToInt() / 100.0, "微信零钱")
            }
        }

        // Detect masked privacy balance (**** or ••••) so UI can guide user to tap the eye icon
        if (Regex("(?:零钱|钱包|余额|总资产|可用余额).{0,22}(?:\\*{3,}|•{3,})").containsMatchIn(cleaned)) {
            return BalanceScanResult.Masked
        }
        return BalanceScanResult.NotFound
    }

    fun extractBalanceSnapshot(rawText: String): Double? {
        return when (val r = extractBalanceResult(rawText)) {
            is BalanceScanResult.Found -> r.amount
            else -> null
        }
    }

    fun parse(
        rawText: String,
        packageName: String? = null,
        appLabel: String? = null,
        accounts: List<AccountEntity>,
        customRules: List<CustomRuleEntity> = emptyList(),
        enabledApps: Map<String, Boolean> = emptyMap(),
        autoDiscoverEnabled: Boolean = true,
        strictMode: Boolean = true
    ): ParsedTransaction? {
        val text = normalizeCurrencyText(rawText)
        if (text.length < 4) return null
        if (isIgnoredPackage(packageName)) return null

        // Hard-reject pre-payment screens, unaccepted incoming transfers, old "对方已收款" views, and order list screens
        if (HARD_REJECT_REGEX.containsMatchIn(text)) return null

        val hasStrongTx = STRONG_COMPLETED_TX_REGEX.containsMatchIn(text)
        val hasGeneralTx = GENERAL_TX_SIGNAL_REGEX.containsMatchIn(text)
        val hasSignedMoney = Regex("(?<![0-9])[+-][¥￥]?[0-9][0-9,]*\\.[0-9]{2}").containsMatchIn(text)
        if (NOISE_REGEX.containsMatchIn(text) && !hasStrongTx) return null
        if (strictMode && !hasStrongTx && !(hasGeneralTx && hasSignedMoney)) return null

        val orderId = ORDER_ID_REGEX.find(text)?.groupValues?.getOrNull(1)

        // Strip balance clauses, promo/discount amounts, dates, clock times, and long order IDs before extracting tx amount
        val cleanedForAmount = text
            .replace(Regex("(?:可用余额|活期余额|账户余额|当前余额|卡内余额|账面余额|余额)[：:\\s为人民币]*[¥￥]?\\s*[0-9][0-9,]*(?:\\.[0-9]{1,2})?\\s*元?"), " ")
            .replace(PROMO_AMOUNT_STRIP_REGEX, " ")
            .replace(Regex("\\d{4}[-/年]\\d{1,2}[-/月]\\d{1,2}日?"), " ")
            .replace(Regex("\\d{1,2}:\\d{2}(?::\\d{2})?"), " ")
            .replace(Regex("\\b\\d{9,}\\b"), " ")

        val amount = extractAmount(cleanedForAmount) ?: extractAmount(text) ?: return null
        val reportedBalance = if (Regex("(?:可用余额|活期余额|账户余额|当前余额|卡内余额|账面余额|余额)[：:\\s为人民币]*[¥￥]?\\s*[0-9]").containsMatchIn(text)) {
            extractBalanceSnapshot(text)
        } else null

        val resolved = resolvePlatform(
            text = text,
            packageName = packageName,
            appLabel = appLabel,
            autoDiscoverEnabled = autoDiscoverEnabled,
            hasStrongTx = hasStrongTx || hasSignedMoney,
            hasGeneralTx = hasGeneralTx
        ) ?: return null

        if (!resolved.isDiscovered && enabledApps[resolved.id] == false) {
            return null
        }

        val reasons = mutableListOf<String>()
        reasons.add(if (resolved.isDiscovered) "⚡ 自动发现平台：${resolved.name}" else "来源App：${resolved.name}")

        // Direction classification (strip UI labels "收款方"/"收款人"/"收款账户" first!)
        val textForDir = text.replace(Regex("收款方|收款人|收款账户|收款账号|收款银行"), "")
        val hasExplicitIncome = EXPLICIT_INCOME_REGEX.containsMatchIn(textForDir)
        val hasExplicitExpense = EXPLICIT_EXPENSE_REGEX.containsMatchIn(textForDir)
        val hasSignedPlus = Regex("(?<![0-9])\\+[¥￥]?[0-9][0-9,]*\\.[0-9]{2}").containsMatchIn(textForDir)
        val hasSignedMinus = Regex("(?<![0-9])-[¥￥]?[0-9][0-9,]*\\.[0-9]{2}").containsMatchIn(textForDir)

        val isIncome = when {
            hasSignedPlus && !hasSignedMinus -> true
            hasSignedMinus && !hasSignedPlus -> false
            Regex("待对方收款|待(?!你|确认).{1,20}(?:确认)?收款|已发起转账|红包已发出").containsMatchIn(textForDir) -> false
            hasExplicitIncome && !hasExplicitExpense -> true
            hasExplicitExpense && !hasExplicitIncome -> false
            Regex("向你付款|向你转账|给你转账|成功收款|收款成功|收款到账|支付宝到账|微信支付收款|你已收款|已收钱|已存入余额|已存入零钱|已存入你的零钱|退款成功|极速退款|差价退回|已退回|已退款|确认收货|钱款已打入|代发工资").containsMatchIn(textForDir) -> true
            hasExplicitExpense -> false
            WEAK_INCOME_REGEX.containsMatchIn(textForDir) -> true
            else -> false
        }
        val type = if (isIncome) "income" else "expense"
        reasons.add(if (isIncome) "方向：收入" else "方向：支出")

        val account = resolveAccount(text, resolved.id, accounts)
        reasons.add("账户：${account?.name ?: "默认账户"}")

        val (categoryId, catReason) = resolveCategory(textForDir, type, resolved, customRules)
        reasons.add(catReason)
        if (reportedBalance != null) {
            reasons.add("同步余额 ¥${String.format("%.2f", reportedBalance)}")
        }

        val catMeta = AppCatalog.getCategory(type, categoryId)
        val merchant = extractMerchant(text, resolved.name, catMeta.name)

        return ParsedTransaction(
            appId = resolved.id,
            appName = resolved.name,
            appShort = resolved.shortLabel,
            appBgHex = resolved.bgHex,
            appFgHex = resolved.fgHex,
            isAutoDiscovered = resolved.isDiscovered,
            isGenericWallet = resolved.isGenericWallet,
            type = type,
            amount = amount,
            categoryId = categoryId,
            accountId = account?.id ?: accounts.firstOrNull()?.id ?: "acc_wechat",
            merchant = merchant,
            note = if (text.length > 48) text.take(48) + "…" else text,
            rawText = text,
            reason = reasons.joinToString(" · "),
            sourcePackage = packageName,
            reportedBalance = reportedBalance,
            orderId = orderId
        )
    }

    private fun extractAmount(text: String): Double? {
        for ((patternIdx, pattern) in AMOUNT_PATTERNS.withIndex()) {
            val matches = pattern.findAll(text)
            for (m in matches) {
                val numStr = m.groupValues.getOrNull(1)?.replace(",", "") ?: continue
                val value = numStr.toDoubleOrNull() ?: continue
                if (value <= 0.0 || value >= 10_000_000.0) continue
                val idx = m.range.first
                val prefix = text.substring(maxOf(0, idx - 5), idx)
                if (Regex("尾号|卡号|后四位|验证码|单号|订单号|流水号").containsMatchIn(prefix)) continue
                val suffix = text.substring(minOf(text.length, m.range.last + 1), minOf(text.length, m.range.last + 3))
                if (patternIdx >= 5 && Regex("^(年|月|日|杯|件|个|折|分钟|小时|%|条)").containsMatchIn(suffix)) continue
                return (value * 100.0).roundToInt() / 100.0
            }
        }
        return null
    }

    private fun resolvePlatform(
        text: String,
        packageName: String?,
        appLabel: String?,
        autoDiscoverEnabled: Boolean,
        hasStrongTx: Boolean,
        hasGeneralTx: Boolean
    ): PlatformMeta? {
        val textPlatformId = detectPlatformIdFromText(text)
        if (textPlatformId != null) {
            return AppCatalog.getBuiltinPlatform(textPlatformId)
        }

        if (!packageName.isNullOrBlank()) {
            when {
                packageName == "com.taobao.taobao" -> {
                    return AppCatalog.getBuiltinPlatform(
                        if (Regex("闪购|小时达|淘鲜达").containsMatchIn(text)) "taobao_flash" else "taobao"
                    )
                }
                packageName == "com.ss.android.ugc.aweme" || packageName == "com.ss.android.ugc.aweme.lite" -> {
                    return AppCatalog.getBuiltinPlatform(
                        if (Regex("商城|订单|商品|发货|退货|退款|服饰|鞋|运动裤").containsMatchIn(text)) "douyin_mall" else "douyin"
                    )
                }
                else -> {
                    val pkgMatch = AppCatalog.BUILTIN_PLATFORMS.find { packageName in it.packages }
                    if (pkgMatch != null) return pkgMatch
                }
            }
        }

        if (autoDiscoverEnabled && (hasStrongTx || hasGeneralTx)) {
            val bracketName = Regex("^[【\\[]([^】\\]]{2,14})[】\\]]").find(text)?.groupValues?.getOrNull(1)
            val candidateLabel = when {
                !bracketName.isNullOrBlank() && !Regex("微信|支付宝").containsMatchIn(bracketName) -> bracketName
                !appLabel.isNullOrBlank() && !Regex("微信|支付宝|短信|信息|Messaging", RegexOption.IGNORE_CASE).containsMatchIn(appLabel) -> appLabel
                else -> Regex("^([\\u4e00-\\u9fa5A-Za-z0-9]{2,8})(?:买了|花了|下单|支付|退款|消费)").find(text)?.groupValues?.getOrNull(1)
            }
            if (!candidateLabel.isNullOrBlank()) {
                val cleanName = candidateLabel.replace(Regex("App|APP|客户端|官方"), "").trim().ifBlank { candidateLabel.trim() }
                val id = if (!packageName.isNullOrBlank() && !packageName.startsWith("sim.")) {
                    "auto_$packageName"
                } else {
                    "auto_$cleanName"
                }
                return PlatformMeta(
                    id = id,
                    name = cleanName,
                    shortLabel = cleanName.take(1),
                    bgHex = AppCatalog.colorForName(cleanName),
                    fgHex = 0xFFFFFFFF,
                    packages = listOfNotNull(packageName),
                    defaultExpenseCategory = "shopping",
                    defaultIncomeCategory = "refund",
                    description = "泛化引擎自动发现平台",
                    isGenericWallet = false,
                    isDiscovered = true
                )
            }
        }

        return when {
            Regex("支付宝|余额宝|花呗").containsMatchIn(text) -> AppCatalog.getBuiltinPlatform("alipay")
            Regex("微信|零钱通|零钱").containsMatchIn(text) -> AppCatalog.getBuiltinPlatform("wechat")
            Regex("银行|尾号\\d{4}|代发工资|云闪付").containsMatchIn(text) -> AppCatalog.getBuiltinPlatform("bank")
            autoDiscoverEnabled && hasStrongTx -> AppCatalog.MANUAL_PLATFORM
            else -> null
        }
    }

    private fun detectPlatformIdFromText(text: String): String? {
        return when {
            Regex("淘宝闪购|小时达|淘鲜达|饿了么").containsMatchIn(text) -> "taobao_flash"
            Regex("抖音商城|抖店|抖音电商").containsMatchIn(text) -> "douyin_mall"
            Regex("抖音").containsMatchIn(text) && Regex("商城|订单|商品|发货|退货|退款|服饰|鞋|运动裤").containsMatchIn(text) -> "douyin_mall"
            Regex("抖音|Douyin|抖币", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "douyin"
            Regex("闲鱼|咸鱼").containsMatchIn(text) -> "xianyu"
            Regex("盒马").containsMatchIn(text) -> "hema"
            Regex("山姆|Sam'?s\\s*Club|SAMSCLUB", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "samsclub"
            Regex("美团|大众点评|小象超市").containsMatchIn(text) -> "meituan"
            Regex("京东|京喜").containsMatchIn(text) -> "jd"
            Regex("拼多多|多多买菜|多多支付|百亿补贴|拼单").containsMatchIn(text) -> "pdd"
            Regex("淘宝|天猫|聚划算|88VIP").containsMatchIn(text) -> "taobao"
            Regex("招商银行|工商银行|建设银行|农业银行|中国银行|交通银行|平安银行|广发银行|中信银行|浦发银行|兴业银行|民生银行|邮储银行|光大银行|华夏银行|云闪付|代发工资").containsMatchIn(text)
                && !Regex("支付宝|微信").containsMatchIn(text)
                && !Regex("^[【\\[]").containsMatchIn(text.replace(Regex("^[【\\[]([^】\\]]*银行[^】\\]]*)[】\\]]"), "")) -> "bank"
            else -> null
        }
    }

    private fun resolveAccount(text: String, appId: String, accounts: List<AccountEntity>): AccountEntity? {
        val tailMatch = Regex("尾号\\s*(\\d{4})").find(text)?.groupValues?.getOrNull(1)
        if (!tailMatch.isNullOrBlank()) {
            accounts.find { it.cardLast4 == tailMatch }?.let { return it }
        }
        fun byChannel(ch: String) = accounts.find { it.channel == ch }
        return when {
            Regex("招商|招行").containsMatchIn(text) -> byChannel("cmb")
            Regex("工商|工行").containsMatchIn(text) -> byChannel("icbc")
            Regex("建设|建行").containsMatchIn(text) -> byChannel("ccb")
            Regex("农业|农行").containsMatchIn(text) -> byChannel("abc")
            Regex("中国银行|中行").containsMatchIn(text) -> byChannel("boc")
            Regex("交通银行|交行").containsMatchIn(text) -> byChannel("bocom")
            Regex("平安银行").containsMatchIn(text) -> byChannel("pingan")
            Regex("邮储|邮政").containsMatchIn(text) -> byChannel("psbc")
            Regex("广发").containsMatchIn(text) -> byChannel("cgb")
            Regex("中信").containsMatchIn(text) -> byChannel("citic")
            Regex("浦发").containsMatchIn(text) -> byChannel("spdb")
            Regex("兴业").containsMatchIn(text) -> byChannel("cib")
            Regex("民生").containsMatchIn(text) -> byChannel("cmbc")
            Regex("光大").containsMatchIn(text) -> byChannel("ceb")
            Regex("云闪付").containsMatchIn(text) -> byChannel("unionpay")
            Regex("支付宝|余额宝|花呗").containsMatchIn(text) -> byChannel("alipay")
            Regex("微信|零钱").containsMatchIn(text) -> byChannel("wechat")
            appId in setOf("alipay", "taobao", "taobao_flash", "xianyu", "hema") -> byChannel("alipay")
            appId == "bank" -> accounts.find { AppCatalog.getChannel(it.channel).group == "bank" }
            else -> byChannel("wechat")
        } ?: accounts.firstOrNull()
    }

    private fun resolveCategory(
        text: String,
        type: String,
        platform: PlatformMeta,
        customRules: List<CustomRuleEntity>
    ): Pair<String, String> {
        for (rule in customRules) {
            if (rule.type == type && rule.keyword.isNotBlank() && text.contains(rule.keyword, ignoreCase = true)) {
                val catName = AppCatalog.getCategory(type, rule.categoryId).name
                return rule.categoryId to "自定义规则「${rule.keyword}」→ $catName"
            }
        }

        if (type == "income") {
            val rules = listOf(
                Triple("salary", Regex("工资|薪资|薪水|代发|月薪"), "工资/代发"),
                Triple("side", Regex("闲鱼|售出|卖出|确认收货|钱款已打入|二手|私单|稿费|兼职"), "闲置/副业"),
                Triple("refund", Regex("退款|退货|售后|退回|差价退回"), "退款/售后"),
                Triple("invest", Regex("收益|余额宝昨日收益|零钱通收益|利息|结息|分红|理财"), "理财收益"),
                Triple("redpacket", Regex("红包|转账|好友|收款|收钱|向你付款|到账|存入零钱|存入余额|AA|转入"), "收款转账"),
                Triple("bonus", Regex("奖金|补贴|报销|返现|绩效"), "奖金/补贴")
            )
            for ((catId, re, label) in rules) {
                if (re.containsMatchIn(text)) {
                    return catId to "关键词「$label」→ ${AppCatalog.getCategory(type, catId).name}"
                }
            }
            val defCat = platform.defaultIncomeCategory
            return defCat to "按${platform.name}默认归类 → ${AppCatalog.getCategory(type, defCat).name}"
        } else {
            val rules = listOf(
                Triple("health", Regex("买药|药房|药店|医院|挂号|体检|感冒|维C|牙科"), "买药/医疗"),
                Triple("food", Regex("外卖|咖啡|奶茶|茶姬|瑞幸|星巴克|麦当劳|肯德基|猪脚饭|烤肉|烤鸡|三文鱼|汉堡|火锅|烧烤|餐厅|饭|面|早餐|午餐|晚餐|沙拉|面包|瑞士卷|蛋糕|草莓|水果|牛奶|生鲜|买菜|小象超市|餐饮"), "饮食/生鲜"),
                Triple("daily", Regex("抽纸|纸巾|洗衣液|洗发|日用|超市|便利店|便利蜂|山姆|Sam'?s|盒马|垃圾袋|牙膏|沐浴", RegexOption.IGNORE_CASE), "商超/日用"),
                Triple("transport", Regex("地铁|打车|滴滴|高德|公交|高铁|12306|火车|机票|加油|停车|充电桩|单车|出行"), "交通/打车"),
                Triple("bills", Regex("电费|水费|燃气|话费|中国移动|联通|电信|宽带|房租|物业|代扣"), "水电/话费"),
                Triple("entertainment", Regex("电影|影城|游戏|会员|视频|音乐|KTV|健身|门票|旅游|抖币|直播打赏"), "娱乐/团购"),
                Triple("study", Regex("书|课程|专栏|培训|打印|文具|办公"), "学习/办公"),
                Triple("social", Regex("待对方收款|待(?!你|确认).{1,20}(?:确认)?收款|确认收款|发起转账|已转账|转账成功|转账完成|红包已发出|发红包|礼金|送礼|请客|转账"), "转账社交"),
                Triple("shopping", Regex("鼠标|耳机|手机|数据线|手机壳|卫衣|运动裤|外套|鞋|跑步鞋|衣服|服饰|牙刷|数码|家电|礼盒|袜子|美妆|护肤|得物|淘宝|京东|拼多多|抖音商城|闲鱼|小红书|唯品会|百亿补贴"), "网购/商品")
            )
            for ((catId, re, label) in rules) {
                if (re.containsMatchIn(text)) {
                    return catId to "关键词「$label」→ ${AppCatalog.getCategory(type, catId).name}"
                }
            }
            val defCat = platform.defaultExpenseCategory
            return defCat to "按${platform.name}默认归类 → ${AppCatalog.getCategory(type, defCat).name}"
        }
    }

    private fun extractMerchant(text: String, appName: String, catName: String): String {
        val quoted = Regex("[「《\"']([^」》\"']{2,22})[」》\"']").find(text)?.groupValues?.getOrNull(1)
        if (!quoted.isNullOrBlank()) return quoted.trim()
        val field = Regex("(?:商家|商品|订单|收款方|付款方|付款给)[：:\\s]*([^，,。；;（(\\s]{2,22})").find(text)?.groupValues?.getOrNull(1)
            ?: Regex("向(?!你)\\s*([^\\s，,。；;（(]{2,18})(?:付款|支付|转账)").find(text)?.groupValues?.getOrNull(1)
            ?: Regex("([^\\s，,。；;（(【\\[]{2,10})(?:向你付款|向你转账|给你转账)").find(text)?.groupValues?.getOrNull(1)
            ?: Regex("待(?!你|确认|对方)([^\\s，,。；;（(]{1,20}?)(?:确认)?收款").find(text)?.groupValues?.getOrNull(1)
        if (!field.isNullOrBlank()) return field.trim()
        return "$appName$catName"
    }
}
