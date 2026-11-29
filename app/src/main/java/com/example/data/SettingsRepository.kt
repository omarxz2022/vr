package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.MountOrientation
import com.example.model.TelemetryProtocol
import com.example.model.TrackerSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.wireVrDataStore: DataStore<Preferences> by preferencesDataStore(name = "wirevr_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val WIRED_ONLY_MODE = booleanPreferencesKey("wired_only_mode")
        val TARGET_HOST_IP = stringPreferencesKey("target_host_ip")
        val TELEMETRY_PORT = intPreferencesKey("telemetry_port")
        val VIDEO_PORT = intPreferencesKey("video_port")
        val PROTOCOL = stringPreferencesKey("protocol")
        val TARGET_RATE_HZ = intPreferencesKey("target_rate_hz")
        val MOUNT_ORIENTATION = stringPreferencesKey("mount_orientation")
        val IPD_MM = floatPreferencesKey("ipd_mm")
        val FOV_DEG = floatPreferencesKey("fov_deg")
        val DISTORTION_K1 = floatPreferencesKey("distortion_k1")
        val DISTORTION_K2 = floatPreferencesKey("distortion_k2")
        val TRANSLATION_SCALE = floatPreferencesKey("translation_scale")
        val ZUPT_ACCEL_THRESHOLD = floatPreferencesKey("zupt_accel_threshold")
        val ZUPT_GYRO_THRESHOLD = floatPreferencesKey("zupt_gyro_threshold")
        val VELOCITY_DAMPING = floatPreferencesKey("velocity_damping")
        val PLAY_AREA_RADIUS = floatPreferencesKey("play_area_radius")
        val USE_OPTICAL_FLOW = booleanPreferencesKey("use_optical_flow")
        val SHOW_IN_VR_HUD = booleanPreferencesKey("show_in_vr_hud")
    }

    val settingsFlow: Flow<TrackerSettings> = context.wireVrDataStore.data.map { prefs ->
        val protocolName = prefs[Keys.PROTOCOL] ?: TelemetryProtocol.SVR1_BINARY.name
        val mountName = prefs[Keys.MOUNT_ORIENTATION] ?: MountOrientation.LANDSCAPE_LEFT.name

        TrackerSettings(
            wiredOnlyMode = prefs[Keys.WIRED_ONLY_MODE] ?: true,
            targetHostIp = prefs[Keys.TARGET_HOST_IP] ?: "127.0.0.1",
            telemetryPort = prefs[Keys.TELEMETRY_PORT] ?: 5555,
            videoPort = prefs[Keys.VIDEO_PORT] ?: 5556,
            protocol = runCatching { TelemetryProtocol.valueOf(protocolName) }
                .getOrDefault(TelemetryProtocol.SVR1_BINARY),
            targetRateHz = prefs[Keys.TARGET_RATE_HZ] ?: 250,
            mountOrientation = runCatching { MountOrientation.valueOf(mountName) }
                .getOrDefault(MountOrientation.LANDSCAPE_LEFT),
            ipdMm = prefs[Keys.IPD_MM] ?: 63.5f,
            fovDeg = prefs[Keys.FOV_DEG] ?: 95f,
            distortionK1 = prefs[Keys.DISTORTION_K1] ?: 0.22f,
            distortionK2 = prefs[Keys.DISTORTION_K2] ?: 0.08f,
            translationScale = prefs[Keys.TRANSLATION_SCALE] ?: 1.0f,
            zuptAccelThreshold = prefs[Keys.ZUPT_ACCEL_THRESHOLD] ?: 0.14f,
            zuptGyroThreshold = prefs[Keys.ZUPT_GYRO_THRESHOLD] ?: 0.045f,
            velocityDamping = prefs[Keys.VELOCITY_DAMPING] ?: 0.965f,
            playAreaRadiusMeters = prefs[Keys.PLAY_AREA_RADIUS] ?: 2.5f,
            useOpticalFlowBoost = prefs[Keys.USE_OPTICAL_FLOW] ?: false,
            showInVrHud = prefs[Keys.SHOW_IN_VR_HUD] ?: true
        )
    }

    suspend fun updateSettings(transform: (TrackerSettings) -> TrackerSettings) {
        context.wireVrDataStore.edit { prefs ->
            val current = TrackerSettings(
                wiredOnlyMode = prefs[Keys.WIRED_ONLY_MODE] ?: true,
                targetHostIp = prefs[Keys.TARGET_HOST_IP] ?: "127.0.0.1",
                telemetryPort = prefs[Keys.TELEMETRY_PORT] ?: 5555,
                videoPort = prefs[Keys.VIDEO_PORT] ?: 5556,
                protocol = runCatching {
                    TelemetryProtocol.valueOf(prefs[Keys.PROTOCOL] ?: TelemetryProtocol.SVR1_BINARY.name)
                }.getOrDefault(TelemetryProtocol.SVR1_BINARY),
                targetRateHz = prefs[Keys.TARGET_RATE_HZ] ?: 250,
                mountOrientation = runCatching {
                    MountOrientation.valueOf(prefs[Keys.MOUNT_ORIENTATION] ?: MountOrientation.LANDSCAPE_LEFT.name)
                }.getOrDefault(MountOrientation.LANDSCAPE_LEFT),
                ipdMm = prefs[Keys.IPD_MM] ?: 63.5f,
                fovDeg = prefs[Keys.FOV_DEG] ?: 95f,
                distortionK1 = prefs[Keys.DISTORTION_K1] ?: 0.22f,
                distortionK2 = prefs[Keys.DISTORTION_K2] ?: 0.08f,
                translationScale = prefs[Keys.TRANSLATION_SCALE] ?: 1.0f,
                zuptAccelThreshold = prefs[Keys.ZUPT_ACCEL_THRESHOLD] ?: 0.14f,
                zuptGyroThreshold = prefs[Keys.ZUPT_GYRO_THRESHOLD] ?: 0.045f,
                velocityDamping = prefs[Keys.VELOCITY_DAMPING] ?: 0.965f,
                playAreaRadiusMeters = prefs[Keys.PLAY_AREA_RADIUS] ?: 2.5f,
                useOpticalFlowBoost = prefs[Keys.USE_OPTICAL_FLOW] ?: false,
                showInVrHud = prefs[Keys.SHOW_IN_VR_HUD] ?: true
            )
            val updated = transform(current)
            prefs[Keys.WIRED_ONLY_MODE] = updated.wiredOnlyMode
            prefs[Keys.TARGET_HOST_IP] = updated.targetHostIp
            prefs[Keys.TELEMETRY_PORT] = updated.telemetryPort
            prefs[Keys.VIDEO_PORT] = updated.videoPort
            prefs[Keys.PROTOCOL] = updated.protocol.name
            prefs[Keys.TARGET_RATE_HZ] = updated.targetRateHz
            prefs[Keys.MOUNT_ORIENTATION] = updated.mountOrientation.name
            prefs[Keys.IPD_MM] = updated.ipdMm
            prefs[Keys.FOV_DEG] = updated.fovDeg
            prefs[Keys.DISTORTION_K1] = updated.distortionK1
            prefs[Keys.DISTORTION_K2] = updated.distortionK2
            prefs[Keys.TRANSLATION_SCALE] = updated.translationScale
            prefs[Keys.ZUPT_ACCEL_THRESHOLD] = updated.zuptAccelThreshold
            prefs[Keys.ZUPT_GYRO_THRESHOLD] = updated.zuptGyroThreshold
            prefs[Keys.VELOCITY_DAMPING] = updated.velocityDamping
            prefs[Keys.PLAY_AREA_RADIUS] = updated.playAreaRadiusMeters
            prefs[Keys.USE_OPTICAL_FLOW] = updated.useOpticalFlowBoost
            prefs[Keys.SHOW_IN_VR_HUD] = updated.showInVrHud
        }
    }
}
