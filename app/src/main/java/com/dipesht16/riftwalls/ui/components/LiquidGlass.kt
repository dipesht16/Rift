package com.dipesht16.riftwalls.ui.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.dipesht16.riftwalls.ui.theme.AppColors
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight

val LocalAppBackdrop = staticCompositionLocalOf<LayerBackdrop?> { null }
val LocalLiquidGlassEnabled = staticCompositionLocalOf { true }
val LocalLiquidGlassOpticalLens = staticCompositionLocalOf { true }

fun isLiquidGlassSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

@Composable
fun Modifier.liquidGlass(
    backdrop: Backdrop? = LocalAppBackdrop.current,
    shape: CornerBasedShape = RoundedCornerShape(16.dp),
    isSelected: Boolean = false,
    useOpticalLens: Boolean = LocalLiquidGlassOpticalLens.current,
    surfaceAlpha: Float = if (AppColors.IsLight) 0.45f else 0.24f,
    blurRadiusDp: Float = 16f
): Modifier {
    val enabled = LocalLiquidGlassEnabled.current &&
        isLiquidGlassSupported() &&
        backdrop != null &&
        surfaceAlpha < 0.8f

    val tintColor = if (isSelected) {
        AppColors.AccentGold.copy(alpha = 0.22f)
    } else {
        AppColors.SecondaryBg.copy(alpha = surfaceAlpha)
    }

    // Fallback for Android < 13, reduced blur mode, opaque surfaces, or missing backdrop
    if (!enabled) {
        val edgeColor = if (isSelected) {
            AppColors.AccentGold.copy(alpha = 0.85f)
        } else {
            Color.White.copy(alpha = if (AppColors.IsLight) 0.60f else 0.16f)
        }
        return this
            .background(tintColor, shape)
            .border(1.dp, edgeColor, shape)
    }

    val nonNullBackdrop = backdrop ?: return this.background(tintColor, shape)

    return this.drawBackdrop(
        backdrop = nonNullBackdrop,
        shape = { shape },
        effects = {
            vibrancy()
            blur(blurRadiusDp.dp.toPx())
            if (useOpticalLens) {
                // Matches BitChord's SDF refraction + 7-band chromatic dispersion shader
                lens(
                    refractionHeight = 8.dp.toPx(),
                    refractionAmount = 14.dp.toPx(),
                    depthEffect = true,
                    chromaticAberration = true
                )
            }
        },
        highlight = {
            // Matches BitChord's directional AGSL specular rim highlight
            Highlight.Default
        },
        onDrawSurface = {
            drawRect(tintColor)
        }
    )
}
