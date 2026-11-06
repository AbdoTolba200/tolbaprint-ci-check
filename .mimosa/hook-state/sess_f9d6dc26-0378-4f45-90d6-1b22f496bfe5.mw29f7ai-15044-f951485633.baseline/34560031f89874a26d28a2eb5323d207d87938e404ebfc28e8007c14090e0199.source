package com.mtolba.printerhubpro.ui.theme

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

val ColorSuccessLight = Color(0xFF4CAF50)
val ColorSuccessDark = Color(0xFF81C784)
val ColorWarningLight = Color(0xFFFFC107)
val ColorWarningDark = Color(0xFFFFD54F)
val ColorErrorLight = Color(0xFFE53935)
val ColorErrorDark = Color(0xFFEF5350)
val ColorInfoLight = Color(0xFF1E88E5)
val ColorInfoDark = Color(0xFF42A5F5)
val ColorSmartLight = Color(0xFF7E57C2)
val ColorSmartDark = Color(0xFFB39DDB)

val TolbaShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF005FD6),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6E6FF),
    onPrimaryContainer = Color(0xFF001B3E),
    secondary = Color(0xFF008378),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFC8F4EE),
    onSecondaryContainer = Color(0xFF012E2A),
    tertiary = Color(0xFF3268E8),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFDEE4FF),
    onTertiaryContainer = Color(0xFF101B3D),
    background = Color(0xFFF4F8FF),
    onBackground = Color(0xFF141B27),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1A2130),
    surfaceVariant = Color(0xFFDCE5F3),
    onSurfaceVariant = Color(0xFF445065),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEFF4FC),
    surfaceContainer = Color(0xFFE5EDF9),
    surfaceContainerHigh = Color(0xFFDBE6F4),
    surfaceContainerHighest = Color(0xFFD1DDEE),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    outline = Color(0xFF6C788E),
    outlineVariant = Color(0xFFBCC7D9)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF9EC7FF),
    onPrimary = Color(0xFF002B62),
    primaryContainer = Color(0xFF004AA8),
    onPrimaryContainer = Color(0xFFD7E7FF),
    secondary = Color(0xFF80E3D8),
    onSecondary = Color(0xFF003C35),
    secondaryContainer = Color(0xFF005F56),
    onSecondaryContainer = Color(0xFFC8F4EE),
    tertiary = Color(0xFFB8C5FF),
    onTertiary = Color(0xFF1A2556),
    tertiaryContainer = Color(0xFF2F3E84),
    onTertiaryContainer = Color(0xFFDEE4FF),
    background = Color(0xFF0F141F),
    onBackground = Color(0xFFE2E8F3),
    surface = Color(0xFF161D2A),
    onSurface = Color(0xFFE2E8F3),
    surfaceVariant = Color(0xFF3B465A),
    onSurfaceVariant = Color(0xFFC0CADB),
    outline = Color(0xFF8D98AD)
)

private val TolbaTypography = Typography(
    headlineLarge = TextStyle(fontWeight = FontWeight.ExtraBold, fontSize = 30.sp, lineHeight = 35.sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 31.sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 25.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 13.sp, lineHeight = 16.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 15.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 11.sp, lineHeight = 14.sp)
)

@Composable
fun TolbaPrintTheme(
    darkTheme: Boolean = false,
    dynamicColor: Boolean = false, // Force Gemini palette
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = TolbaTypography,
        shapes = TolbaShapes,
        content = content
    )
}
