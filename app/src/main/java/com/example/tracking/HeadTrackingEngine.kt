package com.example.tracking

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Display
import android.view.Surface
import com.example.model.CalibrationState
import com.example.model.HeadPose
import com.example.model.Quaternion
import com.example.model.TrackerSettings
import com.example.model.Vec3
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class HeadTrackingEngine(context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager

    @Volatile
    private var currentDisplayRotation: Int =
        displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = updateDisplayRotation()
        override fun onDisplayRemoved(displayId: Int) = updateDisplayRotation()
        override fun onDisplayChanged(displayId: Int) = updateDisplayRotation()
    }

    private fun updateDisplayRotation() {
        currentDisplayRotation =
            displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
    }

    private val gameRotationSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    private val linearAccelSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)

    private val rawAccelSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private val gyroSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    private val integrator = SixDofIntegrator()

    private var sensorThread: HandlerThread? = null
    private var sensorHandler: Handler? = null

    @Volatile
    private var settings = TrackerSettings()

    // Lock-free latest pose for 250-500Hz UDP streamer and 60-120Hz GL VR renderer
    val latestPoseAtomic = AtomicReference(HeadPose())

    private val _poseFlow = MutableStateFlow(HeadPose())
    val poseFlow: StateFlow<HeadPose> = _poseFlow.asStateFlow()

    private val _trailFlow = MutableStateFlow<List<Vec3>>(emptyList())
    val trailFlow: StateFlow<List<Vec3>> = _trailFlow.asStateFlow()

    private val _calibrationFlow = MutableStateFlow(
        CalibrationState(
            hasGyroHardware = gyroSensor != null,
            hasLinearAccelHardware = linearAccelSensor != null || rawAccelSensor != null,
            hasGameRotationHardware = gameRotationSensor != null
        )
    )
    val calibrationFlow: StateFlow<CalibrationState> = _calibrationFlow.asStateFlow()

    // Live sensor state (accessed solely on IMU handler thread + volatile snapshots)
    @Volatile
    private var rawSteamVrOrientation: Quaternion = Quaternion.IDENTITY
    @Volatile
    private var yawReferenceInv: Quaternion = Quaternion.IDENTITY

    private var lastGyroDevice: Vec3 = Vec3.ZERO
    private var lastGyroHeadset: Vec3 = Vec3.ZERO
    private var gyroBiasDevice: Vec3 = Vec3.ZERO
    private var linearAccelBiasDevice: Vec3 = Vec3.ZERO

    // Fallback complementary orientation & gravity estimation if hardware fused sensors are absent
    private var gravityEstimate = floatArrayOf(0f, 0f, 9.80665f)
    private var fallbackOrientation = Quaternion.IDENTITY
    private var lastGyroTimestampNs = 0L

    // Bias calibration accumulator
    @Volatile
    private var isCalibrating = false
    private var calibStartNs = 0L
    private var calibAccelSumX = 0.0
    private var calibAccelSumY = 0.0
    private var calibAccelSumZ = 0.0
    private var calibAccelCount = 0
    private var calibGyroSumX = 0.0
    private var calibGyroSumY = 0.0
    private var calibGyroSumZ = 0.0
    private var calibGyroCount = 0

    // Frequency counters & UI throttling
    private var sequenceCounter = 0L
    private var gyroEventCounter = 0
    private var accelEventCounter = 0
    private var lastRateCalcNs = 0L
    private var measuredGyroHz = 0
    private var measuredAccelHz = 0
    private var lastUiEmitNs = 0L
    private var lastTrailEmitNs = 0L
    private val trailLock = Any()
    private val trailBuffer = ArrayDeque<Vec3>(120)

    private var isRunning = false

    fun updateSettings(newSettings: TrackerSettings) {
        settings = newSettings
    }

    fun start() {
        if (isRunning) return
        isRunning = true

        updateDisplayRotation()
        val thread = HandlerThread("WireVR-IMU", Process.THREAD_PRIORITY_FOREGROUND).apply {
            start()
        }
        sensorThread = thread
        val handler = Handler(thread.looper)
        sensorHandler = handler

        displayManager?.registerDisplayListener(displayListener, handler)

        gameRotationSensor?.let { registerFastestWithFallback(it, handler) }
        if (linearAccelSensor != null) {
            registerFastestWithFallback(linearAccelSensor, handler)
        } else if (rawAccelSensor != null) {
            registerFastestWithFallback(rawAccelSensor, handler)
        }
        if (linearAccelSensor != null && gameRotationSensor == null && rawAccelSensor != null) {
            registerFastestWithFallback(rawAccelSensor, handler)
        }
        gyroSensor?.let { registerFastestWithFallback(it, handler) }

        // Run quick initial bias zeroing so resting sensor offsets don't cause initial drift
        startBiasCalibration(durationNs = 650_000_000L)
    }

    private fun registerFastestWithFallback(sensor: Sensor, handler: Handler) {
        try {
            sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_FASTEST, handler)
        } catch (_: SecurityException) {
            sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME, handler)
        }
    }

    fun stop() {
        if (!isRunning) return
        isRunning = false
        displayManager?.unregisterDisplayListener(displayListener)
        sensorManager.unregisterListener(this)
        sensorThread?.quitSafely()
        sensorThread = null
        sensorHandler = null
    }

    fun recenter() {
        val currentRaw = rawSteamVrOrientation
        val currentYaw = Math3D.extractYawQuaternion(currentRaw)
        yawReferenceInv = currentYaw.conjugate()
        integrator.resetPose()
        synchronized(trailLock) {
            trailBuffer.clear()
        }
        _trailFlow.value = emptyList()
        publishPose(System.nanoTime(), forceUi = true)
    }

    private var calibDurationNs = 1_500_000_000L

    fun startBiasCalibration(durationNs: Long = 1_500_000_000L) {
        calibDurationNs = durationNs
        calibStartNs = 0L
        calibAccelSumX = 0.0
        calibAccelSumY = 0.0
        calibAccelSumZ = 0.0
        calibAccelCount = 0
        calibGyroSumX = 0.0
        calibGyroSumY = 0.0
        calibGyroSumZ = 0.0
        calibGyroCount = 0
        isCalibrating = true
        _calibrationFlow.value = _calibrationFlow.value.copy(
            isCalibratingBias = true,
            progress = 0f
        )
    }

    fun feedOpticalFlowDelta(dxMeters: Float, dyMeters: Float, dtSec: Float, timestampNs: Long) {
        if (dtSec <= 0.001f) return
        val q = (yawReferenceInv * rawSteamVrOrientation).normalized()
        // Camera looks forward (-Z in SteamVR); image motion translates to head local X (right) & Y (up)
        val localVel = Vec3(dxMeters / dtSec, dyMeters / dtSec, 0f)
        val worldVel = q.rotateVector(localVel)
        integrator.updateOpticalFlowVelocity(worldVel, timestampNs)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val nowNs = event.timestamp
        if (lastRateCalcNs == 0L) lastRateCalcNs = nowNs

        when (event.sensor.type) {
            Sensor.TYPE_GAME_ROTATION_VECTOR,
            Sensor.TYPE_ROTATION_VECTOR -> {
                val sensorQuat = Math3D.quaternionFromRotationVector(event.values)
                rawSteamVrOrientation = Math3D.androidRotationToSteamVr(
                    sensorQuat,
                    settings.mountOrientation,
                    currentDisplayRotation
                )
                publishPose(nowNs, forceUi = false)
            }

            Sensor.TYPE_GYROSCOPE -> {
                gyroEventCounter++
                val gx = event.values[0]
                val gy = event.values[1]
                val gz = event.values[2]

                if (isCalibrating) {
                    accumulateGyroCalibration(nowNs, gx, gy, gz)
                }

                val corrGx = gx - gyroBiasDevice.x
                val corrGy = gy - gyroBiasDevice.y
                val corrGz = gz - gyroBiasDevice.z
                lastGyroDevice = Vec3(corrGx, corrGy, corrGz)
                lastGyroHeadset = Math3D.deviceVecToHeadsetVec(
                    lastGyroDevice,
                    settings.mountOrientation,
                    currentDisplayRotation
                )

                // Fallback orientation integration if hardware rotation vector is missing
                if (gameRotationSensor == null) {
                    integrateFallbackGyro(nowNs, corrGx, corrGy, corrGz)
                }
            }

            Sensor.TYPE_LINEAR_ACCELERATION -> {
                accelEventCounter++
                handleLinearAcceleration(nowNs, event.values[0], event.values[1], event.values[2])
            }

            Sensor.TYPE_ACCELEROMETER -> {
                // High-pass gravity removal fallback if TYPE_LINEAR_ACCELERATION is missing
                val alpha = 0.92f
                gravityEstimate[0] = alpha * gravityEstimate[0] + (1f - alpha) * event.values[0]
                gravityEstimate[1] = alpha * gravityEstimate[1] + (1f - alpha) * event.values[1]
                gravityEstimate[2] = alpha * gravityEstimate[2] + (1f - alpha) * event.values[2]

                if (gameRotationSensor == null) {
                    correctFallbackTiltWithGravity(gravityEstimate)
                }
                if (linearAccelSensor == null) {
                    accelEventCounter++
                    val lx = event.values[0] - gravityEstimate[0]
                    val ly = event.values[1] - gravityEstimate[1]
                    val lz = event.values[2] - gravityEstimate[2]
                    handleLinearAcceleration(nowNs, lx, ly, lz)
                }
            }
        }

        // Update measured Hz every 500ms
        val rateElapsed = nowNs - lastRateCalcNs
        if (rateElapsed >= 500_000_000L) {
            val sec = rateElapsed * 1e-9f
            measuredGyroHz = (gyroEventCounter / sec).toInt()
            measuredAccelHz = (accelEventCounter / sec).toInt()
            gyroEventCounter = 0
            accelEventCounter = 0
            lastRateCalcNs = nowNs
        }
    }

    private fun handleLinearAcceleration(nowNs: Long, ax: Float, ay: Float, az: Float) {
        if (isCalibrating) {
            accumulateAccelCalibration(nowNs, ax, ay, az)
        }

        val currentSettings = settings
        val devAccel = Vec3(
            x = ax - linearAccelBiasDevice.x,
            y = ay - linearAccelBiasDevice.y,
            z = az - linearAccelBiasDevice.z
        )
        val headsetAccel = Math3D.deviceVecToHeadsetVec(
            devAccel,
            currentSettings.mountOrientation,
            currentDisplayRotation
        )
        val centeredOrientation = (yawReferenceInv * rawSteamVrOrientation).normalized()
        val worldAccel = centeredOrientation.rotateVector(headsetAccel)

        val gyroMag = lastGyroHeadset.magnitude()
        integrator.step(
            timestampNs = nowNs,
            accelWorld = worldAccel,
            gyroMagRadSec = gyroMag,
            zuptAccelThreshold = currentSettings.zuptAccelThreshold,
            zuptGyroThreshold = currentSettings.zuptGyroThreshold,
            velocityDamping = currentSettings.velocityDamping,
            translationScale = currentSettings.translationScale,
            playAreaRadiusMeters = currentSettings.playAreaRadiusMeters,
            opticalFlowEnabled = currentSettings.useOpticalFlowBoost
        )

        // Adaptive ultra-slow bias tracking while ZUPT confirms phone is motionless
        if (integrator.isStationary && !isCalibrating) {
            val lr = 0.002f
            linearAccelBiasDevice = Vec3(
                x = linearAccelBiasDevice.x * (1f - lr) + ax * lr,
                y = linearAccelBiasDevice.y * (1f - lr) + ay * lr,
                z = linearAccelBiasDevice.z * (1f - lr) + az * lr
            )
        }

        publishPose(nowNs, forceUi = false)
    }

    private fun accumulateGyroCalibration(nowNs: Long, gx: Float, gy: Float, gz: Float) {
        if (calibStartNs == 0L) calibStartNs = nowNs
        calibGyroSumX += gx
        calibGyroSumY += gy
        calibGyroSumZ += gz
        calibGyroCount++
        checkCalibrationFinish(nowNs)
    }

    private fun accumulateAccelCalibration(nowNs: Long, ax: Float, ay: Float, az: Float) {
        if (calibStartNs == 0L) calibStartNs = nowNs
        calibAccelSumX += ax
        calibAccelSumY += ay
        calibAccelSumZ += az
        calibAccelCount++
        checkCalibrationFinish(nowNs)
    }

    private fun checkCalibrationFinish(nowNs: Long) {
        val elapsedNs = nowNs - calibStartNs
        val durationNs = calibDurationNs
        val progress = (elapsedNs.toFloat() / durationNs.toFloat()).coerceIn(0f, 1f)
        if (elapsedNs >= durationNs) {
            if (calibAccelCount > 0) {
                linearAccelBiasDevice = Vec3(
                    (calibAccelSumX / calibAccelCount).toFloat(),
                    (calibAccelSumY / calibAccelCount).toFloat(),
                    (calibAccelSumZ / calibAccelCount).toFloat()
                )
            }
            if (calibGyroCount > 0) {
                gyroBiasDevice = Vec3(
                    (calibGyroSumX / calibGyroCount).toFloat(),
                    (calibGyroSumY / calibGyroCount).toFloat(),
                    (calibGyroSumZ / calibGyroCount).toFloat()
                )
            }
            isCalibrating = false
            integrator.resetPose()
            _calibrationFlow.value = _calibrationFlow.value.copy(
                isCalibratingBias = false,
                progress = 1f,
                accelBias = linearAccelBiasDevice,
                gyroBias = gyroBiasDevice
            )
        } else {
            _calibrationFlow.value = _calibrationFlow.value.copy(
                isCalibratingBias = true,
                progress = progress
            )
        }
    }

    private fun integrateFallbackGyro(nowNs: Long, gx: Float, gy: Float, gz: Float) {
        if (lastGyroTimestampNs != 0L) {
            val dt = (nowNs - lastGyroTimestampNs) * 1e-9f
            if (dt in 0.0001f..0.05f) {
                val omegaMag = sqrt(gx * gx + gy * gy + gz * gz)
                if (omegaMag > 1e-5f) {
                    val halfAngle = 0.5f * omegaMag * dt
                    val s = sin(halfAngle) / omegaMag
                    val dq = Quaternion(cos(halfAngle), gx * s, gy * s, gz * s)
                    fallbackOrientation = (fallbackOrientation * dq).normalized()
                    rawSteamVrOrientation = Math3D.androidRotationToSteamVr(
                        fallbackOrientation,
                        settings.mountOrientation,
                        currentDisplayRotation
                    )
                }
            }
        }
        lastGyroTimestampNs = nowNs
    }

    private fun correctFallbackTiltWithGravity(g: FloatArray) {
        val gMag = sqrt(g[0] * g[0] + g[1] * g[1] + g[2] * g[2])
        if (gMag < 1f) return
        val pitch = atan2(g[1], g[2])
        val roll = atan2(-g[0], sqrt(g[1] * g[1] + g[2] * g[2]))
        // Gentle 2% tilt nudge to stop gyro pitch/roll drift when hardware rotation vector is absent
        val qAccel = Quaternion(
            w = cos(pitch * 0.5f) * cos(roll * 0.5f),
            x = sin(pitch * 0.5f) * cos(roll * 0.5f),
            y = cos(pitch * 0.5f) * sin(roll * 0.5f),
            z = 0f
        ).normalized()
        fallbackOrientation = Quaternion(
            w = fallbackOrientation.w * 0.98f + qAccel.w * 0.02f,
            x = fallbackOrientation.x * 0.98f + qAccel.x * 0.02f,
            y = fallbackOrientation.y * 0.98f + qAccel.y * 0.02f,
            z = fallbackOrientation.z
        ).normalized()
    }

    private fun publishPose(nowNs: Long, forceUi: Boolean) {
        val centeredQuat = (yawReferenceInv * rawSteamVrOrientation).normalized()
        val pos = integrator.position
        val pose = HeadPose(
            timestampNs = nowNs,
            sequence = ++sequenceCounter,
            position = pos,
            orientation = centeredQuat,
            velocity = integrator.velocity,
            angularVelocity = lastGyroHeadset,
            eulerDeg = Math3D.quaternionToEulerDegrees(centeredQuat),
            isStationaryZupt = integrator.isStationary,
            gyroHz = measuredGyroHz,
            accelHz = measuredAccelHz,
            totalDistanceMeters = integrator.totalDistanceMeters,
            opticalFlowActive = settings.useOpticalFlowBoost
        )
        latestPoseAtomic.set(pose)

        // Throttle Compose UI StateFlow updates to ~60 Hz to keep UI silky without wasting CPU
        if (forceUi || nowNs - lastUiEmitNs >= 16_000_000L) {
            lastUiEmitNs = nowNs
            _poseFlow.value = pose
        }

        // Record top-down radar trail every ~80ms when moving
        if (nowNs - lastTrailEmitNs >= 80_000_000L) {
            lastTrailEmitNs = nowNs
            val snapshot = synchronized(trailLock) {
                val lastPoint = trailBuffer.lastOrNull()
                if (lastPoint == null || (pos - lastPoint).magnitudeSquared() > 0.0004f) {
                    if (trailBuffer.size >= 100) trailBuffer.removeFirst()
                    trailBuffer.addLast(pos)
                    trailBuffer.toList()
                } else {
                    null
                }
            }
            if (snapshot != null) {
                _trailFlow.value = snapshot
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // No-op: handled by live ZUPT & adaptive bias estimation
    }
}
