package com.bigos.evillimitter.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

private val DarkColorScheme = darkColorScheme(
    primary = TealPrimaryD,
    onPrimary = TealOnPrimaryD,
    primaryContainer = TealContainerD,
    onPrimaryContainer = TealOnContainerD,
    secondary = IndigoSecondaryD,
    secondaryContainer = IndigoContainerD,
    tertiary = MagentaTertiaryD,
    tertiaryContainer = MagentaContainerD,
    error = RedErrorD,
    errorContainer = RedContainerD,
    background = BgD,
    surface = SurfaceD,
    surfaceVariant = SurfaceVariantD,
    surfaceContainer = SurfaceContainerD,
    onSurface = OnSurfaceD,
    onSurfaceVariant = OnSurfaceVariantD,
)

private val LightColorScheme = lightColorScheme(
    primary = TealPrimaryL,
    onPrimary = TealOnPrimaryL,
    primaryContainer = TealContainerL,
    onPrimaryContainer = TealOnContainerL,
    secondary = IndigoSecondaryL,
    secondaryContainer = IndigoContainerL,
    tertiary = MagentaTertiaryL,
    tertiaryContainer = MagentaContainerL,
    error = RedErrorL,
    errorContainer = RedContainerL,
    background = BgL,
    surface = SurfaceL,
    surfaceVariant = SurfaceVariantL,
    surfaceContainer = SurfaceContainerL,
    onSurface = OnSurfaceL,
    onSurfaceVariant = OnSurfaceVariantL,
)

@Composable
fun EvilLimitterTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // Branded palette by default; opt into Material You dynamic color if desired.
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
