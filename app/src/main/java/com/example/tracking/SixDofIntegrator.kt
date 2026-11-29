package com.example.tracking

import com.example.model.Vec3
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Pure, allocation-free 6DoF Inertial Dead-Reckoning + Zero-Velocity Update (ZUPT) integrator.
 * Designed to run at 200-500 Hz on the IMU handler thread and remain deterministically unit-testable.
 */
class SixDofIntegrator {

    var position: Vec3 = Vec3.ZERO
        private set
    var velocity: Vec3 = Vec3.ZERO
        private set
    var isStationary: Boolean = true
        private set
    var totalDistanceMeters: Float = 0f
        private set

    private var prevAccelWorld: Vec3 = Vec3.ZERO
    private var lastTimestampNs: Long = 0L
    private var stationaryDurationNs: Long = 0L

    // Moving window smoothing for optical flow velocity fusion
    private var opticalFlowVelWorld: Vec3 = Vec3.ZERO
    private var opticalFlowTimestampNs: Long = 0L

    fun resetPose() {
        position = Vec3.ZERO
        velocity = Vec3.ZERO
        prevAccelWorld = Vec3.ZERO
        stationaryDurationNs = 0L
        totalDistanceMeters = 0f
        isStationary = true
    }

    fun updateOpticalFlowVelocity(worldVelocity: Vec3, timestampNs: Long) {
        opticalFlowVelWorld = worldVelocity
        opticalFlowTimestampNs = timestampNs
    }

    fun step(
        timestampNs: Long,
        accelWorld: Vec3,
        gyroMagRadSec: Float,
        zuptAccelThreshold: Float,
        zuptGyroThreshold: Float,
        velocityDamping: Float,
        translationScale: Float,
        playAreaRadiusMeters: Float,
        opticalFlowEnabled: Boolean
    ): Vec3 {
        if (lastTimestampNs == 0L) {
            lastTimestampNs = timestampNs
            prevAccelWorld = accelWorld
            return position
        }

        val rawDt = (timestampNs - lastTimestampNs) * 1e-9f
        lastTimestampNs = timestampNs

        // Guard against clock jumps or sensor stalls (> 100ms)
        if (rawDt <= 0f || rawDt > 0.1f) {
            prevAccelWorld = accelWorld
            return position
        }

        val accelMag = accelWorld.magnitude()

        // 1. Zero-Velocity Update (ZUPT) Stationary Detector
        val belowThresholds = accelMag < zuptAccelThreshold && gyroMagRadSec < zuptGyroThreshold
        if (belowThresholds) {
            stationaryDurationNs += (rawDt * 1e9f).toLong()
        } else {
            stationaryDurationNs = 0L
        }

        // Require ~55ms of low motion before locking ZUPT so brief acceleration reversals don't falsely zero out
        isStationary = stationaryDurationNs >= 55_000_000L

        // 2. Deadband gate on tiny sensor noise while moving
        val effectiveAccel = if (accelMag < zuptAccelThreshold * 0.45f) {
            Vec3.ZERO
        } else {
            accelWorld
        }

        val prevVel = velocity

        if (isStationary) {
            // Exponentially snap residual velocity to 0 when head is stationary
            val snapFactor = exp(-35.0f * rawDt)
            velocity = Vec3(
                x = prevVel.x * snapFactor,
                y = prevVel.y * snapFactor,
                z = prevVel.z * snapFactor
            )
            if (velocity.magnitudeSquared() < 1e-6f) {
                velocity = Vec3.ZERO
            }
            prevAccelWorld = Vec3.ZERO
        } else {
            // Trapezoidal integration of linear acceleration -> velocity
            val avgAx = 0.5f * (prevAccelWorld.x + effectiveAccel.x)
            val avgAy = 0.5f * (prevAccelWorld.y + effectiveAccel.y)
            val avgAz = 0.5f * (prevAccelWorld.z + effectiveAccel.z)

            // Frame-rate-independent damping normalized to 100 Hz (0.01s)
            val stepDamping = Math.pow(velocityDamping.toDouble(), (rawDt / 0.01f).toDouble()).toFloat()

            var vx = prevVel.x * stepDamping + avgAx * rawDt
            var vy = prevVel.y * stepDamping + avgAy * rawDt
            var vz = prevVel.z * stepDamping + avgAz * rawDt

            // Optional Visual-Inertial Optical Flow velocity fusion (if fresh within 80ms)
            if (opticalFlowEnabled && (timestampNs - opticalFlowTimestampNs) in 1L..80_000_000L) {
                val blend = 0.22f
                vx = vx * (1f - blend) + opticalFlowVelWorld.x * blend
                vy = vy * (1f - blend) + opticalFlowVelWorld.y * blend
                vz = vz * (1f - blend) + opticalFlowVelWorld.z * blend
            }

            // Clamp peak realistic human head speed (4.5 m/s) to prevent IMU spikes from teleporting
            val speedSq = vx * vx + vy * vy + vz * vz
            if (speedSq > 20.25f) {
                val s = 4.5f / sqrt(speedSq)
                vx *= s
                vy *= s
                vz *= s
            }

            velocity = Vec3(vx, vy, vz)
            prevAccelWorld = effectiveAccel
        }

        // 3. Trapezoidal integration of velocity -> XYZ physical head displacement (meters)
        val dx = 0.5f * (prevVel.x + velocity.x) * rawDt * translationScale
        val dy = 0.5f * (prevVel.y + velocity.y) * rawDt * translationScale
        val dz = 0.5f * (prevVel.z + velocity.z) * rawDt * translationScale

        val stepDist = sqrt(dx * dx + dy * dy + dz * dz)
        if (stepDist > 1e-5f) {
            totalDistanceMeters += stepDist
        }

        val unclamped = Vec3(
            x = position.x + dx,
            y = position.y + dy,
            z = position.z + dz
        )

        // Keep head position inside configured SteamVR play-area boundary
        position = unclamped.clampMagnitude(playAreaRadiusMeters)
        return position
    }
}
