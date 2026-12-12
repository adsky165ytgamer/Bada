package dev.bluehouse.bada.hypershare.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val LightHyperShareColors =
    lightColorScheme(
        primary = Color(0xFF1A56DB),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFDBE6FF),
        onPrimaryContainer = Color(0xFF001A4D),
        secondary = Color(0xFF006B6B),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFBDF2EE),
        onSecondaryContainer = Color(0xFF002020),
        tertiary = Color(0xFF5B47D6),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFE5DEFF),
        onTertiaryContainer = Color(0xFF190066),
        surface = Color(0xFFF9FAFF),
        surfaceContainerLow = Color(0xFFF2F4FC),
        surfaceContainer = Color(0xFFECEFF9),
        surfaceContainerHigh = Color(0xFFE4E8F5),
    )

private val DarkHyperShareColors =
    darkColorScheme(
        primary = Color(0xFFB4C8FF),
        onPrimary = Color(0xFF002E7A),
        primaryContainer = Color(0xFF0043AD),
        onPrimaryContainer = Color(0xFFDBE6FF),
        secondary = Color(0xFF7AD6D0),
        onSecondary = Color(0xFF003737),
        secondaryContainer = Color(0xFF005050),
        onSecondaryContainer = Color(0xFFBDF2EE),
        tertiary = Color(0xFFC8BEFF),
        onTertiary = Color(0xFF2D129D),
        tertiaryContainer = Color(0xFF432DBB),
        onTertiaryContainer = Color(0xFFE5DEFF),
        surface = Color(0xFF10131C),
        surfaceContainerLow = Color(0xFF171B26),
        surfaceContainer = Color(0xFF1E2331),
        surfaceContainerHigh = Color(0xFF272D3E),
    )

@Composable
fun HyperShareTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme =
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }
            darkTheme -> DarkHyperShareColors
            else -> LightHyperShareColors
        }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content,
    )
}
