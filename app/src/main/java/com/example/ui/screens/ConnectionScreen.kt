package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.ConnectionStatus
import com.example.model.LinkState
import com.example.model.TelemetryProtocol
import com.example.model.TrackerSettings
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

@Composable
fun ConnectionScreen(
    settings: TrackerSettings,
    connectionStatus: ConnectionStatus,
    adbCommand: String,
    bridgeScriptProvider: () -> String,
    onUpdateSettings: ((TrackerSettings) -> TrackerSettings) -> Unit,
    onToggleUsbLink: () -> Unit,
    onUseSuggestedUsbIp: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var hostDraft by remember(settings.targetHostIp) { mutableStateOf(settings.targetHostIp) }
    var telemetryPortDraft by remember(settings.telemetryPort) { mutableStateOf(settings.telemetryPort.toString()) }
    var videoPortDraft by remember(settings.videoPort) { mutableStateOf(settings.videoPort.toString()) }

    val exportScriptLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/x-python")
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(bridgeScriptProvider().toByteArray(Charsets.UTF_8))
                }
            }.onSuccess {
                Toast.makeText(context, "Exported wirevr_pc_bridge.py", Toast.LENGTH_SHORT).show()
            }
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Wired-Only Transport Guard
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = SlateSurface),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        width = 1.dp,
                        color = if (settings.wiredOnlyMode) EmeraldTelemetry.copy(alpha = 0.55f) else SlateBorder,
                        shape = RoundedCornerShape(18.dp)
                    )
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
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Lock,
                                contentDescription = null,
                                tint = if (settings.wiredOnlyMode) EmeraldTelemetry else AmberTelemetry
                            )
                            Column {
                                Text(
                                    text = stringResource(R.string.section_connection_mode),
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "Restricts pose & display sockets strictly to USB ADB / USB RNDIS interfaces.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextSecondary
                                )
                            }
                        }
                        Switch(
                            checked = settings.wiredOnlyMode,
                            onCheckedChange = { enabled ->
                                onUpdateSettings { it.copy(wiredOnlyMode = enabled) }
                            },
                            modifier = Modifier.testTag("wired_only_switch")
                        )
                    }

                    if (connectionStatus.linkState == LinkState.BLOCKED_NO_WIRED_LINK && connectionStatus.lastError != null) {
                        Text(
                            text = connectionStatus.lastError,
                            style = MaterialTheme.typography.labelMedium,
                            color = CrimsonTelemetry
                        )
                    }

                    Button(
                        onClick = onToggleUsbLink,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (connectionStatus.isLinkRunning) CrimsonTelemetry else CyanPrimary,
                            contentColor = ObsidianBg
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("connection_start_stop_button")
                    ) {
                        Icon(Icons.Filled.Cable, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (connectionStatus.isLinkRunning) {
                                "Stop USB Stream (${connectionStatus.actualSendHz} Hz)"
                            } else {
                                "Start Wired USB Link"
                            }
                        )
                    }
                }
            }
        }

        // Detected Interfaces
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
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Filled.Usb, contentDescription = null, tint = CyanPrimary)
                            Text(
                                text = "Hardware Interfaces",
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        TextButton(onClick = onUseSuggestedUsbIp) {
                            Text("Auto-Pick USB IP")
                        }
                    }

                    if (connectionStatus.detectedInterfaces.isEmpty()) {
                        Text(
                            text = "No active IPv4 interfaces detected yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextMuted
                        )
                    } else {
                        connectionStatus.detectedInterfaces.forEach { iface ->
                            val badgeColor = when {
                                iface.isWiredUsb -> EmeraldTelemetry
                                iface.isLoopback -> CyanPrimary
                                else -> TextMuted
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(SlateSurfaceVariant.copy(alpha = 0.6f))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = iface.name,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = badgeColor
                                )
                                Text(
                                    text = iface.ipAddress + when {
                                        iface.isWiredUsb -> " (USB)"
                                        iface.isLoopback -> " (ADB Tunnel)"
                                        else -> " (Wireless)"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = TextSecondary
                                )
                            }
                        }
                    }
                }
            }
        }

        // Protocol & Port Settings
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
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.section_protocol),
                        style = MaterialTheme.typography.titleMedium
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TelemetryProtocol.entries.forEach { proto ->
                            FilterChip(
                                selected = settings.protocol == proto,
                                onClick = { onUpdateSettings { it.copy(protocol = proto) } },
                                label = { Text(proto.displayName, maxLines = 1) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = CyanPrimary.copy(alpha = 0.2f),
                                    selectedLabelColor = CyanPrimary
                                ),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Text(
                        text = settings.protocol.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )

                    // Target Polling Rate
                    Text(
                        text = "Telemetry Polling Rate",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextMuted
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(120, 250, 500).forEach { hz ->
                            FilterChip(
                                selected = settings.targetRateHz == hz,
                                onClick = { onUpdateSettings { it.copy(targetRateHz = hz) } },
                                label = { Text("$hz Hz") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = EmeraldTelemetry.copy(alpha = 0.2f),
                                    selectedLabelColor = EmeraldTelemetry
                                ),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    OutlinedTextField(
                        value = hostDraft,
                        onValueChange = { v ->
                            hostDraft = v
                            if (v.isNotBlank()) {
                                onUpdateSettings { it.copy(targetHostIp = v.trim()) }
                            }
                        },
                        label = { Text("PC Host IP (127.0.0.1 for ADB USB)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("host_ip_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = telemetryPortDraft,
                            onValueChange = { v ->
                                telemetryPortDraft = v.filter { it.isDigit() }
                                telemetryPortDraft.toIntOrNull()?.takeIf { it in 1024..65535 }?.let { port ->
                                    onUpdateSettings { it.copy(telemetryPort = port) }
                                }
                            },
                            label = { Text("6DoF Pose Port") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = videoPortDraft,
                            onValueChange = { v ->
                                videoPortDraft = v.filter { it.isDigit() }
                                videoPortDraft.toIntOrNull()?.takeIf { it in 1024..65535 }?.let { port ->
                                    onUpdateSettings { it.copy(videoPort = port) }
                                }
                            },
                            label = { Text("H.264 Video Port") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // ADB Tunnel + Companion Python Bridge Export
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
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Filled.Terminal, contentDescription = null, tint = CyanPrimary)
                        Text(
                            text = "PC SteamVR Wired Setup (Zero 3rd-Party Apps)",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }

                    Text(
                        text = "1. Plug in USB-C cable (enable USB Debugging or USB Tethering).\n" +
                            "2. Run the ADB tunnel command below on your PC.\n" +
                            "3. Export & run wirevr_pc_bridge.py to stream 6DoF poses into SteamVR.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )

                    Text(
                        text = adbCommand,
                        style = MaterialTheme.typography.labelMedium,
                        color = CyanPrimary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(ObsidianBg)
                            .border(1.dp, SlateBorder, RoundedCornerShape(10.dp))
                            .padding(12.dp)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("WireVR ADB Tunnel", adbCommand))
                                Toast.makeText(context, "Copied ADB command", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Copy ADB")
                        }

                        Button(
                            onClick = { exportScriptLauncher.launch("wirevr_pc_bridge.py") },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = EmeraldTelemetry,
                                contentColor = ObsidianBg
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("export_bridge_button")
                        ) {
                            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Export Bridge")
                        }
                    }
                }
            }
        }
    }
}
