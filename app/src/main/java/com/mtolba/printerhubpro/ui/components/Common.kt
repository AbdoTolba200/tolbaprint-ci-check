package com.mtolba.printerhubpro.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.ripple.rememberRipple
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.graphics.BitmapFactory
import com.mtolba.printerhubpro.R
import com.mtolba.printerhubpro.model.ConsumableState
import com.mtolba.printerhubpro.model.PaperTelemetryState
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.transportOrProtocolLabel
import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.ReachabilityTruth
import com.mtolba.printerhubpro.model.CapabilityAvailability
import com.mtolba.printerhubpro.model.TrayTelemetryState
import com.mtolba.printerhubpro.model.onlineState
import com.mtolba.printerhubpro.model.paperState
import com.mtolba.printerhubpro.model.parseCapabilityAvailability
import com.mtolba.printerhubpro.model.parseReachabilityTruth
import com.mtolba.printerhubpro.model.parseTrayTelemetryState
import com.mtolba.printerhubpro.model.tonerState
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.log10
import kotlin.math.pow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray

@Composable
fun InkBars(inkLevelsJson: String) {
    val levels = parseInkLevels(inkLevelsJson)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        InkBar(stringResource(R.string.color_black), levels.k, Color.Black)
        InkBar(stringResource(R.string.color_cyan), levels.c, Color(0xFF00B8D4))
        InkBar(stringResource(R.string.color_magenta), levels.m, Color(0xFFD500F9))
        InkBar(stringResource(R.string.color_yellow), levels.y, Color(0xFFFFEA00))
    }
}

@Composable
fun InkBar(label: String, level: Int, color: Color) {
    val hasLevel = level in 0..100
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelSmall)
            Text(
                if (hasLevel) "$level%" else stringResource(R.string.common_unknown),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold
            )
        }
        LinearProgressIndicator(
            progress = { if (hasLevel) level / 100f else 0f },
            modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
            color = if (hasLevel) color else MaterialTheme.colorScheme.outline,
            trackColor = color.copy(alpha = 0.2f),
            strokeCap = androidx.compose.ui.graphics.StrokeCap.Round
        )
    }
}

@Composable
fun TrayStatusBars(trayStatusJson: String) {
    val trays = remember(trayStatusJson) {
        runCatching {
            val arr = JSONArray(trayStatusJson)
            List(arr.length()) { i ->
                val obj = arr.getJSONObject(i)
                TrayDisplayState(
                    source = obj.optString("source", obj.optString("name", "")).ifBlank { "درج غير معروف" },
                    state = obj.optString("state", obj.optString("status", "غير معروف")),
                    levelPercent = obj.optInt("levelPercent", -1)
                )
            }
        }.getOrElse { emptyList() }
    }

    if (trays.isEmpty()) {
        Text(stringResource(R.string.common_unknown), style = MaterialTheme.typography.bodySmall)
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            trays.forEach { tray ->
                val state = parseTrayTelemetryState(tray.state)
                val progress = when {
                    tray.levelPercent in 0..100 -> tray.levelPercent / 100f
                    state == TrayTelemetryState.READY -> 1f
                    state == TrayTelemetryState.LOW -> 0.2f
                    state == TrayTelemetryState.EMPTY -> 0f
                    else -> null
                }
                Column {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(tray.source, style = MaterialTheme.typography.labelSmall)
                        Text(
                            state.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    LinearProgressIndicator(
                        progress = { progress ?: 0f },
                        modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                        color = if (progress == null) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.secondary,
                        trackColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f),
                        strokeCap = androidx.compose.ui.graphics.StrokeCap.Round
                    )
                }
            }
        }
    }
}

private data class TrayDisplayState(
    val source: String,
    val state: String,
    val levelPercent: Int
)

