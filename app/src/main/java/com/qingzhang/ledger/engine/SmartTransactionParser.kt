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
    val sourcePackage: String? = null
)

object SmartTransactionParser {

    // Noise/advertisement patterns that must NEVER trigger auto-bookkeeping unless strong completed-tx wording exists
    private val NOISE_REGEX = Regex(
        "验证码|动态密码|满\\d+减\\d+|优惠券|红包雨|签到领|最高可领|抽奖|秒杀预告|直播间开播|猜你喜欢|待付款|立即支付|去付款|点击领取|免息券|限时特惠|即将到期"
    )

    private val STRONG_COMPLETED_TX_REGEX = Regex(
        "支付成功|付款成功|扣款成功|交易成功|实付|已支付|已付款|已扣款|退款成功|退货退款|已退回|已退款|确认收货|已到账|已存入|收到转账|收款成功|代发工资|工资入账|支出\\s*[¥￥]?\\d|消费\\s*[¥￥]?\\d|收入\\s*[¥￥]?\\d|入账\\s*[+-]?[¥￥]?\\d|付款\\s*[¥￥]?\\d|支付\\s*[¥￥]?\\d|花了\\s*\\d|买了.{0,12}\\d"
    )

    private val GENERAL_TX_SIGNAL_REGEX = Regex(
        "支付|付款|实付|扣款|消费|下单|退款|退回|收款|到账|入账|转账|售出|卖出|确认收货|代发|收益|红包|花了|买了"
    )

    private val INCOME_REGEX = Regex(
        "退款|退回|售后退|确认收货|售出|卖出|闲置收款|收到|收款|入账|到账|代发|工资|收益|返现|报销|存入|发来红包|\\+\\s*[¥￥]?\\d"
    )

    private val EXPENSE_OVERRIDE_REGEX = Regex(
        "向.{1,18}付款|支付成功|付款成功|实付|扣款|下单购买|拼单成功|购买团购"
    )

