package com.qingzhang.ledger

import com.qingzhang.ledger.engine.BalanceScanResult
import com.qingzhang.ledger.engine.SmartTransactionParser
import com.qingzhang.ledger.model.AccountEntity
import com.qingzhang.ledger.model.CustomRuleEntity
import org.junit.Assert.*
import org.junit.Test

class SmartTransactionParserTest {

    private val accounts = listOf(
        AccountEntity("acc_wechat", "wechat", "微信零钱", "", 2000.0),
        AccountEntity("acc_alipay", "alipay", "支付宝", "", 5000.0),
        AccountEntity("acc_cmb", "cmb", "招商银行储蓄卡", "尾号8821", 20000.0, cardLast4 = "8821")
    )

    @Test
    fun recognizesAll13PlatformsAccurately() {
        val cases = listOf(
            Triple("【美团外卖】支付成功 实付 ¥36.80 优惠立减 ¥8.00，商家：隆江猪脚饭", "meituan", "food"),
            Triple("【小象超市】下单成功 实付 ¥52.60（微信支付）新鲜蔬菜与牛奶", "meituan", "food"),
            Triple("【淘宝闪购】下单成功「霸王茶姬」实付 ¥32.00（支付宝扣款）", "taobao_flash", "food"),
            Triple("【抖音】购买成功团购券「烤肉双人餐」，微信支付实付 ¥138.00", "douyin", "food"),
            Triple("【抖音商城】订单支付成功！支付宝扣款 ¥159.00，商品：冬季加绒运动裤", "douyin_mall", "shopping"),
            Triple("【闲鱼】买家已确认收货，您售出的「AirPods Pro」钱款 ¥820.00 已打入您的支付宝", "xianyu", "side"),
            Triple("【盒马】支付宝付款成功 ¥86.50，订单：鲜牛奶、草莓与三文鱼切片", "hema", "food"),
            Triple("【盒马NB】差价退回 ¥4.20 至支付宝", "hema", "refund"),
            Triple("【Sam's Club山姆】招商银行尾号8821支付 ¥348.90，商品：抽纸整箱与洗衣液", "samsclub", "daily"),
            Triple("【京东】您已成功付款 ¥299.00，招行尾号8821，商品：罗技无线鼠标", "jd", "shopping"),
            Triple("【拼多多】极速退款成功：您的「秋冬袜子礼盒」已退款 ¥29.90 至微信零钱", "pdd", "refund"),
            Triple("【淘宝】买家已付款，支付宝扣款 ¥189.00，商品：冬季加绒卫衣", "taobao", "shopping"),
            Triple("【微信支付】收到好友「王明」转账 ¥200.00，已自动存入微信零钱", "wechat", "redpacket"),
            Triple("【支付宝】您向「高德打车」付款 ¥24.50", "alipay", "transport"),
            Triple("【招商银行】您尾号8821账户收到代发工资入账 +¥12,800.00", "bank", "salary")
        )
        for ((text, expectedApp, expectedCat) in cases) {
            val res = SmartTransactionParser.parse(text, accounts = accounts)
            assertNotNull("Should parse: $text", res)
            assertEquals("Wrong app for: $text", expectedApp, res!!.appId)
            assertEquals("Wrong category for: $text", expectedCat, res.categoryId)
        }
    }

    @Test
    fun stripsPromoDiscountAndExtractsRealPaidAmount() {
        val res = SmartTransactionParser.parse(
            rawText = "【美团外卖】支付成功 原价 ¥44.80 优惠立减 ¥8.00 实付 ¥36.80 鼓励金 ¥1.50 商家：隆江猪脚饭 订单号 2026122399887766",
            packageName = "com.sankuai.meituan",
            appLabel = "美团",
            accounts = accounts
        )
        assertNotNull(res)
        assertEquals(36.8, res!!.amount, 0.01)
        assertEquals("2026122399887766", res.orderId)
    }

