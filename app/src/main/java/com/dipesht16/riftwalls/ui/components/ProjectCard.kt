package com.dipesht16.riftwalls.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.dipesht16.riftwalls.data.model.WallpaperProject
import com.dipesht16.riftwalls.ui.theme.AppColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private val PROJECT_CARD_SHAPE = RoundedCornerShape(18.dp)
private val PROJECT_MENU_BG_BRUSH = Brush.radialGradient(
    colors = listOf(
        Color(0xFF1A1B20).copy(alpha = 0.58f),
        Color(0xFF2C2E35).copy(alpha = 0.42f),
        Color.White.copy(alpha = 0.16f)
    )
)
private val PROJECT_MENU_BORDER_BRUSH = Brush.linearGradient(
    colors = listOf(
        Color.White.copy(alpha = 0.88f),
        Color.White.copy(alpha = 0.20f),
        Color.White.copy(alpha = 0.15f),
        Color.White.copy(alpha = 0.72f)
    )
)

@Composable
fun ProjectCard(
    project: WallpaperProject,
    onTap: () -> Unit,
    onOpenMenu: (Offset) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val screenRatio = remember(context) { getRealScreenAspectRatio(context) }
    val menuCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    var menuPop by remember { mutableStateOf(false) }
    val menuScaleState = animateFloatAsState(
        targetValue = if (menuPop) 1.25f else 1f,
        animationSpec = spring(dampingRatio = 0.45f, stiffness = 520f),
        finishedListener = { menuPop = false },
        label = "projectMenuPopScale"
    )

    val resolvedCardImage by produceState<File?>(
        initialValue = null,
        key1 = project.thumbnailPath,
        key2 = project.originalImagePath
    ) {
        value = withContext(Dispatchers.IO) {
            val thumb = project.thumbnailPath?.takeIf { it.isNotBlank() }?.let(::File)
            if (thumb != null && thumb.exists() && thumb.length() > 0L) {
                thumb
            } else {
                val orig = project.originalImagePath?.takeIf { it.isNotBlank() }?.let(::File)
                orig?.takeIf { it.exists() && it.length() > 0L }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(screenRatio)
            .then(
                if (project.isActive) {
                    Modifier.shadow(
                        elevation = 12.dp,
                        shape = PROJECT_CARD_SHAPE,
                        ambientColor = AppColors.AccentGold.copy(alpha = 0.25f),
                        spotColor = AppColors.AccentGold.copy(alpha = 0.25f)
                    )
                } else Modifier
            )
            .liquidGlass(shape = PROJECT_CARD_SHAPE, isSelected = project.isActive)
            .clip(PROJECT_CARD_SHAPE)
            .clickable { onTap() }
    ) {
        val imageFile = resolvedCardImage
        if (imageFile != null) {
            val imageRequest = remember(imageFile, context) {
                ImageRequest.Builder(context)
                    .data(imageFile)
                    .size(420, 900)
                    .allowRgb565(true)
                    .crossfade(false)
                    .build()
            }
            AsyncImage(
                model = imageRequest,
                contentDescription = project.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(AppColors.SecondaryBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Wallpaper,
                    contentDescription = null,
                    tint = AppColors.AccentGold.copy(alpha = 0.4f),
                    modifier = Modifier.size(36.dp)
                )
            }
        }

        if (project.isActive) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .background(AppColors.AccentGold, RoundedCornerShape(50))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "ACTIVE",
                    color = Color.Black,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
            }
        }

        // Liquid Glass 3-dot button matching heart icon style
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
                .size(34.dp)
                .onGloballyPositioned { coords ->
                    menuCoordsRef[0] = coords
                }
                .graphicsLayer {
                    val s = menuScaleState.value
                    scaleX = s
                    scaleY = s
                }
                .clip(CircleShape)
                .background(brush = PROJECT_MENU_BG_BRUSH)
                .border(
                    width = 1.2.dp,
                    brush = PROJECT_MENU_BORDER_BRUSH,
                    shape = CircleShape
                )
                .clickable {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    menuPop = true
                    val coords = menuCoordsRef[0]
                    val anchor = if (coords != null && coords.isAttached) {
                        coords.positionInRoot() + Offset(
                            coords.size.width.toFloat(),
                            coords.size.height.toFloat()
                        )
                    } else Offset.Zero
                    onOpenMenu(anchor)
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = "Options",
                tint = Color.White,
                modifier = Modifier.size(17.dp)
            )
        }
    }
}
