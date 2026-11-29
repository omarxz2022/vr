package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.model.MountOrientation
import com.example.model.TrackerSettings
import com.example.ui.theme.AmberTelemetry
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldTelemetry
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateSurface
import com.example.ui.theme.SlateSurfaceVariant
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary
import java.util.Locale

@Composable
fun CalibrationScreen(
    settings: TrackerSettings,
    onUpdateSettings: ((TrackerSettings) -> TrackerSettings) -> Unit,
    onToggleOpticalFlow: (Boolean, androidx.lifecycle.LifecycleOwner) -> Unit,
    onResetTrackingDefaults: () -> Unit,
    onResetOpticsDefaults: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var cameraDeniedHint by remember { mutableStateOf(false) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            cameraDeniedHint = false
            onToggleOpticalFlow(true, lifecycleOwner)
        } else {
            cameraDeniedHint = true
            onToggleOpticalFlow(false, lifecycleOwner)
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Headset Mount Orientation
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = SlateSurface),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, SlateBorder, RoundedCornerShape(18.dp))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Headset Mount Orientation",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Matches phone IMU axes to your physical headset shell or desk testing.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        MountOrientation.entries.chunked(2).forEach { rowModes ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                rowModes.forEach { mode ->
                                    val selected = settings.mountOrientation == mode
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            onUpdateSettings { it.copy(mountOrientation = mode) }
                                        },
                                        label = { Text(mode.label, maxLines = 1) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = CyanPrimary.copy(alpha = 0.2f),
                                            selectedLabelColor = CyanPrimary
                                        ),
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 6DoF Inertial & ZUPT Tuning
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = SlateSurface),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, SlateBorder, RoundedCornerShape(18.dp))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Filled.Tune, contentDescription = null, tint = CyanPrimary)
                            Text(
                                text = stringResource(R.string.section_tracking_tuning),
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        TextButton(onClick = onResetTrackingDefaults) {
                            Icon(Icons.Filled.RestartAlt, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Reset")
                        }
                    }

                    TuningSlider(
                        label = "XYZ Translation Gain",
                        valueText = String.format(Locale.US, "%.2fx", settings.translationScale),
                        value = settings.translationScale,
                        range = 0.5f..2.0f,
                        onValueChange = { v -> onUpdateSettings { it.copy(translationScale = v) } }
                    )

                    TuningSlider(
                        label = "ZUPT Accel Gate (Drift Stop)",
                        valueText = String.format(Locale.US, "%.2f m/s²", settings.zuptAccelThreshold),
                        value = settings.zuptAccelThreshold,
                        range = 0.05f..0.40f,
                        onValueChange = { v -> onUpdateSettings { it.copy(zuptAccelThreshold = v) } }
                    )

                    TuningSlider(
                        label = "ZUPT Gyro Gate",
                        valueText = String.format(Locale.US, "%.3f rad/s", settings.zuptGyroThreshold),
                        value = settings.zuptGyroThreshold,
                        range = 0.015f..0.150f,
                        onValueChange = { v -> onUpdateSettings { it.copy(zuptGyroThreshold = v) } }
                    )

                    TuningSlider(
                        label = "Velocity Damping (100Hz norm)",
                        valueText = String.format(Locale.US, "%.3f", settings.velocityDamping),
                        value = settings.velocityDamping,
                        range = 0.900f..0.995f,
                        onValueChange = { v -> onUpdateSettings { it.copy(velocityDamping = v) } }
                    )

                    TuningSlider(
                        label = "Play-Area Boundary Radius",
                        valueText = String.format(Locale.US, "%.1f m", settings.playAreaRadiusMeters),
                        value = settings.playAreaRadiusMeters,
                        range = 0.5f..5.0f,
                        onValueChange = { v -> onUpdateSettings { it.copy(playAreaRadiusMeters = v) } }
                    )
                }
            }
        }

        // Optional Camera Optical Flow Drift Guard
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = SlateSurface),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, SlateBorder, RoundedCornerShape(18.dp))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CameraAlt,
                                contentDescription = null,
                                tint = EmeraldTelemetry
                            )
                            Column {
                                Text(
                                    text = stringResource(R.string.section_vio_boost),
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "Uses rear camera luma optical flow (gyro-derotated) to curb walk drift.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextSecondary
                                )
                            }
                        }
                        Switch(
                            checked = settings.useOpticalFlowBoost,
                            onCheckedChange = { enable ->
                                if (!enable) {
                                    onToggleOpticalFlow(false, lifecycleOwner)
                                } else {
                                    val granted = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.CAMERA
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (granted) {
                                        cameraDeniedHint = false
                                        onToggleOpticalFlow(true, lifecycleOwner)
                                    } else {
                                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                    }
                                }
                            },
                            modifier = Modifier.testTag("optical_flow_switch")
                        )
                    }

                    if (cameraDeniedHint) {
                        Text(
                            text = "Camera permission is optional — IMU + ZUPT 6DoF tracking remains active without it.",
                            style = MaterialTheme.typography.labelMedium,
                            color = AmberTelemetry
                        )
                    }
                }
            }
        }

        // Stereo Optics & Lens Distortion
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = SlateSurface),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, SlateBorder, RoundedCornerShape(18.dp))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Filled.Visibility, contentDescription = null, tint = CyanPrimary)
                            Text(
                                text = stringResource(R.string.section_optics),
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        TextButton(onClick = onResetOpticsDefaults) {
                            Icon(Icons.Filled.RestartAlt, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Reset")
                        }
                    }

                    TuningSlider(
                        label = "Interpupillary Distance (IPD)",
                        valueText = String.format(Locale.US, "%.1f mm", settings.ipdMm),
                        value = settings.ipdMm,
                        range = 54.0f..74.0f,
                        onValueChange = { v -> onUpdateSettings { it.copy(ipdMm = v) } }
                    )

                    TuningSlider(
                        label = "Vertical Field of View (FOV)",
                        valueText = String.format(Locale.US, "%.0f°", settings.fovDeg),
                        value = settings.fovDeg,
                        range = 75f..115f,
                        onValueChange = { v -> onUpdateSettings { it.copy(fovDeg = v) } }
                    )

                    TuningSlider(
                        label = "Lens Barrel Distortion k1",
                        valueText = String.format(Locale.US, "%.2f", settings.distortionK1),
                        value = settings.distortionK1,
                        range = 0.00f..0.45f,
                        onValueChange = { v -> onUpdateSettings { it.copy(distortionK1 = v) } }
                    )

                    TuningSlider(
                        label = "Lens Barrel Distortion k2",
                        valueText = String.format(Locale.US, "%.2f", settings.distortionK2),
                        value = settings.distortionK2,
                        range = 0.00f..0.25f,
                        onValueChange = { v -> onUpdateSettings { it.copy(distortionK2 = v) } }
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Show In-VR Telemetry Overlay",
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Switch(
                            checked = settings.showInVrHud,
                            onCheckedChange = { show ->
                                onUpdateSettings { it.copy(showInVrHud = show) }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TuningSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, style = MaterialTheme.typography.bodyMedium, color = TextMuted)
            Text(text = valueText, style = MaterialTheme.typography.labelMedium, color = CyanPrimary)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = CyanPrimary,
                activeTrackColor = CyanPrimary,
                inactiveTrackColor = SlateSurfaceVariant
            )
        )
    }
}
