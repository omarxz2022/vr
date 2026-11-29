package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.CalibrationState
import com.example.model.ConnectionStatus
import com.example.model.HeadPose
import com.example.model.LinkState
import com.example.model.TrackerSettings
import com.example.model.Vec3
import com.example.ui.components.HeadAttitudeHorizon
import com.example.ui.components.RoomDisplacementRadar
import com.example.ui.theme.AmberTelemetry
import com.example.ui.theme.CrimsonTelemetry
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldTelemetry
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SlateSurfaceVariant
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary
import java.util.Locale

@Composable
fun DashboardScreen(
    pose: HeadPose,
    trailPoints: List<Vec3>,
    settings: TrackerSettings,
    connectionStatus: ConnectionStatus,
    calibrationState: CalibrationState,
    onRecenter: () -> Unit,
    onCalibrateBias: () -> Unit,
    onToggleUsbLink: () -> Unit,
    onEnterVrMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Hero Headset Card
        item {
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = SlateSurface),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, SlateBorder, RoundedCornerShape(22.dp))
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Image(
                        painter = painterResource(id = R.drawable.img_vr_headset_hero),
                        contentDescription = "WireVR headset with USB-C cable and 3D axes",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(175.dp)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(175.dp)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        ObsidianBg.copy(alpha = 0.25f),
                                        ObsidianBg.copy(alpha = 0.94f)
                                    )
                                )
                            )
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                            .align(Alignment.BottomStart),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusPill(
                                label = if (settings.wiredOnlyMode) {
                                    stringResource(R.string.status_wired_locked)
                                } else {
                                    stringResource(R.string.status_lan_allowed)
                                },
                                color = if (settings.wiredOnlyMode) EmeraldTelemetry else AmberTelemetry,
                                icon = if (settings.wiredOnlyMode) Icons.Outlined.Lock else Icons.Outlined.WifiOff
                            )
                            val linkColor = when (connectionStatus.linkState) {
                                LinkState.STREAMING -> CyanPrimary
                                LinkState.BLOCKED_NO_WIRED_LINK, LinkState.ERROR -> CrimsonTelemetry
                                LinkState.IDLE -> TextSecondary
                            }
                            StatusPill(
                                label = when (connectionStatus.linkState) {
                                    LinkState.STREAMING -> "${connectionStatus.actualSendHz} Hz USB"
                                    LinkState.BLOCKED_NO_WIRED_LINK -> "NO USB LINK"
                                    LinkState.ERROR -> "LINK ERROR"
                                    LinkState.IDLE -> "STANDBY"
                                },
                                color = linkColor,
                                icon = Icons.Filled.Cable
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "WireVR 6DoF Headset",
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                Text(
                                    text = connectionStatus.activeRouteDescription,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = onEnterVrMode,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CyanPrimary,
                                    contentColor = ObsidianBg
                                ),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                                modifier = Modifier.testTag("launch_vr_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Visibility,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.action_launch_vr),
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }
                    }
                }
            }
        }

        // Quick Controls Row
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilledTonalButton(
                    onClick = onRecenter,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("recenter_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.CenterFocusStrong,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.action_recenter),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = onToggleUsbLink,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("toggle_usb_link_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Cable,
                        contentDescription = null,
                        tint = if (connectionStatus.isLinkRunning) EmeraldTelemetry else CyanPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (connectionStatus.isLinkRunning) {
                            stringResource(R.string.action_stop_link)
                        } else {
                            stringResource(R.string.action_start_link)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Bias Calibration Bar
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = SlateSurface),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, SlateBorder, RoundedCornerShape(16.dp))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "IMU Bias & Zero-Drift Baseline",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = if (calibrationState.isCalibratingBias) {
                                    "Hold headset still on flat surface (1.5s)…"
                                } else {
                                    String.format(
                                        Locale.US,
                                        "Accel Offset: (%.3f, %.3f, %.3f) m/s²",
                                        calibrationState.accelBias.x,
                                        calibrationState.accelBias.y,
                                        calibrationState.accelBias.z
                                    )
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = TextSecondary
                            )
                        }
                        FilledTonalButton(
                            onClick = onCalibrateBias,
                            enabled = !calibrationState.isCalibratingBias,
                            modifier = Modifier.testTag("calibrate_bias_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Tune,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = if (calibrationState.isCalibratingBias) "Sampling" else "Calibrate")
                        }
                    }

                    AnimatedVisibility(visible = calibrationState.isCalibratingBias) {
                        LinearProgressIndicator(
                            progress = { calibrationState.progress },
                            color = CyanPrimary,
                            trackColor = SlateSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                        )
                    }
                }
            }
        }

        // Physical XYZ Head Displacement Section
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.section_head_position),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (pose.isStationaryZupt) {
                            EmeraldTelemetry.copy(alpha = 0.16f)
                        } else {
                            CyanPrimary.copy(alpha = 0.16f)
                        }
                    ) {
                        Text(
                            text = if (pose.isStationaryZupt) "ZUPT LOCKED" else "TRACKING MOTION",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (pose.isStationaryZupt) EmeraldTelemetry else CyanPrimary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MetricAxisCard(
                        axis = "X LATERAL",
                        value = String.format(Locale.US, "%+.3f", pose.position.x),
                        unit = "meters",
                        accent = CyanPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    MetricAxisCard(
                        axis = "Y HEIGHT",
                        value = String.format(Locale.US, "%+.3f", pose.position.y),
                        unit = "meters",
                        accent = AmberTelemetry,
                        modifier = Modifier.weight(1f)
                    )
                    MetricAxisCard(
                        axis = "Z DEPTH",
                        value = String.format(Locale.US, "%+.3f", pose.position.z),
                        unit = "meters",
                        accent = EmeraldTelemetry,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MetricAxisCard(
                        axis = "ORIGIN DIST",
                        value = String.format(Locale.US, "%.3f", pose.position.magnitude()),
                        unit = "m from 0",
                        accent = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f)
                    )
                    MetricAxisCard(
                        axis = "PATH TRAVEL",
                        value = String.format(Locale.US, "%.2f", pose.totalDistanceMeters),
                        unit = "total m",
                        accent = TextSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    MetricAxisCard(
                        axis = "HEAD SPEED",
                        value = String.format(Locale.US, "%.2f", pose.velocity.magnitude()),
                        unit = "m/s",
                        accent = CyanPrimary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Top-Down Radar
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.section_radar),
                    style = MaterialTheme.typography.titleMedium
                )
                RoomDisplacementRadar(
                    pose = pose,
                    trailPoints = trailPoints,
                    playAreaRadiusMeters = settings.playAreaRadiusMeters
                )
            }
        }

        // Orientation + Horizon
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.section_orientation),
                    style = MaterialTheme.typography.titleMedium
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HeadAttitudeHorizon(
                        pose = pose,
                        modifier = Modifier.weight(1f)
                    )
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = SlateSurface),
                        modifier = Modifier
                            .weight(1.15f)
                            .height(140.dp)
                            .border(1.dp, SlateBorder, RoundedCornerShape(16.dp))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            EulerRow("PITCH", pose.eulerDeg.x)
                            EulerRow("YAW", pose.eulerDeg.y)
                            EulerRow("ROLL", pose.eulerDeg.z)
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "Q(%.2f, %.2f, %.2f, %.2f)",
                                    pose.orientation.w,
                                    pose.orientation.x,
                                    pose.orientation.y,
                                    pose.orientation.z
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // Sensor Pipeline Health
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = SlateSurface),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, SlateBorder, RoundedCornerShape(16.dp))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Sensors,
                            contentDescription = null,
                            tint = CyanPrimary
                        )
                        Text(
                            text = stringResource(R.string.section_sensor_health),
                            style = MaterialTheme.typography.titleMedium
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Gyro Rate: ${pose.gyroHz} Hz",
                            style = MaterialTheme.typography.labelMedium,
                            color = EmeraldTelemetry
                        )
                        Text(
                            text = "Linear Accel: ${pose.accelHz} Hz",
                            style = MaterialTheme.typography.labelMedium,
                            color = CyanPrimary
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Packets Sent: ${connectionStatus.packetsSent}",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextSecondary
                        )
                        Text(
                            text = "Video Rx: ${if (connectionStatus.videoStreamConnected) "${connectionStatus.videoFps} FPS" else "3D Grid"}",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (connectionStatus.videoStreamConnected) EmeraldTelemetry else TextMuted
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        HardwareBadge("GYRO", calibrationState.hasGyroHardware)
                        HardwareBadge("LIN-ACCEL", calibrationState.hasLinearAccelHardware)
                        HardwareBadge("GAME-ROT", calibrationState.hasGameRotationHardware)
                        HardwareBadge("OPT-FLOW", pose.opticalFlowActive)
                    }
                }
            }
        }

        // Quick Start Guide
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = SlateSurface),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, SlateBorder, RoundedCornerShape(16.dp))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Quick Start: How to Use WireVR",
                        style = MaterialTheme.typography.titleMedium,
                        color = CyanPrimary
                    )
                    Text(
                        text = "1. Hold phone still for 1s and tap Zero & Recenter.\n" +
                            "2. Step left/right (X), crouch/stand (Y), or walk forward/back (Z) — tap Enter VR Headset to see the 3D space move with your head.\n" +
                            "3. For PC SteamVR: connect USB-C, open USB Link, copy the ADB tunnel command, and export/run wirevr_pc_bridge.py on your PC.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusPill(
    label: String,
    color: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.16f),
        modifier = Modifier.border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(50))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = color
            )
        }
    }
}

@Composable
private fun MetricAxisCard(
    axis: String,
    value: String,
    unit: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = SlateSurface),
        modifier = modifier.border(1.dp, SlateBorder, RoundedCornerShape(14.dp))
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = axis,
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                color = accent,
                maxLines = 1
            )
            Text(
                text = unit,
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary
            )
        }
    }
}

@Composable
private fun EulerRow(label: String, degrees: Float) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted
        )
        Text(
            text = String.format(Locale.US, "%+6.1f°", degrees),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
    }
}

@Composable
private fun HardwareBadge(label: String, active: Boolean) {
    val c = if (active) EmeraldTelemetry else TextMuted
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(c.copy(alpha = 0.12f))
            .padding(horizontal = 7.dp, vertical = 4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(c)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = c
        )
    }
}
