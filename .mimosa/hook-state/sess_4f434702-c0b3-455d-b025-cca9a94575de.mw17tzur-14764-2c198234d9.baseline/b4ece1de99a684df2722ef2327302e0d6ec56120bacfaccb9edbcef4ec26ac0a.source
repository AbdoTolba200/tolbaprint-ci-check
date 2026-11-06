package com.mtolba.printerhubpro.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.BorderStroke
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.onlineState
import com.mtolba.printerhubpro.ui.theme.*

// 1. StatusChip (Overrides Common.kt's simpler version)
@Composable
fun StatusChip(status: String, color: Color, modifier: Modifier = Modifier) {
    Surface(
        color = color.copy(alpha = 0.15f),
        shape = CircleShape,
        modifier = modifier
    ) {
        Text(
            text = status,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = color
        )
    }
}

// 2. TruthBadge
@Composable
fun TruthBadge(level: String, isConfirmed: Boolean, modifier: Modifier = Modifier) {
    val color = if (isConfirmed) ColorSuccessLight else ColorWarningLight
    val icon = if (isConfirmed) Icons.Rounded.CheckCircle else Icons.Rounded.Help
    
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.1f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
        Text(text = level, style = MaterialTheme.typography.labelSmall, color = color, fontWeight = FontWeight.Bold)
    }
}

// 3. PrinterCardSimple
@Composable
fun PrinterCardSimple(
    printer: PrinterDevice,
    selected: Boolean = false,
    onClick: () -> Unit,
    onDetails: (() -> Unit)? = null
) {
    val onlineState = printer.onlineState()
    val statusColor = when(onlineState) {
        PrinterOnlineState.ONLINE -> ColorSuccessLight
        PrinterOnlineState.BUSY -> ColorInfoLight
        PrinterOnlineState.OFFLINE -> ColorErrorLight
        else -> ColorWarningLight
    }
    
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clickable(onClick = onClick),
        shape = TolbaShapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        )
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Visual
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                PrinterVisual(printer)
            }
            
            // Info
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = printer.customName.ifBlank { printer.name },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                val model = listOf(printer.brandHint, printer.modelHint).filter { it.isNotBlank() }.joinToString(" ")
                if (model.isNotBlank()) {
                    Text(
                        text = model,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                
                Row(
                    modifier = Modifier.padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusChip(status = printer.statusLabel(), color = statusColor)
                    if (printer.isBluetoothPrinter()) {
                        Icon(Icons.Rounded.Bluetooth, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    } else if (printer.isUsbPrinter()) {
                        Icon(Icons.Rounded.Usb, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    } else {
                        Icon(Icons.Rounded.Wifi, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    }
                }
            }
            
            // Details Action
            if (onDetails != null) {
                TextButton(onClick = onDetails) {
                    Text("تفاصيل", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

// 4. DiagnosticRow
@Composable
fun DiagnosticRow(title: String, value: String, icon: ImageVector, color: Color = MaterialTheme.colorScheme.primary) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier.size(32.dp).clip(CircleShape).background(color.copy(alpha = 0.1f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
        }
        Text(text = title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(text = value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
    }
}

// 5. CapabilityBadge
@Composable
fun CapabilityBadge(label: String, available: Boolean) {
    val color = if (available) ColorSuccessLight else MaterialTheme.colorScheme.outline
    val icon = if (available) Icons.Rounded.Check else Icons.Rounded.Close
    
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.1f))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

// 6. SmartHintCard
@Composable
fun SmartHintCard(title: String, message: String, solution: String? = null, severity: Int = 1) {
    val color = when(severity) {
        3 -> ColorErrorLight
        2 -> ColorWarningLight
        else -> ColorInfoLight
    }
    val icon = when(severity) {
        3 -> Icons.Rounded.ErrorOutline
        2 -> Icons.Rounded.WarningAmber
        else -> Icons.Rounded.Lightbulb
    }
    
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = TolbaShapes.medium,
        colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.05f)),
        border = BorderStroke(1.dp, color.copy(alpha = 0.2f))
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(imageVector = icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
                Text(text = title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = color)
            }
            Text(text = message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            if (solution != null) {
                Surface(
                    color = color.copy(alpha = 0.1f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = "الحل المقترح: $solution",
                        style = MaterialTheme.typography.bodySmall,
                        color = color,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }
        }
    }
}

// 7. ErrorExplainCard
@Composable
fun ErrorExplainCard(title: String, cause: String, solution: String, onDetails: (() -> Unit)? = null) {
    SmartHintCard(title = title, message = cause, solution = solution, severity = 3)
    if (onDetails != null) {
        TextButton(onClick = onDetails, modifier = Modifier.padding(top = 8.dp)) {
            Text("تفاصيل تقنية (للمتقدمين)")
        }
    }
}

// 8. TrayStatusCard
@Composable
fun TrayStatusCard(tray: String, status: String, level: Int) {
    val isReady = status.contains("جاهز") || status.contains("ready", ignoreCase = true)
    val color = if (isReady) ColorSuccessLight else ColorWarningLight
    
    Card(
        modifier = Modifier.width(120.dp),
        shape = TolbaShapes.small,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        Column(modifier = Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.ViewAgenda, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(tray, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            StatusChip(status, color)
            if (level >= 0) {
                LinearProgressIndicator(
                    progress = { level / 100f },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                    color = color,
                    trackColor = color.copy(alpha = 0.2f)
                )
            }
        }
    }
}
