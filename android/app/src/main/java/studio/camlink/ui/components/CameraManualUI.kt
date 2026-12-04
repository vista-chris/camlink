package studio.camlink.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import studio.camlink.ui.theme.TextSecondary

enum class ManualControl(val label: String) {
    LENS("LENS"),
    FPS("FPS"),
    SHUTTER("SHUTTER"),
    ISO("ISO"),
    WHITE_BALANCE("WB"),
    TINT("TINT"),
}

val ManualBlue = Color(0xFF3B9EFF)

@Composable
fun HudMetric(
    label: String,
    value: String,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    androidx.compose.foundation.layout.Column(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .then(if (selected) Modifier.background(ManualBlue) else Modifier)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 5.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) Color.White.copy(alpha = 0.72f) else TextSecondary,
            fontFamily = FontFamily.Monospace,
            fontSize = 7.sp,
        )
        Text(
            value,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) Color.White else Color.White.copy(alpha = 0.92f),
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
        )
    }
}

/**
 * Discrete Blackmagic-style parameter ruler. Values are supplied in display
 * order; drag/tap chooses an index and AUTO releases the parameter to the
 * camera.
 */
@Composable
fun ManualRuler(
    title: String,
    labels: List<String>,
    selectedIndex: Int,
    auto: Boolean,
    onIndexChange: (Int) -> Unit,
    onAuto: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (labels.isEmpty()) return
    val density = LocalDensity.current
    val current = labels[selectedIndex.coerceIn(0, labels.lastIndex)]
    val paint = remember(density) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.White.copy(alpha = 0.65f).toArgb()
            textSize = with(density) { 9.sp.toPx() }
            typeface = Typeface.MONOSPACE
            textAlign = Paint.Align.CENTER
        }
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(84.dp),
    ) {
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                current,
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.58f))
                    .padding(horizontal = 10.dp, vertical = 2.dp),
            )
            androidx.compose.foundation.layout.Spacer(Modifier.width(10.dp))
            Text(
                if (auto) "AUTO" else "MANUAL",
                style = MaterialTheme.typography.labelSmall,
                color = if (auto) ManualBlue else TextSecondary,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .border(1.dp, (if (auto) ManualBlue else TextSecondary).copy(alpha = 0.5f), RoundedCornerShape(5.dp))
                    .clickable(onClick = onAuto)
                    .padding(horizontal = 7.dp, vertical = 3.dp),
            )
        }
        Canvas(
            Modifier
                .fillMaxSize()
                .padding(top = 30.dp)
                .pointerInput(labels.size) {
                    detectTapGestures { offset ->
                        val left = 15.dp.toPx()
                        val usable = (size.width - left * 2).coerceAtLeast(1f)
                        val index = (((offset.x - left) / usable) * (labels.size - 1))
                            .toInt().coerceIn(0, labels.lastIndex)
                        onIndexChange(index)
                    }
                }
                .pointerInput(labels.size) {
                    detectDragGestures { change, _ ->
                        val left = 15.dp.toPx()
                        val usable = (size.width - left * 2).coerceAtLeast(1f)
                        val index = (((change.position.x - left) / usable) * (labels.size - 1))
                            .toInt().coerceIn(0, labels.lastIndex)
                        onIndexChange(index)
                        change.consume()
                    }
                },
        ) {
            val left = 15.dp.toPx()
            val right = size.width - 15.dp.toPx()
            val lineY = size.height * 0.36f
            val usable = (right - left).coerceAtLeast(1f)
            fun xFor(index: Int): Float =
                if (labels.size <= 1) left else left + usable * index / labels.lastIndex.toFloat()

            drawLine(
                Color.White.copy(alpha = 0.22f),
                Offset(left, lineY),
                Offset(right, lineY),
                strokeWidth = 1.2.dp.toPx(),
            )
            val thumbX = xFor(selectedIndex.coerceIn(0, labels.lastIndex))
            drawLine(ManualBlue, Offset(left, lineY), Offset(thumbX, lineY), strokeWidth = 2.dp.toPx())
            val step = ((labels.size - 1) / 6).coerceAtLeast(1)
            labels.indices.forEach { index ->
                val x = xFor(index)
                val major = index == 0 || index == labels.lastIndex || index % step == 0
                drawLine(
                    if (major) Color.White.copy(alpha = 0.62f) else Color.White.copy(alpha = 0.25f),
                    Offset(x, lineY - if (major) 6.dp.toPx() else 3.dp.toPx()),
                    Offset(x, lineY + if (major) 6.dp.toPx() else 3.dp.toPx()),
                    strokeWidth = 1.dp.toPx(),
                )
                if (major && index != selectedIndex.coerceIn(0, labels.lastIndex)) {
                    drawContext.canvas.nativeCanvas.drawText(
                        labels[index],
                        x,
                        lineY + 19.dp.toPx(),
                        paint,
                    )
                }
            }
            drawLine(
                ManualBlue,
                Offset(thumbX, lineY - 8.dp.toPx()),
                Offset(thumbX, lineY + 8.dp.toPx()),
                strokeWidth = 2.dp.toPx(),
            )
            drawCircle(Color.White, 4.dp.toPx(), Offset(thumbX, lineY))
            drawCircle(ManualBlue, 2.4.dp.toPx(), Offset(thumbX, lineY))
        }
    }
}
