package com.yashraj.axiom.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.yashraj.axiom.ui.theme.AxiomCyan
import com.yashraj.axiom.ui.theme.AxiomIndigo

/**
 * Interactive freehand Circle-to-Ask overlay triggered by long-pressing the AI orb.
 * Returns the screen-space bounding Rect of the circled region on release.
 */
@Composable
fun CircleToAskOverlay(
    onRegionCircled: (Rect) -> Unit,
    onCancel: () -> Unit
) {
    var points by remember { mutableStateOf<List<Offset>>(emptyList()) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x660A0D14))
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { start ->
                        points = listOf(start)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        points = points + change.position
                    },
                    onDragEnd = {
                        if (points.size >= 4) {
                            var minX = Float.MAX_VALUE
                            var minY = Float.MAX_VALUE
                            var maxX = Float.MIN_VALUE
                            var maxY = Float.MIN_VALUE
                            for (p in points) {
                                if (p.x < minX) minX = p.x
                                if (p.y < minY) minY = p.y
                                if (p.x > maxX) maxX = p.x
                                if (p.y > maxY) maxY = p.y
                            }
                            if ((maxX - minX) > 28f && (maxY - minY) > 28f) {
                                val pad = 20f
                                onRegionCircled(
                                    Rect(
                                        left = (minX - pad).coerceAtLeast(0f),
                                        top = (minY - pad).coerceAtLeast(0f),
                                        right = maxX + pad,
                                        bottom = maxY + pad
                                    )
                                )
                            } else {
                                points = emptyList()
                            }
                        } else {
                            points = emptyList()
                        }
                    },
                    onDragCancel = { points = emptyList() }
                )
            }
    ) {
        // Freehand glowing stroke
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (points.size >= 2) {
                val path = Path().apply {
                    moveTo(points.first().x, points.first().y)
                    for (i in 1 until points.size) {
                        lineTo(points[i].x, points[i].y)
                    }
                }
                drawPath(
                    path = path,
                    brush = Brush.linearGradient(listOf(AxiomIndigo, AxiomCyan)),
                    style = Stroke(
                        width = 16f,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    ),
                    alpha = 0.35f
                )
                drawPath(
                    path = path,
                    brush = Brush.linearGradient(listOf(AxiomIndigo, AxiomCyan)),
                    style = Stroke(
                        width = 7f,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }
        }

        // Instruction banner
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = Color(0xEE121722),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 18.dp, start = 16.dp, end = 16.dp)
        ) {
            Row(
                modifier = Modifier.padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = AxiomCyan
                )
                Text(
                    text = "Circle any formula, diagram, or text to ask",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White
                )
                IconButton(onClick = onCancel) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Cancel Circle to Ask",
                        tint = Color.White
                    )
                }
            }
        }
    }
}
