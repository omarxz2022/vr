package com.example

import com.example.model.HeadPose
import com.example.model.MountOrientation
import com.example.model.Quaternion
import com.example.model.TelemetryProtocol
import com.example.model.Vec3
import com.example.network.SteamVrTelemetryStreamer
import com.example.tracking.Math3D
import com.example.tracking.SixDofIntegrator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

class SixDofTrackingUnitTest {

    @Test
    fun `integrator prevents flying away under static DC Z-axis sensor bias`() {
        val integrator = SixDofIntegrator()
        var ts = 1_000_000_000L
        val dtNs = 10_000_000L

        // Feed a constant +0.35 m/s^2 DC bias on Z and -0.18 on Y while stationary
        for (i in 0..100) {
            integrator.step(
                timestampNs = ts,
                accelWorld = Vec3(0.05f, -0.18f, 0.35f),
                gyroMagRadSec = 0.005f,
                zuptAccelThreshold = 0.18f,
                zuptGyroThreshold = 0.060f,
                velocityDamping = 0.960f,
                translationScale = 1.0f,
                playAreaRadiusMeters = 2.5f,
                opticalFlowEnabled = false
            )
            ts += dtNs
        }

        assertTrue("Head should remain locked stationary despite DC bias", integrator.isStationary)
        assertEquals("Z position must stay near 0 under static bias", 0f, integrator.position.z, 0.01f)
        assertEquals("Total distance must stay near 0", 0f, integrator.totalDistanceMeters, 0.01f)
    }

    @Test
    fun `integrator advances XYZ position under real motion and locks ZUPT when stopped`() {
        val integrator = SixDofIntegrator()
        var ts = 1_000_000_000L
        val dtNs = 10_000_000L // 100 Hz

        // Settle initial resting bias at 0
        for (i in 0..10) {
            integrator.step(ts, Vec3.ZERO, 0f, 0.18f, 0.060f, 0.960f, 1.0f, 2.5f, false)
            ts += dtNs
        }

        // Apply +2.2 m/s^2 forward (-Z) and +0.6 X acceleration for 0.4s
        for (i in 1..40) {
            ts += dtNs
            integrator.step(
                timestampNs = ts,
                accelWorld = Vec3(0.6f, 0f, -2.2f),
                gyroMagRadSec = 0.08f,
                zuptAccelThreshold = 0.18f,
                zuptGyroThreshold = 0.060f,
                velocityDamping = 0.99f,
                translationScale = 1.0f,
                playAreaRadiusMeters = 2.5f,
                opticalFlowEnabled = false
            )
        }

        assertFalse(integrator.isStationary)
        assertTrue("Expected positive X displacement", integrator.position.x > 0.02f)
        assertTrue("Expected forward (-Z) displacement", integrator.position.z < -0.10f)
        assertTrue("Expected non-zero traveled distance", integrator.totalDistanceMeters > 0.10f)

        // Stay stationary for 0.3s -> ZUPT locks velocity cleanly
        for (i in 1..30) {
            ts += dtNs
            integrator.step(
                timestampNs = ts,
                accelWorld = Vec3(0.01f, 0.01f, 0.01f),
                gyroMagRadSec = 0.005f,
                zuptAccelThreshold = 0.18f,
                zuptGyroThreshold = 0.060f,
                velocityDamping = 0.960f,
                translationScale = 1.0f,
                playAreaRadiusMeters = 2.5f,
                opticalFlowEnabled = false
            )
        }

        assertTrue("ZUPT should lock when stationary", integrator.isStationary)
        assertTrue("Velocity should decay near 0", integrator.velocity.magnitude() < 0.01f)

        integrator.resetPose()
        assertEquals(0f, integrator.position.magnitude(), 1e-5f)
        assertEquals(0f, integrator.totalDistanceMeters, 1e-5f)
    }

    @Test
    fun `integrator clamps displacement to play area radius`() {
        val integrator = SixDofIntegrator()
        var ts = 1_000_000_000L
        integrator.step(ts, Vec3.ZERO, 0f, 0.18f, 0.060f, 0.99f, 1.0f, 1.5f, false)

        for (i in 1..250) {
            ts += 10_000_000L
            integrator.step(ts, Vec3(4.0f, 0f, 0f), 0.1f, 0.18f, 0.060f, 0.995f, 1.0f, 1.5f, false)
        }

        assertTrue("Position must stay within 1.5m play area", integrator.position.magnitude() <= 1.5001f)
    }

    @Test
    fun `svr1 binary packet encodes exact 68-byte Little Endian SteamVR telemetry`() {
        val pose = HeadPose(
            timestampNs = 123456789L,
            sequence = 42L,
            position = Vec3(0.25f, -0.10f, -1.50f),
            orientation = Quaternion(1f, 0f, 0f, 0f),
            velocity = Vec3(0.1f, 0.2f, -0.3f),
            angularVelocity = Vec3(0.01f, 0.02f, 0.03f)
        )
        val bytes = ByteArray(68)
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

        SteamVrTelemetryStreamer.encodePosePacket(pose, TelemetryProtocol.SVR1_BINARY, bb)

        bb.rewind()
        assertEquals(SteamVrTelemetryStreamer.SVR1_MAGIC, bb.int)
        assertEquals(42, bb.int)
        bb.long
        assertEquals(1.0f, bb.float, 1e-5f)
        assertEquals(0.0f, bb.float, 1e-5f)
        assertEquals(0.0f, bb.float, 1e-5f)
        assertEquals(0.0f, bb.float, 1e-5f)
        assertEquals(0.25f, bb.float, 1e-5f)
        assertEquals(-0.10f, bb.float, 1e-5f)
        assertEquals(-1.50f, bb.float, 1e-5f)
    }

    @Test
    fun `landscape-left upright facing north maps to SteamVR identity orientation and aligned XYZ`() {
        // Upright Portrait facing North = +90 deg around X
        val qPortraitNorth = Quaternion(0.70710677f, 0.70710677f, 0f, 0f)
        // Landscape-Left (USB on right) = Portrait rotated +90 deg around Z
        val qLandscapeLeftNorth = (qPortraitNorth * Quaternion(0.70710677f, 0f, 0f, 0.70710677f)).normalized()

        val steamVrQuat = Math3D.androidRotationToSteamVr(qLandscapeLeftNorth, MountOrientation.LANDSCAPE_LEFT)
        // w may be +1 or -1 (equivalent rotation)
        assertTrue("Expected identity SteamVR quaternion", abs(steamVrQuat.w) > 0.999f)
        assertEquals(0f, steamVrQuat.x, 1e-3f)
        assertEquals(0f, steamVrQuat.y, 1e-3f)
        assertEquals(0f, steamVrQuat.z, 1e-3f)

        val devUp = Vec3(1f, 0f, 0f)
        val vrUp = Math3D.deviceVecToHeadsetVec(devUp, MountOrientation.LANDSCAPE_LEFT)
        assertEquals(0f, vrUp.x, 1e-5f)
        assertEquals(1f, vrUp.y, 1e-5f)
        assertEquals(0f, vrUp.z, 1e-5f)
    }
}
