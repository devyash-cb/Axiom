package com.yashraj.axiom.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.yashraj.axiom.ui.theme.AxiomAmber
import com.yashraj.axiom.ui.theme.AxiomRose
import kotlin.math.roundToInt

@Composable
fun DraggableDevBall(
    containerSize: IntSize,
    errorCount: Int,
    onClick: () -> Unit
) {
    val density = LocalDensity.current
    val orbPx = with(density) { 48.dp.toPx() }
    val marginPx = with(density) { 14.dp.toPx() }

    var offsetX by remember { mutableFloatStateOf(marginPx) }
    var offsetY by remember { mutableFloatStateOf(260f) }
    var initialized by remember { mutableStateOf(false) }

    LaunchedEffect(containerSize) {
        if (!initialized && containerSize.width > 0 && containerSize.height > 0) {
            offsetX = marginPx
            offsetY = (containerSize.height * 0.24f).coerceIn(marginPx, containerSize.height - orbPx - marginPx)
            initialized = true
        }
    }

    val maxX = (containerSize.width - orbPx - marginPx).coerceAtLeast(marginPx)
    val maxY = (containerSize.height - orbPx - marginPx).coerceAtLeast(marginPx)

    Box(
        modifier = Modifier
            .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
            .pointerInput(containerSize) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    offsetX = (offsetX + dragAmount.x).coerceIn(marginPx, maxX)
                    offsetY = (offsetY + dragAmount.y).coerceIn(marginPx, maxY)
                }
            }
    ) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            border = BorderStroke(1.5.dp, if (errorCount > 0) AxiomRose else AxiomAmber),
            color = Color(0xFF111827),
            modifier = Modifier
                .size(48.dp)
                .shadow(10.dp, CircleShape)
        ) {
            Box(
                modifier = Modifier.background(
                    Brush.radialGradient(
                        colors = listOf(
                            (if (errorCount > 0) AxiomRose else AxiomAmber).copy(alpha = 0.28f),
                            Color(0xFF090D16)
                        )
                    )
                ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.BugReport,
                    contentDescription = "Open Dev Logs",
                    tint = if (errorCount > 0) AxiomRose else AxiomAmber,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}
