package com.qingzhang.ledger.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qingzhang.ledger.data.LedgerUiState
import com.qingzhang.ledger.model.AccountEntity
import com.qingzhang.ledger.model.AppCatalog
import com.qingzhang.ledger.model.TransactionEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private fun evalSimpleAmount(raw: String): Double {
    val cleaned = raw.replace(Regex("[^0-9.+-]"), "")
    if (cleaned.isBlank()) return 0.0
    val matches = Regex("[+-]?[0-9]*\\.?[0-9]+").findAll(cleaned).toList()
    if (matches.isEmpty()) return 0.0
    val sum = matches.sumOf { it.value.toDoubleOrNull() ?: 0.0 }
    return if (sum.isFinite() && sum > 0.0) (sum * 100.0).roundToInt() / 100.0 else 0.0
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecordTransactionDialog(
    state: LedgerUiState,
    editing: TransactionEntity?,
    onDismiss: () -> Unit,
    onSave: (
        type: String,
        amount: Double,
        categoryId: String,
        appId: String,
        accountId: String,
        toAccountId: String?,
        date: String,
        merchant: String,
        note: String
    ) -> Unit,
    onDelete: ((String) -> Unit)?
) {
    val today = remember { SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date()) }
    var txType by remember { mutableStateOf(editing?.type ?: "expense") }
    var amountText by remember { mutableStateOf(editing?.amount?.toString() ?: "") }
    var selectedAppId by remember { mutableStateOf(editing?.appId ?: "meituan") }
    var selectedCatId by remember { mutableStateOf(editing?.categoryId ?: "food") }
    var selectedAccId by remember { mutableStateOf(editing?.accountId ?: state.accounts.firstOrNull()?.id ?: "acc_wechat") }
    var selectedToAccId by remember { mutableStateOf(editing?.toAccountId ?: state.accounts.getOrNull(1)?.id ?: selectedAccId) }
    var dateText by remember { mutableStateOf(editing?.date ?: today) }
    var merchantText by remember { mutableStateOf(editing?.merchant ?: "") }
    var noteText by remember { mutableStateOf(editing?.note ?: "") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val cats = if (txType == "income") AppCatalog.INCOME_CATEGORIES else AppCatalog.EXPENSE_CATEGORIES
    LaunchedEffect(txType) {
        if (txType != "transfer" && cats.none { it.id == selectedCatId }) {
            selectedCatId = cats.first().id
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 20.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if (editing == null) "手动记一笔" else "编辑账单", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (editing != null && onDelete != null) {
                            TextButton(onClick = { onDelete(editing.id) }) {
                                Text("删除", color = ExpenseRed, fontSize = 13.sp)
                            }
                        }
                        TextButton(onClick = onDismiss) { Text("关闭", fontSize = 13.sp) }
                    }
                }

                // Type Tabs
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("expense" to "支出", "income" to "收入", "transfer" to "账户转账").forEach { (k, label) ->
                        FilterChip(
                            selected = txType == k,
                            onClick = { txType = k },
                            label = { Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Amount Input + Quick Chips
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it; errorMsg = null },
                    label = { Text("金额（元，支持如 18.5+6）") },
                    prefix = { Text("¥ ", fontWeight = FontWeight.Bold, fontSize = 18.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                )

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("15", "25", "38", "50", "100", "200").forEach { v ->
                        SuggestionChip(onClick = { amountText = v }, label = { Text("¥$v", fontSize = 12.sp) })
                    }
                }

                if (txType != "transfer") {
                    // Source App Picker
                    Text(if (txType == "income") "收入来源 App" else "消费支出 App", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val allApps = AppCatalog.BUILTIN_PLATFORMS.map { Triple(it.id, it.name, it.bgHex) } +
                            state.discoveredApps.map { Triple(it.id, it.appName, it.bgHex) } +
                            listOf(Triple("other_app", "手动/其他", AppCatalog.MANUAL_PLATFORM.bgHex))
                        allApps.forEach { (id, name, bg) ->
                            val sel = selectedAppId == id
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.clickable { selectedAppId = id }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(Color(bg)))
                                    Text(name, fontSize = 12.sp, color = if (sel) Color.White else MaterialTheme.colorScheme.onSurface)
                                }
                            }
                        }
                    }

                    // Category Flow Picker
                    Text(if (txType == "income") "收入类型" else "消费类型", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        cats.forEach { cat ->
                            val sel = selectedCatId == cat.id
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.clickable { selectedCatId = cat.id }
                            ) {
                                Text(
                                    text = cat.name,
                                    fontSize = 12.sp,
                                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (sel) Color.White else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }

                // Account Picker
                Text(
                    when (txType) { "transfer" -> "转出账户"; "income" -> "进账账户"; else -> "付款账户" },
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    state.accounts.forEach { acc ->
                        FilterChip(
                            selected = selectedAccId == acc.id,
                            onClick = { selectedAccId = acc.id },
                            label = { Text(acc.name, fontSize = 12.sp) }
                        )
                    }
                }

                if (txType == "transfer") {
                    Text("转入账户", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        state.accounts.forEach { acc ->
                            FilterChip(
                                selected = selectedToAccId == acc.id,
                                onClick = { selectedToAccId = acc.id },
                                label = { Text(acc.name, fontSize = 12.sp) }
                            )
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = dateText,
                        onValueChange = { dateText = it },
                        label = { Text("日期") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    )
                    OutlinedTextField(
                        value = merchantText,
                        onValueChange = { merchantText = it },
                        label = { Text("商家/商品") },
                        singleLine = true,
                        modifier = Modifier.weight(1.2f),
                        shape = RoundedCornerShape(12.dp)
                    )
                }

                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    label = { Text("备注（选填）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )

                if (errorMsg != null) {
                    Text(errorMsg!!, color = ExpenseRed, fontSize = 12.sp)
                }

                Button(
                    onClick = {
                        val amt = evalSimpleAmount(amountText)
                        if (amt <= 0.0) {
                            errorMsg = "请输入大于 0 的金额"
                            return@Button
                        }
                        if (txType == "transfer" && selectedAccId == selectedToAccId) {
                            errorMsg = "转出账户与转入账户不能相同"
                            return@Button
                        }
                        onSave(
                            txType,
                            amt,
                            selectedCatId,
                            selectedAppId,
                            selectedAccId,
                            if (txType == "transfer") selectedToAccId else null,
                            dateText.trim().ifBlank { today },
                            merchantText.trim(),
                            noteText.trim()
                        )
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(if (editing == null) "确认入账" else "保存修改", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun AddAccountDialog(
    onDismiss: () -> Unit,
    onSave: (channel: String, name: String, balance: Double, last4: String, isCredit: Boolean) -> Unit
) {
    var channel by remember { mutableStateOf("ccb") }
    var name by remember { mutableStateOf("建设银行储蓄卡") }
    var balanceText by remember { mutableStateOf("5000.00") }
    var last4 by remember { mutableStateOf("") }
    var isCredit by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加资金账户", fontWeight = FontWeight.Bold, fontSize = 17.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text("选择账户渠道", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AppCatalog.ACCOUNT_CHANNELS.forEach { ch ->
                        FilterChip(
                            selected = channel == ch.id,
                            onClick = {
                                channel = ch.id
                                name = if (ch.group == "bank") "${ch.name}储蓄卡" else ch.name
                            },
                            label = { Text(ch.name, fontSize = 12.sp) }
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("账户名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = balanceText,
                    onValueChange = { balanceText = it },
                    label = { Text("当前余额（元）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (AppCatalog.getChannel(channel).group == "bank") {
                    OutlinedTextField(
                        value = last4,
                        onValueChange = { if (it.length <= 4) last4 = it },
                        label = { Text("银行卡后4位（用于自动匹配短信）") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text("是否为信用欠款账户（如信用卡/花呗）", fontSize = 12.sp)
                    Switch(checked = isCredit, onCheckedChange = { isCredit = it })
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                val bal = balanceText.toDoubleOrNull() ?: 0.0
                onSave(channel, name.trim(), bal, last4.trim(), isCredit)
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
fun AccountDetailDialog(
    account: AccountEntity,
    onDismiss: () -> Unit,
    onCalibrate: (Double) -> Unit,
    onDelete: () -> Unit
) {
    var balText by remember { mutableStateOf(String.format(Locale.CHINA, "%.2f", account.balance)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(account.name, fontWeight = FontWeight.Bold, fontSize = 17.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(account.subLabel, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = balText,
                    onValueChange = { balText = it },
                    label = { Text("校准实际余额（元）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                balText.toDoubleOrNull()?.let { onCalibrate(it) }
            }) { Text("保存校准") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDelete) { Text("删除账户", color = ExpenseRed) }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddCustomRuleDialog(
    onDismiss: () -> Unit,
    onSave: (keyword: String, type: String, categoryId: String) -> Unit
) {
    var ruleType by remember { mutableStateOf("expense") }
    var keyword by remember { mutableStateOf("") }
    var catId by remember { mutableStateOf("food") }
    val cats = if (ruleType == "income") AppCatalog.INCOME_CATEGORIES else AppCatalog.EXPENSE_CATEGORIES

    LaunchedEffect(ruleType) {
        if (cats.none { it.id == catId }) catId = cats.first().id
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加自定义分类规则", fontWeight = FontWeight.Bold, fontSize = 16.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = ruleType == "expense", onClick = { ruleType = "expense" }, label = { Text("支出规则") })
                    FilterChip(selected = ruleType == "income", onClick = { ruleType = "income" }, label = { Text("收入规则") })
                }
                OutlinedTextField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    label = { Text("关键词（如：猫粮、星巴克、山姆）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("自动归类为", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    cats.forEach { c ->
                        FilterChip(selected = catId == c.id, onClick = { catId = c.id }, label = { Text(c.name, fontSize = 12.sp) })
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { if (keyword.isNotBlank()) onSave(keyword.trim(), ruleType, catId) }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
fun SettingsDialog(
    currentBudget: Double,
    onDismiss: () -> Unit,
    onSaveBudget: (Double) -> Unit,
    onClearTransactions: () -> Unit,
    onResetDemo: () -> Unit
) {
    var budgetText by remember { mutableStateOf(String.format(Locale.CHINA, "%.0f", currentBudget)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("预算与数据管理", fontWeight = FontWeight.Bold, fontSize = 17.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = budgetText,
                    onValueChange = { budgetText = it },
                    label = { Text("每月消费预算（元）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                OutlinedButton(
                    onClick = onClearTransactions,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("清空示例账单（保留账户开始正式使用）", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = onResetDemo,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, ExpenseRed)
                ) {
                    Text("恢复初始演示数据", color = ExpenseRed, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                budgetText.toDoubleOrNull()?.let { onSaveBudget(it) }
                onDismiss()
            }) { Text("保存预算") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}