    @Test
    fun parsesWeChatTransfersOutInAndRedPacketsAndBlocksFalseTriggers() {
        // 1. WeChat Transfer OUT (split "￥" and "100.00" nodes!)
        val wxOut = SmartTransactionParser.parse(
            rawText = "待对方收款 ￥ 100.00 收款方 张三 完成",
            packageName = "com.tencent.mm",
            appLabel = "微信",
            accounts = accounts
        )
        assertNotNull(wxOut)
        assertEquals("wechat", wxOut!!.appId)
        assertEquals("expense", wxOut.type)
        assertEquals(100.0, wxOut.amount, 0.01)
        assertEquals("social", wxOut.categoryId)
        assertEquals("张三", wxOut.merchant)

        // 1b. WeChat Transfer OUT ("待张三确认收款 ￥ 100.00 完成") — MUST NOT be blocked by "确认收款"!
        val wxOutNamed = SmartTransactionParser.parse(
            rawText = "待张三确认收款 ￥\u00A0100.00 完成",
            packageName = "com.tencent.mm",
            appLabel = "微信",
            accounts = accounts
        )
        assertNotNull("Should parse 待张三确认收款", wxOutNamed)
        assertEquals("wechat", wxOutNamed!!.appId)
        assertEquals("expense", wxOutNamed.type)
        assertEquals(100.0, wxOutNamed.amount, 0.01)
        assertEquals("social", wxOutNamed.categoryId)
        assertEquals("张三", wxOutNamed.merchant)

        // 2. WeChat Transfer IN (after tapping accept: "你已收款" or "已收钱")
        val wxIn = SmartTransactionParser.parse(
            rawText = "你已收款 ￥ 200.00 已存入零钱，可直接消费 收款时间 2026-12-23 12:41",
            packageName = "com.tencent.mm",
            appLabel = "微信",
            accounts = accounts
        )
        assertNotNull(wxIn)
        assertEquals("wechat", wxIn!!.appId)
        assertEquals("income", wxIn.type)
        assertEquals(200.0, wxIn.amount, 0.01)
        assertEquals("redpacket", wxIn.categoryId)

        val wxInYsq = SmartTransactionParser.parse(
            rawText = "已收钱 ￥ 200.00 已存入零钱，可直接消费 查看零钱",
            packageName = "com.tencent.mm",
            appLabel = "微信",
            accounts = accounts
        )
        assertNotNull("Should parse 已收钱", wxInYsq)
        assertEquals("wechat", wxInYsq!!.appId)
        assertEquals("income", wxInYsq.type)
        assertEquals(200.0, wxInYsq.amount, 0.01)
        assertEquals("redpacket", wxInYsq.categoryId)

        // 2b. WeChat Pay collect notification ("微信支付收款20.00元")
        val wxCollect = SmartTransactionParser.parse(
            rawText = "微信支付 微信支付收款20.00元",
            packageName = "com.tencent.mm",
            appLabel = "微信",
            accounts = accounts
        )
        assertNotNull("Should parse 微信支付收款", wxCollect)
        assertEquals("income", wxCollect!!.type)
        assertEquals(20.0, wxCollect.amount, 0.01)

        // 3. WeChat Red Packet IN
        val wxRp = SmartTransactionParser.parse(
            rawText = "张三的红包 恭喜发财 8.88 元 已存入零钱，可直接消费",
            packageName = "com.tencent.mm",
            appLabel = "微信",
            accounts = accounts
        )
        assertNotNull(wxRp)
        assertEquals("income", wxRp!!.type)
        assertEquals(8.88, wxRp.amount, 0.01)

        // 4. MUST REJECT unaccepted incoming transfer ("待你收款 点击确认收款" / "待确认收款 立即退还")
        assertNull(
            SmartTransactionParser.parse(
                rawText = "待你收款 ￥100.00 点击确认收款 1天内未确认将退还给对方",
                packageName = "com.tencent.mm",
                appLabel = "微信",
                accounts = accounts
            )
        )
        assertNull(
            SmartTransactionParser.parse(
                rawText = "待确认收款 ￥100.00 收款 立即退还",
                packageName = "com.tencent.mm",
                appLabel = "微信",
                accounts = accounts
            )
        )

        // 5. MUST REJECT reopening old sent transfer ("对方已收钱" or "重发转账消息")
        assertNull(
            SmartTransactionParser.parse(
                rawText = "对方已收钱 ￥100.00 转账时间 2026-12-23 12:00",
                packageName = "com.tencent.mm",
                appLabel = "微信",
                accounts = accounts
            )
        )
        assertNull(
            SmartTransactionParser.parse(
                rawText = "待张三收款 ￥100.00 1天内对方未收款，将退还给你 重发转账消息",
                packageName = "com.tencent.mm",
                appLabel = "微信",
                accounts = accounts
            )
        )

        // 6. MUST REJECT order list / history pages ("全部订单" / "账单列表")
        assertNull(
            SmartTransactionParser.parse(
                rawText = "我的订单 全部订单 交易成功 ¥189.00 支付成功 ¥36.80",
                packageName = "com.taobao.taobao",
                appLabel = "淘宝",
                accounts = accounts
            )
        )
    }

