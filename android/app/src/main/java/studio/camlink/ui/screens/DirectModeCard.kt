package studio.camlink.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import studio.camlink.direct.DirectModeState
import studio.camlink.ui.components.QrCodeImage
import studio.camlink.ui.components.SectionHeader
import studio.camlink.ui.components.StatusPill
import studio.camlink.ui.components.StudioCard
import studio.camlink.ui.components.WarningBanner
import studio.camlink.ui.theme.Accent
import studio.camlink.ui.theme.PanelElevated
import studio.camlink.ui.theme.Stroke
import studio.camlink.ui.theme.Success
import studio.camlink.ui.theme.TextPrimary
import studio.camlink.ui.theme.TextSecondary
import studio.camlink.ui.theme.TextTertiary

@Composable
fun DirectModeCard(
    state: DirectModeState,
    cameraReady: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onCopy: (String) -> Unit,
    onOpenCamera: () -> Unit,
) {
    StudioCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Accent.copy(alpha = 0.13f)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(if (state.running) Icons.Filled.Wifi else Icons.Filled.Link, null, tint = Accent, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Direct camera link",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "Phone-hosted · stable short link",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextTertiary,
                )
            }
            StatusPill(
                text = if (state.running) "LIVE" else "READY",
                color = if (state.running) Success else TextTertiary,
            )
        }

        Spacer(Modifier.height(12.dp))
        Text(
            if (state.running) {
                "Paste this stable URL into OBS once. The code survives restarts, so the Browser Source keeps working when the phone IP and port stay the same. No npm, domain or PC server is involved."
            } else {
                "Start the camera server on your phone, then paste the generated link into an OBS Browser Source. The phone negotiates WebRTC directly with OBS for H.264/VP8 video and Opus audio."
            },
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )

        if (state.error != null) {
            Spacer(Modifier.height(10.dp))
            WarningBanner(state.error)
        }

        if (state.running && state.url != null) {
            Spacer(Modifier.height(14.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(PanelElevated)
                    .padding(12.dp),
            ) {
                Text(
                    "OBS BROWSER SOURCE",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary,
                    fontFamily = FontFamily.Monospace,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    state.url,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextPrimary,
                    fontFamily = FontFamily.Monospace,
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onCopy(state.url) },
                        colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.Black),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Icon(Icons.Filled.ContentCopy, null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy link")
                    }
                    OutlinedButton(onClick = onStop, shape = RoundedCornerShape(8.dp)) {
                        Icon(Icons.Filled.Stop, null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Stop")
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                QrCodeImage(content = state.url, size = 150.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("Scan to preview", style = MaterialTheme.typography.labelSmall, color = TextTertiary)
                    Spacer(Modifier.height(5.dp))
                    Text(
                        "${state.resolution} · ${state.fps} fps · ${state.transport}",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary,
                        fontFamily = FontFamily.Monospace,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "${state.viewers} OBS/viewer${if (state.viewers == 1) "" else "s"} connected",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.viewers > 0) Success else TextTertiary,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        if (state.audio) "WebRTC video + microphone audio. No computer server or cloud."
                        else "WebRTC video. Grant microphone permission to include audio.",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextTertiary,
                    )
                }
            }
        } else {
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = onStart,
                enabled = cameraReady,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.Black),
                shape = RoundedCornerShape(10.dp),
            ) {
                Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(7.dp))
                Text(if (cameraReady) "Start camera link" else "Camera permission required")
            }
            if (!cameraReady) {
                TextButton(onClick = onOpenCamera) { Text("Open viewfinder and allow camera") }
            } else {
                Spacer(Modifier.height(6.dp))
                Text(
                    "The phone serves http://<phone-ip>:8080/c/<code> directly over Wi-Fi. The short code is stored on this phone and reused across restarts.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextTertiary,
                )
            }
        }
    }
}
