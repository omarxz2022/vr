package com.example.tracking

import android.view.Surface
import com.example.model.MountOrientation
import com.example.model.Quaternion
import com.example.model.Vec3
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object Math3D {

    private const val RAD_TO_DEG = (180.0 / PI).toFloat()
    private const val DEG_TO_RAD = (PI / 180.0).toFloat()

    // Headset -> Device rotations for each physical mounting:
    // LANDSCAPE_LEFT (Surface.ROTATION_90, top on left, USB on right):
    //   X_head = -Y_dev, Y_head = +X_dev, Z_head = +Z_dev  =>  Device = RotZ(-90°) * Headset
    private val Q_LANDSCAPE_LEFT_TO_DEV = Quaternion(
        w = 0.70710677f,
        x = 0f,
        y = 0f,
        z = -0.70710677f
    )

    // LANDSCAPE_RIGHT (Surface.ROTATION_270, top on right, USB on left):
    //   X_head = +Y_dev, Y_head = -X_dev, Z_head = +Z_dev  =>  Device = RotZ(+90°) * Headset
    private val Q_LANDSCAPE_RIGHT_TO_DEV = Quaternion(
        w = 0.70710677f,
        x = 0f,
        y = 0f,
        z = 0.70710677f
    )

    // PORTRAIT_180 (upside-down portrait):
    private val Q_PORTRAIT_180_TO_DEV = Quaternion(
        w = 0f,
        x = 0f,
        y = 0f,
        z = 1f
    )

    // Rotation from Android ENU World (X=East, Y=North, Z=Up) to SteamVR Y-Up World (X=Right, Y=Up, Z=South/-Forward)
    // Equivalent to -90 deg around X: X_vr = X_enu, Y_vr = Z_enu, Z_vr = -Y_enu
    private val Q_ENU_TO_STEAMVR_WORLD = Quaternion(
        w = 0.70710677f,
        x = -0.70710677f,
        y = 0f,
        z = 0f
    )

    fun resolveEffectiveMount(
        mountOrientation: MountOrientation,
        displayRotation: Int
    ): MountOrientation {
        return when (mountOrientation) {
            MountOrientation.AUTO -> when (displayRotation) {
                Surface.ROTATION_90 -> MountOrientation.LANDSCAPE_LEFT
                Surface.ROTATION_270 -> MountOrientation.LANDSCAPE_RIGHT
                else -> MountOrientation.PORTRAIT_TEST
            }
            else -> mountOrientation
        }
    }

    /**
     * Converts an Android GameRotationVector / RotationVector quaternion (which rotates Device -> ENU)
     * into a SteamVR HMD orientation quaternion (rotates Head -> SteamVR World).
     */
    fun androidRotationToSteamVr(
        rawSensorQuat: Quaternion,
        mountOrientation: MountOrientation,
        displayRotation: Int = Surface.ROTATION_0
    ): Quaternion {
        val effective = resolveEffectiveMount(mountOrientation, displayRotation)
        val qHeadToDev = when (effective) {
            MountOrientation.LANDSCAPE_LEFT -> Q_LANDSCAPE_LEFT_TO_DEV
            MountOrientation.LANDSCAPE_RIGHT -> Q_LANDSCAPE_RIGHT_TO_DEV
            MountOrientation.PORTRAIT_TEST -> {
                if (mountOrientation == MountOrientation.AUTO && displayRotation == Surface.ROTATION_180) {
                    Q_PORTRAIT_180_TO_DEV
                } else {
                    Quaternion.IDENTITY
                }
            }
            MountOrientation.AUTO -> Quaternion.IDENTITY
        }
        return (Q_ENU_TO_STEAMVR_WORLD * rawSensorQuat * qHeadToDev).normalized()
    }

    /**
     * Converts a 3D vector in Android device coordinates (e.g. linear acceleration, angular rate)
     * into headset-mounted local coordinates (Right=+X, Up=+Y, Backward=+Z).
     */
    fun deviceVecToHeadsetVec(
        v: Vec3,
        mountOrientation: MountOrientation,
        displayRotation: Int = Surface.ROTATION_0
    ): Vec3 {
        val effective = resolveEffectiveMount(mountOrientation, displayRotation)
        return when (effective) {
            MountOrientation.LANDSCAPE_LEFT -> Vec3(x = -v.y, y = v.x, z = v.z)
            MountOrientation.LANDSCAPE_RIGHT -> Vec3(x = v.y, y = -v.x, z = v.z)
            MountOrientation.PORTRAIT_TEST -> {
                if (mountOrientation == MountOrientation.AUTO && displayRotation == Surface.ROTATION_180) {
                    Vec3(x = -v.x, y = -v.y, z = v.z)
                } else {
                    v
                }
            }
            MountOrientation.AUTO -> v
        }
    }

    /**
     * Extracts yaw-only quaternion around the SteamVR Y-Up axis so we can cleanly zero/recenter heading
     * without tilting the horizon.
     */
    fun extractYawQuaternion(q: Quaternion): Quaternion {
        val fwd = q.rotateVector(Vec3(0f, 0f, -1f))
        val yawRad = atan2(-fwd.x, -fwd.z)
        return fromAxisAngleY(yawRad)
    }

    fun fromAxisAngleY(angleRad: Float): Quaternion {
        val half = angleRad * 0.5f
        return Quaternion(
            w = cos(half),
            x = 0f,
            y = sin(half),
            z = 0f
        ).normalized()
    }

    /**
     * Converts SteamVR quaternion to Euler angles in degrees:
     * x = Pitch (up/down), y = Yaw (left/right), z = Roll (tilt)
     */
    fun quaternionToEulerDegrees(q: Quaternion): Vec3 {
        val sinrCosp = 2f * (q.w * q.z + q.x * q.y)
        val cosrCosp = 1f - 2f * (q.z * q.z + q.x * q.x)
        val roll = atan2(sinrCosp, cosrCosp)

        val sinp = 2f * (q.w * q.x - q.y * q.z)
        val pitch = if (kotlin.math.abs(sinp) >= 1f) {
            if (sinp >= 0f) (PI / 2.0).toFloat() else (-PI / 2.0).toFloat()
        } else {
            asin(sinp)
        }

        val sinyCosp = 2f * (q.w * q.y + q.z * q.x)
        val cosyCosp = 1f - 2f * (q.x * q.x + q.y * q.y)
        val yaw = atan2(sinyCosp, cosyCosp)

        return Vec3(
            x = pitch * RAD_TO_DEG,
            y = yaw * RAD_TO_DEG,
            z = roll * RAD_TO_DEG
        )
    }

    fun quaternionFromRotationVector(values: FloatArray): Quaternion {
        val x = values[0]
        val y = values[1]
        val z = values[2]
        val w = if (values.size >= 4) {
            values[3]
        } else {
            val sq = 1f - (x * x + y * y + z * z)
            if (sq > 0f) sqrt(sq) else 0f
        }
        return Quaternion(w, x, y, z).normalized()
    }

    fun quaternionToViewMatrix(
        q: Quaternion,
        pos: Vec3,
        eyeOffsetMeters: Float,
        outMatrix: FloatArray
    ) {
        val right = q.rotateVector(Vec3(1f, 0f, 0f))
        val eyePosX = pos.x + right.x * eyeOffsetMeters
        val eyePosY = pos.y + right.y * eyeOffsetMeters
        val eyePosZ = pos.z + right.z * eyeOffsetMeters

        val invQ = q.conjugate()
        val xx = invQ.x * invQ.x
        val yy = invQ.y * invQ.y
        val zz = invQ.z * invQ.z
        val xy = invQ.x * invQ.y
        val xz = invQ.x * invQ.z
        val yz = invQ.y * invQ.z
        val wx = invQ.w * invQ.x
        val wy = invQ.w * invQ.y
        val wz = invQ.w * invQ.z

        val r00 = 1f - 2f * (yy + zz)
        val r10 = 2f * (xy + wz)
        val r20 = 2f * (xz - wy)

        val r01 = 2f * (xy - wz)
        val r11 = 1f - 2f * (xx + zz)
        val r21 = 2f * (yz + wx)

        val r02 = 2f * (xz + wy)
        val r12 = 2f * (yz - wx)
        val r22 = 1f - 2f * (xx + yy)

        outMatrix[0] = r00
        outMatrix[1] = r10
        outMatrix[2] = r20
        outMatrix[3] = 0f

        outMatrix[4] = r01
        outMatrix[5] = r11
        outMatrix[6] = r21
        outMatrix[7] = 0f

        outMatrix[8] = r02
        outMatrix[9] = r12
        outMatrix[10] = r22
        outMatrix[11] = 0f

        outMatrix[12] = -(r00 * eyePosX + r01 * eyePosY + r02 * eyePosZ)
        outMatrix[13] = -(r10 * eyePosX + r11 * eyePosY + r12 * eyePosZ)
        outMatrix[14] = -(r20 * eyePosX + r21 * eyePosY + r22 * eyePosZ)
        outMatrix[15] = 1f
    }

    fun perspectiveMatrix(fovYDeg: Float, aspect: Float, near: Float, far: Float, outMatrix: FloatArray) {
        val f = 1f / kotlin.math.tan((fovYDeg * DEG_TO_RAD) * 0.5f)
        val rangeInv = 1f / (near - far)

        outMatrix[0] = f / aspect
        outMatrix[1] = 0f
        outMatrix[2] = 0f
        outMatrix[3] = 0f

        outMatrix[4] = 0f
        outMatrix[5] = f
        outMatrix[6] = 0f
        outMatrix[7] = 0f

        outMatrix[8] = 0f
        outMatrix[9] = 0f
        outMatrix[10] = (near + far) * rangeInv
        outMatrix[11] = -1f

        outMatrix[12] = 0f
        outMatrix[13] = 0f
        outMatrix[14] = 2f * near * far * rangeInv
        outMatrix[15] = 0f
    }
}
