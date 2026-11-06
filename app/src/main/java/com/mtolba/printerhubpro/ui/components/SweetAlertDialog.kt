package com.mtolba.printerhubpro.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

enum class SweetAlertType {
    SUCCESS, WARNING, ERROR, INFO, QUESTION
}

@Composable
fun SweetAlertDialog(
    visible: Boolean,
    type: SweetAlertType,
    title: String,
    message: String,
    confirmText: String = "متابعة",
    dismissText: String = "إلغاء",
    confirmOnly: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    if (!visible) return

    val transition = rememberInfiniteTransition(label = "sweet_alert")
    val iconScale = transition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(animation = tween(850), repeatMode = RepeatMode.Reverse),
        label = "icon_pulse"
    )

    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .scale(iconScale.value)
                        .background(type.color().copy(alpha = 0.15f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(type.icon(), style = MaterialTheme.typography.headlineMedium, color = type.color())
                }
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    if (!confirmOnly) {
                        Button(
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                        ) { Text(dismissText) }
                    }
                    Button(
                        onClick = onConfirm,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = type.color(), contentColor = Color.White)
                    ) { Text(confirmText) }
                }
            }
        }
    }
}

private fun SweetAlertType.icon(): String = when (this) {
    SweetAlertType.SUCCESS -> "✓"
    SweetAlertType.WARNING -> "!"
    SweetAlertType.ERROR -> "✕"
    SweetAlertType.INFO -> "i"
    SweetAlertType.QUESTION -> "?"
}

@Composable
private fun SweetAlertType.color(): Color = when (this) {
    SweetAlertType.SUCCESS -> Color(0xFF16A34A)
    SweetAlertType.WARNING -> Color(0xFFF59E0B)
    SweetAlertType.ERROR -> Color(0xFFDC2626)
    SweetAlertType.INFO -> Color(0xFF0EA5E9)
    SweetAlertType.QUESTION -> Color(0xFF7C3AED)
}
