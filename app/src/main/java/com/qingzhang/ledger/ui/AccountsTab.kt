package com.qingzhang.ledger.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qingzhang.ledger.data.LedgerUiState
import com.qingzhang.ledger.model.AccountEntity
import com.qingzhang.ledger.model.AppCatalog

@Composable
fun AccountsTab(
    state: LedgerUiState,
    accessibilityGranted: Boolean,
    onAddAccount: () -> Unit,
    onSelectAccount: (AccountEntity) -> Unit,
    onSyncAccountBalance: (AccountEntity) -> Unit,
    onCancelBalanceSync: () -> Unit,
    onLaunchPlatform: (String, List<String>) -> Unit,
    onImportCsv: () -> Unit,
    onExportCsv: () -> Unit
) {
    val ewallets = state.accounts.filter { AppCatalog.getChannel(it.channel).group == "ewallet" }
    val banks = state.accounts.filter { AppCatalog.getChannel(it.channel).group == "bank" }
    val cash = state.accounts.filter { AppCatalog.getChannel(it.channel).group == "cash" }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Active Opt-In Balance Sync Status Banner
        state.pendingBalanceSync?.let { pending ->
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("⚡ 正在等待同步「${pending.accountName}」余额", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text("打开对应 App 的服务/钱包/零钱/余额页（如显示 **** 请点开小眼睛），120秒内本机自动同步", fontSize = 12.sp, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        TextButton(onClick = onCancelBalanceSync) { Text("取消", fontSize = 12.sp) }
                    }
                }
            }
        }

        // Total Net Worth Card
        item {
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
                        Column {
                            Text("总余额（净资产）", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                formatMoney(state.totalBalance, state.privacyMode),
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Button(
                            onClick = onAddAccount,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text("+ 添加账户", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                    Row(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("总资产", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(formatMoney(state.totalAssets, state.privacyMode), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("信用/待还负债", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                formatMoney(state.totalLiabilities, state.privacyMode),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (state.totalLiabilities > 0) ExpenseRed else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }

        // Transparent Explanation of Platform Jump & On-Device Balance Sync
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = if (accessibilityGranted) "⚡ 本机余额联动已就绪（无障碍已开启）" else "💡 跳转第三方 App 同步余额说明",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "微信/支付宝/银行未开放服务端余额读取 API。点击下方账户的「同步余额」会直接跳转对应 App，打开余额页即可在手机本地离线读取并更新总余额（同时支持从银行动账短信自动校准余额），绝不索取密码。",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 17.sp
                    )
                }
            }
        }

        // Import & Export CSV Cards
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.weight(1f).clickable { onImportCsv() }
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("导入微信/支付宝账单", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(2.dp))
                        Text("选择本地 CSV 自动解析", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.weight(1f).clickable { onExportCsv() }
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("导出全部账单 CSV", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(2.dp))
                        Text("含来源App与消费类型", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        if (ewallets.isNotEmpty()) {
            item { AccountGroupCard("微信 / 支付宝账户", ewallets, state.privacyMode, true, onSelectAccount, onSyncAccountBalance) }
        }
        if (banks.isNotEmpty()) {
            item { AccountGroupCard("银行卡账户（支持短信与跳转同步）", banks, state.privacyMode, true, onSelectAccount, onSyncAccountBalance) }
        }
        if (cash.isNotEmpty()) {
            item { AccountGroupCard("现金与其他账户", cash, state.privacyMode, false, onSelectAccount, onSyncAccountBalance) }
        }

        // Quick Jump to Installed Platforms to view orders / export bills
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("一键跳转第三方平台查看订单 / 余额", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppCatalog.BUILTIN_PLATFORMS.forEach { p ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.clickable { onLaunchPlatform(p.name, p.packages) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    AppBadge(p.shortLabel, p.bgHex, p.fgHex, 22.dp)
                                    Text(p.name, fontSize = 12.sp, fontWeight = FontWeight.Medium)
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
private fun AccountGroupCard(
    title: String,
    accounts: List<AccountEntity>,
    privacy: Boolean,
    supportsAppJumpSync: Boolean,
    onSelect: (AccountEntity) -> Unit,
    onSync: (AccountEntity) -> Unit
) {
    val subTotal = accounts.sumOf { it.balance }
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
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("$title (${accounts.size})", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text("小计 ${formatMoney(subTotal, privacy)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            accounts.forEachIndexed { idx, acc ->
                if (idx > 0) HorizontalDivider(modifier = Modifier.padding(horizontal = 14.dp), color = MaterialTheme.colorScheme.outline)
                val ch = AppCatalog.getChannel(acc.channel)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(acc) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AppBadge(ch.shortLabel, ch.colorHex, 0xFFFFFFFF, 36.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(acc.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(acc.subLabel, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            formatMoney(acc.balance, privacy),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (acc.balance < 0) ExpenseRed else MaterialTheme.colorScheme.onSurface
                        )
                        if (supportsAppJumpSync) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.clickable { onSync(acc) }
                            ) {
                                Text(
                                    text = "跳转同步余额",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        } else {
                            Text("点击校准", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
