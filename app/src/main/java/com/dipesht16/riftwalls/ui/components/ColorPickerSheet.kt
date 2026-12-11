package com.dipesht16.riftwalls.ui.components

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dipesht16.riftwalls.ui.theme.AppColors

/**
 * Compact Studio row displaying the active color circle, an Edit button that opens
 * [ColorPickerBottomSheet], and a Reset button.
 */
@Composable
fun StudioColorPickerRow(
    title: String,
    selectedColor: Int,
    defaultColor: Int = -1,
    isEnabled: Boolean,
    onColorSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    var showSheet by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (isEnabled) 1f else 0.45f),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            color = if (isEnabled) AppColors.TextPrimary else AppColors.TextMuted,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .border(1.5.dp, Color.White.copy(alpha = 0.55f), CircleShape)
                    .padding(2.5.dp)
                    .clip(CircleShape)
                    .background(Color(selectedColor))
                    .clickable(enabled = isEnabled) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        showSheet = true
                    }
            )
            Row(
                modifier = Modifier
                    .height(32.dp)
                    .liquidGlass(shape = RoundedCornerShape(50))
                    .clip(RoundedCornerShape(50))
                    .clickable(enabled = isEnabled) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        showSheet = true
                    }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = "Edit $title",
                    tint = AppColors.TextPrimary,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "Edit",
                    color = AppColors.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            if (isEnabled) {
                LiquidGlassResetButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onColorSelected(defaultColor)
                    },
                    contentDescription = "Reset $title"
                )
            }
        }
    }

    if (showSheet) {
        ColorPickerBottomSheet(
            title = "Edit $title",
            initialColor = selectedColor,
            defaultColor = defaultColor,
            onDismiss = { showSheet = false },
            onApply = { picked ->
                onColorSelected(picked)
                showSheet = false
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ColorPickerBottomSheet(
    title: String,
    initialColor: Int,
    defaultColor: Int = -1,
    onDismiss: () -> Unit,
    onApply: (Int) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val initialHsv = remember(initialColor) {
        FloatArray(3).also { AndroidColor.colorToHSV(initialColor, it) }
    }
    var hue by remember(initialColor) { mutableFloatStateOf(initialHsv[0]) }
    var saturation by remember(initialColor) { mutableFloatStateOf(initialHsv[1]) }
    var value by remember(initialColor) { mutableFloatStateOf(initialHsv[2]) }
    var hexText by remember(initialColor) { mutableStateOf(formatHex(initialColor)) }

    val currentArgb = AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value))
    val currentColor = Color(currentArgb)

    fun syncFromHsv(newH: Float = hue, newS: Float = saturation, newV: Float = value) {
        hue = newH.coerceIn(0f, 360f)
        saturation = newS.coerceIn(0f, 1f)
        value = newV.coerceIn(0f, 1f)
        val argb = AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value))
        hexText = formatHex(argb)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = AppColors.SecondaryBg.copy(alpha = 0.96f),
        scrimColor = Color.Black.copy(alpha = 0.65f),
        dragHandle = null,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        CompositionLocalProvider(LocalAppBackdrop provides null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp)
                    .navigationBarsPadding()
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = title,
                        color = AppColors.TextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .liquidGlass(shape = CircleShape)
                            .clip(CircleShape)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onDismiss()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = AppColors.TextPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                // 2D Hue × Saturation Spectrum + White-to-Dark Brightness Slider
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 2D Spectrum Rectangle
                    val spectrumShape = RoundedCornerShape(16.dp)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(spectrumShape)
                            .border(1.dp, Color.White.copy(alpha = 0.22f), spectrumShape)
                            .pointerInput(Unit) {
                                detectTapGestures { offset ->
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    val h = size.height.toFloat().coerceAtLeast(1f)
                                    val newHue = (offset.x / w).coerceIn(0f, 1f) * 360f
                                    val newSat = 1f - (offset.y / h).coerceIn(0f, 1f)
                                    syncFromHsv(newH = newHue, newS = newSat)
                                }
                            }
                            .pointerInput(Unit) {
                                detectDragGestures { change, _ ->
                                    change.consume()
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    val h = size.height.toFloat().coerceAtLeast(1f)
                                    val newHue = (change.position.x / w).coerceIn(0f, 1f) * 360f
                                    val newSat = 1f - (change.position.y / h).coerceIn(0f, 1f)
                                    syncFromHsv(newH = newHue, newS = newSat)
                                }
                            }
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            // Horizontal rainbow hue
                            drawRect(
                                brush = Brush.horizontalGradient(
                                    colors = listOf(
                                        Color.Red,
                                        Color.Yellow,
                                        Color.Green,
                                        Color.Cyan,
                                        Color.Blue,
                                        Color.Magenta,
                                        Color.Red
                                    )
                                )
                            )
                            // Vertical saturation (full color at top -> white at bottom)
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color.White)
                                )
                            )

                            // Selector dot inside spectrum
                            val dotX = (hue / 360f).coerceIn(0f, 1f) * size.width
                            val dotY = (1f - saturation).coerceIn(0f, 1f) * size.height
                            val center = Offset(dotX, dotY)
                            drawCircle(
                                color = currentColor,
                                radius = 10.dp.toPx(),
                                center = center
                            )
                            drawCircle(
                                color = Color.White,
                                radius = 10.dp.toPx(),
                                center = center,
                                style = Stroke(width = 2.5.dp.toPx())
                            )
                            drawCircle(
                                color = Color.Black.copy(alpha = 0.45f),
                                radius = 12.dp.toPx(),
                                center = center,
                                style = Stroke(width = 1.dp.toPx())
                            )
                        }
                    }

                    // White-to-Dark Brightness Slider
                    val pureHueColor = Color(AndroidColor.HSVToColor(floatArrayOf(hue, saturation, 1f)))
                    Box(
                        modifier = Modifier
                            .width(34.dp)
                            .fillMaxHeight()
                            .pointerInput(Unit) {
                                detectTapGestures { offset ->
                                    val h = size.height.toFloat().coerceAtLeast(1f)
                                    val newVal = 1f - (offset.y / h).coerceIn(0f, 1f)
                                    syncFromHsv(newV = newVal)
                                }
                            }
                            .pointerInput(Unit) {
                                detectDragGestures { change, _ ->
                                    change.consume()
                                    val h = size.height.toFloat().coerceAtLeast(1f)
                                    val newVal = 1f - (change.position.y / h).coerceIn(0f, 1f)
                                    syncFromHsv(newV = newVal)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val trackW = 14.dp.toPx()
                            val trackLeft = (size.width - trackW) / 2f
                            drawRoundRect(
                                brush = Brush.verticalGradient(
                                    colors = listOf(pureHueColor, Color.Black)
                                ),
                                topLeft = Offset(trackLeft, 0f),
                                size = androidx.compose.ui.geometry.Size(trackW, size.height),
                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(trackW / 2f, trackW / 2f)
                            )
                            drawRoundRect(
                                color = Color.White.copy(alpha = 0.28f),
                                topLeft = Offset(trackLeft, 0f),
                                size = androidx.compose.ui.geometry.Size(trackW, size.height),
                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(trackW / 2f, trackW / 2f),
                                style = Stroke(width = 1.dp.toPx())
                            )

                            val thumbY = (1f - value).coerceIn(0f, 1f) * size.height
                            val thumbCenter = Offset(size.width / 2f, thumbY)
                            drawCircle(
                                color = currentColor,
                                radius = 11.dp.toPx(),
                                center = thumbCenter
                            )
                            drawCircle(
                                color = Color.White,
                                radius = 11.dp.toPx(),
                                center = thumbCenter,
                                style = Stroke(width = 2.5.dp.toPx())
                            )
                            drawCircle(
                                color = Color.Black.copy(alpha = 0.45f),
                                radius = 12.5.dp.toPx(),
                                center = thumbCenter,
                                style = Stroke(width = 1.dp.toPx())
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Live Preview Circle + Editable Hex Code Input
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .border(1.5.dp, Color.White.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                            .padding(3.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(currentColor)
                    )
                    OutlinedTextField(
                        value = hexText,
                        onValueChange = { raw ->
                            val cleaned = raw.uppercase().filter { it == '#' || it in '0'..'9' || it in 'A'..'F' }
                            val normalized = if (cleaned.startsWith("#")) cleaned.take(7) else "#${cleaned.take(6)}"
                            hexText = normalized
                            if (normalized.length == 7) {
                                try {
                                    val parsed = AndroidColor.parseColor(normalized)
                                    val hsv = FloatArray(3)
                                    AndroidColor.colorToHSV(parsed, hsv)
                                    hue = hsv[0]
                                    saturation = hsv[1]
                                    value = hsv[2]
                                } catch (_: Exception) {
                                }
                            }
                        },
                        singleLine = true,
                        label = { Text("Hex Code", color = AppColors.TextSecondary, fontSize = 12.sp) },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                        textStyle = androidx.compose.ui.text.TextStyle(
                            color = AppColors.TextPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AppColors.AccentGold,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.24f),
                            cursorColor = AppColors.AccentGold
                        ),
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))

                // Bottom Reset & Apply Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .height(48.dp)
                            .liquidGlass(shape = RoundedCornerShape(50))
                            .clip(RoundedCornerShape(50))
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                val hsv = FloatArray(3)
                                AndroidColor.colorToHSV(defaultColor, hsv)
                                syncFromHsv(hsv[0], hsv[1], hsv[2])
                            }
                            .padding(horizontal = 20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Reset",
                            color = AppColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .liquidGlass(shape = RoundedCornerShape(50), isSelected = true)
                            .clip(RoundedCornerShape(50))
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onApply(currentArgb)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Apply Color",
                            color = AppColors.AccentGold,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

private fun formatHex(argb: Int): String = String.format("#%06X", 0xFFFFFF and argb)
