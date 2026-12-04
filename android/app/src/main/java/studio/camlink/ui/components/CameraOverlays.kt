package studio.camlink.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import studio.camlink.ui.theme.Accent
import studio.camlink.ui.theme.Success
import kotlin.math.abs

/**
 * Viewfinder HUD: rule-of-thirds grid, action-safe rectangle, accelerometer
 * horizon and tap-focus ring. All drawing is vector/Compose based so it scales
 * across phone and tablet layouts.
 */
@Composable
fun CameraOverlays(
    showGrid: Boolean,
    showSafeArea: Boolean,
    rollDegrees: Float?,
    focusPoint: Offset?,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        if (showGrid) drawGrid()
        if (showSafeArea) drawSafeArea()
        if (rollDegrees != null) drawHorizon(rollDegrees)
        focusPoint?.let { drawFocusRing(it) }
    }
}

private fun DrawScope.drawGrid() {
    val color = Color.White.copy(alpha = 0.22f)
    val stroke = 1.dp.toPx()
    val thirdWidth = size.width / 3f
    val thirdHeight = size.height / 3f
    for (index in 1..2) {
        drawLine(
            color = color,
            start = Offset(thirdWidth * index, 0f),
            end = Offset(thirdWidth * index, size.height),
            strokeWidth = stroke,
        )
        drawLine(
            color = color,
            start = Offset(0f, thirdHeight * index),
            end = Offset(size.width, thirdHeight * index),
            strokeWidth = stroke,
        )
    }
    drawLine(
        color = Color.White.copy(alpha = 0.35f),
        start = Offset(size.width / 2f - 8.dp.toPx(), size.height / 2f),
        end = Offset(size.width / 2f + 8.dp.toPx(), size.height / 2f),
        strokeWidth = stroke,
    )
    drawLine(
        color = Color.White.copy(alpha = 0.35f),
        start = Offset(size.width / 2f, size.height / 2f - 8.dp.toPx()),
        end = Offset(size.width / 2f, size.height / 2f + 8.dp.toPx()),
        strokeWidth = stroke,
    )
}

private fun DrawScope.drawSafeArea() {
    val insetX = size.width * 0.05f
    val insetY = size.height * 0.05f
    drawRect(
        color = Color.White.copy(alpha = 0.35f),
        topLeft = Offset(insetX, insetY),
        size = Size(size.width - insetX * 2f, size.height - insetY * 2f),
        style = Stroke(width = 1.dp.toPx()),
    )
    drawRect(
        color = Color.White.copy(alpha = 0.28f),
        topLeft = Offset(size.width * 0.1f, size.height * 0.1f),
        size = Size(size.width * 0.8f, size.height * 0.8f),
        style = Stroke(width = 1.dp.toPx()),
    )
}

private fun DrawScope.drawHorizon(rollDegrees: Float) {
    val center = Offset(size.width / 2f, size.height / 2f)
    val level = abs(rollDegrees) < 1.5f
    val color = if (level) Success else Color.White.copy(alpha = 0.75f)
    rotate(degrees = -rollDegrees, pivot = center) {
        drawLine(
            color = color,
            start = Offset(size.width * 0.32f, center.y),
            end = Offset(size.width * 0.68f, center.y),
            strokeWidth = if (level) 2.dp.toPx() else 1.dp.toPx(),
        )
        drawCircle(
            color = color,
            radius = 3.dp.toPx(),
            center = center,
        )
    }
}

private fun DrawScope.drawFocusRing(point: Offset) {
    drawCircle(
        color = Accent,
        radius = 34.dp.toPx(),
        center = point,
        style = Stroke(width = 2.dp.toPx()),
    )
    drawCircle(
        color = Accent.copy(alpha = 0.35f),
        radius = 4.dp.toPx(),
        center = point,
    )
    val tick = 9.dp.toPx()
    drawLine(
        color = Accent,
        start = Offset(point.x - tick, point.y),
        end = Offset(point.x - tick - 10.dp.toPx(), point.y),
        strokeWidth = 2.dp.toPx(),
    )
    drawLine(
        color = Accent,
        start = Offset(point.x + tick, point.y),
        end = Offset(point.x + tick + 10.dp.toPx(), point.y),
        strokeWidth = 2.dp.toPx(),
    )
    drawLine(
        color = Accent,
        start = Offset(point.x, point.y - tick),
        end = Offset(point.x, point.y - tick - 10.dp.toPx()),
        strokeWidth = 2.dp.toPx(),
    )
    drawLine(
        color = Accent,
        start = Offset(point.x, point.y + tick),
        end = Offset(point.x, point.y + tick + 10.dp.toPx()),
        strokeWidth = 2.dp.toPx(),
    )
}
