package com.qingzhang.ledger.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingzhang.ledger.data.LedgerUiState
import com.qingzhang.ledger.model.AppCatalog
import com.qingzhang.ledger.model.SimScenario
import com.qingzhang.ledger.util.AndroidPermissionStatus

@Composable
fun AutoCaptureTab(
    state: LedgerUiState,
    permStatus: AndroidPermissionStatus,
    selectedMonth: String,
    onOpenNotificationSettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenAppDetailsSettings: () -> Unit,
    onRequestSmsPermission: () -> Unit,
    onRequestPostNotificationPermission: () -> Unit,
    onRequestBatteryWhitelist: () -> Unit,
    onToggleAutoDiscover: (Boolean) -> Unit,
    onTogglePlatform: (String, Boolean) -> Unit,
    onToggleDiscoveredApp: (String, Boolean) -> Unit,
    onRunSimulation: (SimScenario) -> Unit,
    onRunCustomParse: (String) -> Unit,
    onOpenAddRule: () -> Unit,
    onDeleteRule: (String) -> Unit
) {
    var customInput by remember { mutableStateOf("") }

    val monthTxByApp = remember(state.transactions, selectedMonth) {
        state.transactions.filter { it.date.startsWith(selectedMonth) }.groupBy { it.appId }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Real Android System Permission Setup Card + Live Bound Heartbeat
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Android 自动记账权限配置", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            val liveHint = buildString {
                                append("通知服务：")
                                append(if (state.notificationServiceBound) "运行中 ✓" else if (permStatus.notificationListenerGranted) "已授权(待重连)" else "未开启")
                                append(" · 无障碍：")
                                append(if (state.accessibilityServiceBound) "运行中 ✓" else if (permStatus.accessibilityGranted) "已授权(待重连)" else "未开启")
                            }
                            Text(
                                text = liveHint,
                                fontSize = 12.sp,
                                color = if (state.notificationServiceBound || state.accessibilityServiceBound) IncomeGreen else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (!permStatus.notificationListenerGranted || !permStatus.accessibilityGranted) {
                        OutlinedButton(
                            onClick = onOpenAppDetailsSettings,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("遇到「限制性设置」灰掉？点此打开 Ledger 应用信息 → 右上角 ⋮ 允许", fontSize = 12.sp)
                        }
                    }

                    PermissionRow(
                        title = "1. 通知使用权（核心必开）",
                        desc = "监听支付宝/微信/美团/京东/拼多多/淘宝/抖音/闲鱼/盒马/山姆/银行等收支推送",
                        granted = permStatus.notificationListenerGranted,
                        onAction = onOpenNotificationSettings
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    PermissionRow(
                        title = "2. 无障碍页面识别（核心推荐）",
                        desc = "直接识别支付宝转账/收款/付款成功页及淘宝闪购/微信/抖音商城页面，无推送也能记",
                        granted = permStatus.accessibilityGranted,
                        onAction = onOpenAccessibilitySettings
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    PermissionRow(
                        title = "3. 银行动账短信识别（可选）",
                        desc = "自动解析银行卡刷卡扣款、工资入账短信并校准银行卡余额",
                        granted = permStatus.smsGranted,
                        onAction = onRequestSmsPermission
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    PermissionRow(
                        title = "4. 入账通知提醒 + 省电白名单",
                        desc = if (permStatus.postNotificationGranted && permStatus.batteryOptimizationIgnored)
                            "已全部开启，后台监听稳定运行"
                        else "建议开启以防止三星/国产 ROM 杀后台",
                        granted = permStatus.postNotificationGranted && permStatus.batteryOptimizationIgnored,
                        onAction = {
                            if (!permStatus.postNotificationGranted) onRequestPostNotificationPermission()
                            else onRequestBatteryWhitelist()
                        }
                    )
                }
            }
        }

        // 2. Universal Auto-Discovery Master Switch
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text("⚡ 全平台泛化自动识别（新 App 自动发现）", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "除下方 13 个内置平台外，手机上任何其他购物/外卖/出行/银行 App（如得物、小红书、饿了么、唯品会、12306等）只要发生符合条件的支出或收入，都会自动识别 App 名并记录",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                lineHeight = 17.sp
                            )
                        }
                        Switch(checked = state.autoDiscoverEnabled, onCheckedChange = onToggleAutoDiscover)
                    }

                    if (state.discoveredApps.isNotEmpty()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        Text("已自动发现的新平台 (${state.discoveredApps.size})", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        state.discoveredApps.forEach { d ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    AppBadge(d.shortLabel, d.bgHex, 0xFFFFFFFF, 32.dp)
                                    Column {
                                        Text(d.appName, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                        Text(d.packageName, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                Switch(checked = d.enabled, onCheckedChange = { onToggleDiscoveredApp(d.id, it) })
                            }
                        }
                    }
                }
            }
        }

        // 3. Live Interactive Simulator & Custom Sentence Tester
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("实时识别测试器（无需花钱立即验证）", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text("点击任意平台或自己输入一句消费/收款通知，测试自动归类与余额扣减", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    // 2-column grid of preset scenarios
                    AppCatalog.SIM_SCENARIOS.chunked(2).forEach { pair ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { sc ->
                                val meta = sc.appId?.let { AppCatalog.getBuiltinPlatform(it) }
                                val bg = meta?.bgHex ?: 0xFF0EA5E9
                                val fg = meta?.fgHex ?: 0xFFFFFFFF
                                val short = meta?.shortLabel ?: "新"
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { onRunSimulation(sc) }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        AppBadge(short, bg, fg, 28.dp)
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(sc.badge, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(sc.title, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = customInput,
                            onValueChange = { customInput = it },
                            placeholder = { Text("例：【小红书】微信支付 ¥128 买面霜", fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        )
                        Button(
                            onClick = {
                                if (customInput.isNotBlank()) {
                                    onRunCustomParse(customInput.trim())
                                    customInput = ""
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Text("识别", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        // 4. Built-in 13 Platforms Switch Matrix
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("已内置的 13 大核心平台开关", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text("支持美团、京东、拼多多、淘宝、淘宝闪购、抖音、抖音商城、闲鱼、盒马、山姆、微信、支付宝、银行", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(2.dp))
                    AppCatalog.BUILTIN_PLATFORMS.forEachIndexed { idx, p ->
                        if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        val txs = monthTxByApp[p.id].orEmpty()
                        val exp = txs.filter { it.type == "expense" }.sumOf { it.amount }
                        val inc = txs.filter { it.type == "income" }.sumOf { it.amount }
                        val enabled = state.enabledApps[p.id] != false
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            AppBadge(p.shortLabel, p.bgHex, p.fgHex, 34.dp)
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(p.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    Text("本月 ${txs.size} 笔", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                val sub = buildString {
                                    if (exp > 0) append("支 ${formatMoney(exp, state.privacyMode)}")
                                    if (exp > 0 && inc > 0) append(" · ")
                                    if (inc > 0) append("收 ${formatMoney(inc, state.privacyMode)}")
                                    if (isEmpty()) append(p.description)
                                }
                                Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Switch(checked = enabled, onCheckedChange = { onTogglePlatform(p.id, it) })
                        }
                    }
                }
            }
        }

        // 5. Custom Keyword Classification Rules
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("自定义关键词分类规则", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text("命中商家或商品名关键词自动归入指定类型", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        FilledTonalButton(
                            onClick = onOpenAddRule,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(2.dp))
                            Text("添加", fontSize = 12.sp)
                        }
                    }

                    state.customRules.forEach { rule ->
                        val cat = AppCatalog.getCategory(rule.type, rule.categoryId)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "「${rule.keyword}」 → ${cat.name}（${if (rule.type == "income") "收入" else "支出"}）",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                IconButton(onClick = { onDeleteRule(rule.id) }, modifier = Modifier.size(24.dp)) {
                                    Icon(Icons.Default.Close, contentDescription = "删除规则", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        // 6. Recent Auto-Capture Logs
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("最近自动识别日志 (${state.captureLogs.size})", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    if (state.captureLogs.isEmpty()) {
                        Text("暂无捕获记录，点击上方测试按钮或产生消费后将实时显示", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        state.captureLogs.take(8).forEach { log ->
                            val cat = AppCatalog.getCategory(log.type, log.categoryId)
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                            AppPill(log.appName, log.appBgHex, log.appFgHex, if (log.type == "income") "收入" else "支出")
                                            Text(cat.name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                        Text(
                                            text = "${if (log.type == "income") "+" else "-"}¥${String.format("%.2f", log.amount)}",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (log.type == "income") IncomeGreen else MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    Text(log.rawText, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text("${log.reason} · ${log.time}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 7. Live Raw Android Signal Diagnostics (for real-device verification)
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("实时监听诊断（最近接收的原始系统信号）", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text("付款或收到推送后，这里会实时显示 Android 捕获的原始事件与处理结果", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (state.recentRawEvents.isEmpty()) {
                        Text("等待接收通知 / 无障碍页面 / 银行短信事件...", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        state.recentRawEvents.take(8).forEach { ev ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Column(modifier = Modifier.fillMaxWidth().padding(9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("[${ev.source}] ${ev.appLabel}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            text = "${ev.status} · ${ev.time}",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (ev.status.startsWith("已自动") || ev.status.startsWith("已同步")) IncomeGreen else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text(ev.preview, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(72.dp)) }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    desc: String,
    granted: Boolean,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(desc, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 16.sp)
        }
        if (granted) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = IncomeGreen.copy(alpha = 0.14f)
            ) {
                Text(
                    "已开启",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = IncomeGreen,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        } else {
            Button(
                onClick = onAction,
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text("去开启", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
