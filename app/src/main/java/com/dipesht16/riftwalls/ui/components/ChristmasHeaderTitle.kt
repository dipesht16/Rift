package com.dipesht16.riftwalls.ui.components

import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dipesht16.riftwalls.ui.theme.AppColors
import kotlin.math.cos
import kotlin.math.sin

private class SnowflakeArmUnit(
    val cosA: Float,
    val sinA: Float,
    val cosB1: Float,
    val sinB1: Float,
    val cosB2: Float,
    val sinB2: Float
)

private val SNOWFLAKE_ARM_UNITS: List<SnowflakeArmUnit> = (0 until 6).map { arm ->
    val angleRad = Math.toRadians(arm * 60.0)
    val b1 = angleRad + 0.55
    val b2 = angleRad - 0.55
    SnowflakeArmUnit(
        cosA = cos(angleRad).toFloat(),
        sinA = sin(angleRad).toFloat(),
        cosB1 = cos(b1).toFloat(),
        sinB1 = sin(b1).toFloat(),
        cosB2 = cos(b2).toFloat(),
        sinB2 = sin(b2).toFloat()
    )
}

private data class SnowFlakeSpec(val xFrac: Float, val phaseOffset: Float, val radiusDp: Float)

private val SNOWFLAKE_SPECS = listOf(
    SnowFlakeSpec(0.08f, 0.0f, 4.4f),
    SnowFlakeSpec(0.34f, 0.38f, 3.6f),
    SnowFlakeSpec(0.62f, 0.18f, 4.2f),
    SnowFlakeSpec(0.84f, 0.62f, 3.4f)
)

private val HAT_PUFF_CENTERS = floatArrayOf(0.16f, 0.32f, 0.48f, 0.63f, 0.76f)

/**
 * Festive header text with volumetric 3D snow caps on letters, a 3D velvet Santa hat
 * perched on the final non-space character, and rotating crystalline snowflakes.
 */
