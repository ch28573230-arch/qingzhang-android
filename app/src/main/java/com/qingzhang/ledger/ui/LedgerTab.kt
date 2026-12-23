package com.qingzhang.ledger.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingzhang.ledger.data.LedgerUiState
import com.qingzhang.ledger.model.AppCatalog
import com.qingzhang.ledger.model.TransactionEntity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun LedgerTab(
    state: LedgerUiState,
    selectedMonth: String,
    onMonthChange: (String) -> Unit,
    onEditTransaction: (TransactionEntity) -> Unit,
    onGoToAutoTab: () -> Unit,
    onOpenBudgetSettings: () -> Unit
) {
    var filterType by remember { mutableStateOf("all") }
    var filterAppId by remember { mutableStateOf("all") }
    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    val todayStr = remember { SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date()) }
    val monthTxs = remember(state.transactions, selectedMonth) {
        state.transactions.filter { it.date.startsWith(selectedMonth) }
    }
    val todayExpense = remember(state.transactions, todayStr) {
        state.transactions.filter { it.date == todayStr && it.type == "expense" }.sumOf { it.amount }
    }
    val monthExpense = remember(monthTxs) { monthTxs.filter { it.type == "expense" }.sumOf { it.amount } }
    val monthIncome = remember(monthTxs) { monthTxs.filter { it.type == "income" }.sumOf { it.amount } }

    val filtered = remember(monthTxs, filterType, filterAppId, searchQuery) {
        val q = searchQuery.trim().lowercase()
        monthTxs.filter { tx ->
            (filterType == "all" || tx.type == filterType) &&
                (filterAppId == "all" || tx.appId == filterAppId) &&
                (q.isEmpty() ||
                    tx.merchant.lowercase().contains(q) ||
                    tx.appName.lowercase().contains(q) ||
                    tx.note.lowercase().contains(q) ||
                    AppCatalog.getCategory(tx.type, tx.categoryId).name.lowercase().contains(q))
        }
    }

    val grouped = remember(filtered) {
        filtered.groupBy { it.date }.toList().sortedByDescending { it.first }
    }

    val accMap = remember(state.accounts) { state.accounts.associateBy { it.id } }
    val enabledCount = state.enabledApps.values.count { it } + state.discoveredApps.count { it.enabled }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Hero Total Balance Card
        item {
            val budget = state.monthlyBudget.coerceAtLeast(1.0)
            val progress = (monthExpense / budget).toFloat().coerceIn(0f, 1f)
            val overBudget = monthExpense > budget
            val barColor = when {
                overBudget -> ExpenseRed
                progress >= 0.8f -> WarnAmber
                else -> MaterialTheme.colorScheme.primary
            }

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("全账户总余额", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Surface(
                                    shape = RoundedCornerShape(99.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier.clickable { onGoToAutoTab() }
                                ) {
                                    Text(
                                        text = if (state.autoDiscoverEnabled) "⚡ ${enabledCount}+全平台识别" else "⚡ 监控 $enabledCount 个App",
                                        fontSize = 11.sp,
                                        color = IncomeGreen,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = formatMoney(state.totalBalance, state.privacyMode),
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        FilledTonalButton(
                            onClick = onGoToAutoTab,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("自动记账", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                    Row(modifier = Modifier.fillMaxWidth()) {
                        KpiCell("今日花销", formatMoney(todayExpense, state.privacyMode), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                        KpiCell("${selectedMonth.takeLast(2).toIntOrNull() ?: 12}月支出", formatMoney(monthExpense, state.privacyMode), MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                        KpiCell("${selectedMonth.takeLast(2).toIntOrNull() ?: 12}月收入", formatMoney(monthIncome, state.privacyMode), IncomeGreen, Modifier.weight(1f))
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "本月预算 ${formatMoney(budget, state.privacyMode)}（点击调整）",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.clickable { onOpenBudgetSettings() }
                            )
                            Text(
                                text = if (overBudget) "超支 ${formatMoney(monthExpense - budget, state.privacyMode)}"
                                else "剩余 ${formatMoney(budget - monthExpense, state.privacyMode)}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = barColor
                            )
                        }
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(7.dp)
                                .clip(RoundedCornerShape(99.dp)),
                            color = barColor,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    }
                }
            }
        }

        // 2. Month Switcher + Type Filter + Search
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { onMonthChange(shiftYearMonth(selectedMonth, -1)) }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Default.ChevronLeft, contentDescription = "上月", modifier = Modifier.size(18.dp))
                            }
                            Text(formatMonthZh(selectedMonth), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            IconButton(onClick = { onMonthChange(shiftYearMonth(selectedMonth, 1)) }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Default.ChevronRight, contentDescription = "下月", modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        listOf("all" to "全部", "expense" to "支出", "income" to "收入").forEach { (k, label) ->
                            FilterChip(
                                selected = filterType == k,
                                onClick = { filterType = k },
                                label = { Text(label, fontSize = 12.sp) }
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier
                                .size(34.dp)
                                .clickable {
                                    showSearch = !showSearch
                                    if (!showSearch) searchQuery = ""
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.Search,
                                    contentDescription = "搜索",
                                    tint = if (showSearch) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                if (showSearch) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("搜索 App（美团/抖音/闲鱼/盒马/山姆）、分类或商家...", fontSize = 13.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )
                }

                // Horizontal Source-App Filter Strip (all 13 built-in + auto-discovered apps)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AppFilterPill(
                        label = "全部 App",
                        dotHex = null,
                        selected = filterAppId == "all",
                        onClick = { filterAppId = "all" }
                    )
                    AppCatalog.BUILTIN_PLATFORMS.forEach { p ->
                        AppFilterPill(
                            label = p.name,
                            dotHex = p.bgHex,
                            selected = filterAppId == p.id,
                            onClick = { filterAppId = p.id }
                        )
                    }
                    state.discoveredApps.forEach { d ->
                        AppFilterPill(
                            label = d.appName,
                            dotHex = d.bgHex,
                            selected = filterAppId == d.id,
                            onClick = { filterAppId = d.id }
                        )
                    }
                }
            }
        }

        // 3. Daily Grouped Transactions
        if (grouped.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("暂无符合条件的账单记录", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                        Text("开启「自动记账」或点底部「+」开始记录每日花销", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        } else {
            grouped.forEach { (dateStr, items) ->
                val dayExp = items.filter { it.type == "expense" }.sumOf { it.amount }
                val dayInc = items.filter { it.type == "income" }.sumOf { it.amount }
                item(key = "day_$dateStr") {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .padding(horizontal = 14.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(formatDayHeaderZh(dateStr, todayStr), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    if (dayExp > 0) {
                                        Text("支 ${formatPlainMoney(dayExp, state.privacyMode)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (dayInc > 0) {
                                        Text("收 ${formatPlainMoney(dayInc, state.privacyMode)}", fontSize = 12.sp, color = IncomeGreen, fontWeight = FontWeight.Medium)
                                    }
                                }
                            }
                            items.forEachIndexed { idx, tx ->
                                if (idx > 0) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 14.dp),
                                        color = MaterialTheme.colorScheme.outline
                                    )
                                }
                                TransactionRowItem(
                                    tx = tx,
                                    accountName = accMap[tx.accountId]?.name.orEmpty(),
                                    toAccountName = tx.toAccountId?.let { accMap[it]?.name },
                                    privacy = state.privacyMode,
                                    onClick = { onEditTransaction(tx) }
                                )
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
private fun KpiCell(label: String, value: String, valueColor: Color, modifier: Modifier) {
    Column(modifier = modifier) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(2.dp))
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = valueColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun AppFilterPill(label: String, dotHex: Long?, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
        modifier = Modifier.clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (dotHex != null) {
                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Color(dotHex)))
            }
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun TransactionRowItem(
    tx: TransactionEntity,
    accountName: String,
    toAccountName: String?,
    privacy: Boolean,
    onClick: () -> Unit
) {
    val cat = AppCatalog.getCategory(tx.type, tx.categoryId)
    val dirSuffix = when (tx.type) { "expense" -> "支出"; "income" -> "收入"; else -> "转账" }
    val accDisplay = if (tx.type == "transfer" && toAccountName != null) "$accountName → $toAccountName" else accountName

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box {
            AppBadge(
                shortLabel = tx.appName.take(1),
                bgHex = tx.appBgHex,
                fgHex = tx.appFgHex,
                size = 38.dp
            )
            if (tx.source.startsWith("auto")) {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .align(Alignment.BottomEnd)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Bolt, contentDescription = "自动识别", tint = Color.White, modifier = Modifier.size(11.dp))
                }
            }
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = tx.merchant.ifBlank { cat.name },
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = cat.name,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                }
                Text(
                    text = "${tx.appName}$dirSuffix${if (accDisplay.isNotBlank()) " · $accDisplay" else ""}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Column(horizontalAlignment = Alignment.End) {
            val amtText = when (tx.type) {
                "expense" -> "-${formatPlainMoney(tx.amount, privacy)}"
                "income" -> "+${formatPlainMoney(tx.amount, privacy)}"
                else -> formatPlainMoney(tx.amount, privacy)
            }
            val amtColor = when (tx.type) {
                "income" -> IncomeGreen
                "transfer" -> MaterialTheme.colorScheme.onSurfaceVariant
                else -> MaterialTheme.colorScheme.onSurface
            }
            Text(amtText, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = amtColor)
            Text(tx.time, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

fun shiftYearMonth(ym: String, delta: Int): String {
    val parts = ym.split("-")
    val y = parts.getOrNull(0)?.toIntOrNull() ?: 2026
    val m = parts.getOrNull(1)?.toIntOrNull() ?: 12
    val cal = Calendar.getInstance().apply {
        set(Calendar.YEAR, y)
        set(Calendar.MONTH, m - 1)
        set(Calendar.DAY_OF_MONTH, 1)
        add(Calendar.MONTH, delta)
    }
    return String.format(Locale.CHINA, "%04d-%02d", cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)
}

fun formatMonthZh(ym: String): String {
    val parts = ym.split("-")
    return "${parts.getOrNull(0) ?: "2026"}年${parts.getOrNull(1)?.toIntOrNull() ?: 12}月"
}

private fun formatDayHeaderZh(dateStr: String, todayStr: String): String {
    if (dateStr == todayStr) return "今天 · ${dateStr.substring(5).replace('-', '月')}日"
    return try {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
        val dt = sdf.parse(dateStr) ?: return dateStr
        val cal = Calendar.getInstance().apply { time = dt }
        val wk = arrayOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")[cal.get(Calendar.DAY_OF_WEEK) - 1]
        "${cal.get(Calendar.MONTH) + 1}月${cal.get(Calendar.DAY_OF_MONTH)}日 · $wk"
    } catch (_: Exception) {
        dateStr
    }
}
