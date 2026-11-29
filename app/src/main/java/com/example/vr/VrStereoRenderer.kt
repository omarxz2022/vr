package com.example.vr

import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.Surface
import com.example.model.HeadPose
import com.example.model.TrackerSettings
import com.example.tracking.Math3D
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.sin

class VrStereoRenderer(
    private val latestPoseRef: AtomicReference<HeadPose>,
    private val onVideoSurfaceReady: (Surface?) -> Unit,
    private val isVideoStreamActive: () -> Boolean
) : GLSurfaceView.Renderer {

    @Volatile
    private var settings = TrackerSettings()

    private var screenW = 1920
    private var screenH = 1080
    private var fboId = 0
    private var fboTexId = 0
    private var fboDepthId = 0
    private var fboW = 1920
    private var fboH = 1080

    // Programs
    private var lineProgram = 0
    private var linePosLoc = 0
    private var lineColorLoc = 0
    private var lineMvpLoc = 0

    private var distortProgram = 0
    private var distortPosLoc = 0
    private var distortTexLoc = 0
    private var distortSamplerLoc = 0
    private var distortK1Loc = 0
    private var distortK2Loc = 0
    private var distortEyeCenterLoc = 0

    private var oesProgram = 0
    private var oesPosLoc = 0
    private var oesTexLoc = 0
    private var oesSamplerLoc = 0

    // External video SurfaceTexture
    private var oesTexId = 0
    private var videoSurfaceTexture: SurfaceTexture? = null
    private var videoSurface: Surface? = null
    private val newVideoFrameAvailable = AtomicBoolean(false)

    // Pre-allocated matrices & buffers (zero GC in onDrawFrame)
    private val viewMatrix = FloatArray(16)
    private val projMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)

    private lateinit var floorGridBuffer: FloatBuffer
    private var floorGridVertexCount = 0

    private lateinit var beaconBuffer: FloatBuffer
    private var beaconVertexCount = 0

    private lateinit var axesBuffer: FloatBuffer
    private var axesVertexCount = 0

    private lateinit var quadBuffer: FloatBuffer
    private lateinit var leftEyeDistortQuad: FloatBuffer
    private lateinit var rightEyeDistortQuad: FloatBuffer

    fun updateSettings(newSettings: TrackerSettings) {
        settings = newSettings
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.025f, 0.035f, 0.055f, 1.0f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)

        buildShaders()
        buildGeometry()
        setupExternalVideoSurface()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        screenW = width.coerceAtLeast(2)
        screenH = height.coerceAtLeast(2)
        fboW = screenW
        fboH = screenH
        createOrResizeFbo(fboW, fboH)
    }

    override fun onDrawFrame(gl: GL10?) {
        // Consume any pending hardware-decoded video frame
        val st = videoSurfaceTexture
        if (st != null && newVideoFrameAvailable.compareAndSet(true, false)) {
            runCatching { st.updateTexImage() }
        }

        val currentSettings = settings
        val useVideo = isVideoStreamActive()

        // PASS 1: Render stereo Left + Right eyes into offscreen FBO
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId)
        GLES20.glViewport(0, 0, fboW, fboH)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        if (useVideo) {
            drawExternalVideoStereo()
        } else {
            // Late-latch the freshest 6DoF head pose right before drawing
            val pose = latestPoseRef.get()
            val halfIpd = (currentSettings.ipdMm * 0.001f) * 0.5f
            val eyeW = fboW / 2
            val eyeAspect = eyeW.toFloat() / fboH.toFloat()

            Math3D.perspectiveMatrix(currentSettings.fovDeg, eyeAspect, 0.05f, 60f, projMatrix)

            // Left Eye
            GLES20.glViewport(0, 0, eyeW, fboH)
            Math3D.quaternionToViewMatrix(pose.orientation, pose.position, -halfIpd, viewMatrix)
            Matrix.multiplyMM(mvpMatrix, 0, projMatrix, 0, viewMatrix, 0)
            draw3DCalibrationRoom(mvpMatrix)

            // Right Eye
            GLES20.glViewport(eyeW, 0, fboW - eyeW, fboH)
            Math3D.quaternionToViewMatrix(pose.orientation, pose.position, +halfIpd, viewMatrix)
            Matrix.multiplyMM(mvpMatrix, 0, projMatrix, 0, viewMatrix, 0)
            draw3DCalibrationRoom(mvpMatrix)
        }

        // PASS 2: Apply Brown-Conrady lens barrel distortion to screen
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, screenW, screenH)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        GLES20.glUseProgram(distortProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTexId)
        GLES20.glUniform1i(distortSamplerLoc, 0)
        GLES20.glUniform1f(distortK1Loc, currentSettings.distortionK1)
        GLES20.glUniform1f(distortK2Loc, currentSettings.distortionK2)

        // Draw Left Eye distorted quad
        GLES20.glUniform2f(distortEyeCenterLoc, 0.25f, 0.5f)
        drawTexturedQuad(leftEyeDistortQuad, distortPosLoc, distortTexLoc)

        // Draw Right Eye distorted quad
        GLES20.glUniform2f(distortEyeCenterLoc, 0.75f, 0.5f)
        drawTexturedQuad(rightEyeDistortQuad, distortPosLoc, distortTexLoc)

        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    private fun draw3DCalibrationRoom(mvp: FloatArray) {
        GLES20.glUseProgram(lineProgram)
        GLES20.glUniformMatrix4fv(lineMvpLoc, 1, false, mvp, 0)

        // 1. Floor grid (cool dark cyan-slate)
        GLES20.glLineWidth(2f)
        GLES20.glUniform4f(lineColorLoc, 0.0f, 0.55f, 0.72f, 0.75f)
        drawLines(floorGridBuffer, floorGridVertexCount)

        // 2. Reference beacon pillars & floating 3D target cube at -1.8m forward
        GLES20.glLineWidth(3f)
        GLES20.glUniform4f(lineColorLoc, 0.0f, 0.90f, 1.0f, 1.0f)
        drawLines(beaconBuffer, beaconVertexCount)

        // 3. Origin XYZ gizmo axes (bright emerald/amber/cyan)
        GLES20.glLineWidth(4f)
        GLES20.glUniform4f(lineColorLoc, 0.06f, 0.85f, 0.55f, 1.0f)
        drawLines(axesBuffer, axesVertexCount)
    }

    private fun drawLines(buffer: FloatBuffer, count: Int) {
        buffer.position(0)
        GLES20.glEnableVertexAttribArray(linePosLoc)
        GLES20.glVertexAttribPointer(linePosLoc, 3, GLES20.GL_FLOAT, false, 12, buffer)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, count)
        GLES20.glDisableVertexAttribArray(linePosLoc)
    }

    private fun drawExternalVideoStereo() {
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glUseProgram(oesProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES20.glUniform1i(oesSamplerLoc, 0)
        drawTexturedQuad(quadBuffer, oesPosLoc, oesTexLoc)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    private fun drawTexturedQuad(buffer: FloatBuffer, posLoc: Int, texLoc: Int) {
        buffer.position(0)
        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 16, buffer)

        buffer.position(2)
        GLES20.glEnableVertexAttribArray(texLoc)
        GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, 16, buffer)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(posLoc)
        GLES20.glDisableVertexAttribArray(texLoc)
    }

    private fun setupExternalVideoSurface() {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        oesTexId = ids[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        val st = SurfaceTexture(oesTexId).apply {
            setOnFrameAvailableListener {
                newVideoFrameAvailable.set(true)
            }
        }
        videoSurfaceTexture = st
        val surface = Surface(st)
        videoSurface = surface
        onVideoSurfaceReady(surface)
    }

    fun release() {
        onVideoSurfaceReady(null)
        runCatching { videoSurface?.release() }
        runCatching { videoSurfaceTexture?.release() }
        videoSurface = null
        videoSurfaceTexture = null
    }

    private fun createOrResizeFbo(w: Int, h: Int) {
        if (fboId != 0) {
            GLES20.glDeleteFramebuffers(1, intArrayOf(fboId), 0)
            GLES20.glDeleteTextures(1, intArrayOf(fboTexId), 0)
            GLES20.glDeleteRenderbuffers(1, intArrayOf(fboDepthId), 0)
        }

        val texIds = IntArray(1)
        GLES20.glGenTextures(1, texIds, 0)
        fboTexId = texIds[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTexId)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
        )
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        val rbIds = IntArray(1)
        GLES20.glGenRenderbuffers(1, rbIds, 0)
        fboDepthId = rbIds[0]
        GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, fboDepthId)
        GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER, GLES20.GL_DEPTH_COMPONENT16, w, h)

        val fbIds = IntArray(1)
        GLES20.glGenFramebuffers(1, fbIds, 0)
        fboId = fbIds[0]
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId)
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, fboTexId, 0
        )
        GLES20.glFramebufferRenderbuffer(
            GLES20.GL_FRAMEBUFFER, GLES20.GL_DEPTH_ATTACHMENT, GLES20.GL_RENDERBUFFER, fboDepthId
        )
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    }

    private fun buildGeometry() {
        // 1. Floor grid at Y = -1.60m (eye height), +/- 6m every 0.5m
        val floorVerts = ArrayList<Float>(1024)
        val floorY = -1.60f
        var i = -6.0f
        while (i <= 6.01f) {
            floorVerts.addAll(listOf(i, floorY, -6f, i, floorY, 6f))
            floorVerts.addAll(listOf(-6f, floorY, i, 6f, floorY, i))
            i += 0.5f
        }
        // Concentric 1m and 2m circles on the floor around origin
        for (radius in listOf(1.0f, 2.0f)) {
            val segs = 36
            for (s in 0 until segs) {
                val a0 = (s.toFloat() / segs) * (2f * Math.PI.toFloat())
                val a1 = ((s + 1).toFloat() / segs) * (2f * Math.PI.toFloat())
                floorVerts.addAll(
                    listOf(
                        radius * cos(a0), floorY + 0.005f, radius * sin(a0),
                        radius * cos(a1), floorY + 0.005f, radius * sin(a1)
                    )
                )
            }
        }
        floorGridVertexCount = floorVerts.size / 3
        floorGridBuffer = toFloatBuffer(floorVerts.toFloatArray())

        // 2. Reference 3D Wireframe Target Cube at (0, 0, -1.8) + 4 Corner Room Pillars
        val beacons = ArrayList<Float>(256)
        fun addBox(cx: Float, cy: Float, cz: Float, half: Float) {
            val x0 = cx - half; val x1 = cx + half
            val y0 = cy - half; val y1 = cy + half
            val z0 = cz - half; val z1 = cz + half
            val edges = floatArrayOf(
                x0, y0, z0, x1, y0, z0, x1, y0, z0, x1, y0, z1, x1, y0, z1, x0, y0, z1, x0, y0, z1, x0, y0, z0,
                x0, y1, z0, x1, y1, z0, x1, y1, z0, x1, y1, z1, x1, y1, z1, x0, y1, z1, x0, y1, z1, x0, y1, z0,
                x0, y0, z0, x0, y1, z0, x1, y0, z0, x1, y1, z0, x1, y0, z1, x1, y1, z1, x0, y0, z1, x0, y1, z1
            )
            for (v in edges) beacons.add(v)
        }
        addBox(0f, 0f, -1.8f, 0.25f)
        addBox(-1.6f, -0.4f, -1.6f, 0.14f)
        addBox(1.6f, -0.4f, -1.6f, 0.14f)
        addBox(-1.6f, -0.4f, 1.6f, 0.14f)
        addBox(1.6f, -0.4f, 1.6f, 0.14f)
        // Vertical room pillars
        for ((px, pz) in listOf(-1.6f to -1.6f, 1.6f to -1.6f, -1.6f to 1.6f, 1.6f to 1.6f)) {
            beacons.addAll(listOf(px, floorY, pz, px, 0.6f, pz))
        }
        beaconVertexCount = beacons.size / 3
        beaconBuffer = toFloatBuffer(beacons.toFloatArray())

        // 3. Floor Origin Marker & Forward Indicator
        val axes = floatArrayOf(
            -0.35f, floorY + 0.01f, 0f, 0.35f, floorY + 0.01f, 0f,
            0f, floorY + 0.01f, -0.55f, 0f, floorY + 0.01f, 0.25f,
            0f, floorY, 0f, 0f, -0.8f, 0f
        )
        axesVertexCount = axes.size / 3
        axesBuffer = toFloatBuffer(axes)

        // Fullscreen quad (x, y, u, v)
        quadBuffer = toFloatBuffer(
            floatArrayOf(
                -1f, -1f, 0f, 0f,
                1f, -1f, 1f, 0f,
                -1f, 1f, 0f, 1f,
                1f, 1f, 1f, 1f
            )
        )

        leftEyeDistortQuad = toFloatBuffer(
            floatArrayOf(
                -1f, -1f, 0f, 0f,
                0f, -1f, 0.5f, 0f,
                -1f, 1f, 0f, 1f,
                0f, 1f, 0.5f, 1f
            )
        )

        rightEyeDistortQuad = toFloatBuffer(
            floatArrayOf(
                0f, -1f, 0.5f, 0f,
                1f, -1f, 1f, 0f,
                0f, 1f, 0.5f, 1f,
                1f, 1f, 1f, 1f
            )
        )
    }

    private fun buildShaders() {
        val lineVs = """
            uniform mat4 uMvp;
            attribute vec4 aPos;
            void main() {
                gl_Position = uMvp * aPos;
            }
        """.trimIndent()
        val lineFs = """
            precision mediump float;
            uniform vec4 uColor;
            void main() {
                gl_FragColor = uColor;
            }
        """.trimIndent()
        lineProgram = linkProgram(lineVs, lineFs)
        linePosLoc = GLES20.glGetAttribLocation(lineProgram, "aPos")
        lineColorLoc = GLES20.glGetUniformLocation(lineProgram, "uColor")
        lineMvpLoc = GLES20.glGetUniformLocation(lineProgram, "uMvp")

        val distortVs = """
            attribute vec2 aPos;
            attribute vec2 aTex;
            varying vec2 vTex;
            void main() {
                vTex = aTex;
                gl_Position = vec4(aPos, 0.0, 1.0);
            }
        """.trimIndent()
        val distortFs = """
            precision mediump float;
            varying vec2 vTex;
            uniform sampler2D uSampler;
            uniform float uK1;
            uniform float uK2;
            uniform vec2 uEyeCenter;
            void main() {
                vec2 rel = (vTex - uEyeCenter) * vec2(4.0, 2.0);
                float r2 = dot(rel, rel);
                float scale = 1.0 + uK1 * r2 + uK2 * r2 * r2;
                vec2 warped = uEyeCenter + (rel * scale) / vec2(4.0, 2.0);

                float minU = uEyeCenter.x - 0.25;
                float maxU = uEyeCenter.x + 0.25;
                if (warped.x < minU || warped.x > maxU || warped.y < 0.0 || warped.y > 1.0) {
                    gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0);
                } else {
                    float vig = smoothstep(1.38, 1.15, sqrt(r2));
                    vec4 col = texture2D(uSampler, warped);
                    gl_FragColor = vec4(col.rgb * vig, 1.0);
                }
            }
        """.trimIndent()
        distortProgram = linkProgram(distortVs, distortFs)
        distortPosLoc = GLES20.glGetAttribLocation(distortProgram, "aPos")
        distortTexLoc = GLES20.glGetAttribLocation(distortProgram, "aTex")
        distortSamplerLoc = GLES20.glGetUniformLocation(distortProgram, "uSampler")
        distortK1Loc = GLES20.glGetUniformLocation(distortProgram, "uK1")
        distortK2Loc = GLES20.glGetUniformLocation(distortProgram, "uK2")
        distortEyeCenterLoc = GLES20.glGetUniformLocation(distortProgram, "uEyeCenter")

        val oesVs = """
            attribute vec2 aPos;
            attribute vec2 aTex;
            varying vec2 vTex;
            void main() {
                vTex = aTex;
                gl_Position = vec4(aPos, 0.0, 1.0);
            }
        """.trimIndent()
        val oesFs = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTex;
            uniform samplerExternalOES uOesSampler;
            void main() {
                gl_FragColor = texture2D(uOesSampler, vTex);
            }
        """.trimIndent()
        oesProgram = linkProgram(oesVs, oesFs)
        oesPosLoc = GLES20.glGetAttribLocation(oesProgram, "aPos")
        oesTexLoc = GLES20.glGetAttribLocation(oesProgram, "aTex")
        oesSamplerLoc = GLES20.glGetUniformLocation(oesProgram, "uOesSampler")
    }

    private fun linkProgram(vsSrc: String, fsSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vsSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fsSrc)
        return GLES20.glCreateProgram().also { prog ->
            GLES20.glAttachShader(prog, vs)
            GLES20.glAttachShader(prog, fs)
            GLES20.glLinkProgram(prog)
        }
    }

    private fun compileShader(type: Int, src: String): Int {
        return GLES20.glCreateShader(type).also { shader ->
            GLES20.glShaderSource(shader, src)
            GLES20.glCompileShader(shader)
        }
    }

    private fun toFloatBuffer(arr: FloatArray): FloatBuffer {
        return ByteBuffer.allocateDirect(arr.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(arr)
                position(0)
            }
    }
}
