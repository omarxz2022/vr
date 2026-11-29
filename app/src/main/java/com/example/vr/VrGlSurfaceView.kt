package com.example.vr

import android.opengl.GLSurfaceView
import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.example.model.HeadPose
import com.example.model.TrackerSettings
import java.util.concurrent.atomic.AtomicReference

@Composable
fun VrGlSurfaceView(
    latestPoseRef: AtomicReference<HeadPose>,
    settings: TrackerSettings,
    isVideoStreamActive: () -> Boolean,
    onVideoSurfaceReady: (Surface?) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val renderer = remember {
        VrStereoRenderer(
            latestPoseRef = latestPoseRef,
            onVideoSurfaceReady = onVideoSurfaceReady,
            isVideoStreamActive = isVideoStreamActive
        )
    }

    renderer.updateSettings(settings)

    val glView = remember {
        GLSurfaceView(context).apply {
            setEGLContextClientVersion(2)
            preserveEGLContextOnPause = true
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
    }

    DisposableEffect(glView) {
        onDispose {
            glView.onPause()
            renderer.release()
        }
    }

    AndroidView(
        factory = { glView },
        modifier = modifier
    )
}
