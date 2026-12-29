package com.yashraj.axiom.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.yashraj.axiom.ui.theme.AxiomAmber
import com.yashraj.axiom.ui.theme.AxiomCyan
import com.yashraj.axiom.ui.theme.AxiomEmerald
import com.yashraj.axiom.ui.theme.AxiomIndigo
import kotlin.math.roundToInt

/**
 * Floating, freely draggable AI orb with magnetic edge snapping:
 *  - Tap: Open AI Assistant modal
 *  - Long-Press: Activate Circle-to-Ask over the chapter page
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DraggableAiOrb(
    containerSize: IntSize,
    isAiReady: Boolean,
    isApiActive: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val orbSizePx = with(density) { 60.dp.toPx() }
    val marginPx = with(density) { 16.dp.toPx() }
    val topSafePx = with(density) { 76.dp.toPx() }
    val bottomSafePx = with(density) { 36.dp.toPx() }

    var initialized by remember { mutableStateOf(false) }
    var rawX by remember { mutableFloatStateOf(0f) }
    var rawY by remember { mutableFloatStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }

    if (!initialized && containerSize.width > 0 && containerSize.height > 0) {
        rawX = (containerSize.width - orbSizePx - marginPx).coerceAtLeast(marginPx)
        rawY = (containerSize.height * 0.72f).coerceIn(
            topSafePx,
            (containerSize.height - orbSizePx - bottomSafePx).coerceAtLeast(topSafePx)
        )
        initialized = true
    }

    val targetOffset = IntOffset(rawX.roundToInt(), rawY.roundToInt())
    val animatedOffset by animateIntOffsetAsState(
        targetValue = targetOffset,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "ai_orb_offset"
    )

    val effectiveOffset = if (isDragging) targetOffset else animatedOffset

    Box(
        modifier = modifier
            .offset { effectiveOffset }
            .size(60.dp)
            .shadow(14.dp, CircleShape, ambientColor = AxiomIndigo, spotColor = AxiomCyan)
            .clip(CircleShape)
            .background(
                Brush.linearGradient(
                    colors = if (isApiActive) listOf(AxiomIndigo, AxiomCyan)
                    else listOf(Color(0xFF059669), AxiomCyan)
                )
            )
            .border(1.5.dp, Color.White.copy(alpha = 0.45f), CircleShape)
            .pointerInput(containerSize) {
                detectDragGestures(
                    onDragStart = { isDragging = true },
                    onDragEnd = {
                        isDragging = false
                        val maxX = (containerSize.width - orbSizePx - marginPx).coerceAtLeast(marginPx)
                        rawX = if (rawX + orbSizePx / 2f < containerSize.width / 2f) marginPx else maxX
                    },
                    onDragCancel = { isDragging = false }
                ) { change, dragAmount ->
                    change.consume()
                    val maxX = (containerSize.width - orbSizePx - marginPx).coerceAtLeast(marginPx)
                    val maxY = (containerSize.height - orbSizePx - bottomSafePx).coerceAtLeast(topSafePx)
                    rawX = (rawX + dragAmount.x).coerceIn(marginPx, maxX)
                    rawY = (rawY + dragAmount.y).coerceIn(topSafePx, maxY)
                }
            }
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.AutoAwesome,
            contentDescription = "Tap for AI, Long-press for Circle to Ask",
            tint = Color.White,
            modifier = Modifier.size(28.dp)
        )

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(9.dp)
                .size(10.dp)
                .clip(CircleShape)
                .background(if (isAiReady) AxiomEmerald else AxiomAmber)
                .border(1.5.dp, Color(0xFF0A0D14), CircleShape)
        )
    }
}
