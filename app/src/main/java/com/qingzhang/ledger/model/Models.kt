package com.qingzhang.ledger.model

import kotlin.math.abs

data class PlatformMeta(
    val id: String,
    val name: String,
    val shortLabel: String,
    val bgHex: Long,
    val fgHex: Long,
    val packages: List<String>,
    val defaultExpenseCategory: String,
    val defaultIncomeCategory: String,
    val description: String,
    val isGenericWallet: Boolean = false,
    val isDiscovered: Boolean = false
)

data class CategoryMeta(
    val id: String,
    val name: String,
    val type: String, // "expense" or "income"
    val colorHex: Long,
    val quickTags: List<String>
)

data class AccountChannelMeta(
    val id: String,
    val name: String,
    val shortLabel: String,
    val colorHex: Long,
    val group: String // "ewallet" | "bank" | "cash"
)

data class AccountEntity(
    val id: String,
    val channel: String,
    val name: String,
    val subLabel: String,
    val balance: Double,
    val isCredit: Boolean = false,
    val cardLast4: String = "",
    val autoLinked: Boolean = true
)

data class TransactionEntity(
    val id: String,
    val type: String, // "expense" | "income" | "transfer"
    val amount: Double,
    val categoryId: String,
    val appId: String,
    val appName: String,
    val appBgHex: Long,
    val appFgHex: Long,
    val accountId: String,
    val toAccountId: String? = null,
    val date: String, // YYYY-MM-DD
    val time: String, // HH:mm
    val merchant: String,
    val note: String,
    val source: String, // "auto_notif" | "auto_a11y" | "auto_sms" | "manual" | "import"
    val createdAt: Long = System.currentTimeMillis()
)

data class CaptureLogEntity(
    val id: String,
    val time: String,
    val appId: String,
    val appName: String,
    val appBgHex: Long,
    val appFgHex: Long,
    val type: String,
    val amount: Double,
    val categoryId: String,
    val accountName: String,
    val rawText: String,
    val reason: String,
    val txId: String? = null
)

data class CustomRuleEntity(
    val id: String,
    val keyword: String,
    val type: String, // "expense" | "income"
    val categoryId: String
)

data class DiscoveredAppEntity(
    val id: String,
    val packageName: String,
    val appName: String,
    val shortLabel: String,
    val bgHex: Long,
    val enabled: Boolean = true
)

data class SimScenario(
    val id: String,
    val appId: String?,
    val packageName: String,
    val appLabel: String,
    val badge: String,
    val title: String,
    val rawText: String
)

