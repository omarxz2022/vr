package com.example.tracking

import com.example.model.Vec3
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * 6DoF Inertial Dead-Reckoning + Variance-Based Zero-Velocity Update (ZUPT) integrator.
 *
 * Key anti-drift design:
 * - Detects stillness from sliding-window acceleration JITTER (mean absolute deviation from window mean)
 *   rather than raw magnitude alone, so static IMU DC offsets on Z/Y/X never cause "flying away" while still.
 * - Continuously tracks and subtracts residual world-frame acceleration bias whenever ZUPT confirms rest.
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
    private var worldBiasEstimate: Vec3 = Vec3.ZERO

    // Sliding ring buffer (last 12 samples) for variance/jitter-based ZUPT
    private val windowSize = 12
    private val winX = FloatArray(windowSize)
    private val winY = FloatArray(windowSize)
    private val winZ = FloatArray(windowSize)
    private var winIdx = 0
    private var winCount = 0

    // Optional optical flow velocity fusion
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
        // Push sample into sliding window
        winX[winIdx] = accelWorld.x
        winY[winIdx] = accelWorld.y
        winZ[winIdx] = accelWorld.z
        winIdx = (winIdx + 1) % windowSize
        if (winCount < windowSize) winCount++

        if (lastTimestampNs == 0L) {
            lastTimestampNs = timestampNs
            worldBiasEstimate = accelWorld
            prevAccelWorld = Vec3.ZERO
            return position
        }

        val rawDt = (timestampNs - lastTimestampNs) * 1e-9f
        lastTimestampNs = timestampNs

        if (rawDt <= 0f || rawDt > 0.1f) {
            prevAccelWorld = Vec3.ZERO
            return position
        }

        // Compute sliding window mean and jitter (mean absolute deviation from window mean)
        var sumX = 0f
        var sumY = 0f
        var sumZ = 0f
        for (i in 0 until winCount) {
            sumX += winX[i]
            sumY += winY[i]
            sumZ += winZ[i]
        }
        val invN = 1f / winCount
        val meanX = sumX * invN
        val meanY = sumY * invN
        val meanZ = sumZ * invN

        var devSumSq = 0f
        for (i in 0 until winCount) {
            val dx = winX[i] - meanX
            val dy = winY[i] - meanY
            val dz = winZ[i] - meanZ
            devSumSq += sqrt(dx * dx + dy * dy + dz * dz)
        }
        val accelJitter = devSumSq * invN

        val biasCorrected = Vec3(
            x = accelWorld.x - worldBiasEstimate.x,
            y = accelWorld.y - worldBiasEstimate.y,
            z = accelWorld.z - worldBiasEstimate.z
        )
        val correctedMag = biasCorrected.magnitude()

        // 1. Stationary Detector: low accel jitter AND low corrected magnitude (or settled mean) AND low gyro
        val isQuietSample = accelJitter < zuptAccelThreshold &&
            gyroMagRadSec < zuptGyroThreshold &&
            correctedMag < (zuptAccelThreshold * 2.5f)

        if (isQuietSample) {
            stationaryDurationNs += (rawDt * 1e9f).toLong()
        } else {
            stationaryDurationNs = 0L
        }

        // Lock ZUPT after ~55ms of stillness (and remain locked from the start until real motion exceeds gate)
        isStationary = if (isStationary) {
            // Stay stationary until acceleration clearly exceeds noise floor or gyro rotates
            correctedMag < (zuptAccelThreshold * 1.45f) && gyroMagRadSec < (zuptGyroThreshold * 1.6f)
        } else {
            stationaryDurationNs >= 55_000_000L
        }

        val prevVel = velocity

        if (isStationary) {
            // Rapidly learn any static DC bias while at rest so Z/Y/X never fly away
            val biasLr = (rawDt * 6.0f).coerceIn(0.01f, 0.25f)
            worldBiasEstimate = Vec3(
                x = worldBiasEstimate.x * (1f - biasLr) + accelWorld.x * biasLr,
                y = worldBiasEstimate.y * (1f - biasLr) + accelWorld.y * biasLr,
                z = worldBiasEstimate.z * (1f - biasLr) + accelWorld.z * biasLr
            )

            val snapFactor = exp(-40.0f * rawDt)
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
            val effectiveAccel = if (correctedMag < zuptAccelThreshold * 0.45f) {
                Vec3.ZERO
            } else {
                biasCorrected
            }

            // Trapezoidal velocity integration
            val avgAx = 0.5f * (prevAccelWorld.x + effectiveAccel.x)
            val avgAy = 0.5f * (prevAccelWorld.y + effectiveAccel.y)
            val avgAz = 0.5f * (prevAccelWorld.z + effectiveAccel.z)

            val stepDamping = Math.pow(velocityDamping.toDouble(), (rawDt / 0.01f).toDouble()).toFloat()

            var vx = prevVel.x * stepDamping + avgAx * rawDt
            var vy = prevVel.y * stepDamping + avgAy * rawDt
            var vz = prevVel.z * stepDamping + avgAz * rawDt

            if (opticalFlowEnabled && (timestampNs - opticalFlowTimestampNs) in 1L..80_000_000L) {
                val blend = 0.22f
                vx = vx * (1f - blend) + opticalFlowVelWorld.x * blend
                vy = vy * (1f - blend) + opticalFlowVelWorld.y * blend
                vz = vz * (1f - blend) + opticalFlowVelWorld.z * blend
            }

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

        // Trapezoidal XYZ displacement integration (meters)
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

        position = unclamped.clampMagnitude(playAreaRadiusMeters)
        return position
    }
}
