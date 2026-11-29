package com.example.ui.screens

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.Surface
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.R
import com.example.model.ConnectionStatus
import com.example.model.HeadPose
import com.example.model.TrackerSettings
import com.example.ui.theme.AmberTelemetry
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldTelemetry
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SlateBorder
import com.example.vr.VrGlSurfaceView
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

@Composable
fun VrHeadsetScreen(
    latestPoseRef: AtomicReference<HeadPose>,
    poseForHud: HeadPose,
    settings: TrackerSettings,
    connectionStatus: ConnectionStatus,
    isVideoStreamActive: () -> Boolean,
    onVideoSurfaceReady: (Surface?) -> Unit,
    onRecenter: () -> Unit,
    onExitVr: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current

    BackHandler(onBack = onExitVr)

    // Force landscape immersive fullscreen & keep screen awake while inside VR headset
    DisposableEffect(Unit) {
        val activity = context as? Activity
        val window = activity?.window
        val prevOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val insetsController = window?.let { WindowCompat.getInsetsController(it, view) }
        insetsController?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insetsController?.hide(WindowInsetsCompat.Type.systemBars())

        onDispose {
            insetsController?.show(WindowInsetsCompat.Type.systemBars())
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity?.requestedOrientation = prevOrientation
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        VrGlSurfaceView(
            latestPoseRef = latestPoseRef,
            settings = settings,
            isVideoStreamActive = isVideoStreamActive,
            onVideoSurfaceReady = onVideoSurfaceReady,
            modifier = Modifier.fillMaxSize()
        )

        // Subtle center divider line aligning physical lens septum
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .width(1.dp)
                .fillMaxSize()
                .background(Color.White.copy(alpha = 0.14f))
        )

        // Floating VR HUD & Controls
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .safeDrawingPadding()
                .padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FilledTonalIconButton(
                onClick = onExitVr,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = ObsidianBg.copy(alpha = 0.78f),
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .size(48.dp)
                    .testTag("exit_vr_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.action_exit_vr)
                )
            }

            if (settings.showInVrHud) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = ObsidianBg.copy(alpha = 0.78f),
                    modifier = Modifier.border(1.dp, SlateBorder, RoundedCornerShape(50))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = String.format(
                                Locale.US,
                                "X:%+.2f  Y:%+.2f  Z:%+.2f m",
                                poseForHud.position.x,
                                poseForHud.position.y,
                                poseForHud.position.z
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = CyanPrimary
                        )
                        Text(
                            text = if (connectionStatus.videoStreamConnected) {
                                "STREAM ${connectionStatus.videoFps}FPS"
                            } else {
                                "3D CALIB ROOM"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (connectionStatus.videoStreamConnected) EmeraldTelemetry else AmberTelemetry
                        )
                    }
                }
            }

            FilledTonalIconButton(
                onClick = onRecenter,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = ObsidianBg.copy(alpha = 0.78f),
                    contentColor = CyanPrimary
                ),
                modifier = Modifier
                    .size(48.dp)
                    .testTag("vr_recenter_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.CenterFocusStrong,
                    contentDescription = stringResource(R.string.action_recenter)
                )
            }
        }
    }
}
