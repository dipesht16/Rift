package com.dipesht16.riftwalls.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dipesht16.riftwalls.data.repository.AppUpdateInfo
import com.dipesht16.riftwalls.data.repository.AppUpdater
import com.dipesht16.riftwalls.ui.theme.AppColors
import kotlin.math.roundToInt

@Composable
fun AppUpdateDialog(
    info: AppUpdateInfo,
    isDownloading: Boolean,
    downloadProgress: Float,
    errorMessage: String?,
    onInstallClick: () -> Unit,
    onDismiss: () -> Unit
) {
    val abiLabel = remember(info) { AppUpdater.selectedAbiLabel(info) }

    LiquidGlassAlertDialog(
        onDismissRequest = {
            if (!isDownloading && !info.forceUpdate) onDismiss()
        },
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Update Available Â· v${info.versionName}",
                    color = AppColors.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.10f))
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = "Optimized for $abiLabel Â· Keeps all data",
                        color = AppColors.TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (info.changelog.isNotBlank()) {
                    Text(
                        text = info.changelog,
                        color = AppColors.TextSecondary,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                } else {
                    Text(
                        text = "A new version is ready to install. Your saved wallpapers and settings will be preserved.",
                        color = AppColors.TextSecondary,
                        fontSize = 13.sp
                    )
                }

                if (isDownloading) {
                    Spacer(modifier = Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { downloadProgress.coerceIn(0f, 1f) },
                        color = AppColors.AccentGold,
                        trackColor = Color.White.copy(alpha = 0.14f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(50))
                    )
                    Text(
                        text = "Downloading update... ${(downloadProgress * 100f).roundToInt()}%",
                        color = AppColors.TextMuted,
                        fontSize = 12.sp
                    )
                }

                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        color = Color(0xFFFF6B6B),
                        fontSize = 12.sp
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !isDownloading,
                onClick = onInstallClick
            ) {
                Text(
                    text = if (isDownloading) "Downloading..." else "Install Update",
                    color = if (isDownloading) AppColors.TextMuted else AppColors.AccentGold,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = if (!info.forceUpdate && !isDownloading) {
            {
                TextButton(onClick = onDismiss) {
                    Text("Later", color = AppColors.TextSecondary)
                }
            }
        } else null
    )
}
