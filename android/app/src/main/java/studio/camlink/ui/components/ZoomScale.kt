package studio.camlink.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import studio.camlink.ui.theme.Accent
import studio.camlink.ui.theme.StrokeSoft
import studio.camlink.ui.theme.TextSecondary
import studio.camlink.util.Formatters
import kotlin.math.exp
import kotlin.math.ln

/**
 * Vertical zoom ruler used on the right edge of the viewfinder.
 *
 * Zoom is logarithmic so the useful 1×–3× range gets most of the travel. Drag
 * anywhere on the scale (or tap a tick) to set the ratio; major stops are
 * labelled like a lens scale.
 */
@Composable
fun ZoomScale(
    minZoom: Float,
    maxZoom: Float,
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 210.dp,
) {
    val low = minZoom.coerceAtLeast(0.1f)
    val high = maxZoom.coerceAtLeast(low + 0.01f)
    val logLow = ln(low)
    val logHigh = ln(high)
    val density = LocalDensity.current
    val labelColor = TextSecondary.toArgb()
    val accent = Accent

    val tickRatios = remember(low, high) {
        buildList {
            add(low)
            if (low <= 0.5f && high >= 0.5f) add(0.5f)
            if (low <= 1f && high >= 1f) add(1f)
            if (low <= 2f && high >= 2f) add(2f)
            if (low <= 3f && high >= 3f) add(3f)
            if (low <= 5f && high >= 5f) add(5f)
            add(high)
        }.distinct().sorted()
    }

    fun ratioAt(t: Float): Float {
        val clamped = t.coerceIn(0f, 1f)
        return exp(logLow + (logHigh - logLow) * clamped).coerceIn(low, high)
    }

    fun tFor(ratio: Float): Float =
        ((ln(ratio.coerceAtLeast(low)) - logLow) / (logHigh - logLow)).coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .width(58.dp)
            .height(height)
            .pointerInput(low, high) {
                detectTapGestures { offset ->
                    val pad = with(density) { 14.dp.toPx() }
                    val usable = (size.height - pad * 2).coerceAtLeast(1f)
                    val t = ((size.height - pad - offset.y) / usable).coerceIn(0f, 1f)
                    onValueChange(ratioAt(t))
                }
            }
            .pointerInput(low, high) {
                detectVerticalDragGestures(
                    onDragStart = { offset ->
                        val pad = 14.dp.toPx()
                        val usable = (size.height - pad * 2).coerceAtLeast(1f)
                        val t = ((size.height - pad - offset.y) / usable).coerceIn(0f, 1f)
                        onValueChange(ratioAt(t))
                    },
                ) { change, _ ->
                    val pad = 14.dp.toPx()
                    val usable = (size.height - pad * 2).coerceAtLeast(1f)
                    val t = ((size.height - pad - change.position.y) / usable).coerceIn(0f, 1f)
                    onValueChange(ratioAt(t))
                    change.consume()
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val pad = 14.dp.toPx()
            val trackX = size.width - 11.dp.toPx()
            val top = pad
            val bottom = size.height - pad
            val usable = (bottom - top).coerceAtLeast(1f)
            fun yFor(ratio: Float): Float = top + (1f - tFor(ratio)) * usable

            drawLine(
                color = Color.White.copy(alpha = 0.16f),
                start = Offset(trackX, top),
                end = Offset(trackX, bottom),
                strokeWidth = 2.dp.toPx(),
            )

            val thumbY = yFor(value)
            drawLine(
                color = accent,
                start = Offset(trackX, thumbY),
                end = Offset(trackX, bottom),
                strokeWidth = 2.dp.toPx(),
            )

            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = labelColor
                textSize = with(density) { 9.sp.toPx() }
                typeface = Typeface.MONOSPACE
            }
            tickRatios.forEach { ratio ->
                val y = yFor(ratio)
                val major = ratio == low || ratio == high || ratio in listOf(1f, 2f, 5f)
                drawLine(
                    color = if (major) Color.White.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.22f),
                    start = Offset(trackX - if (major) 5.dp.toPx() else 3.dp.toPx(), y),
                    end = Offset(trackX + 1.dp.toPx(), y),
                    strokeWidth = if (major) 1.2.dp.toPx() else 1.dp.toPx(),
                )
                if (major) {
                    drawContext.canvas.nativeCanvas.drawText(
                        Formatters.zoom(ratio),
                        2.dp.toPx(),
                        y + with(density) { 3.sp.toPx() },
                        paint,
                    )
                }
            }

            drawCircle(color = Color.White.copy(alpha = 0.9f), radius = 5.5.dp.toPx(), center = Offset(trackX, thumbY))
            drawCircle(color = accent, radius = 3.6.dp.toPx(), center = Offset(trackX, thumbY))
        }
    }
}

