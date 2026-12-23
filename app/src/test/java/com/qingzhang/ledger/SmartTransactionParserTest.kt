package com.qingzhang.ledger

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
            Triple("【美团外卖】您已通过微信零钱成功支付 ¥36.80，商家：隆江猪脚饭", "meituan", "food"),
            Triple("【淘宝闪购】您下单「霸王茶姬」实付 ¥32.00（支付宝扣款）", "taobao_flash", "food"),
            Triple("【抖音】您已成功购买团购券「烤肉双人餐」，微信支付实付 ¥138.00", "douyin", "food"),
            Triple("【抖音商城】订单支付成功！支付宝扣款 ¥159.00，商品：冬季加绒运动裤", "douyin_mall", "shopping"),
            Triple("【闲鱼】买家已确认收货，您售出的「AirPods Pro」款项 ¥820.00 已到账支付宝", "xianyu", "side"),
            Triple("【盒马】支付宝付款成功 ¥86.50，订单：鲜牛奶、草莓与三文鱼切片", "hema", "food"),
            Triple("【Sam's Club山姆】招商银行尾号8821支付 ¥348.90，商品：抽纸整箱与洗衣液", "samsclub", "daily"),
            Triple("【京东】招商银行尾号8821支付 ¥299.00，商品：罗技无线鼠标", "jd", "shopping"),
            Triple("【拼多多】退款成功通知：您的「秋冬袜子礼盒」已退款 ¥29.90 至微信零钱", "pdd", "refund"),
            Triple("【淘宝】订单支付成功，支付宝扣款 ¥189.00，商品：冬季加绒卫衣", "taobao", "shopping"),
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
    fun parsesRealAlipayIncomeReceiptsAndTransfersAccurately() {
        // 1. Alipay QR code receipt notification: "张三通过扫码向你付款50.00元" (MUST be INCOME, NOT expense!)
        val qrIncome = SmartTransactionParser.parse(
            rawText = "收钱码收款提醒 张三通过扫码向你付款50.00元",
            packageName = "com.eg.android.AlipayGphone",
            appLabel = "支付宝",
            accounts = accounts
        )
        assertNotNull(qrIncome)
        assertEquals("alipay", qrIncome!!.appId)
        assertEquals("income", qrIncome.type)
        assertEquals(50.0, qrIncome.amount, 0.01)
        assertEquals("acc_alipay", qrIncome.accountId)

        // 2. Alipay arrival notification: "支付宝到账100.00元"
        val arrival = SmartTransactionParser.parse(
            rawText = "支付宝通知 支付宝到账100.00元",
            packageName = "com.eg.android.AlipayGphone",
            appLabel = "支付宝",
            accounts = accounts
        )
        assertNotNull(arrival)
        assertEquals("income", arrival!!.type)
        assertEquals(100.0, arrival.amount, 0.01)

        // 3. Alipay transfer received notification: "李四向你转账268.50元"
        val transferIn = SmartTransactionParser.parse(
            rawText = "支付宝 李四向你转账268.50元",
            packageName = "com.eg.android.AlipayGphone",
            appLabel = "支付宝",
            accounts = accounts
        )
        assertNotNull(transferIn)
        assertEquals("income", transferIn!!.type)
        assertEquals(268.5, transferIn.amount, 0.01)

        // 4. Alipay "你已成功收款88.00元"
        val successRecv = SmartTransactionParser.parse(
            rawText = "收款提醒 你已成功收款88.00元",
            packageName = "com.eg.android.AlipayGphone",
            appLabel = "支付宝",
            accounts = accounts
        )
        assertNotNull(successRecv)
        assertEquals("income", successRecv!!.type)
        assertEquals(88.0, successRecv.amount, 0.01)

        // 5. Alipay outgoing transfer screen with "收款方" label and "-100.00" (MUST be EXPENSE, NOT income!)
        val transferOutScreen = SmartTransactionParser.parse(
            rawText = "完成 转账成功 收款方 张三 -100.00 付款方式 余额宝 2026-12-23 12:40 订单号 2026122322001488291",
            packageName = "com.eg.android.AlipayGphone",
            appLabel = "支付宝",
            accounts = accounts
        )
        assertNotNull(transferOutScreen)
        assertEquals("alipay", transferOutScreen!!.appId)
        assertEquals("expense", transferOutScreen.type)
        assertEquals(100.0, transferOutScreen.amount, 0.01)

        // 6. Alipay bill detail income screen with "+320.00" and timestamp (must extract 320.00, not 12:40 or 2026!)
        val billDetailIn = SmartTransactionParser.parse(
            rawText = "账单详情 李四 +320.00 交易成功 转账 2026-12-23 12:40 订单号 2026122322001488999",
            packageName = "com.eg.android.AlipayGphone",
            appLabel = "支付宝",
            accounts = accounts
        )
        assertNotNull(billDetailIn)
        assertEquals("income", billDetailIn!!.type)
        assertEquals(320.0, billDetailIn.amount, 0.01)

        // 7. WeChat transfer received screen: "已收钱 ¥200.00 已存入零钱"
        val wxRecv = SmartTransactionParser.parse(
            rawText = "微信转账 已收钱 ¥200.00 已存入零钱 2026-12-23 12:41",
            packageName = "com.tencent.mm",
            appLabel = "微信",
            accounts = accounts
        )
        assertNotNull(wxRecv)
        assertEquals("wechat", wxRecv!!.appId)
        assertEquals("income", wxRecv.type)
        assertEquals(200.0, wxRecv.amount, 0.01)
    }

    @Test
    fun parsesRealWeChatAlipayAndBankSmsWithBalanceCalibration() {
        val wx = SmartTransactionParser.parse(
            rawText = "微信支付凭证 付款给星巴克 38.00元",
            packageName = "com.tencent.mm",
            appLabel = "微信",
            accounts = accounts
        )
        assertNotNull(wx)
        assertEquals("wechat", wx!!.appId)
        assertEquals("expense", wx.type)
        assertEquals(38.0, wx.amount, 0.01)
        assertEquals("food", wx.categoryId)

        val zfb = SmartTransactionParser.parse(
            rawText = "支付宝交易提醒 你有一笔28.50元的支出",
            packageName = "com.eg.android.AlipayGphone",
            appLabel = "支付宝",
            accounts = accounts
        )
        assertNotNull(zfb)
        assertEquals("alipay", zfb!!.appId)
        assertEquals("expense", zfb.type)
        assertEquals(28.5, zfb.amount, 0.01)

        val bankSms = SmartTransactionParser.parse(
            rawText = "【招商银行】您尾号8821账户支取人民币45.50元，活期余额26,484.50元",
            packageName = "android.sms.bank",
            appLabel = "银行短信",
            accounts = accounts
        )
        assertNotNull(bankSms)
        assertEquals("bank", bankSms!!.appId)
        assertEquals("expense", bankSms.type)
        assertEquals(45.5, bankSms.amount, 0.01)
        assertEquals("acc_cmb", bankSms.accountId)
        assertEquals(26484.5, bankSms.reportedBalance!!, 0.01)
    }

    @Test
    fun extractsWalletBalanceSnapshotsFromScreenText() {
        assertEquals(3218.60, SmartTransactionParser.extractBalanceSnapshot("钱包 我的零钱 ¥3,218.60 充值 提现")!!, 0.01)
        assertEquals(12500.88, SmartTransactionParser.extractBalanceSnapshot("支付宝 余额宝 12,500.88元")!!, 0.01)
        assertEquals(14200.00, SmartTransactionParser.extractBalanceSnapshot("工商银行 可用余额：¥14,200.00")!!, 0.01)
        assertNull(SmartTransactionParser.extractBalanceSnapshot("您的验证码为864209"))
    }

    @Test
    fun autoDiscoversNewQualifyingShoppingApps() {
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
        assertEquals(429.0, dewu.amount, 0.01)

        val xhs = SmartTransactionParser.parse(
            rawText = "【小红书】微信支付成功 ¥128.00 买护肤品",
            accounts = accounts,
            autoDiscoverEnabled = true
        )
        assertNotNull(xhs)
        assertTrue(xhs!!.isAutoDiscovered)
        assertEquals("小红书", xhs.appName)
    }

    @Test
    fun rejectsPromotionalAndOtpNoise() {
        assertNull(SmartTransactionParser.parse("【招商银行】您的验证码为864209，请勿泄露", accounts = accounts))
        assertNull(SmartTransactionParser.parse("【淘宝】大促满200减30优惠券即将到期，点击领取！", accounts = accounts))
        assertNull(SmartTransactionParser.parse("明天中午一起吃饭吧，大概50块钱", packageName = "com.tencent.mm", appLabel = "微信", accounts = accounts))
    }

    @Test
    fun appliesCustomKeywordRulesFirst() {
        val rules = listOf(CustomRuleEntity("r1", "猫粮", "expense", "daily"))
        val res = SmartTransactionParser.parse(
            rawText = "【京东】微信支付成功 ¥168.00，商品：进口猫粮",
            accounts = accounts,
            customRules = rules
        )
        assertNotNull(res)
        assertEquals("daily", res!!.categoryId)
    }
}