@Composable
fun GoogleCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    icon: ImageVector? = null,
    containerColor: Color? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.98f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "scale"
    )

    val cardModifier = if (onClick != null) {
        modifier.clickable(
            interactionSource = interactionSource,
            indication = rememberRipple(bounded = true, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)),
            onClick = onClick
        )
    } else modifier

    Card(
        modifier = cardModifier
            .fillMaxWidth()
            .scale(scale)
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
            .padding(horizontal = 4.dp),
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(
            containerColor = containerColor ?: MaterialTheme.colorScheme.surfaceContainerLow
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
        )
    ) {
        Column(modifier = Modifier.padding(24.dp)) {
            if (title != null || icon != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.padding(bottom = 20.dp)
                ) {
                    icon?.let {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        colors = listOf(
                                            MaterialTheme.colorScheme.primaryContainer,
                                            MaterialTheme.colorScheme.secondaryContainer,
                                            MaterialTheme.colorScheme.tertiaryContainer
                                        )
                                    ),
                                    alpha = 0.15f
                                )
                                .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.1f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = it,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            title ?: "",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        subtitle?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            content()
        }
    }
}

@Composable
fun ModernInkGauge(
    label: String,
    level: Int,
    color: Color,
    modifier: Modifier = Modifier
) {
    val hasLevel = level in 0..100
    Column(
        modifier = modifier.padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(70.dp)) {
            CircularProgressIndicator(
                progress = { if (hasLevel) level / 100f else 0f },
                modifier = Modifier.fillMaxSize(),
                color = if (hasLevel) color else MaterialTheme.colorScheme.outline,
                strokeWidth = 8.dp,
                trackColor = color.copy(alpha = 0.15f),
                strokeCap = androidx.compose.ui.graphics.StrokeCap.Round
            )
            Text(
                text = if (hasLevel) "$level%" else stringResource(R.string.common_unknown),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun MetricCard(
    modifier: Modifier = Modifier,
    title: String,
    value: String,
    icon: ImageVector,
    unit: String? = null,
    color: Color? = null,
    onClick: (() -> Unit)? = null
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.98f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "scale"
    )

    val cardModifier = if (onClick != null) {
        modifier.clickable(
            interactionSource = interactionSource,
            indication = rememberRipple(bounded = true, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)),
            onClick = onClick
        )
    } else modifier

    Card(
        modifier = cardModifier
            .height(110.dp)
            .scale(scale)
            .padding(horizontal = 4.dp),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color ?: MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
            )
            Column {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = value,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    unit?.let {
                        Text(
                            text = " $it",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 3.dp)
                        )
                    }
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun StateBox(title: String, message: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun InfoLine(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun PrinterCard(
    printer: PrinterDevice,
    selected: Boolean = false,
    isFavorite: Boolean = false,
    expertMode: Boolean,
    onClick: (() -> Unit)? = null,
    onToggleFavorite: (() -> Unit)? = null
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.98f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "scale"
    )

    val clickModifier = if (onClick != null) {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = rememberRipple(bounded = true, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)),
            onClick = onClick
        )
    } else {
        Modifier
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .scale(scale)
            .then(clickModifier)
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
            .padding(vertical = 6.dp),
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f) 
                             else MaterialTheme.colorScheme.surfaceContainerLow
        ),
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary 
                    else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
        )
    ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surface),
                    contentAlignment = Alignment.Center
                ) {
                    PrinterVisual(printer)
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = printer.customName.ifBlank { printer.name },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (expertMode) {
                        Text(
                            text = printer.ip,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = listOf(
                                printer.visualFamilyLabel(),
                                listOf(printer.brandHint, printer.modelHint).filter { it.isNotBlank() }.joinToString(" ").ifBlank { null },
                                printer.preferredProtocolLabel().takeIf { it.isNotBlank() }
                            ).filterNotNull().joinToString(" • "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2
                        )
                    } else {
                        val brandModel = listOf(printer.brandHint, printer.modelHint).filter { it.isNotBlank() }.joinToString(" ")
                        if (brandModel.isNotBlank()) {
                            Text(
                                text = brandModel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    
                    Row(
                        modifier = Modifier.padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatusChip(printer.statusLabel(), printer.onlineState() == PrinterOnlineState.ONLINE)
                        val trust = printer.dataTrustBadge()
                        if (expertMode) {
                            StatusChip(trust.first, trust.second)
                        }
                        if (printer.isBluetoothPrinter()) {
                            Icon(Icons.Rounded.Bluetooth, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                        } else if (printer.isUsbPrinter()) {
                            Icon(Icons.Rounded.Usb, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                        } else if (expertMode) {
                            Icon(Icons.Rounded.Wifi, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }

                if (onToggleFavorite != null) {
                    IconButton(onClick = onToggleFavorite) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                            contentDescription = null,
                            tint = if (isFavorite) Color(0xFFFFB300) else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
    }
}


@Composable
fun JobCard(job: PrintJob, onClick: (() -> Unit)? = null) {
    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
    val status = try {
        JobStatus.valueOf(job.lifecycleState.ifBlank { job.status })
    } catch (e: Exception) {
        try {
            JobStatus.valueOf(job.status)
        } catch (_: Exception) {
            JobStatus.PENDING
        }
    }
    val progressText = if (job.progressPercent >= 0) "${job.progressPercent}%" else "--"
    val sourceText = job.statusSource.ifBlank { "غير معروف" }

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.98f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "scale"
    )

    val cardModifier = if (onClick != null) {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = rememberRipple(bounded = true, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)),
            onClick = onClick
        )
    } else Modifier

    Card(
        modifier = cardModifier
            .fillMaxWidth()
            .scale(scale)
            .padding(vertical = 4.dp),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
    ) {
        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusDot(status)
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(job.documentName, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                Text(
                    "${fmt.format(Date(job.createdAt))} | ${job.transportOrProtocolLabel()} | ${job.fileType.ifBlank { stringResource(R.string.common_unknown) }}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "التقدم: $progressText | المصدر: $sourceText",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (job.message.isNotBlank()) {
                    Text(
                        job.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Text(status.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
fun MiniMetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun StatusChip(text: String, active: Boolean, modifier: Modifier = Modifier) {
    Surface(
        color = if (active) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f) else MaterialTheme.colorScheme.surfaceVariant,
        shape = CircleShape,
        modifier = modifier
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun StatusDot(status: JobStatus) {
    val color = when (status) {
        JobStatus.QUEUED -> Color(0xFFFFB300)
        JobStatus.SUBMITTED -> Color(0xFFFFA000)
        JobStatus.SPOOLING -> Color(0xFFFF8F00)
        JobStatus.PRINTING -> Color(0xFF1E88E5)
        JobStatus.COMPLETED -> Color(0xFF2E7D32)
        JobStatus.CANCELED -> Color(0xFF757575)
        JobStatus.SUCCESS -> Color(0xFF4CAF50)
        JobStatus.UNKNOWN -> Color(0xFFFF9800)
        JobStatus.PENDING -> Color(0xFFFF9800)
        JobStatus.FAILED -> Color(0xFFF44336)
    }
    Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(color))
}

fun formatDate(value: Long): String {
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale("ar", "EG")).format(Date(value))
}

fun formatFileSize(size: Long): String {
    if (size <= 0) return "0 بايت"
    val units = arrayOf("بايت", "كيلوبايت", "ميجابايت", "جيجابايت", "تيرابايت")
    val digitGroups = (log10(size.toDouble()) / log10(1024.0)).toInt()
    return String.format(Locale.US, "%.1f %s", size / 1024.0.pow(digitGroups.toDouble()), units[digitGroups])
}

fun PrinterDevice.statusLabel(): String {
    return when (onlineState()) {
        PrinterOnlineState.ONLINE -> "متصلة"
        PrinterOnlineState.OFFLINE -> "غير متصلة"
        PrinterOnlineState.BUSY -> "مشغولة"
        PrinterOnlineState.DEGRADED -> "أداء منخفض"
        PrinterOnlineState.NOT_REPORTED -> "غير مُبلّغ"
        PrinterOnlineState.UNSUPPORTED -> "غير مدعوم"
        PrinterOnlineState.UNKNOWN -> "غير معروف"
    }
}

fun PrinterDevice.dataTrustBadge(): Pair<String, Boolean> {
    val reachability = parseReachabilityTruth(reachabilityTruth)
    val capability = parseCapabilityAvailability(capabilityTruth)
    return when {
        reachability == ReachabilityTruth.REACHABLE &&
            (capability == CapabilityAvailability.AVAILABLE || capability == CapabilityAvailability.LIMITED) -> {
            "مؤكد" to true
        }
        reachability == ReachabilityTruth.REACHABLE ||
            rawSupported ||
            ippSupported ||
            lpdSupported -> {
            "مرجح" to true
        }
        reachability == ReachabilityTruth.UNREACHABLE ||
            onlineState() == PrinterOnlineState.OFFLINE -> {
            "غير متاح" to false
        }
        else -> {
            "يحتاج فحص" to false
        }
    }
}

@Composable
fun SignalBar(label: String, progress: Float?, text: String) {
    val normalized = progress?.coerceIn(0f, 1f)
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                text.ifBlank { stringResource(R.string.common_unknown) },
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold
            )
        }
        LinearProgressIndicator(
            progress = { normalized ?: 0f },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
            color = when {
                normalized == null -> MaterialTheme.colorScheme.outline
                normalized < 0.2f -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.primary
            },
            trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
            strokeCap = androidx.compose.ui.graphics.StrokeCap.Round
        )
    }
}

@Composable
fun PrinterVisual(printer: PrinterDevice) {
    val imageState = resolvePrinterImage(printer)

    when (imageState) {
        is PrinterImageState.RemoteImage -> {
            RemotePrinterImage(
                imageUrl = imageState.url,
                fallbackResId = imageState.fallbackResId
            )
        }
        is PrinterImageState.LocalImage -> {
            Image(
                painter = painterResource(id = imageState.resId),
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                contentScale = ContentScale.Fit
            )
        }
        PrinterImageState.NoImage -> {
            Box(
                modifier = Modifier.size(48.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Print,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = MaterialTheme.colorScheme.outline
                )
            }
        }
    }
}

@Composable
private fun RemotePrinterImage(
    imageUrl: String,
    fallbackResId: Int?
) {
    val bitmapState = produceState<ImageBitmap?>(initialValue = null, imageUrl) {
        value = loadRemotePrinterBitmap(imageUrl)
    }
    val bitmap = bitmapState.value
    when {
        bitmap != null -> Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            contentScale = ContentScale.Fit
        )
        fallbackResId != null -> Image(
            painter = painterResource(id = fallbackResId),
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            contentScale = ContentScale.Fit
        )
        else -> Box(
            modifier = Modifier.size(48.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Print,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = MaterialTheme.colorScheme.outline
            )
        }
    }
}

private suspend fun loadRemotePrinterBitmap(url: String): ImageBitmap? = withContext(Dispatchers.IO) {
    runCatching {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 2500
            readTimeout = 2500
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "TolbaPrint/4.0")
        }
        connection.inputStream.use { input ->
            BitmapFactory.decodeStream(input)?.asImageBitmap()
        }
    }.getOrNull()
}

fun parseInkLevels(json: String): ParsedInkLevels {

    return try {
        val obj = org.json.JSONObject(json)
        ParsedInkLevels(
            k = obj.optInt("K", obj.optInt("k", -1)),
            c = obj.optInt("C", obj.optInt("c", -1)),
            m = obj.optInt("M", obj.optInt("m", -1)),
            y = obj.optInt("Y", obj.optInt("y", -1))
        )
    } catch (e: Exception) {
        ParsedInkLevels(-1, -1, -1, -1)
    }
}

data class ParsedInkLevels(val k: Int, val c: Int, val m: Int, val y: Int)

fun PrinterDevice.tonerProgress(): Float? {
    val explicitPercent = tonerStatus.replace("%", "").trim().toIntOrNull()?.coerceIn(0, 100)
    if (explicitPercent != null) return explicitPercent / 100f
    return when (tonerState()) {
        ConsumableState.OK -> 1f
        ConsumableState.LOW -> 0.2f
        ConsumableState.EMPTY -> 0f
        else -> null
    }
}

fun PrinterDevice.paperProgress(): Float? {
    return when (paperState()) {
        PaperTelemetryState.READY -> 1f
        PaperTelemetryState.LOW -> 0.2f
        PaperTelemetryState.EMPTY,
        PaperTelemetryState.JAMMED -> 0f
        else -> null
    }
}

@Composable
fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
fun IssueBanner(title: String, body: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(body, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun TolbaPrintLogo(modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(id = R.drawable.tolbaprint_icon),
        contentDescription = "شعار TolbaPrint",
        modifier = modifier
            .size(48.dp)
            .clip(RoundedCornerShape(12.dp))
    )
}

fun PrinterDevice.primaryIssue(): Pair<String, String>? {
    val details = listOf(lastStatusDetails, healthSummary, tonerStatus, paperStatus).joinToString(" ").lowercase(Locale.US)
    return when {
        "jam" in details -> "انحشار ورق" to "يبدو أن هناك انحشار ورق. افتح مسار الورق وأزل الأوراق العالقة ثم أعد المحاولة."
        "cover open" in details || "door open" in details -> "غطاء مفتوح" to "أغلق غطاء الطابعة أو الباب الجانبي بالكامل."
        tonerStatus.equals("Low", true) || tonerStatus.contains("Low", true) -> "الحبر منخفض" to "مستوى الحبر منخفض. جهّز خرطوشة بديلة أو استخدم وضع المسودة/الأبيض والأسود."
        paperStatus.equals("Empty", true) || paperStatus.contains("Empty", true) -> "نفاد الورق" to "الدرج المحدد يبدو فارغًا. أعد تعبئة الورق ثم حدّث حالة الطابعة."
        status.equals("OFFLINE", true) -> "غير متصلة" to "تحقق من الشبكة وطاقة الطابعة ثم حدّث الحالة."
        else -> null
    }
}

fun PrinterDevice.healthProgress(): Float? = when (onlineState()) {
    PrinterOnlineState.ONLINE -> 0.88f
    PrinterOnlineState.BUSY -> 0.7f
    PrinterOnlineState.DEGRADED -> 0.55f
    PrinterOnlineState.OFFLINE -> 0.1f
    else -> null
}

fun PrinterDevice.isUsbPrinter(): Boolean = connectionType.contains("USB", true)
fun PrinterDevice.isBluetoothPrinter(): Boolean = connectionType.contains("BT", true) || connectionType.contains("Bluetooth", true)

fun printerModelDrawable(printer: PrinterDevice): Int {
    val text = listOf(printer.deviceImageHint, printer.catalogModelName, printer.modelHint, printer.brandHint, printer.deviceKind, printer.vendorProfile)
        .joinToString(" ")
        .lowercase(Locale.US)
    
    return when {
        "laserjet" in text || "laser" in text -> R.drawable.printer_model_laser
        "officejet" in text || "ecotank" in text || "ink" in text -> R.drawable.printer_model_inktank
        "imagerunner" in text || "mfp" in text || "multi" in text -> R.drawable.printer_model_mfp
        "pixma" in text || "photo" in text || "color" in text -> R.drawable.printer_model_photo
        "zebra" in text || "label" in text -> R.drawable.printer_model_label
        "thermal" in text || "receipt" in text || "pos" in text -> R.drawable.printer_model_thermal
        "dotmatrix" in text -> R.drawable.printer_model_dotmatrix
        "samsung" in text || "legacy" in text -> R.drawable.printer_model_legacy
        else -> R.drawable.printer_model_laser
    }
}

fun printerModelIcon(printer: PrinterDevice): androidx.compose.ui.graphics.vector.ImageVector {
    val text = listOf(printer.deviceImageHint, printer.catalogModelName, printer.modelHint, printer.brandHint, printer.deviceKind, printer.vendorProfile)
        .joinToString(" ")
        .lowercase(Locale.US)
    
    return when {
        "laserjet" in text || "laser" in text -> Icons.Rounded.Print
        "officejet" in text || "ecotank" in text || "ink" in text -> Icons.Rounded.Print
        "imagerunner" in text || "mfp" in text || "multi" in text -> Icons.Rounded.Print
        "pixma" in text || "photo" in text || "color" in text -> Icons.Rounded.Print
        "zebra" in text || "label" in text -> Icons.Rounded.Print
        "thermal" in text || "receipt" in text || "pos" in text -> Icons.Rounded.Print
        "dotmatrix" in text -> Icons.Rounded.Print
        "samsung" in text || "legacy" in text -> Icons.Rounded.Print
        else -> Icons.Rounded.Print
    }
}
fun PrinterDevice.visualFamilyLabel(): String {
    val text = listOf(deviceImageHint, catalogModelName, modelHint, brandHint, deviceKind, vendorProfile)
        .joinToString(" ")
        .lowercase(Locale.US)
    return when {
        "laserjet" in text || "laser" in text -> "Laser"
        "officejet" in text || "ecotank" in text || "ink" in text -> "Ink / Tank"
        "imagerunner" in text || "mfp" in text || "multi" in text -> "MFP"
        "pixma" in text || "photo" in text || "color" in text -> "Photo / Color"
        "zebra" in text || "label" in text -> "Label"
        "thermal" in text || "receipt" in text || "pos" in text -> "Thermal"
        "dotmatrix" in text -> "Dot Matrix"
        "samsung" in text || "legacy" in text -> "Legacy"
        else -> "Printer"
    }
}

fun PrinterDevice.preferredProtocolLabel(): String {
    return when {
        ippSupported || endpointProtocolGuess.contains("IPP", true) -> "IPP"
        rawSupported || endpointProtocolGuess.contains("RAW", true) -> "RAW"
        lpdSupported || endpointProtocolGuess.contains("LPD", true) -> "LPD"
        isUsbPrinter() -> "USB"
        isBluetoothPrinter() -> "Bluetooth"
        else -> "Auto"
    }
}

sealed class PrinterImageState {
    data class RemoteImage(val url: String, val fallbackResId: Int? = null) : PrinterImageState()
    data class LocalImage(val resId: Int) : PrinterImageState()
    object NoImage : PrinterImageState()
}

fun resolveLocalSupportedImage(printer: PrinterDevice): Int? {
    val text = listOf(printer.deviceImageHint, printer.catalogModelName, printer.modelHint, printer.brandHint, printer.deviceKind, printer.vendorProfile)
        .joinToString(" ")
        .lowercase(Locale.US)
    
    return when {
        "laserjet" in text || "laser" in text -> R.drawable.printer_vector_laser
        "officejet" in text || "ecotank" in text || "ink" in text -> R.drawable.printer_vector_inkjet
        "imagerunner" in text || "mfp" in text || "multi" in text -> R.drawable.printer_vector_mfp
        "pixma" in text || "photo" in text || "color" in text -> R.drawable.printer_vector_photo
        "zebra" in text || "label" in text -> R.drawable.printer_vector_label
        "thermal" in text || "receipt" in text || "pos" in text -> R.drawable.printer_vector_thermal
        "dotmatrix" in text -> R.drawable.printer_vector_dotmatrix
        "samsung" in text || "legacy" in text -> R.drawable.printer_vector_legacy
        else -> null
    }
}

fun resolvePrinterImage(printer: PrinterDevice): PrinterImageState {
    val localRes = resolveLocalSupportedImage(printer)
    if (printer.catalogImageUrl.isNotBlank()) {
        return PrinterImageState.RemoteImage(printer.catalogImageUrl, localRes)
    }
    if (localRes != null) return PrinterImageState.LocalImage(localRes)
    return PrinterImageState.NoImage
}

@Composable
fun MetricPill(label: String, value: String) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
            )
        }
    }
}