/**
 * Blackmagic-style horizontal zoom ruler used in portrait. The current ratio is
 * shown above the scale, tick stops are labelled, and dragging anywhere on the
 * ruler changes zoom logarithmically.
 */
@Composable
fun ZoomScaleHorizontal(
    minZoom: Float,
    maxZoom: Float,
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val low = minZoom.coerceAtLeast(0.1f)
    val high = maxZoom.coerceAtLeast(low + 0.01f)
    val logLow = ln(low)
    val logHigh = ln(high)
    val density = LocalDensity.current
    val accent = Color(0xFF3B9EFF)
    val paint = remember(density) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TextSecondary.toArgb()
            textSize = with(density) { 9.sp.toPx() }
            typeface = Typeface.MONOSPACE
            textAlign = Paint.Align.CENTER
        }
    }
    val tickRatios = remember(low, high) {
        buildList {
            add(low)
            listOf(0.5f, 1f, 1.5f, 2f, 2.5f, 3f, 3.5f, 5f).forEach {
                if (it in low..high) add(it)
            }
            add(high)
        }.distinct().sorted()
    }

    fun ratioAt(t: Float): Float =
        exp(logLow + (logHigh - logLow) * t.coerceIn(0f, 1f)).coerceIn(low, high)

    fun tFor(ratio: Float): Float =
        ((ln(ratio.coerceAtLeast(low)) - logLow) / (logHigh - logLow)).coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(70.dp)
            .pointerInput(low, high) {
                detectTapGestures { offset ->
                    val left = 16.dp.toPx()
                    val usable = (size.width - left * 2).coerceAtLeast(1f)
                    onValueChange(ratioAt((offset.x - left) / usable))
                }
            }
            .pointerInput(low, high) {
                detectDragGestures { change, _ ->
                    val left = 16.dp.toPx()
                    val usable = (size.width - left * 2).coerceAtLeast(1f)
                    onValueChange(ratioAt((change.position.x - left) / usable))
                    change.consume()
                }
            },
    ) {
        Text(
            Formatters.zoom(value),
            style = MaterialTheme.typography.labelLarge,
            color = Color.White,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 3.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 8.dp, vertical = 2.dp),
        )
        Canvas(Modifier.fillMaxSize().padding(top = 24.dp)) {
            val left = 16.dp.toPx()
            val right = size.width - 16.dp.toPx()
            val lineY = size.height * 0.38f
            val usable = (right - left).coerceAtLeast(1f)
            fun xFor(ratio: Float): Float = left + tFor(ratio) * usable

            drawLine(
                color = Color.White.copy(alpha = 0.18f),
                start = Offset(left, lineY),
                end = Offset(right, lineY),
                strokeWidth = 1.5.dp.toPx(),
            )
            val thumbX = xFor(value)
            drawLine(
                color = accent,
                start = Offset(left, lineY),
                end = Offset(thumbX, lineY),
                strokeWidth = 2.dp.toPx(),
            )
            tickRatios.forEach { ratio ->
                val x = xFor(ratio)
                val labelled = ratio in listOf(1f, 1.5f, 2f, 2.5f, 3f, 3.5f, 5f) ||
                    ratio == low || ratio == high
                drawLine(
                    color = if (labelled) Color.White.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.24f),
                    start = Offset(x, lineY - if (labelled) 7.dp.toPx() else 4.dp.toPx()),
                    end = Offset(x, lineY + if (labelled) 7.dp.toPx() else 4.dp.toPx()),
                    strokeWidth = 1.dp.toPx(),
                )
                if (labelled && (tickRatios.size <= 8 || ratio in listOf(1f, 2f, 3f, 5f))) {
                    drawContext.canvas.nativeCanvas.drawText(
                        Formatters.zoom(ratio),
                        x,
                        lineY + 20.dp.toPx(),
                        paint,
                    )
                }
            }
            drawLine(
                color = accent,
                start = Offset(thumbX, lineY - 9.dp.toPx()),
                end = Offset(thumbX, lineY + 9.dp.toPx()),
                strokeWidth = 2.dp.toPx(),
            )
            drawCircle(color = Color.White, radius = 4.5.dp.toPx(), center = Offset(thumbX, lineY))
            drawCircle(color = accent, radius = 2.8.dp.toPx(), center = Offset(thumbX, lineY))
        }
    }
}
