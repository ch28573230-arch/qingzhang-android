package com.qingzhang.ledger.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

val IncomeGreen = Color(0xFF16A34A)
val ExpenseRed = Color(0xFFDC2626)
val WarnAmber = Color(0xFFD97706)

private val LightColors = lightColorScheme(
    primary = Color(0xFF2563EB),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF1E3A8A),
    secondary = Color(0xFFE2E8F0),
    onSecondary = Color(0xFF0F172A),
    background = Color(0xFFF4F6FA),
    onBackground = Color(0xFF0F172A),
    surface = Color.White,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF64748B),
    outline = Color(0xFFE2E8F0),
    error = Color(0xFFDC2626),
    onError = Color.White
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF3B82F6),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF1E3A8A),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = Color(0xFF1E293B),
    onSecondary = Color(0xFFF8FAFC),
    background = Color(0xFF0B1120),
    onBackground = Color(0xFFF8FAFC),
    surface = Color(0xFF111827),
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = Color(0xFF1E293B),
    onSurfaceVariant = Color(0xFF94A3B8),
    outline = Color(0xFF2B3548),
    error = Color(0xFFEF4444),
    onError = Color.White
)

@Composable
fun QingZhangTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}

fun formatMoney(amount: Double, privacy: Boolean, showPlus: Boolean = false): String {
    if (privacy) return "****"
    val nf = NumberFormat.getNumberInstance(Locale.CHINA).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }
    val formatted = nf.format(abs(amount))
    return when {
        amount < 0 -> "-¥$formatted"
        showPlus && amount > 0 -> "+¥$formatted"
        else -> "¥$formatted"
    }
}

fun formatPlainMoney(amount: Double, privacy: Boolean): String {
    if (privacy) return "****"
    val nf = NumberFormat.getNumberInstance(Locale.CHINA).apply {
        minimumFractionDigits = 2
        maximumFractionDigits = 2
    }
    return nf.format(abs(amount))
}

@Composable
fun AppBadge(
    shortLabel: String,
    bgHex: Long,
    fgHex: Long,
    size: Dp = 38.dp
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(if (size >= 36.dp) 11.dp else 8.dp))
            .background(Color(bgHex)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = shortLabel.take(1),
            color = Color(fgHex),
            fontSize = if (size >= 36.dp) 14.sp else 12.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun AppPill(name: String, bgHex: Long, fgHex: Long, suffix: String = "") {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color(bgHex))
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(
            text = "$name$suffix",
            color = Color(fgHex),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}