    @Test
    fun parsesRealAlipayIncomeReceiptsAndTransfersAccuratelyAndBlocksHomeFeed() {
        // Exact Alipay home-screen 消息盒子 preview from user screenshot MUST BE REJECTED!
        assertNull(
            "Alipay home screen 消息盒子 must NOT trigger bookkeeping",
            SmartTransactionParser.parse(
                rawText = "红包 深圳社保卡 电子社保卡 货拉拉-搬家 全部 消息盒子 支付宝青春特权 赚豆乐园打卡提醒 5分钟前 支付助手 收款到账 10.00",
                packageName = "com.eg.android.AlipayGphone",
                appLabel = "支付宝",
                accounts = accounts
            )
        )

        val qrIncome = SmartTransactionParser.parse(
            rawText = "收钱码收款提醒 张三通过扫码向你付款50.00元",
            packageName = "com.eg.android.AlipayGphone",
            appLabel = "支付宝",
            accounts = accounts
        )
        assertNotNull(qrIncome)
        assertEquals("income", qrIncome!!.type)
        assertEquals(50.0, qrIncome.amount, 0.01)

        val arrival = SmartTransactionParser.parse(
            rawText = "支付宝通知 支付宝到账100.00元",
            packageName = "com.eg.android.AlipayGphone",
            appLabel = "支付宝",
            accounts = accounts
        )
        assertNotNull(arrival)
        assertEquals("income", arrival!!.type)
        assertEquals(100.0, arrival.amount, 0.01)

        val transferOutScreen = SmartTransactionParser.parse(
            rawText = "完成 转账成功 收款方 张三 - 100.00 付款方式 余额宝 2026-12-23 12:40 订单号 2026122322001488291",
            packageName = "com.eg.android.AlipayGphone",
            appLabel = "支付宝",
            accounts = accounts
        )
        assertNotNull(transferOutScreen)
        assertEquals("expense", transferOutScreen!!.type)
        assertEquals(100.0, transferOutScreen.amount, 0.01)
        assertEquals("2026122322001488291", transferOutScreen.orderId)
    }

    @Test
    fun extractsBalancesFromRealWeChatAlipayBankScreensAndDetectsMasks() {
        // WeChat 服务 screen ("收付款 钱包 ¥ 1,586.40 金融理财 优惠券") — MUST work even when 优惠券 icon is on page!
        assertEquals(1586.40, SmartTransactionParser.extractBalanceSnapshot("服务 收付款 钱包 ¥\u00A01,586.40 金融理财 理财通 优惠券 美团外卖")!!, 0.01)
        // WeChat 我的零钱 screen with intermediate button labels
        assertEquals(1586.40, SmartTransactionParser.extractBalanceSnapshot("我的零钱 零钱明细 充值 提现 ¥ 1,586.40")!!, 0.01)
        // WeChat reverse XML order (amount before label)
        assertEquals(628.90, SmartTransactionParser.extractBalanceSnapshot("¥628.90 我的零钱 充值 提现")!!, 0.01)
        // WeChat wallet with split "¥" and intermediate text "零钱明细"
        assertEquals(2684.50, SmartTransactionParser.extractBalanceSnapshot("我的零钱 零钱明细 ¥ 2,684.50 充值 提现")!!, 0.01)
        // Alipay 余额(元) with parentheses and button text
        assertEquals(1234.56, SmartTransactionParser.extractBalanceSnapshot("余额(元) 去充值 1,234.56 提现")!!, 0.01)
        // Alipay 余额宝 with 昨日收益 +0.85 that must be ignored!
        assertEquals(8420.80, SmartTransactionParser.extractBalanceSnapshot("余额宝 昨日收益 +0.85 总金额 8,420.80元")!!, 0.01)
        // Bank app with 账面余额(人民币)
        assertEquals(26530.00, SmartTransactionParser.extractBalanceSnapshot("招商银行 账面余额(人民币) 26,530.00")!!, 0.01)
        // Masked balance **** detection
        assertTrue(SmartTransactionParser.extractBalanceResult("我的零钱 **** 零钱通 ****") is BalanceScanResult.Masked)
        // Bank SMS with post-tx balance calibration
        val sms = SmartTransactionParser.parse(
            rawText = "【招商银行】您尾号8821账户支取人民币45.50元，活期余额26,484.50元",
            packageName = "android.sms.bank",
            appLabel = "银行短信",
            accounts = accounts
        )
        assertNotNull(sms)
        assertEquals(45.5, sms!!.amount, 0.01)
        assertEquals(26484.5, sms.reportedBalance!!, 0.01)
    }

    @Test
    fun autoDiscoversNewQualifyingShoppingAppsAndAppliesCustomRules() {
        val dewu = SmartTransactionParser.parse(
            rawText = "您已通过支付宝支付成功 ¥429.00，商品：Nike 跑步鞋",
            packageName = "com.shizhuang.duapp",
            appLabel = "得物",
            accounts = accounts,
            autoDiscoverEnabled = true
        )
        assertNotNull(dewu)
        assertTrue(dewu!!.isAutoDiscovered)
        assertEquals("得物", dewu.appName)

        val rules = listOf(CustomRuleEntity("r1", "猫粮", "expense", "daily"))
        val ruled = SmartTransactionParser.parse(
            rawText = "【京东】微信支付成功 ¥168.00，商品：进口猫粮",
            accounts = accounts,
            customRules = rules
        )
        assertEquals("daily", ruled!!.categoryId)
    }

    @Test
    fun rejectsPromotionalAndOtpNoise() {
        assertNull(SmartTransactionParser.parse("【招商银行】您的验证码为864209，请勿泄露", accounts = accounts))
        assertNull(SmartTransactionParser.parse("【淘宝】大促满200减30优惠券即将到期，点击领取！", accounts = accounts))
        assertNull(SmartTransactionParser.parse("明天中午一起吃饭吧，大概50块钱", packageName = "com.tencent.mm", appLabel = "微信", accounts = accounts))
    }
}
