package com.example.model

enum class TelemetryProtocol(val displayName: String, val packetBytes: Int, val description: String) {
    SVR1_BINARY(
        displayName = "SVR1 Binary (68B)",
        packetBytes = 68,
        description = "Ultra-low-latency 6DoF packet: Quat + XYZ (m) + Vel + Gyro"
    ),
    OPENTRACK_UDP(
        displayName = "OpenTrack UDP (48B)",
        packetBytes = 48,
        description = "6x Float64 (X, Y, Z cm + Yaw, Pitch, Roll deg) for OpenTrack/SteamVR"
    )
}

enum class MountOrientation(val label: String) {
    AUTO("Auto (Screen Rotation)"),
    LANDSCAPE_LEFT("Landscape Left (USB Right)"),
    LANDSCAPE_RIGHT("Landscape Right (USB Left)"),
    PORTRAIT_TEST("Portrait (Upright)")
}

data class Vec3(
    val x: Float = 0f,
    val y: Float = 0f,
    val z: Float = 0f
) {
    operator fun plus(other: Vec3) = Vec3(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: Vec3) = Vec3(x - other.x, y - other.y, z - other.z)
    operator fun times(scalar: Float) = Vec3(x * scalar, y * scalar, z * scalar)

    fun magnitudeSquared(): Float = x * x + y * y + z * z
    fun magnitude(): Float = kotlin.math.sqrt(magnitudeSquared())

    fun clampMagnitude(maxLen: Float): Vec3 {
        val len = magnitude()
        return if (len > maxLen && len > 1e-6f) {
            val scale = maxLen / len
            Vec3(x * scale, y * scale, z * scale)
        } else {
            this
        }
    }

    companion object {
        val ZERO = Vec3(0f, 0f, 0f)
    }
}

data class Quaternion(
    val w: Float = 1f,
    val x: Float = 0f,
    val y: Float = 0f,
    val z: Float = 0f
) {
    fun normalized(): Quaternion {
        val norm = kotlin.math.sqrt(w * w + x * x + y * y + z * z)
        return if (norm > 1e-6f) {
            val inv = 1f / norm
            Quaternion(w * inv, x * inv, y * inv, z * inv)
        } else {
            IDENTITY
        }
    }

    fun conjugate(): Quaternion = Quaternion(w, -x, -y, -z)

    operator fun times(q: Quaternion): Quaternion = Quaternion(
        w = w * q.w - x * q.x - y * q.y - z * q.z,
        x = w * q.x + x * q.w + y * q.z - z * q.y,
        y = w * q.y - x * q.z + y * q.w + z * q.x,
        z = w * q.z + x * q.y - y * q.x + z * q.w
    )

    fun rotateVector(v: Vec3): Vec3 {
        // q * (0, v) * q^-1 optimized
        val qx = x
        val qy = y
        val qz = z
        val qw = w

        val ix = qw * v.x + qy * v.z - qz * v.y
        val iy = qw * v.y + qz * v.x - qx * v.z
        val iz = qw * v.z + qx * v.y - qy * v.x
        val iw = -qx * v.x - qy * v.y - qz * v.z

        return Vec3(
            x = ix * qw + iw * -qx + iy * -qz - iz * -qy,
            y = iy * qw + iw * -qy + iz * -qx - ix * -qz,
            z = iz * qw + iw * -qz + ix * -qy - iy * -qx
        )
    }

    companion object {
        val IDENTITY = Quaternion(1f, 0f, 0f, 0f)
    }
}

data class HeadPose(
    val timestampNs: Long = 0L,
    val sequence: Long = 0L,
    val position: Vec3 = Vec3.ZERO,
    val orientation: Quaternion = Quaternion.IDENTITY,
    val velocity: Vec3 = Vec3.ZERO,
    val angularVelocity: Vec3 = Vec3.ZERO,
    val eulerDeg: Vec3 = Vec3.ZERO, // x=pitch, y=yaw, z=roll
    val isStationaryZupt: Boolean = true,
    val gyroHz: Int = 0,
    val accelHz: Int = 0,
    val totalDistanceMeters: Float = 0f,
    val opticalFlowActive: Boolean = false
)

data class TrackerSettings(
    val wiredOnlyMode: Boolean = true,
    val targetHostIp: String = "127.0.0.1",
    val telemetryPort: Int = 5555,
    val videoPort: Int = 5556,
    val protocol: TelemetryProtocol = TelemetryProtocol.SVR1_BINARY,
    val targetRateHz: Int = 250,
    val mountOrientation: MountOrientation = MountOrientation.AUTO,
    val ipdMm: Float = 63.5f,
    val fovDeg: Float = 95f,
    val distortionK1: Float = 0.22f,
    val distortionK2: Float = 0.08f,
    val translationScale: Float = 1.0f,
    val zuptAccelThreshold: Float = 0.18f,
    val zuptGyroThreshold: Float = 0.060f,
    val velocityDamping: Float = 0.960f,
    val playAreaRadiusMeters: Float = 2.5f,
    val useOpticalFlowBoost: Boolean = false,
    val showInVrHud: Boolean = true
)

data class UsbInterfaceInfo(
    val name: String,
    val ipAddress: String,
    val isWiredUsb: Boolean,
    val isLoopback: Boolean
)

enum class LinkState {
    IDLE,
    STREAMING,
    BLOCKED_NO_WIRED_LINK,
    ERROR
}

data class ConnectionStatus(
    val linkState: LinkState = LinkState.IDLE,
    val isLinkRunning: Boolean = false,
    val packetsSent: Long = 0L,
    val actualSendHz: Int = 0,
    val rttMs: Float? = null,
    val activeRouteDescription: String = "ADB Loopback (127.0.0.1)",
    val detectedInterfaces: List<UsbInterfaceInfo> = emptyList(),
    val hasWiredInterface: Boolean = false,
    val hasWifiOrCellularOnly: Boolean = false,
    val videoStreamConnected: Boolean = false,
    val videoFps: Int = 0,
    val videoFramesDecoded: Long = 0L,
    val lastError: String? = null
)

data class CalibrationState(
    val isCalibratingBias: Boolean = false,
    val progress: Float = 0f,
    val accelBias: Vec3 = Vec3.ZERO,
    val gyroBias: Vec3 = Vec3.ZERO,
    val hasGyroHardware: Boolean = true,
    val hasLinearAccelHardware: Boolean = true,
    val hasGameRotationHardware: Boolean = true
)
