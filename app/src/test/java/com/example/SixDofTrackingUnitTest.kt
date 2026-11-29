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

class SixDofTrackingUnitTest {

    @Test
    fun `integrator advances XYZ position under acceleration and locks ZUPT when stationary`() {
        val integrator = SixDofIntegrator()
        var ts = 1_000_000_000L
        val dtNs = 10_000_000L // 100 Hz

        // Initialize timestamp
        integrator.step(ts, Vec3.ZERO, 0f, 0.14f, 0.045f, 0.965f, 1.0f, 2.5f, false)

        // Apply +2.0 m/s^2 forward (-Z) acceleration for 0.4s
        for (i in 1..40) {
            ts += dtNs
            integrator.step(
                timestampNs = ts,
                accelWorld = Vec3(0.5f, 0f, -2.0f),
                gyroMagRadSec = 0.08f,
                zuptAccelThreshold = 0.14f,
                zuptGyroThreshold = 0.045f,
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

        // Now stay stationary for 0.3s -> ZUPT should engage and damp velocity to zero
        for (i in 1..30) {
            ts += dtNs
            integrator.step(
                timestampNs = ts,
                accelWorld = Vec3(0.01f, 0.01f, 0.01f),
                gyroMagRadSec = 0.005f,
                zuptAccelThreshold = 0.14f,
                zuptGyroThreshold = 0.045f,
                velocityDamping = 0.965f,
                translationScale = 1.0f,
                playAreaRadiusMeters = 2.5f,
                opticalFlowEnabled = false
            )
        }

        assertTrue("ZUPT should lock when stationary", integrator.isStationary)
        assertTrue("Velocity should decay near 0", integrator.velocity.magnitude() < 0.01f)

        // Reset zeroes everything cleanly
        integrator.resetPose()
        assertEquals(0f, integrator.position.magnitude(), 1e-5f)
        assertEquals(0f, integrator.totalDistanceMeters, 1e-5f)
    }

    @Test
    fun `integrator clamps displacement to play area radius`() {
        val integrator = SixDofIntegrator()
        var ts = 1_000_000_000L
        integrator.step(ts, Vec3.ZERO, 0f, 0.14f, 0.045f, 0.99f, 1.0f, 1.5f, false)

        for (i in 1..250) {
            ts += 10_000_000L
            integrator.step(ts, Vec3(4.0f, 0f, 0f), 0.1f, 0.14f, 0.045f, 0.995f, 1.0f, 1.5f, false)
        }

        assertTrue("Position must stay within 1.5m play area", integrator.position.magnitude() <= 1.5001f)
    }

    @Test
    fun `svr1 binary packet encodes exact 56-byte Little Endian SteamVR telemetry`() {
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
        bb.long // timestamp
        assertEquals(1.0f, bb.float, 1e-5f) // qw
        assertEquals(0.0f, bb.float, 1e-5f) // qx
        assertEquals(0.0f, bb.float, 1e-5f) // qy
        assertEquals(0.0f, bb.float, 1e-5f) // qz
        assertEquals(0.25f, bb.float, 1e-5f) // px
        assertEquals(-0.10f, bb.float, 1e-5f) // py
        assertEquals(-1.50f, bb.float, 1e-5f) // pz
    }

    @Test
    fun `landscape headset vector mapping preserves right-handed axes`() {
        val devUp = Vec3(1f, 0f, 0f) // +X device points UP in landscape-left VR mount
        val vrUp = Math3D.deviceVecToHeadsetVec(devUp, MountOrientation.LANDSCAPE_LEFT)
        assertEquals(0f, vrUp.x, 1e-5f)
        assertEquals(1f, vrUp.y, 1e-5f)
        assertEquals(0f, vrUp.z, 1e-5f)
    }
}