    private val AMOUNT_PATTERNS = listOf(
        Regex("[¥￥]\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)"),
        Regex("(?:实付|支付|付款|扣款|花费|花了|退款|收到|入账|到账|款项|收款|转账|金额|价格|共|消费)[：:\\s为]*[+-]?[¥￥]?\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)"),
        Regex("([0-9][0-9,]*(?:\\.[0-9]{1,2})?)\\s*(?:元|块|RMB)", RegexOption.IGNORE_CASE),
        Regex("([0-9]+(?:\\.[0-9]{1,2})?)")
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
     * Parses a real Android notification, Accessibility screen snapshot, bank SMS, or custom test sentence.
     * Returns null if the message does not qualify as a genuine financial expense or income event.
     */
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
        val text = rawText.trim()
        if (text.length < 4) return null
        if (isIgnoredPackage(packageName)) return null

        // Step 0: Reject promotional/OTP noise unless unambiguous completed transaction wording is present
        val hasStrongTx = STRONG_COMPLETED_TX_REGEX.containsMatchIn(text)
        val hasGeneralTx = GENERAL_TX_SIGNAL_REGEX.containsMatchIn(text)
        if (NOISE_REGEX.containsMatchIn(text) && !hasStrongTx) return null
        if (strictMode && !hasStrongTx && !hasGeneralTx) return null

        // Step 1: Extract monetary amount (must be positive and not a bank card tail number)
        val amount = extractAmount(text) ?: return null

        // Step 2: Identify Source App (built-in 13 platforms OR universal auto-discovery)
        val resolved = resolvePlatform(
            text = text,
            packageName = packageName,
            appLabel = appLabel,
            autoDiscoverEnabled = autoDiscoverEnabled,
            hasStrongTx = hasStrongTx,
            hasGeneralTx = hasGeneralTx
        ) ?: return null

        // Respect per-app enabled toggle for built-in platforms
        if (!resolved.isDiscovered && enabledApps[resolved.id] == false) {
            return null
        }

        val reasons = mutableListOf<String>()
        reasons.add(if (resolved.isDiscovered) "⚡ 自动发现平台：${resolved.name}" else "来源App：${resolved.name}")

        // Step 3: Expense vs Income direction
        val isIncome = INCOME_REGEX.containsMatchIn(text) && !EXPENSE_OVERRIDE_REGEX.containsMatchIn(text)
        val type = if (isIncome) "income" else "expense"
        reasons.add(if (isIncome) "方向：收入" else "方向：支出")

        // Step 4: Match Capital Account (WeChat / Alipay / Bank Card by tail4 or bank name)
        val account = resolveAccount(text, resolved.id, accounts)
        reasons.add("账户：${account?.name ?: "默认账户"}")

        // Step 5: Smart Category Classification (custom rules -> semantic keywords -> platform defaults)
        val (categoryId, catReason) = resolveCategory(text, type, resolved, customRules)
        reasons.add(catReason)

        // Step 6: Extract concise merchant / item title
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
            sourcePackage = packageName
        )
    }

    private fun extractAmount(text: String): Double? {
        for (pattern in AMOUNT_PATTERNS) {
            val matches = pattern.findAll(text)
            for (m in matches) {
                val numStr = m.groupValues.getOrNull(1)?.replace(",", "") ?: continue
                val value = numStr.toDoubleOrNull() ?: continue
                if (value <= 0.0 || value >= 10_000_000.0) continue
                val idx = m.range.first
                val prefix = text.substring(maxOf(0, idx - 4), idx)
                // Avoid card last-4 digits ("尾号8821"), verification codes, dates ("2026年"), or quantities ("2杯")
                if (Regex("尾号|卡号|后四位|验证码|单号|订单号").containsMatchIn(prefix)) continue
                val suffix = text.substring(minOf(text.length, m.range.last + 1), minOf(text.length, m.range.last + 3))
                if (pattern == AMOUNT_PATTERNS.last() && Regex("^(年|月|日|杯|件|个|折|分钟|小时|%)").containsMatchIn(suffix)) continue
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
        // Priority A: Text explicit brand keywords (also elevates WeChat/Alipay pay alerts like "向山姆会员店付款" to Sam's Club!)
        val textPlatformId = detectPlatformIdFromText(text)
        if (textPlatformId != null) {
            return AppCatalog.getBuiltinPlatform(textPlatformId)
        }

        // Priority B: Known Android Package Name + sub-product disambiguation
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

        // Priority C: Bracketed unknown app tag e.g. 【得物App】【小红书】【唯品会】 or real Android appLabel via Universal Auto-Discovery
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

        // Priority D: Fallback to wallet mentioned in text
        return when {
            Regex("支付宝|余额宝|花呗").containsMatchIn(text) -> AppCatalog.getBuiltinPlatform("alipay")
            Regex("微信|零钱通").containsMatchIn(text) -> AppCatalog.getBuiltinPlatform("wechat")
            Regex("银行|尾号\\d{4}|代发工资").containsMatchIn(text) -> AppCatalog.getBuiltinPlatform("bank")
            autoDiscoverEnabled && hasStrongTx -> AppCatalog.MANUAL_PLATFORM
            else -> null
        }
    }

    private fun detectPlatformIdFromText(text: String): String? {
        return when {
            Regex("淘宝闪购|小时达|淘鲜达|饿了么闪购").containsMatchIn(text) -> "taobao_flash"
            Regex("抖音商城|抖店").containsMatchIn(text) -> "douyin_mall"
            Regex("抖音").containsMatchIn(text) && Regex("商城|订单|商品|发货|退货|退款|服饰|鞋|运动裤").containsMatchIn(text) -> "douyin_mall"
            Regex("抖音|Douyin", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "douyin"
            Regex("闲鱼|咸鱼").containsMatchIn(text) -> "xianyu"
            Regex("盒马").containsMatchIn(text) -> "hema"
            Regex("山姆|Sam'?s\\s*Club|SAMSCLUB", RegexOption.IGNORE_CASE).containsMatchIn(text) -> "samsclub"
            Regex("美团|大众点评").containsMatchIn(text) -> "meituan"
            Regex("京东|京喜").containsMatchIn(text) -> "jd"
            Regex("拼多多|多多买菜|百亿补贴|拼单").containsMatchIn(text) -> "pdd"
            Regex("淘宝|天猫|聚划算").containsMatchIn(text) -> "taobao"
            Regex("招商银行|工商银行|建设银行|农业银行|中国银行|交通银行|平安银行|广发银行|中信银行|浦发银行|兴业银行|民生银行|邮储银行|代发工资").containsMatchIn(text)
                && !Regex("^[【\\[]").containsMatchIn(text.replace(Regex("^[【\\[]([^】\\]]*银行[^】\\]]*)[】\\]]"), "")) -> "bank"
            else -> null
        }
    }

    private fun resolveAccount(text: String, appId: String, accounts: List<AccountEntity>): AccountEntity? {
        // 1. Exact card last4 match
        val tailMatch = Regex("尾号\\s*(\\d{4})").find(text)?.groupValues?.getOrNull(1)
        if (!tailMatch.isNullOrBlank()) {
            accounts.find { it.cardLast4 == tailMatch }?.let { return it }
        }
        // 2. Bank / wallet keyword match
        fun byChannel(ch: String) = accounts.find { it.channel == ch }
        return when {
            Regex("招商|招行").containsMatchIn(text) -> byChannel("cmb")
            Regex("工商|工行").containsMatchIn(text) -> byChannel("icbc")
            Regex("建设|建行").containsMatchIn(text) -> byChannel("ccb")
            Regex("农业|农行").containsMatchIn(text) -> byChannel("abc")
            Regex("中国银行|中行").containsMatchIn(text) -> byChannel("boc")
            Regex("交通银行|交行").containsMatchIn(text) -> byChannel("bocom")
            Regex("平安银行").containsMatchIn(text) -> byChannel("pingan")
            Regex("支付宝|余额宝|花呗").containsMatchIn(text) -> byChannel("alipay")
            Regex("微信|零钱").containsMatchIn(text) -> byChannel("wechat")
            appId in setOf("alipay", "taobao", "taobao_flash", "xianyu", "hema") -> byChannel("alipay")
            appId == "bank" -> accounts.find { it.channel in setOf("cmb", "icbc", "ccb", "abc", "boc", "bocom", "pingan") }
            else -> byChannel("wechat")
        } ?: accounts.firstOrNull()
    }

    private fun resolveCategory(
        text: String,
        type: String,
        platform: PlatformMeta,
        customRules: List<CustomRuleEntity>
    ): Pair<String, String> {
        // 1. User's custom keyword rules take highest priority
        for (rule in customRules) {
            if (rule.type == type && rule.keyword.isNotBlank() && text.contains(rule.keyword, ignoreCase = true)) {
                val catName = AppCatalog.getCategory(type, rule.categoryId).name
                return rule.categoryId to "自定义规则「${rule.keyword}」→ $catName"
            }
        }

        // 2. Built-in Chinese semantic classification rules
        if (type == "income") {
            val rules = listOf(
                Triple("salary", Regex("工资|薪资|薪水|代发|月薪"), "工资/代发"),
                Triple("side", Regex("闲鱼|售出|卖出|确认收货|二手|私单|稿费|兼职"), "闲置/副业"),
                Triple("refund", Regex("退款|退货|售后|退回"), "退款/售后"),
                Triple("invest", Regex("收益|余额宝|零钱通|利息|分红|理财"), "理财收益"),
                Triple("redpacket", Regex("红包|转账|好友|收款|AA"), "红包/转账"),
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
                Triple("food", Regex("外卖|咖啡|奶茶|茶姬|瑞幸|星巴克|麦当劳|肯德基|猪脚饭|烤肉|烤鸡|三文鱼|汉堡|火锅|烧烤|餐厅|饭|面|早餐|午餐|晚餐|沙拉|面包|瑞士卷|蛋糕|草莓|水果|牛奶|生鲜|买菜|餐饮"), "饮食/生鲜"),
                Triple("daily", Regex("抽纸|纸巾|洗衣液|洗发|日用|超市|便利店|便利蜂|山姆|Sam'?s|盒马|垃圾袋|牙膏|沐浴", RegexOption.IGNORE_CASE), "商超/日用"),
                Triple("transport", Regex("地铁|打车|滴滴|高德|公交|高铁|12306|火车|机票|加油|停车|充电桩|单车|出行"), "交通/打车"),
                Triple("bills", Regex("电费|水费|燃气|话费|中国移动|联通|电信|宽带|房租|物业|代扣"), "水电/话费"),
                Triple("entertainment", Regex("电影|影城|游戏|会员|视频|音乐|KTV|健身|门票|旅游|直播打赏"), "娱乐/团购"),
                Triple("study", Regex("书|课程|专栏|培训|打印|文具|办公"), "学习/办公"),
                Triple("social", Regex("发红包|礼金|送礼|请客"), "人情社交"),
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
        val field = Regex("(?:商家|商品|订单)[：:]\\s*([^，,。；;（(]{2,22})").find(text)?.groupValues?.getOrNull(1)
            ?: Regex("向\\s*([^\\s，,。；;（(]{2,18})(?:付款|支付|转账)").find(text)?.groupValues?.getOrNull(1)
        if (!field.isNullOrBlank()) return field.trim()
        return "$appName$catName"
    }
}
