package com.qingzhang.ledger.util

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.qingzhang.ledger.service.TransactionAccessibilityService
import com.qingzhang.ledger.service.TransactionNotificationListenerService

data class AndroidPermissionStatus(
    val notificationListenerGranted: Boolean,
    val accessibilityGranted: Boolean,
    val smsGranted: Boolean,
    val postNotificationGranted: Boolean,
    val batteryOptimizationIgnored: Boolean
)

object PermissionHelper {

    private val CHANNEL_PACKAGES: Map<String, List<String>> = mapOf(
        "wechat" to listOf("com.tencent.mm"),
        "alipay" to listOf("com.eg.android.AlipayGphone"),
        "cmb" to listOf("cmb.pb", "com.cmbchina.ccd.pluto.cmbActivity"),
        "icbc" to listOf("com.icbc", "com.icbc.im"),
        "ccb" to listOf("com.chinamworld.main", "com.ccb.longzhifu"),
        "abc" to listOf("com.android.bankabc"),
        "boc" to listOf("com.chinamworld.bocmbci"),
        "bocom" to listOf("com.bankcomm.Bankcomm"),
        "pingan" to listOf("com.pingan.paces.ccms"),
        "psbc" to listOf("com.yitong.mbank.psbc"),
        "cgb" to listOf("com.cgbchina.xpt"),
        "citic" to listOf("com.ecitic.bank.mobile"),
        "spdb" to listOf("cn.com.spdb.mobilebank.per"),
        "cib" to listOf("com.cib.cibmb"),
        "cmbc" to listOf("cn.com.cmbc.newmbank"),
        "ceb" to listOf("com.cebbank.mobile.cemb"),
        "unionpay" to listOf("com.unionpay")
    )

    fun packagesForChannel(channel: String): List<String> = CHANNEL_PACKAGES[channel].orEmpty()

    fun launchTargetChannelApp(context: Context, channel: String): Boolean {
        return launchAnyPackage(context, packagesForChannel(channel))
    }

    fun launchAnyPackage(context: Context, packages: List<String>): Boolean {
        val pm = context.packageManager
        for (pkg in packages) {
            try {
                val launch = pm.getLaunchIntentForPackage(pkg)
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launch)
                    return true
                }
            } catch (_: Exception) {
            }
        }
        return false
    }

    fun checkAll(context: Context): AndroidPermissionStatus {
        return AndroidPermissionStatus(
            notificationListenerGranted = isNotificationListenerEnabled(context),
            accessibilityGranted = isAccessibilityEnabled(context),
            smsGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED,
            postNotificationGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            } else true,
            batteryOptimizationIgnored = isIgnoringBatteryOptimizations(context)
        )
    }

    fun isNotificationListenerEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
        val target = ComponentName(context, TransactionNotificationListenerService::class.java).flattenToString()
        return enabled.split(":").any { it.equals(target, ignoreCase = true) || it.contains(context.packageName) }
    }

    fun isAccessibilityEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val target = ComponentName(context, TransactionAccessibilityService::class.java).flattenToString()
        return enabled.split(":").any {
            it.equals(target, ignoreCase = true) || it.contains(TransactionAccessibilityService::class.java.simpleName)
        }
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun openNotificationListenerSettings(context: Context) {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        context.startActivity(intent)
    }

    fun openAccessibilitySettings(context: Context) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        context.startActivity(intent)
    }

    fun openAppDetailsSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        context.startActivity(intent)
    }

    fun requestIgnoreBatteryOptimizations(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(fallback)
        }
    }
}
