package com.example.network

import com.example.model.TelemetryProtocol
import com.example.model.TrackerSettings

object PcBridgeScriptGenerator {

    fun buildAdbCommand(settings: TrackerSettings): String {
        return "adb forward tcp:${settings.telemetryPort} tcp:${settings.telemetryPort} && adb reverse tcp:${settings.videoPort} tcp:${settings.videoPort}"
    }

    fun generatePythonBridgeScript(settings: TrackerSettings): String {
        val protocolLabel = when (settings.protocol) {
            TelemetryProtocol.SVR1_BINARY -> "SVR1 (68-byte binary)"
            TelemetryProtocol.OPENTRACK_UDP -> "OpenTrack (48-byte float64)"
        }
        return """
#!/usr/bin/env python3
\"\"\"
WireVR PC Companion Bridge (USB Wired Mode)
==========================================
Protocol: $protocolLabel
Telemetry Port (Phone -> PC): ${settings.telemetryPort}
Video Stream Port (PC -> Phone): ${settings.videoPort}

Quick Start (Windows / Linux / macOS):
1. Connect Android phone via USB-C cable with USB Debugging enabled.
2. Run: ${buildAdbCommand(settings)}
3. Run: python wirevr_pc_bridge.py
4. Optional SteamVR integration: install 'openvr' (pip install openvr) or route
   poses into OpenTrack / FreePIE / your OpenVR virtual HMD driver.
\"\"\"

import socket
import struct
import subprocess
import sys
import time

TELEMETRY_PORT = ${settings.telemetryPort}
VIDEO_PORT = ${settings.videoPort}
SVR1_MAGIC = 0x31525653

def setup_adb_tunnel():
    print("[WireVR] Setting up USB ADB low-latency tunnels...")
    subprocess.run(["adb", "forward", f"tcp:{TELEMETRY_PORT}", f"tcp:{TELEMETRY_PORT}"], check=False)
    subprocess.run(["adb", "reverse", f"tcp:{VIDEO_PORT}", f"tcp:{VIDEO_PORT}"], check=False)

def read_exact(sock, n):
    buf = bytearray()
    while len(buf) < n:
        chunk = sock.recv(n - len(buf))
        if not chunk:
            raise ConnectionError("USB socket closed")
        buf.extend(chunk)
    return bytes(buf)

def stream_6dof_telemetry():
    setup_adb_tunnel()
    print(f"[WireVR] Connecting to phone 6DoF sensor stream on 127.0.0.1:{TELEMETRY_PORT}...")
    sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
    sock.connect(("127.0.0.1", TELEMETRY_PORT))
    print("[WireVR] Connected! Receiving real-time 6DoF head pose (XYZ + Quaternion)...")

    last_print = 0.0
    try:
        while True:
            raw = read_exact(sock, 68)
            magic, seq, ts_ns, qw, qx, qy, qz, px, py, pz, vx, vy, vz, gx, gy, gz = struct.unpack(
                "<IIQ13f", raw
            )
            if magic != SVR1_MAGIC:
                continue

            now = time.monotonic()
            if now - last_print >= 0.05:
                last_print = now
                sys.stdout.write(
                    f"\rSeq={seq:7d} | Pos(m): X={px:+.3f} Y={py:+.3f} Z={pz:+.3f} | "
                    f"Quat: ({qw:+.3f}, {qx:+.3f}, {qy:+.3f}, {qz:+.3f})   "
                )
                sys.stdout.flush()
    except KeyboardInterrupt:
        print("\n[WireVR] Stopped by user.")
    finally:
        sock.close()

if __name__ == "__main__":
    stream_6dof_telemetry()
""".trimIndent()
    }
}
