package com.example.tracking

import android.content.Context
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Lightweight CameraX luma block-matching optical flow estimator.
 * Derotates pixel flow using live head gyroscope rate so pure head rotation is ignored,
 * feeding translational velocity cues into HeadTrackingEngine to curb walk drift.
 */
class OpticalFlowEstimator(
    private val context: Context,
    private val trackingEngine: HeadTrackingEngine
) {

    private var cameraExecutor: ExecutorService? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var prevLuma: ByteArray? = null
    private var prevTimestampNs: Long = 0L
    private var width = 0
    private var height = 0

    @Volatile
    var isActive: Boolean = false
        private set

    fun start(lifecycleOwner: LifecycleOwner) {
        if (isActive) return
        val executor = Executors.newSingleThreadExecutor()
        cameraExecutor = executor

        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            runCatching {
                val provider = providerFuture.get()
                cameraProvider = provider

                val analysis = ImageAnalysis.Builder()
                    .setTargetResolution(Size(160, 120))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                analysis.setAnalyzer(executor) { imageProxy ->
                    processFrame(imageProxy)
                    imageProxy.close()
                }

                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    analysis
                )
                isActive = true
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun stop() {
        isActive = false
        prevLuma = null
        prevTimestampNs = 0L
        runCatching { cameraProvider?.unbindAll() }
        cameraProvider = null
        cameraExecutor?.shutdown()
        cameraExecutor = null
    }

    private fun processFrame(image: ImageProxy) {
        val yPlane = image.planes.firstOrNull() ?: return
        val w = image.width
        val h = image.height
        val rowStride = yPlane.rowStride
        val buffer = yPlane.buffer
        val curr = ByteArray(w * h)

        for (row in 0 until h) {
            buffer.position(row * rowStride)
            buffer.get(curr, row * w, w)
        }

        val nowNs = image.imageInfo.timestamp
        val prev = prevLuma
        if (prev != null && prevTimestampNs > 0L && w == width && h == height) {
            val dtSec = (nowNs - prevTimestampNs) * 1e-9f
            if (dtSec in 0.008f..0.15f) {
                estimateTranslation(prev, curr, w, h, dtSec, nowNs)
            }
        }

        prevLuma = curr
        prevTimestampNs = nowNs
        width = w
        height = h
    }

    private fun estimateTranslation(
        prev: ByteArray,
        curr: ByteArray,
        w: Int,
        h: Int,
        dtSec: Float,
        nowNs: Long
    ) {
        // Sample 4 sparse 12x12 patches in central field of view via SAD search (-8..+8 px)
        val patchSize = 12
        val searchRadius = 8
        val centersX = intArrayOf(w / 3, (2 * w) / 3, w / 3, (2 * w) / 3)
        val centersY = intArrayOf(h / 3, h / 3, (2 * h) / 3, (2 * h) / 3)

        var sumDx = 0f
        var sumDy = 0f
        var validPatches = 0

        for (p in 0 until 4) {
            val cx = centersX[p]
            val cy = centersY[p]
            if (cx - patchSize / 2 - searchRadius < 0 || cx + patchSize / 2 + searchRadius >= w) continue
            if (cy - patchSize / 2 - searchRadius < 0 || cy + patchSize / 2 + searchRadius >= h) continue

            var bestDx = 0
            var bestDy = 0
            var bestSad = Int.MAX_VALUE

            for (dy in -searchRadius..searchRadius step 2) {
                for (dx in -searchRadius..searchRadius step 2) {
                    var sad = 0
                    for (py in -patchSize / 2 until patchSize / 2 step 2) {
                        val prevRow = (cy + py) * w
                        val currRow = (cy + py + dy) * w
                        for (px in -patchSize / 2 until patchSize / 2 step 2) {
                            val v1 = prev[prevRow + cx + px].toInt() and 0xFF
                            val v2 = curr[currRow + cx + px + dx].toInt() and 0xFF
                            sad += abs(v1 - v2)
                        }
                    }
                    if (sad < bestSad) {
                        bestSad = sad
                        bestDx = dx
                        bestDy = dy
                    }
                }
            }

            // Reject flat textureless regions
            if (bestSad < 1400) {
                sumDx += bestDx
                sumDy += bestDy
                validPatches++
            }
        }

        if (validPatches >= 2) {
            val avgDxPx = sumDx / validPatches
            val avgDyPx = sumDy / validPatches

            // Derotate using live angular velocity (approximate 65 deg horizontal FOV)
            val focalPx = w / 1.25f
            val pose = trackingEngine.latestPoseAtomic.get()
            val rotFlowX = pose.angularVelocity.y * dtSec * focalPx
            val rotFlowY = -pose.angularVelocity.x * dtSec * focalPx

            val transPxX = -(avgDxPx - rotFlowX)
            val transPxY = (avgDyPx - rotFlowY)

            // Assume ~1.5m typical indoor feature depth for metric scale stabilization
            val assumedDepthMeters = 1.5f
            val dxMeters = (transPxX / focalPx) * assumedDepthMeters
            val dyMeters = (transPxY / focalPx) * assumedDepthMeters

            trackingEngine.feedOpticalFlowDelta(dxMeters, dyMeters, dtSec, nowNs)
        }
    }
}