object AppCatalog {
    val BUILTIN_PLATFORMS: List<PlatformMeta> = listOf(
        PlatformMeta(
            id = "meituan", name = "美团", shortLabel = "团",
            bgHex = 0xFFFFD100, fgHex = 0xFF1A1A1A,
            packages = listOf("com.sankuai.meituan", "com.sankuai.meituan.takeoutnew", "com.dianping.v1"),
            defaultExpenseCategory = "food", defaultIncomeCategory = "refund",
            description = "外卖、小象超市、到店餐饮、买药"
        ),
        PlatformMeta(
            id = "jd", name = "京东", shortLabel = "京",
            bgHex = 0xFFE1251B, fgHex = 0xFFFFFFFF,
            packages = listOf("com.jingdong.app.mall", "com.jd.jrapp", "com.jingdong.pdj"),
            defaultExpenseCategory = "shopping", defaultIncomeCategory = "refund",
            description = "京东自营、京东秒送、白条、到家"
        ),
        PlatformMeta(
            id = "pdd", name = "拼多多", shortLabel = "拼",
            bgHex = 0xFFE02E24, fgHex = 0xFFFFFFFF,
            packages = listOf("com.xunmeng.pinduoduo"),
            defaultExpenseCategory = "shopping", defaultIncomeCategory = "refund",
            description = "百亿补贴、多多买菜、售后退款"
        ),
        PlatformMeta(
            id = "taobao", name = "淘宝", shortLabel = "淘",
            bgHex = 0xFFFF5000, fgHex = 0xFFFFFFFF,
            packages = listOf("com.taobao.taobao", "com.tmall.wireless"),
            defaultExpenseCategory = "shopping", defaultIncomeCategory = "refund",
            description = "淘宝天猫网购、服饰家居退款"
        ),
        PlatformMeta(
            id = "taobao_flash", name = "淘宝闪购", shortLabel = "闪",
            bgHex = 0xFFFF2D1F, fgHex = 0xFFFFFFFF,
            packages = listOf("me.ele"),
            defaultExpenseCategory = "food", defaultIncomeCategory = "refund",
            description = "外卖奶茶、小时达、饿了么闪购"
        ),
        PlatformMeta(
            id = "douyin", name = "抖音", shortLabel = "抖",
            bgHex = 0xFF161823, fgHex = 0xFFFFFFFF,
            packages = listOf("com.ss.android.ugc.aweme", "com.ss.android.ugc.aweme.lite"),
            defaultExpenseCategory = "entertainment", defaultIncomeCategory = "side",
            description = "抖音团购、本地生活餐饮、直播"
        ),
        PlatformMeta(
            id = "douyin_mall", name = "抖音商城", shortLabel = "商",
            bgHex = 0xFFFE2C55, fgHex = 0xFFFFFFFF,
            packages = listOf("com.ss.android.ugc.aweme.mall", "com.bytedance.ecom"),
            defaultExpenseCategory = "shopping", defaultIncomeCategory = "refund",
            description = "抖音电商下单、直播间购物退款"
        ),
        PlatformMeta(
            id = "xianyu", name = "闲鱼", shortLabel = "闲",
            bgHex = 0xFFFFE60F, fgHex = 0xFF1A1A1A,
            packages = listOf("com.taobao.idlefish"),
            defaultExpenseCategory = "shopping", defaultIncomeCategory = "side",
            description = "二手捡漏支出、闲置卖出收款"
        ),
        PlatformMeta(
            id = "hema", name = "盒马", shortLabel = "盒",
            bgHex = 0xFF00A8FF, fgHex = 0xFFFFFFFF,
            packages = listOf("com.wudaokou.hippo"),
            defaultExpenseCategory = "food", defaultIncomeCategory = "refund",
            description = "生鲜买菜、盒马NB、差价退回"
        ),
        PlatformMeta(
            id = "samsclub", name = "Sam's Club山姆", shortLabel = "姆",
            bgHex = 0xFF0067A0, fgHex = 0xFFFFFFFF,
            packages = listOf("cn.samsclub.app"),
            defaultExpenseCategory = "daily", defaultIncomeCategory = "refund",
            description = "山姆会员店商超采购、极速达"
        ),
        PlatformMeta(
            id = "wechat", name = "微信", shortLabel = "微",
            bgHex = 0xFF07C160, fgHex = 0xFFFFFFFF,
            packages = listOf("com.tencent.mm"),
            defaultExpenseCategory = "food", defaultIncomeCategory = "redpacket",
            description = "微信支付、转账收发、红包、零钱通",
            isGenericWallet = true
        ),
        PlatformMeta(
            id = "alipay", name = "支付宝", shortLabel = "支",
            bgHex = 0xFF1677FF, fgHex = 0xFFFFFFFF,
            packages = listOf("com.eg.android.AlipayGphone"),
            defaultExpenseCategory = "transport", defaultIncomeCategory = "invest",
            description = "扫码付款、转账收款、余额宝、花呗",
            isGenericWallet = true
        ),
        PlatformMeta(
            id = "bank", name = "银行", shortLabel = "银",
            bgHex = 0xFFB71C1C, fgHex = 0xFFFFFFFF,
            packages = listOf(
                "cmb.pb", "com.cmbchina.ccd.pluto.cmbActivity", "com.icbc", "com.icbc.im",
                "com.chinamworld.main", "com.ccb.longzhifu", "com.android.bankabc",
                "com.chinamworld.bocmbci", "com.bankcomm.Bankcomm", "com.pingan.paces.ccms",
                "com.unionpay", "com.cgbchina.xpt", "com.ecitic.bank.mobile",
                "cn.com.spdb.mobilebank.per", "com.cib.cibmb", "com.yitong.mbank.psbc",
                "com.cebbank.mobile.cemb", "cn.com.cmbc.newmbank", "com.hxb.mobile.client"
            ),
            defaultExpenseCategory = "bills", defaultIncomeCategory = "salary",
            description = "各大银行 App 及动账短信通知",
            isGenericWallet = true
        )
    )

