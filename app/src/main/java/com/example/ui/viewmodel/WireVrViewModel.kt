package com.example.ui.viewmodel

import android.app.Application
import android.view.Surface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import com.example.data.SettingsRepository
import com.example.model.CalibrationState
import com.example.model.ConnectionStatus
import com.example.model.HeadPose
import com.example.model.LinkState
import com.example.model.MountOrientation
import com.example.model.TelemetryProtocol
import com.example.model.TrackerSettings
import com.example.model.Vec3
import com.example.network.LowLatencyVideoReceiver
import com.example.network.PcBridgeScriptGenerator
import com.example.network.SteamVrTelemetryStreamer
import com.example.network.WiredUsbInspector
import com.example.tracking.HeadTrackingEngine
import com.example.tracking.OpticalFlowEstimator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicReference

class WireVrViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepository = SettingsRepository(application)
    val trackingEngine = HeadTrackingEngine(application)
    private val opticalFlowEstimator = OpticalFlowEstimator(application, trackingEngine)
    private val wiredUsbInspector = WiredUsbInspector(application)
    private val telemetryStreamer = SteamVrTelemetryStreamer(trackingEngine.latestPoseAtomic)
    private val videoReceiver = LowLatencyVideoReceiver()

    val settings: StateFlow<TrackerSettings> = settingsRepository.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = TrackerSettings()
    )

    val headPose: StateFlow<HeadPose> = trackingEngine.poseFlow
    val trailPoints: StateFlow<List<Vec3>> = trackingEngine.trailFlow
    val calibrationState: StateFlow<CalibrationState> = trackingEngine.calibrationFlow
    val latestPoseRef: AtomicReference<HeadPose> get() = trackingEngine.latestPoseAtomic

    private val _connectionStatus = MutableStateFlow(ConnectionStatus())
    val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()

    private var linkRequested = false

    init {
        trackingEngine.start()

        viewModelScope.launch {
            settings.collect { current ->
                trackingEngine.updateSettings(current)
                if (linkRequested) {
                    withContext(Dispatchers.IO) {
                        applyLinkState(current)
                    }
                }
            }
        }

        // Periodic USB interface diagnostics + streaming throughput poll (every 500ms) on IO dispatcher
        viewModelScope.launch {
            while (isActive) {
                withContext(Dispatchers.IO) {
                    refreshDiagnosticsAndMetrics()
                }
                delay(500L)
            }
        }
    }

    fun recenterHead() {
        trackingEngine.recenter()
    }

    fun startBiasCalibration() {
        trackingEngine.startBiasCalibration()
    }

    fun setOpticalFlowEnabled(enabled: Boolean, lifecycleOwner: LifecycleOwner) {
        updateSettings { it.copy(useOpticalFlowBoost = enabled) }
        if (enabled) {
            opticalFlowEstimator.start(lifecycleOwner)
        } else {
            opticalFlowEstimator.stop()
        }
    }

    fun ensureOpticalFlowState(lifecycleOwner: LifecycleOwner, hasCameraPermission: Boolean) {
        if (settings.value.useOpticalFlowBoost && hasCameraPermission) {
            opticalFlowEstimator.start(lifecycleOwner)
        } else {
            opticalFlowEstimator.stop()
        }
    }

    fun toggleUsbLink() {
        if (linkRequested) {
            stopUsbLink()
        } else {
            startUsbLink()
        }
    }

    fun startUsbLink() {
        linkRequested = true
        viewModelScope.launch(Dispatchers.IO) {
            applyLinkState(settings.value)
        }
    }

    fun stopUsbLink() {
        linkRequested = false
        telemetryStreamer.stop()
        videoReceiver.stop()
        viewModelScope.launch(Dispatchers.IO) {
            refreshDiagnosticsAndMetrics()
        }
    }

    fun attachVideoSurface(surface: Surface?) {
        videoReceiver.attachSurface(surface)
    }

    fun isVideoStreamActive(): Boolean = videoReceiver.getMetrics().isStreamConnected

    fun applySuggestedUsbHostIp() {
        viewModelScope.launch(Dispatchers.IO) {
            val diag = wiredUsbInspector.inspectInterfaces()
            val ip = diag.suggestedUsbPcIp ?: "127.0.0.1"
            settingsRepository.updateSettings { it.copy(targetHostIp = ip) }
        }
    }

    fun resetTrackingSettingsToDefaults() {
        updateSettings { current ->
            current.copy(
                translationScale = 1.0f,
                zuptAccelThreshold = 0.14f,
                zuptGyroThreshold = 0.045f,
                velocityDamping = 0.965f,
                playAreaRadiusMeters = 2.5f
            )
        }
    }

    fun resetOpticsToDefaults() {
        updateSettings { current ->
            current.copy(
                ipdMm = 63.5f,
                fovDeg = 95f,
                distortionK1 = 0.22f,
                distortionK2 = 0.08f
            )
        }
    }

    fun updateSettings(transform: (TrackerSettings) -> TrackerSettings) {
        viewModelScope.launch {
            settingsRepository.updateSettings(transform)
        }
    }

    fun setWiredOnlyMode(enabled: Boolean) {
        updateSettings { it.copy(wiredOnlyMode = enabled) }
    }

    fun setProtocol(protocol: TelemetryProtocol) {
        updateSettings { it.copy(protocol = protocol) }
    }

    fun setMountOrientation(orientation: MountOrientation) {
        updateSettings { it.copy(mountOrientation = orientation) }
    }

    fun getAdbCommand(): String = PcBridgeScriptGenerator.buildAdbCommand(settings.value)

    fun generateBridgeScript(): String = PcBridgeScriptGenerator.generatePythonBridgeScript(settings.value)

    private fun applyLinkState(currentSettings: TrackerSettings) {
        val diag = wiredUsbInspector.inspectInterfaces()
        val validation = wiredUsbInspector.validateWiredRoute(
            targetIp = currentSettings.targetHostIp,
            wiredOnlyMode = currentSettings.wiredOnlyMode,
            diagnostics = diag
        )

        if (!validation.allowed) {
            telemetryStreamer.stop()
            videoReceiver.stop()
            _connectionStatus.value = _connectionStatus.value.copy(
                linkState = LinkState.BLOCKED_NO_WIRED_LINK,
                isLinkRunning = false,
                activeRouteDescription = validation.routeLabel,
                detectedInterfaces = diag.interfaces,
                hasWiredInterface = diag.hasWiredUsbInterface,
                hasWifiOrCellularOnly = diag.hasWifiOrCellularOnly,
                lastError = validation.errorReason
            )
            return
        }

        val allowUdpPush = !currentSettings.wiredOnlyMode ||
            currentSettings.targetHostIp.trim() != "127.0.0.1"
        telemetryStreamer.start(
            settings = currentSettings,
            bindAddress = validation.bindLocalAddress,
            allowUdpPush = allowUdpPush
        )
        videoReceiver.start(
            port = currentSettings.videoPort,
            bindAddress = if (currentSettings.wiredOnlyMode) {
                validation.bindLocalAddress ?: InetAddress.getByName("127.0.0.1")
            } else {
                null
            }
        )

        _connectionStatus.value = _connectionStatus.value.copy(
            linkState = LinkState.STREAMING,
            isLinkRunning = true,
            activeRouteDescription = validation.routeLabel,
            detectedInterfaces = diag.interfaces,
            hasWiredInterface = diag.hasWiredUsbInterface,
            hasWifiOrCellularOnly = diag.hasWifiOrCellularOnly,
            lastError = null
        )
    }

    private fun refreshDiagnosticsAndMetrics() {
        val diag = wiredUsbInspector.inspectInterfaces()
        val currentSettings = settings.value
        val validation = wiredUsbInspector.validateWiredRoute(
            targetIp = currentSettings.targetHostIp,
            wiredOnlyMode = currentSettings.wiredOnlyMode,
            diagnostics = diag
        )
        val tMetrics = telemetryStreamer.getMetrics()
        val vMetrics = videoReceiver.getMetrics()

        val state = when {
            !linkRequested -> LinkState.IDLE
            !validation.allowed -> LinkState.BLOCKED_NO_WIRED_LINK
            tMetrics.lastError != null -> LinkState.ERROR
            else -> LinkState.STREAMING
        }

        _connectionStatus.value = ConnectionStatus(
            linkState = state,
            isLinkRunning = linkRequested && validation.allowed,
            packetsSent = tMetrics.packetsSent,
            actualSendHz = tMetrics.actualHz,
            rttMs = tMetrics.rttMs,
            activeRouteDescription = validation.routeLabel,
            detectedInterfaces = diag.interfaces,
            hasWiredInterface = diag.hasWiredUsbInterface,
            hasWifiOrCellularOnly = diag.hasWifiOrCellularOnly,
            videoStreamConnected = vMetrics.isStreamConnected,
            videoFps = vMetrics.fps,
            videoFramesDecoded = vMetrics.framesDecoded,
            lastError = validation.errorReason ?: tMetrics.lastError
        )
    }

    override fun onCleared() {
        super.onCleared()
        opticalFlowEstimator.stop()
        telemetryStreamer.stop()
        videoReceiver.stop()
        trackingEngine.stop()
    }
}
