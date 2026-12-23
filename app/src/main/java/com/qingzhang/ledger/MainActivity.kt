package com.qingzhang.ledger

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.qingzhang.ledger.data.AutoBannerInfo
import com.qingzhang.ledger.model.AccountEntity
import com.qingzhang.ledger.model.AppCatalog
import com.qingzhang.ledger.model.TransactionEntity
import com.qingzhang.ledger.ui.*
import com.qingzhang.ledger.util.PermissionHelper
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repo = QingZhangApp.getRepository(applicationContext)
        setContent {
            QingZhangTheme {
                LedgerRootApp(repo)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LedgerRootApp(repo: com.qingzhang.ledger.data.LedgerRepository) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by repo.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var activeTab by remember { mutableStateOf("ledger") }
    var selectedMonth by remember { mutableStateOf(SimpleDateFormat("yyyy-MM", Locale.CHINA).format(Date())) }
    var permStatus by remember { mutableStateOf(PermissionHelper.checkAll(context)) }

    var showRecordDialog by remember { mutableStateOf(false) }
    var editingTx by remember { mutableStateOf<TransactionEntity?>(null) }
    var showAddAccount by remember { mutableStateOf(false) }
    var selectedAccount by remember { mutableStateOf<AccountEntity?>(null) }
    var showAddRule by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permStatus = PermissionHelper.checkAll(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val smsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permStatus = PermissionHelper.checkAll(context)
        scope.launch { snackbarHostState.showSnackbar(if (granted) "已开启银行动账短信识别与余额自动校准" else "未授予短信权限，可继续使用通知与无障碍监听") }
    }

    val notifPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permStatus = PermissionHelper.checkAll(context)
        scope.launch { snackbarHostState.showSnackbar(if (granted) "已开启入账通知提醒" else "未授予通知权限") }
    }

    val csvImportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes != null) {
                    val targetAcc = state.accounts.firstOrNull()?.id ?: "acc_wechat"
                    val count = repo.importCsvBytes(bytes, targetAcc)
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            if (count > 0) "成功导入 $count 笔微信/支付宝账单并自动识别平台与分类" else "未识别到标准微信/支付宝 CSV 账单格式"
                        )
                    }
                }
            } catch (e: Exception) {
                scope.launch { snackbarHostState.showSnackbar("读取文件失败：${e.message}") }
            }
        }
    }

    val csvExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            try {
                val csv = repo.buildExportCsv()
                context.contentResolver.openOutputStream(uri)?.use { it.write(csv.toByteArray(Charsets.UTF_8)) }
                scope.launch { snackbarHostState.showSnackbar("已成功导出全部账单 CSV") }
            } catch (e: Exception) {
                scope.launch { snackbarHostState.showSnackbar("导出失败：${e.message}") }
            }
        }
    }

    val headerInfo = when (activeTab) {
        "auto" -> "Ledger · 自动记账" to "13大内置平台 + 全平台泛化自动识别"
        "stats" -> "Ledger · 多维统计" to "各 App 消费排行与收支类型洞察"
        "accounts" -> "Ledger · 资产余额" to "跳转同步余额 · 银行短信自动校准"
        else -> "Ledger" to if (permStatus.notificationListenerGranted || permStatus.accessibilityGranted) "Android 实时监听运行中" else "点「自动记账」开启系统监听"
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                title = {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(headerInfo.first, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            val live = permStatus.notificationListenerGranted || permStatus.accessibilityGranted
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (live) IncomeGreen.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Text(
                                    text = if (live) "监听中" else "待授权",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (live) IncomeGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(headerInfo.second, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                actions = {
                    IconButton(onClick = { repo.togglePrivacy() }) {
                        Icon(
                            if (state.privacyMode) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = "隐私模式"
                        )
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Default.Settings, contentDescription = "设置")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { editingTx = null; showRecordDialog = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = Color.White,
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = "记一笔")
            }
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                NavigationBarItem(
                    selected = activeTab == "ledger",
                    onClick = { activeTab = "ledger" },
                    icon = { Icon(Icons.AutoMirrored.Filled.ReceiptLong, contentDescription = "明细") },
                    label = { Text("明细", fontSize = 12.sp) }
                )
                NavigationBarItem(
                    selected = activeTab == "auto",
                    onClick = { activeTab = "auto" },
                    icon = { Icon(Icons.Default.Bolt, contentDescription = "自动记账") },
                    label = { Text("自动记账", fontSize = 12.sp) }
                )
                NavigationBarItem(
                    selected = activeTab == "stats",
                    onClick = { activeTab = "stats" },
                    icon = { Icon(Icons.Default.PieChart, contentDescription = "统计") },
                    label = { Text("统计", fontSize = 12.sp) }
                )
                NavigationBarItem(
                    selected = activeTab == "accounts",
                    onClick = { activeTab = "accounts" },
                    icon = { Icon(Icons.Default.AccountBalanceWallet, contentDescription = "账户") },
                    label = { Text("账户", fontSize = 12.sp) }
                )
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            when (activeTab) {
                "ledger" -> LedgerTab(
                    state = state,
                    selectedMonth = selectedMonth,
                    onMonthChange = { selectedMonth = it },
                    onEditTransaction = { tx -> editingTx = tx; showRecordDialog = true },
                    onGoToAutoTab = { activeTab = "auto" },
                    onOpenBudgetSettings = { showSettings = true }
                )
                "auto" -> AutoCaptureTab(
                    state = state,
                    permStatus = permStatus,
                    selectedMonth = selectedMonth,
                    onOpenNotificationSettings = { PermissionHelper.openNotificationListenerSettings(context) },
                    onOpenAccessibilitySettings = { PermissionHelper.openAccessibilitySettings(context) },
                    onOpenAppDetailsSettings = { PermissionHelper.openAppDetailsSettings(context) },
                    onRequestSmsPermission = { smsLauncher.launch(Manifest.permission.RECEIVE_SMS) },
                    onRequestPostNotificationPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onRequestBatteryWhitelist = { PermissionHelper.requestIgnoreBatteryOptimizations(context) },
                    onToggleAutoDiscover = { repo.setAutoDiscoverEnabled(it) },
                    onTogglePlatform = { id, on -> repo.setPlatformEnabled(id, on) },
                    onToggleDiscoveredApp = { id, on -> repo.setDiscoveredAppEnabled(id, on) },
                    onRunSimulation = { sc ->
                        val res = repo.ingestAutoCapturedText(
                            rawText = sc.rawText,
                            packageName = sc.packageName,
                            appLabel = sc.appLabel,
                            sourceTag = "auto_notif",
                            strictMode = false,
                            showSystemNotification = true,
                            skipDedupForManualTest = true
                        )
                        if (res == null) {
                            scope.launch { snackbarHostState.showSnackbar("已跳过（该平台开关已关闭）") }
                        }
                    },
                    onRunCustomParse = { text ->
                        val res = repo.ingestAutoCapturedText(
                            rawText = text,
                            packageName = null,
                            appLabel = null,
                            sourceTag = "auto_notif",
                            strictMode = false,
                            showSystemNotification = true,
                            skipDedupForManualTest = true
                        )
                        if (res == null) {
                            scope.launch { snackbarHostState.showSnackbar("未能从这句话中识别出有效金额或消费平台") }
                        }
                    },
                    onOpenAddRule = { showAddRule = true },
                    onDeleteRule = { repo.deleteCustomRule(it) }
                )
                "stats" -> StatsTab(state = state, selectedMonth = selectedMonth)
                "accounts" -> AccountsTab(
                    state = state,
                    accessibilityGranted = permStatus.accessibilityGranted,
                    onAddAccount = { showAddAccount = true },
                    onSelectAccount = { selectedAccount = it },
                    onSyncAccountBalance = { acc ->
                        if (!permStatus.accessibilityGranted) {
                            scope.launch {
                                val res = snackbarHostState.showSnackbar(
                                    message = "需先开启「无障碍页面识别」才能在打开钱包余额页时自动读取余额",
                                    actionLabel = "去开启"
                                )
                                if (res == SnackbarResult.ActionPerformed) {
                                    PermissionHelper.openAccessibilitySettings(context)
                                }
                            }
                        } else {
                            val pkgs = PermissionHelper.packagesForChannel(acc.channel)
                            repo.armBalanceSync(acc.id, pkgs)
                            val launched = PermissionHelper.launchTargetChannelApp(context, acc.channel)
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    if (launched) "已跳转至「${acc.name}」，进入服务/钱包/余额页（显示真实数字）将自动同步，120秒内有效"
                                    else "手机上未检测到对应 App，可手动打开银行 App 余额页自动读取或点击账户卡片校准"
                                )
                            }
                        }
                    },
                    onCancelBalanceSync = { repo.cancelBalanceSync() },
                    onLaunchPlatform = { name, pkgs ->
                        val ok = PermissionHelper.launchAnyPackage(context, pkgs)
                        if (!ok) {
                            scope.launch { snackbarHostState.showSnackbar("未在手机上检测到已安装的「$name」App") }
                        }
                    },
                    onImportCsv = { csvImportLauncher.launch(arrayOf("text/*", "application/octet-stream", "*/*")) },
                    onExportCsv = {
                        val today = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date())
                        csvExportLauncher.launch("Ledger_Export_$today.csv")
                    }
                )
            }

            state.lastAutoBanner?.let { banner ->
                AutoCapturedBanner(
                    banner = banner,
                    newTotalBalance = state.totalBalance,
                    privacy = state.privacyMode,
                    onEdit = {
                        val target = state.transactions.find { it.id == banner.txId }
                        repo.dismissBanner()
                        if (target != null) {
                            editingTx = target
                            showRecordDialog = true
                        }
                    },
                    onUndo = {
                        repo.deleteTransaction(banner.txId)
                        repo.dismissBanner()
                        scope.launch { snackbarHostState.showSnackbar("已撤销该笔自动入账，余额已回退") }
                    },
                    onDismiss = { repo.dismissBanner() },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
    }

    if (showRecordDialog) {
        RecordTransactionDialog(
            state = state,
            editing = editingTx,
            onDismiss = { showRecordDialog = false; editingTx = null },
            onSave = { type, amount, catId, appId, accId, toAccId, date, merchant, note ->
                val ed = editingTx
                if (ed != null) {
                    val built = AppCatalog.getBuiltinPlatform(appId)
                    val disc = state.discoveredApps.find { it.id == appId }
                    repo.updateTransaction(
                        ed.copy(
                            type = type, amount = amount, categoryId = catId,
                            appId = appId,
                            appName = built?.name ?: disc?.appName ?: "手动/其他",
                            appBgHex = built?.bgHex ?: disc?.bgHex ?: 0xFF475569,
                            appFgHex = built?.fgHex ?: 0xFFFFFFFF,
                            accountId = accId, toAccountId = toAccId,
                            date = date, merchant = merchant, note = note
                        )
                    )
                } else {
                    repo.addManualTransaction(type, amount, catId, appId, accId, toAccId, date, merchant, note)
                }
                showRecordDialog = false
                editingTx = null
            },
            onDelete = if (editingTx != null) { id ->
                repo.deleteTransaction(id)
                showRecordDialog = false
                editingTx = null
            } else null
        )
    }

    if (showAddAccount) {
        AddAccountDialog(
            onDismiss = { showAddAccount = false },
            onSave = { ch, name, bal, last4, isCredit ->
                repo.addAccount(ch, name, bal, last4, isCredit)
                showAddAccount = false
                scope.launch { snackbarHostState.showSnackbar("已添加账户「$name」，总余额已更新") }
            }
        )
    }

    selectedAccount?.let { acc ->
        AccountDetailDialog(
            account = acc,
            onDismiss = { selectedAccount = null },
            onCalibrate = { newBal ->
                repo.calibrateAccountBalance(acc.id, newBal)
                selectedAccount = null
                scope.launch { snackbarHostState.showSnackbar("余额校准成功") }
            },
            onDelete = {
                val ok = repo.deleteAccount(acc.id)
                selectedAccount = null
                scope.launch { snackbarHostState.showSnackbar(if (ok) "已删除账户" else "至少保留一个资金账户") }
            }
        )
    }

    if (showAddRule) {
        AddCustomRuleDialog(
            onDismiss = { showAddRule = false },
            onSave = { kw, type, cat ->
                repo.addCustomRule(kw, type, cat)
                showAddRule = false
                scope.launch { snackbarHostState.showSnackbar("已添加关键词规则「$kw」") }
            }
        )
    }

    if (showSettings) {
        SettingsDialog(
            currentBudget = state.monthlyBudget,
            onDismiss = { showSettings = false },
            onSaveBudget = { repo.updateBudget(it) },
            onClearTransactions = {
                repo.clearAllTransactionsKeepAccounts()
                showSettings = false
                scope.launch { snackbarHostState.showSnackbar("已清空示例账单，可以开始正式记账了") }
            },
            onResetDemo = {
                repo.resetToDemoData()
                showSettings = false
                scope.launch { snackbarHostState.showSnackbar("已恢复初始演示数据") }
            }
        )
    }
}

@Composable
private fun AutoCapturedBanner(
    banner: AutoBannerInfo,
    newTotalBalance: Double,
    privacy: Boolean,
    onEdit: () -> Unit,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
        shadowElevation = 8.dp
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                    AppBadge(banner.appName.take(1), banner.appBgHex, banner.appFgHex, 30.dp)
                    Column {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("⚡ 已自动记账", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            AppPill(banner.appName, banner.appBgHex, banner.appFgHex, if (banner.type == "income") "收入" else "支出")
                        }
                        Text("${banner.merchant} · ${banner.categoryName}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(
                    text = "${if (banner.type == "income") "+" else "-"}¥${String.format(Locale.CHINA, "%.2f", banner.amount)}",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (banner.type == "income") IncomeGreen else MaterialTheme.colorScheme.onSurface
                )
            }
            Text(banner.reason, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("总余额 ${formatMoney(newTotalBalance, privacy)}", fontSize = 12.sp, color = IncomeGreen, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onEdit, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) { Text("改分类", fontSize = 12.sp) }
                    TextButton(onClick = onUndo, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) { Text("撤销", fontSize = 12.sp, color = ExpenseRed) }
                    TextButton(onClick = onDismiss, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) { Text("关闭", fontSize = 12.sp) }
                }
            }
        }
    }
}