    val MANUAL_PLATFORM = PlatformMeta(
        id = "other_app", name = "手动/其他", shortLabel = "记",
        bgHex = 0xFF475569, fgHex = 0xFFFFFFFF,
        packages = emptyList(),
        defaultExpenseCategory = "other_exp", defaultIncomeCategory = "other_inc",
        description = "手动记账或现金消费"
    )

    val EXPENSE_CATEGORIES: List<CategoryMeta> = listOf(
        CategoryMeta("food", "饮食花销", "expense", 0xFF2563EB, listOf("外卖", "午餐", "晚餐", "咖啡", "奶茶", "生鲜")),
        CategoryMeta("shopping", "购物花销", "expense", 0xFFF97316, listOf("网购", "服饰", "数码", "鞋包", "美妆")),
        CategoryMeta("daily", "日用百货", "expense", 0xFF0EA5E9, listOf("山姆", "盒马", "抽纸", "超市", "日用品")),
        CategoryMeta("transport", "交通出行", "expense", 0xFF10B981, listOf("地铁", "打车", "公交", "高铁", "加油")),
        CategoryMeta("bills", "居家缴费", "expense", 0xFF8B5CF6, listOf("电费", "水费", "话费", "房租", "宽带")),
        CategoryMeta("entertainment", "娱乐休闲", "expense", 0xFFEC4899, listOf("抖音团购", "电影", "会员", "聚会", "运动")),
        CategoryMeta("health", "医疗健康", "expense", 0xFFEF4444, listOf("买药", "挂号", "体检", "美团买药")),
        CategoryMeta("study", "学习办公", "expense", 0xFF14B8A6, listOf("书籍", "课程", "办公软件")),
        CategoryMeta("social", "转账社交", "expense", 0xFFF59E0B, listOf("微信转账", "支付宝转账", "发红包", "请客")),
        CategoryMeta("other_exp", "其他花销", "expense", 0xFF64748B, listOf("杂项", "快递费"))
    )

    val INCOME_CATEGORIES: List<CategoryMeta> = listOf(
        CategoryMeta("salary", "工资收入", "income", 0xFF16A34A, listOf("月薪", "绩效", "发工资")),
        CategoryMeta("refund", "退款收入", "income", 0xFF2563EB, listOf("淘宝退款", "拼多多退款", "抖音退款")),
        CategoryMeta("side", "闲置/副业", "income", 0xFFCA8A04, listOf("闲鱼卖出", "二手回血", "副业")),
        CategoryMeta("redpacket", "收款转账", "income", 0xFFEF4444, listOf("微信转账", "微信红包", "支付宝收款")),
        CategoryMeta("invest", "理财收益", "income", 0xFF0EA5E9, listOf("余额宝收益", "零钱通收益", "利息")),
        CategoryMeta("bonus", "奖金补贴", "income", 0xFF8B5CF6, listOf("餐补", "返现", "报销", "年终奖")),
        CategoryMeta("other_inc", "其他收入", "income", 0xFF64748B, listOf("其他进账"))
    )

    val ACCOUNT_CHANNELS: List<AccountChannelMeta> = listOf(
        AccountChannelMeta("wechat", "微信零钱", "微", 0xFF07C160, "ewallet"),
        AccountChannelMeta("alipay", "支付宝", "支", 0xFF1677FF, "ewallet"),
        AccountChannelMeta("cmb", "招商银行", "招", 0xFFC8161D, "bank"),
        AccountChannelMeta("icbc", "工商银行", "工", 0xFFB71C1C, "bank"),
        AccountChannelMeta("ccb", "建设银行", "建", 0xFF00529B, "bank"),
        AccountChannelMeta("abc", "农业银行", "农", 0xFF008B6B, "bank"),
        AccountChannelMeta("boc", "中国银行", "中", 0xFFA61C30, "bank"),
        AccountChannelMeta("bocom", "交通银行", "交", 0xFF003F88, "bank"),
        AccountChannelMeta("pingan", "平安银行", "平", 0xFFEA5504, "bank"),
        AccountChannelMeta("psbc", "邮储银行", "邮", 0xFF007A4D, "bank"),
        AccountChannelMeta("cgb", "广发银行", "广", 0xFFB91C1C, "bank"),
        AccountChannelMeta("citic", "中信银行", "信", 0xFFC4161C, "bank"),
        AccountChannelMeta("spdb", "浦发银行", "浦", 0xFF1D4ED8, "bank"),
        AccountChannelMeta("cib", "兴业银行", "兴", 0xFF004B97, "bank"),
        AccountChannelMeta("cmbc", "民生银行", "民", 0xFF0284C7, "bank"),
        AccountChannelMeta("ceb", "光大银行", "光", 0xFF6D28D9, "bank"),
        AccountChannelMeta("unionpay", "云闪付", "闪", 0xFFDC2626, "bank"),
        AccountChannelMeta("cash", "现金钱包", "现", 0xFFD97706, "cash")
    )