@Composable
fun ChristmasHeaderTitle(
    text: String,
    modifier: Modifier = Modifier,
    fontFamily: FontFamily? = null,
    fontSize: TextUnit = 26.sp,
    fontWeight: FontWeight? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    color: Color = AppColors.TextPrimary
) {
    var textLayout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var isResumed by remember { mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) }
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> isResumed = true
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> isResumed = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val snowPhaseState = if (isResumed) {
        val infiniteTransition = rememberInfiniteTransition(label = "xmasSnow")
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 4800, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "snowPhase"
        )
    } else {
        remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    }
    val scaleFactor = (fontSize.value / 26f).coerceIn(0.72f, 1.0f)
    val density = LocalDensity.current
    val fontFamilyResolver = LocalFontFamilyResolver.current
    val resolvedTypefaceState = remember(fontFamily, fontWeight) {
        fontFamilyResolver.resolve(
            fontFamily = fontFamily,
            fontWeight = fontWeight ?: FontWeight.Normal
        )
    }
    val measurePaint = remember(resolvedTypefaceState.value, fontSize, letterSpacing, density) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = resolvedTypefaceState.value as? Typeface ?: Typeface.DEFAULT
            textSize = with(density) { fontSize.toPx() }
            if (letterSpacing.isSp) {
                this.letterSpacing = letterSpacing.value / fontSize.value
            }
        }
    }
    val inkRect = remember { Rect() }

    Box(
        modifier = modifier.padding(top = 4.dp, end = 10.dp)
    ) {
        Text(
            text = text,
            color = color,
            fontFamily = fontFamily,
            fontSize = fontSize,
            fontWeight = fontWeight,
            letterSpacing = letterSpacing,
            onTextLayout = { textLayout = it }
        )

        // Cached static snow caps + velvet Santa hat
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawWithCache {
                    val layout = textLayout
                    if (layout == null || layout.lineCount == 0) {
                        return@drawWithCache onDrawBehind {}
                    }
                    val baselineY = layout.getLineBaseline(0)
                    val hatIdx = text.indexOfLast { !it.isWhitespace() }

                    fun charInkBounds(index: Int): androidx.compose.ui.geometry.Rect? {
                        val slotBox = runCatching { layout.getBoundingBox(index) }.getOrNull() ?: return null
                        measurePaint.getTextBounds(text, index, index + 1, inkRect)
                        if (inkRect.isEmpty) return null
                        return androidx.compose.ui.geometry.Rect(
                            left = slotBox.left + inkRect.left,
                            top = baselineY + inkRect.top,
                            right = slotBox.left + inkRect.right,
                            bottom = baselineY + inkRect.bottom
                        )
                    }

                    val shadowOffsetPx = 1.6.dp.toPx() * scaleFactor
                    val highlightStroke = Stroke(
                        width = 0.9.dp.toPx() * scaleFactor,
                        cap = StrokeCap.Round
                    )

                    data class SnowCap(val snowPath: Path, val highlightPath: Path, val brush: Brush)
                    val caps = ArrayList<SnowCap>(text.length)

                    for (i in text.indices) {
                        val ch = text[i]
                        if (ch.isWhitespace() || i == hatIdx) continue
                        val bounds = charInkBounds(i) ?: continue
                        if (bounds.width <= 1f || bounds.height <= 1f) continue

                        val padX = (bounds.width * 0.12f).coerceAtLeast(1.0.dp.toPx() * scaleFactor)
                        val left = bounds.left - padX
                        val right = bounds.right + padX
                        val midX = (left + right) * 0.5f
                        val puffH = (bounds.height * 0.14f).coerceIn(2.0.dp.toPx(), 4.2.dp.toPx())
                        val capTop = bounds.top - puffH
                        val dripY = bounds.top + puffH * 0.85f

                        val snowPath = Path().apply {
                            moveTo(left, bounds.top + 1.4.dp.toPx() * scaleFactor)
                            cubicTo(
                                left - 0.5.dp.toPx() * scaleFactor, capTop + puffH * 0.15f,
                                left + (midX - left) * 0.55f, capTop - 0.8.dp.toPx() * scaleFactor,
                                midX, capTop + 0.5.dp.toPx() * scaleFactor
                            )
                            cubicTo(
                                midX + (right - midX) * 0.45f, capTop - 0.9.dp.toPx() * scaleFactor,
                                right + 0.5.dp.toPx() * scaleFactor, capTop + puffH * 0.2f,
                                right, bounds.top + 1.3.dp.toPx() * scaleFactor
                            )
                            cubicTo(
                                right - padX * 0.15f, dripY + 1.2.dp.toPx() * scaleFactor,
                                midX + (right - midX) * 0.35f, bounds.top + 1.0.dp.toPx() * scaleFactor,
                                midX, dripY * 0.5f + bounds.top * 0.5f + 0.6.dp.toPx() * scaleFactor
                            )
                            cubicTo(
                                left + (midX - left) * 0.45f, bounds.top + 0.8.dp.toPx() * scaleFactor,
                                left + padX * 0.2f, dripY + 0.9.dp.toPx() * scaleFactor,
                                left, bounds.top + 1.4.dp.toPx() * scaleFactor
                            )
                            close()
                        }
                        val snowVolumeBrush = Brush.verticalGradient(
                            0.0f to Color.White,
                            0.55f to Color(0xFFEAF4FF),
                            1.0f to Color(0xFFB3CDE6),
                            startY = capTop,
                            endY = dripY + 1.2.dp.toPx() * scaleFactor
                        )
                        val highlightPath = Path().apply {
                            moveTo(left + 1.5.dp.toPx() * scaleFactor, bounds.top - 0.3.dp.toPx() * scaleFactor)
                            quadraticTo(
                                midX,
                                capTop - 0.2.dp.toPx() * scaleFactor,
                                right - 1.5.dp.toPx() * scaleFactor,
                                bounds.top - 0.2.dp.toPx() * scaleFactor
                            )
                        }
                        caps.add(SnowCap(snowPath, highlightPath, snowVolumeBrush))
                    }

                    val hatBounds = if (hatIdx >= 0) charInkBounds(hatIdx)?.takeIf { it.width > 1f } else null
                    val hatW = hatBounds?.let { (it.width * 1.55f).coerceIn(15.dp.toPx(), 30.dp.toPx()) } ?: 0f
                    val hatH = hatW * 0.88f
                    val redBody = if (hatBounds != null) {
                        Path().apply {
                            moveTo(hatW * 0.14f, hatH * 0.72f)
                            cubicTo(
                                hatW * 0.16f, hatH * 0.22f,
                                hatW * 0.54f, hatH * 0.02f,
                                hatW * 0.88f, hatH * 0.30f
                            )
                            cubicTo(
                                hatW * 0.74f, hatH * 0.40f,
                                hatW * 0.70f, hatH * 0.56f,
                                hatW * 0.76f, hatH * 0.72f
                            )
                            close()
                        }
                    } else null
                    val velvetBrush = if (hatBounds != null) {
                        Brush.linearGradient(
                            0.0f to Color(0xFFFF5C6A),
                            0.48f to Color(0xFFD92334),
                            1.0f to Color(0xFF7A0C18),
                            start = Offset(hatW * 0.15f, hatH * 0.08f),
                            end = Offset(hatW * 0.82f, hatH * 0.75f)
                        )
                    } else null
                    val creasePath = if (hatBounds != null) {
                        Path().apply {
                            moveTo(hatW * 0.55f, hatH * 0.22f)
                            quadraticTo(hatW * 0.66f, hatH * 0.36f, hatW * 0.72f, hatH * 0.48f)
                        }
                    } else null
                    val creaseStroke = Stroke(width = 1.6.dp.toPx() * scaleFactor, cap = StrokeCap.Round)
                    val brimY = hatH * 0.72f
                    val brimBrush = if (hatBounds != null) {
                        Brush.verticalGradient(
                            0.0f to Color.White,
                            0.65f to Color(0xFFEAF2FA),
                            1.0f to Color(0xFFB5C7DA),
                            startY = brimY - hatH * 0.14f,
                            endY = brimY + hatH * 0.14f
                        )
                    } else null
                    val pomCenter = Offset(hatW * 0.90f, hatH * 0.31f)
                    val pomRadius = hatW * 0.13f
                    val pomBrush = if (hatBounds != null) {
                        Brush.radialGradient(
                            0.0f to Color.White,
                            0.62f to Color(0xFFE6EFF8),
                            1.0f to Color(0xFFAEBFD1),
                            center = Offset(pomCenter.x - pomRadius * 0.3f, pomCenter.y - pomRadius * 0.3f),
                            radius = pomRadius * 1.25f
                        )
                    } else null
                    val shadowColor = Color.Black.copy(alpha = 0.42f)
                    val highlightColor = Color.White.copy(alpha = 0.9f)
                    val creaseColor = Color(0xFF5A0710).copy(alpha = 0.45f)
                    val brimShadowColor = Color.Black.copy(alpha = 0.22f)
                    val pomShadowColor = Color.Black.copy(alpha = 0.28f)
                    val brimShadowOffY = 1.2.dp.toPx() * scaleFactor
                    val pomShadowOff = Offset(0.8.dp.toPx() * scaleFactor, 1.2.dp.toPx() * scaleFactor)

                    onDrawBehind {
                        for (i in caps.indices) {
                            val cap = caps[i]
                            withTransform({ translate(top = shadowOffsetPx) }) {
                                drawPath(path = cap.snowPath, color = shadowColor)
                            }
                            drawPath(path = cap.snowPath, brush = cap.brush)
                            drawPath(path = cap.highlightPath, color = highlightColor, style = highlightStroke)
                        }
                        if (hatBounds != null && redBody != null && velvetBrush != null && creasePath != null && brimBrush != null && pomBrush != null) {
                            val pivotX = hatBounds.center.x + 0.8.dp.toPx() * scaleFactor
                            val pivotY = hatBounds.top + 2.2.dp.toPx() * scaleFactor
                            drawOval(
                                color = Color.Black.copy(alpha = 0.45f),
                                topLeft = Offset(hatBounds.left - 1.dp.toPx(), hatBounds.top - 0.5.dp.toPx()),
                                size = Size(hatBounds.width + 2.dp.toPx(), 4.dp.toPx() * scaleFactor)
                            )
                            withTransform({
                                translate(left = pivotX - hatW * 0.44f, top = pivotY - hatH * 0.82f)
                                rotate(degrees = 16f, pivot = Offset(hatW * 0.44f, hatH * 0.82f))
                            }) {
                                drawPath(path = redBody, brush = velvetBrush)
                                drawPath(path = creasePath, color = creaseColor, style = creaseStroke)
                                for (i in HAT_PUFF_CENTERS.indices) {
                                    drawCircle(
                                        color = brimShadowColor,
                                        radius = hatH * 0.125f,
                                        center = Offset(hatW * HAT_PUFF_CENTERS[i], brimY + brimShadowOffY)
                                    )
                                }
                                for (i in HAT_PUFF_CENTERS.indices) {
                                    val r = if (i == 0 || i == HAT_PUFF_CENTERS.lastIndex) hatH * 0.11f else hatH * 0.13f
                                    drawCircle(
                                        brush = brimBrush,
                                        radius = r,
                                        center = Offset(hatW * HAT_PUFF_CENTERS[i], brimY)
                                    )
                                }
                                drawCircle(
                                    color = pomShadowColor,
                                    radius = pomRadius,
                                    center = pomCenter + pomShadowOff
                                )
                                drawCircle(brush = pomBrush, radius = pomRadius, center = pomCenter)
                            }
                        }
                    }
                }
        )

        // 3. Rotating crystalline snowflakes with cached Paths & zero per-frame allocations
        if (isResumed) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .drawWithCache {
                        val swayPx = 4.dp.toPx() * scaleFactor
                        val topOffPx = -6.dp.toPx() * scaleFactor
                        val travelPx = size.height + 14.dp.toPx() * scaleFactor
                        val shadowOff = 0.8.dp.toPx() * scaleFactor
                        val shadowStroke = Stroke(width = 1.1.dp.toPx() * scaleFactor, cap = StrokeCap.Round)
                        val armStroke = Stroke(width = 1.0.dp.toPx() * scaleFactor, cap = StrokeCap.Round)

                        val paths = SNOWFLAKE_SPECS.map { spec ->
                            val r = spec.radiusDp.dp.toPx() * scaleFactor
                            val p = Path()
                            for (u in SNOWFLAKE_ARM_UNITS) {
                                val tx = u.cosA * r
                                val ty = u.sinA * r
                                val bx = u.cosA * (r * 0.56f)
                                val by = u.sinA * (r * 0.56f)
                                val bLen = r * 0.36f
                                p.moveTo(0f, 0f)
                                p.lineTo(tx, ty)
                                p.moveTo(bx, by)
                                p.lineTo(bx + u.cosB1 * bLen, by + u.sinB1 * bLen)
                                p.moveTo(bx, by)
                                p.lineTo(bx + u.cosB2 * bLen, by + u.sinB2 * bLen)
                            }
                            p to r
                        }

                        onDrawBehind {
                            val snowPhase = snowPhaseState.value
                            for (idx in SNOWFLAKE_SPECS.indices) {
                                val spec = SNOWFLAKE_SPECS[idx]
                                val (flakePath, r) = paths[idx]
                                val p = (snowPhase + spec.phaseOffset) % 1f
                                val fx = size.width * spec.xFrac + sin(p * Math.PI * 2.0).toFloat() * swayPx
                                val fy = topOffPx + p * travelPx
                                val alpha = sin(p * Math.PI).toFloat().coerceIn(0f, 1f) * 0.88f
                                val rotDeg = p * 120f * if (idx % 2 == 0) 1f else -1f

                                withTransform({
                                    translate(left = fx, top = fy)
                                    rotate(degrees = rotDeg, pivot = Offset.Zero)
                                }) {
                                    withTransform({ translate(left = shadowOff, top = shadowOff) }) {
                                        drawPath(
                                            path = flakePath,
                                            color = Color.Black.copy(alpha = alpha * 0.38f),
                                            style = shadowStroke
                                        )
                                    }
                                    drawPath(
                                        path = flakePath,
                                        color = Color(0xFFD8EEFF).copy(alpha = alpha),
                                        style = armStroke
                                    )
                                    drawCircle(
                                        color = Color.White.copy(alpha = alpha),
                                        radius = r * 0.22f,
                                        center = Offset.Zero
                                    )
                                }
                            }
                        }
                    }
            )
        }
    }
}
