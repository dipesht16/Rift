package com.dipesht16.riftwalls.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dipesht16.riftwalls.ui.theme.AppColors
import com.kyant.backdrop.Backdrop

@Composable
fun AuroraMeshBackground(
    modifier: Modifier = Modifier,
    animate: Boolean = false
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isResumed = true
                Lifecycle.Event.ON_PAUSE -> isResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val shouldAnimate = animate && isResumed
    val (drift1State, drift2State) = if (shouldAnimate) {
        val infiniteTransition = rememberInfiniteTransition(label = "auroraMesh")
        val d1 = infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(14000, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "drift1"
        )
        val d2 = infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(18000, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "drift2"
        )
        d1 to d2
    } else {
        remember { mutableFloatStateOf(0.5f) } to remember { mutableFloatStateOf(0.5f) }
    }

    val isLight = AppColors.IsLight
    val c1 = remember(AppColors.Aurora1, isLight) {
        listOf(AppColors.Aurora1.copy(alpha = if (isLight) 0.34f else 0.28f), Color.Transparent)
    }
    val c2 = remember(AppColors.Aurora2, isLight) {
        listOf(AppColors.Aurora2.copy(alpha = if (isLight) 0.28f else 0.22f), Color.Transparent)
    }
    val c3 = remember(AppColors.Aurora3, isLight) {
        listOf(AppColors.Aurora3.copy(alpha = if (isLight) 0.24f else 0.16f), Color.Transparent)
    }
    val primaryBg = AppColors.PrimaryBg

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawWithCache {
                val w = size.width.coerceAtLeast(1f)
                val h = size.height.coerceAtLeast(1f)
                val r1 = w * 0.72f
                val r2 = w * 0.76f
                val r3 = w * 0.68f
                val staticB1 = Brush.radialGradient(
                    colors = c1,
                    center = Offset(w * 0.28f, h * 0.22f),
                    radius = r1
                )
                val staticB2 = Brush.radialGradient(
                    colors = c2,
                    center = Offset(w * 0.70f, h * 0.56f),
                    radius = r2
                )
                val staticB3 = Brush.radialGradient(
                    colors = c3,
                    center = Offset(w * 0.48f, h * 0.84f),
                    radius = r3
                )
                onDrawBehind {
                    drawRect(primaryBg)
                    if (!shouldAnimate) {
                        drawRect(staticB1)
                        drawRect(staticB2)
                        drawRect(staticB3)
                    } else {
                        val d1 = drift1State.value
                        val d2 = drift2State.value
                        drawRect(
                            Brush.radialGradient(
                                colors = c1,
                                center = Offset(w * (0.16f + d1 * 0.22f), h * (0.16f + d2 * 0.12f)),
                                radius = r1
                            )
                        )
                        drawRect(
                            Brush.radialGradient(
                                colors = c2,
                                center = Offset(w * (0.80f - d2 * 0.22f), h * (0.62f - d1 * 0.12f)),
                                radius = r2
                            )
                        )
                        drawRect(
                            Brush.radialGradient(
                                colors = c3,
                                center = Offset(w * (0.38f + d2 * 0.20f), h * (0.88f - d1 * 0.10f)),
                                radius = r3
                            )
                        )
                    }
                }
            }
    )
}

@Composable
fun FrostedActionButton(
    text: String? = null,
    icon: ImageVector,
    backdrop: Backdrop,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: CornerBasedShape = CircleShape,
    useOpticalLens: Boolean = false
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .liquidGlass(backdrop = backdrop, shape = shape, useOpticalLens = useOpticalLens)
            .clip(shape)
            .clickable(onClick = onClick)
            .then(
                if (text != null) {
                    Modifier.padding(horizontal = 24.dp, vertical = 14.dp)
                } else {
                    Modifier.size(58.dp)
                }
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = text ?: "Add Wallpaper",
                tint = AppColors.TextPrimary
            )
            if (text != null) {
                Text(
                    text = text,
                    color = AppColors.TextPrimary,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

/**
 * Circular Liquid Glass icon button (matching reference circular Back button).
 */
@Composable
fun LiquidGlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    backdrop: Backdrop,
    useOpticalLens: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = AppColors.TextPrimary
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(44.dp)
            .liquidGlass(backdrop = backdrop, shape = CircleShape, useOpticalLens = useOpticalLens)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else tint.copy(alpha = 0.35f),
            modifier = Modifier.size(21.dp)
        )
    }
}

/**
 * Pill-shaped Liquid Glass bar for grouping 2-3 header/canvas actions (matching reference pill bar).
 */
@Composable
fun LiquidGlassPillBar(
    backdrop: Backdrop,
    useOpticalLens: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier
            .height(44.dp)
            .liquidGlass(backdrop = backdrop, shape = CircleShape, useOpticalLens = useOpticalLens)
            .clip(CircleShape)
            .padding(horizontal = 8.dp),
        content = content
    )
}

/**
 * Liquid Glass loading card for async operations (cropping, segmentation, saving).
 */
@Composable
fun LiquidGlassLoadingCard(
    message: String,
    backdrop: Backdrop,
    useOpticalLens: Boolean,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .liquidGlass(
                backdrop = backdrop,
                shape = shape,
                useOpticalLens = useOpticalLens,
                surfaceAlpha = 0.50f
            )
            .clip(shape)
            .padding(horizontal = 28.dp, vertical = 22.dp)
    ) {
        CircularProgressIndicator(
            color = AppColors.AccentGold,
            strokeWidth = 3.dp,
            modifier = Modifier.size(34.dp)
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = message,
            color = AppColors.TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}