    val SIM_SCENARIOS: List<SimScenario> = listOf(
        SimScenario("sim_wx_out", "wechat", "com.tencent.mm", "微信", "微信 · 转账支出", "微信转账给好友", "待对方收款 ￥100.00 收款方 张三 完成"),
        SimScenario("sim_wx_in", "wechat", "com.tencent.mm", "微信", "微信 · 转账收入", "微信收款存入零钱", "你已收款 ￥200.00 已存入零钱，可直接消费"),
        SimScenario("sim_zfb_in", "alipay", "com.eg.android.AlipayGphone", "支付宝", "支付宝 · 收款收入", "支付宝到账通知", "支付宝通知 张三通过扫码向你付款 50.00元"),
        SimScenario("sim_zfb_out", "alipay", "com.eg.android.AlipayGphone", "支付宝", "支付宝 · 转账支出", "支付宝转出成功", "转账成功 收款方 李四 -120.00 付款方式 余额宝 完成"),
        SimScenario("sim_meituan", "meituan", "com.sankuai.meituan", "美团", "美团 · 支出", "美团外卖付款", "【美团外卖】支付成功 实付 ¥36.80 优惠立减 ¥8.00，商家：隆江猪脚饭"),
        SimScenario("sim_tb_flash", "taobao_flash", "com.taobao.taobao", "淘宝", "淘宝闪购 · 支出", "淘宝闪购奶茶", "【淘宝闪购】下单成功「霸王茶姬」实付 ¥32.00（支付宝扣款）"),
        SimScenario("sim_douyin_mall", "douyin_mall", "com.ss.android.ugc.aweme.mall", "抖音商城", "抖音商城 · 购物", "抖音商城下单", "【抖音商城】订单支付成功！支付宝扣款 ¥159.00，商品：冬季加绒运动裤"),
        SimScenario("sim_xianyu", "xianyu", "com.taobao.idlefish", "闲鱼", "闲鱼 · 卖出收入", "闲鱼闲置回血", "【闲鱼】买家已确认收货，您售出的「AirPods Pro」钱款 ¥820.00 已打入您的支付宝"),
        SimScenario("sim_hema", "hema", "com.wudaokou.hippo", "盒马", "盒马 · 生鲜饮食", "盒马鲜生配送", "【盒马】支付宝付款成功 ¥86.50，订单：鲜牛奶、草莓与三文鱼切片"),
        SimScenario("sim_sams", "samsclub", "cn.samsclub.app", "山姆会员商店", "山姆 · 商超日用", "Sam's Club 采购", "【山姆会员商店】招商银行尾号8821支付 ¥348.90，商品：烤鸡与抽纸整箱")
    )

    private val DISCOVERY_PALETTE = longArrayOf(
        0xFF0EA5E9, 0xFF7C3AED, 0xFF059669, 0xFFD97706, 0xFFDB2777, 0xFF2563EB, 0xFF0891B2
    )

    fun colorForName(name: String): Long {
        val idx = abs(name.hashCode()) % DISCOVERY_PALETTE.size
        return DISCOVERY_PALETTE[idx]
    }

    fun getBuiltinPlatform(id: String): PlatformMeta? = BUILTIN_PLATFORMS.find { it.id == id }

    fun getCategory(type: String, id: String): CategoryMeta {
        if (type == "transfer") {
            return CategoryMeta("transfer", "账户转账", "transfer", 0xFF6366F1, emptyList())
        }
        val list = if (type == "income") INCOME_CATEGORIES else EXPENSE_CATEGORIES
        return list.find { it.id == id } ?: list.last()
    }

    fun getChannel(id: String): AccountChannelMeta =
        ACCOUNT_CHANNELS.find { it.id == id } ?: ACCOUNT_CHANNELS.last()
}
