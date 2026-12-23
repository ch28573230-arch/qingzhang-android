package com.qingzhang.ledger.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingzhang.ledger.data.LedgerUiState
import com.qingzhang.ledger.model.AppCatalog
import java.util.Calendar
import java.util.Locale

@Composable
fun StatsTab(
    state: LedgerUiState,
    selectedMonth: String
) {
    var statsType by remember { mutableStateOf("expense") }

    val txs = remember(state.transactions, selectedMonth, statsType) {
        state.transactions.filter { it.type == statsType && it.date.startsWith(selectedMonth) }
    }
    val total = remember(txs) { txs.sumOf { it.amount } }

    // Per-App Ranking
    val appRanking = remember(txs) {
        txs.groupBy { it.appId }
            .map { (_, list) ->
                val sample = list.first()
                AppRankItem(sample.appId, sample.appName, sample.appBgHex, sample.appFgHex, list.sumOf { it.amount }, list.size)
            }
            .sortedByDescending { it.amount }
    }

    // Per-Category Ranking
    val catRanking = remember(txs, statsType) {
        txs.groupBy { it.categoryId }
            .map { (catId, list) ->
                val meta = AppCatalog.getCategory(statsType, catId)
                CatRankItem(catId, meta.name, meta.colorHex, list.sumOf { it.amount }, list.size)
            }
            .sortedByDescending { it.amount }
    }

    // Daily trend buckets (days 1..31 of selectedMonth)
    val dailyTotals = remember(txs, selectedMonth) {
        val parts = selectedMonth.split("-")
        val y = parts.getOrNull(0)?.toIntOrNull() ?: 2026
        val m = parts.getOrNull(1)?.toIntOrNull() ?: 12
        val cal = Calendar.getInstance().apply { set(y, m - 1, 1) }
        val maxDays = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        val byDay = txs.groupBy { it.date.takeLast(2).toIntOrNull() ?: 1 }
        (1..maxDays).map { d -> d to (byDay[d]?.sumOf { it.amount } ?: 0.0) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Type Toggle
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = statsType == "expense",
                    onClick = { statsType = "expense" },
                    label = { Text("支出分析", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                )
                FilterChip(
                    selected = statsType == "income",
                    onClick = { statsType = "income" },
                    label = { Text("收入分析", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                )
            }
        }

        // Daily Trend Bar Chart
        item {
            val primaryColor = if (statsType == "income") IncomeGreen else MaterialTheme.colorScheme.primary
            val mutedBarColor = MaterialTheme.colorScheme.outline
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("${formatMonthZh(selectedMonth)}累计${if (statsType == "expense") "支出" else "收入"}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(formatMoney(total, state.privacyMode), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("共 ${txs.size} 笔", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            val avg = if (dailyTotals.isNotEmpty()) total / dailyTotals.size else 0.0
                            Text("日均 ${formatMoney(avg, state.privacyMode)}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                    ) {
                        val maxV = (dailyTotals.maxOfOrNull { it.second } ?: 0.0).coerceAtLeast(100.0) * 1.15
                        val slotW = size.width / dailyTotals.size.coerceAtLeast(1)
                        val barW = (slotW * 0.58f).coerceIn(4f, 24f)
                        val chartH = size.height - 16f
                        dailyTotals.forEachIndexed { idx, (_, amt) ->
                            val h = if (amt > 0) ((amt / maxV) * chartH).toFloat().coerceAtLeast(6f) else 3f
                            val x = idx * slotW + (slotW - barW) / 2f
                            val y = size.height - h
                            drawRoundRect(
                                color = if (amt > 0) primaryColor else mutedBarColor,
                                topLeft = Offset(x, y),
                                size = Size(barW, h),
                                cornerRadius = CornerRadius(4f, 4f)
                            )
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("1日", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("10日", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("20日", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("${dailyTotals.size}日", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        // Source App Ranking Card
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column {
                        Text("各平台 App ${if (statsType == "expense") "支出" else "收入"}排行", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Text("美团 / 京东 / 拼多多 / 淘宝闪购 / 抖音 / 闲鱼 / 盒马 / 山姆及自动发现平台", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (appRanking.isEmpty()) {
                        Text("本月暂无记录", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        appRanking.forEach { item ->
                            val pct = if (total > 0) (item.amount / total).toFloat() else 0f
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                AppBadge(item.appName.take(1), item.bgHex, item.fgHex, 32.dp)
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("${item.appName} (${item.count}笔)", fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "${formatMoney(item.amount, state.privacyMode)} (${String.format(Locale.CHINA, "%.1f", pct * 100)}%)",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    LinearProgressIndicator(
                                        progress = { pct.coerceIn(0.03f, 1f) },
                                        modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(99.dp)),
                                        color = Color(item.bgHex),
                                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Category Donut Chart + Ranking
        item {
            val emptyRingColor = MaterialTheme.colorScheme.surfaceVariant
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(if (statsType == "expense") "消费类型占比" else "收入类型占比", fontSize = 15.sp, fontWeight = FontWeight.Bold)

                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Box(modifier = Modifier.size(168.dp), contentAlignment = Alignment.Center) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val stroke = Stroke(width = 28f, cap = StrokeCap.Butt)
                                if (catRanking.isEmpty() || total <= 0.0) {
                                    drawArc(color = emptyRingColor, startAngle = 0f, sweepAngle = 360f, useCenter = false, style = stroke)
                                } else {
                                    var start = -90f
                                    catRanking.forEach { c ->
                                        val sweep = ((c.amount / total) * 360.0).toFloat().coerceAtLeast(2f)
                                        drawArc(color = Color(c.colorHex), startAngle = start, sweepAngle = sweep, useCenter = false, style = stroke)
                                        start += sweep
                                    }
                                }
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("共 ${catRanking.size} 类", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(formatMoney(total, state.privacyMode), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    catRanking.forEach { c ->
                        val pct = if (total > 0) (c.amount / total).toFloat() else 0f
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(Color(c.colorHex)))
                                    Text("${c.name} · ${c.count}笔", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                }
                                Text(
                                    "${formatMoney(c.amount, state.privacyMode)} (${String.format(Locale.CHINA, "%.1f", pct * 100)}%)",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            LinearProgressIndicator(
                                progress = { pct.coerceIn(0.03f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(99.dp)),
                                color = Color(c.colorHex),
                                trackColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(72.dp)) }
    }
}

private data class AppRankItem(
    val appId: String,
    val appName: String,
    val bgHex: Long,
    val fgHex: Long,
    val amount: Double,
    val count: Int
)

private data class CatRankItem(
    val id: String,
    val name: String,
    val colorHex: Long,
    val amount: Double,
    val count: Int
)
