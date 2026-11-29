package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.HeadPose
import com.example.model.Vec3
import com.example.ui.theme.AmberTelemetry
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldTelemetry
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateSurfaceVariant
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun RoomDisplacementRadar(
    pose: HeadPose,
    trailPoints: List<Vec3>,
    playAreaRadiusMeters: Float,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(220.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(SlateSurfaceVariant.copy(alpha = 0.65f))
            .border(1.dp, SlateBorder, RoundedCornerShape(16.dp))
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Top-Down X/Z Radar
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val diameter = size.minDimension * 0.9f
                val radiusPx = diameter * 0.5f
                val center = Offset(size.width * 0.5f, size.height * 0.5f)
                val maxR = playAreaRadiusMeters.coerceAtLeast(0.5f)
                val pxPerMeter = radiusPx / maxR

                // Subtle radial background
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(CyanPrimary.copy(alpha = 0.12f), Color.Transparent),
                        center = center,
                        radius = radiusPx
                    ),
                    radius = radiusPx,
                    center = center
                )

                // Concentric metric rings (0.5m, 1.0m, boundary)
                val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                var m = 1.0f
                while (m < maxR) {
                    drawCircle(
                        color = SlateBorder,
                        radius = m * pxPerMeter,
                        center = center,
                        style = Stroke(width = 1.5f, pathEffect = dash)
                    )
                    m += 1.0f
                }

                // Outer boundary circle
                drawCircle(
                    color = CyanPrimary.copy(alpha = 0.45f),
                    radius = radiusPx,
                    center = center,
                    style = Stroke(width = 2.5f)
                )

                // Crosshair axes
                drawLine(
                    color = SlateBorder,
                    start = Offset(center.x - radiusPx, center.y),
                    end = Offset(center.x + radiusPx, center.y),
                    strokeWidth = 1.5f
                )
                drawLine(
                    color = SlateBorder,
                    start = Offset(center.x, center.y - radiusPx),
                    end = Offset(center.x, center.y + radiusPx),
                    strokeWidth = 1.5f
                )

                // Breadcrumb trail (X = right, Z = forward -> -Z is UP on radar)
                if (trailPoints.size >= 2) {
                    val count = trailPoints.size
                    for (idx in 1 until count) {
                        val p0 = trailPoints[idx - 1]
                        val p1 = trailPoints[idx]
                        val alpha = (idx.toFloat() / count).coerceIn(0.15f, 0.9f)
                        drawLine(
                            color = CyanPrimary.copy(alpha = alpha),
                            start = Offset(center.x + p0.x * pxPerMeter, center.y + p0.z * pxPerMeter),
                            end = Offset(center.x + p1.x * pxPerMeter, center.y + p1.z * pxPerMeter),
                            strokeWidth = 3f,
                            cap = StrokeCap.Round
                        )
                    }
                }

                // Current head marker + facing FOV cone
                val hx = (center.x + pose.position.x * pxPerMeter).coerceIn(
                    center.x - radiusPx,
                    center.x + radiusPx
                )
                val hy = (center.y + pose.position.z * pxPerMeter).coerceIn(
                    center.y - radiusPx,
                    center.y + radiusPx
                )
                val headCenter = Offset(hx, hy)

                val yawRad = Math.toRadians((-pose.eulerDeg.y).toDouble()).toFloat()
                val coneLen = 36f
                val halfSpread = 0.48f
                val conePath = Path().apply {
                    moveTo(headCenter.x, headCenter.y)
                    lineTo(
                        headCenter.x + sin(yawRad - halfSpread) * coneLen,
                        headCenter.y - cos(yawRad - halfSpread) * coneLen
                    )
                    lineTo(
                        headCenter.x + sin(yawRad + halfSpread) * coneLen,
                        headCenter.y - cos(yawRad + halfSpread) * coneLen
                    )
                    close()
                }
                val dotColor = if (pose.isStationaryZupt) EmeraldTelemetry else CyanPrimary
                drawPath(path = conePath, color = dotColor.copy(alpha = 0.28f))
                drawCircle(color = dotColor, radius = 8f, center = headCenter)
                drawCircle(color = Color.White, radius = 3.5f, center = headCenter)
            }

            Text(
                text = String.format(Locale.US, "R=%.1fm", playAreaRadiusMeters),
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted,
                modifier = Modifier.align(Alignment.TopStart)
            )
            Text(
                text = "FWD (-Z)",
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted,
                modifier = Modifier.align(Alignment.TopCenter)
            )
        }

        // Vertical Y Elevation Bar
        Column(
            modifier = Modifier
                .width(56.dp)
                .fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "ALT Y",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 6.dp)
                    .width(16.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF0A101B))
                    .border(1.dp, SlateBorder, RoundedCornerShape(8.dp))
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val midY = size.height * 0.5f
                    drawLine(
                        color = SlateBorder,
                        start = Offset(0f, midY),
                        end = Offset(size.width, midY),
                        strokeWidth = 2f
                    )
                    val clampedY = pose.position.y.coerceIn(-1.5f, 1.5f)
                    val norm = -clampedY / 1.5f // +Y up
                    val barY = midY + norm * (size.height * 0.45f)
                    val top = minOf(midY, barY)
                    val h = kotlin.math.abs(barY - midY).coerceAtLeast(4f)
                    drawRect(
                        color = AmberTelemetry,
                        topLeft = Offset(2f, top),
                        size = Size(size.width - 4f, h)
                    )
                }
            }
            Text(
                text = String.format(Locale.US, "%+.2fm", pose.position.y),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = AmberTelemetry
            )
        }
    }
}

@Composable
fun HeadAttitudeHorizon(
    pose: HeadPose,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .height(140.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(SlateSurfaceVariant.copy(alpha = 0.65f))
            .border(1.dp, SlateBorder, RoundedCornerShape(16.dp))
            .padding(12.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = size.minDimension * 0.44f
            val center = Offset(size.width * 0.5f, size.height * 0.5f)

            drawCircle(
                color = Color(0xFF0A101B),
                radius = radius,
                center = center
            )
            drawCircle(
                color = SlateBorder,
                radius = radius,
                center = center,
                style = Stroke(width = 2.5f)
            )

            // Pitch & Roll horizon line
            val pitchOffset = (pose.eulerDeg.x.coerceIn(-45f, 45f) / 45f) * (radius * 0.65f)
            rotate(degrees = -pose.eulerDeg.z, pivot = center) {
                drawLine(
                    color = CyanPrimary,
                    start = Offset(center.x - radius * 0.72f, center.y + pitchOffset),
                    end = Offset(center.x + radius * 0.72f, center.y + pitchOffset),
                    strokeWidth = 3f,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = CyanPrimary.copy(alpha = 0.4f),
                    start = Offset(center.x - radius * 0.35f, center.y + pitchOffset - 14f),
                    end = Offset(center.x + radius * 0.35f, center.y + pitchOffset - 14f),
                    strokeWidth = 1.5f
                )
                drawLine(
                    color = EmeraldTelemetry.copy(alpha = 0.4f),
                    start = Offset(center.x - radius * 0.35f, center.y + pitchOffset + 14f),
                    end = Offset(center.x + radius * 0.35f, center.y + pitchOffset + 14f),
                    strokeWidth = 1.5f
                )
            }

            // Fixed center reticle
            drawCircle(
                color = AmberTelemetry,
                radius = 5f,
                center = center,
                style = Stroke(width = 2f)
            )
        }

        Text(
            text = "ATTITUDE",
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
            modifier = Modifier.align(Alignment.TopStart)
        )
    }
}
