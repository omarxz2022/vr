package com.example.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.model.UsbInterfaceInfo
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

class WiredUsbInspector(private val context: Context) {

    data class DiagnosticsResult(
        val interfaces: List<UsbInterfaceInfo>,
        val hasWiredUsbInterface: Boolean,
        val hasWifiOrCellularOnly: Boolean,
        val suggestedUsbPcIp: String?
    )

    fun inspectInterfaces(): DiagnosticsResult {
        val list = mutableListOf<UsbInterfaceInfo>()
        var hasWired = false
        var suggestedPcIp: String? = null

        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces != null && ifaces.hasMoreElements()) {
                val nif = ifaces.nextElement()
                if (!nif.isUp) continue
                val name = nif.name.lowercase()
                val isWired = isWiredInterfaceName(name)
                val isLoopback = nif.isLoopback || name == "lo"

                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address) {
                        val ip = addr.hostAddress ?: continue
                        list.add(
                            UsbInterfaceInfo(
                                name = nif.name,
                                ipAddress = ip,
                                isWiredUsb = isWired,
                                isLoopback = isLoopback
                            )
                        )
                        if (isWired) {
                            hasWired = true
                            if (suggestedPcIp == null) {
                                suggestedPcIp = guessUsbGatewayIp(ip)
                            }
                        }
                    }
                }
            }
        }

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeNetwork = cm.activeNetwork
        val caps = activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val hasWifiOrCell = caps != null && (
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
            )
        val hasEthernetOrUsb = caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true

        val finalHasWired = hasWired || hasEthernetOrUsb
        return DiagnosticsResult(
            interfaces = list.sortedWith(
                compareByDescending<UsbInterfaceInfo> { it.isWiredUsb }
                    .thenByDescending { it.isLoopback }
                    .thenBy { it.name }
            ),
            hasWiredUsbInterface = finalHasWired,
            hasWifiOrCellularOnly = hasWifiOrCell && !finalHasWired,
            suggestedUsbPcIp = suggestedPcIp
        )
    }

    /**
     * Checks whether sending packets to [targetIp] obeys Wired-Only Mode.
     * Returns the local InetAddress to bind to (if RNDIS/USB), or null for loopback/any.
     */
    fun validateWiredRoute(
        targetIp: String,
        wiredOnlyMode: Boolean,
        diagnostics: DiagnosticsResult
    ): RouteValidation {
        val trimmed = targetIp.trim()
        if (trimmed == "127.0.0.1" || trimmed.equals("localhost", ignoreCase = true)) {
            return RouteValidation(
                allowed = true,
                bindLocalAddress = InetAddress.getByName("127.0.0.1"),
                routeLabel = "USB ADB Tunnel (127.0.0.1)",
                errorReason = null
            )
        }

        val matchingUsbIface = diagnostics.interfaces.firstOrNull { info ->
            info.isWiredUsb && sameSubnet24(info.ipAddress, trimmed)
        } ?: diagnostics.interfaces.firstOrNull { it.isWiredUsb }

        if (wiredOnlyMode) {
            if (matchingUsbIface != null && sameSubnet24(matchingUsbIface.ipAddress, trimmed)) {
                return RouteValidation(
                    allowed = true,
                    bindLocalAddress = InetAddress.getByName(matchingUsbIface.ipAddress),
                    routeLabel = "USB Tether (${matchingUsbIface.name} -> $trimmed)",
                    errorReason = null
                )
            }
            return RouteValidation(
                allowed = false,
                bindLocalAddress = null,
                routeLabel = "Blocked (Wired-Only Lock Active)",
                errorReason = if (diagnostics.hasWiredUsbInterface) {
                    "Target IP $trimmed is not on your USB interface subnet. Use 127.0.0.1 (ADB USB) or your USB tether IP."
                } else {
                    "No USB RNDIS interface detected. Use 127.0.0.1 with ADB USB cable or enable USB Tethering."
                }
            )
        }

        return RouteValidation(
            allowed = true,
            bindLocalAddress = null,
            routeLabel = "Direct Socket ($trimmed)",
            errorReason = null
        )
    }

    private fun isWiredInterfaceName(name: String): Boolean {
        return name.startsWith("usb") ||
            name.startsWith("rndis") ||
            name.startsWith("ncm") ||
            name.startsWith("eth")
    }

    private fun sameSubnet24(ipA: String, ipB: String): Boolean {
        val partsA = ipA.split('.')
        val partsB = ipB.split('.')
        return partsA.size == 4 && partsB.size == 4 &&
            partsA[0] == partsB[0] &&
            partsA[1] == partsB[1] &&
            partsA[2] == partsB[2]
    }

    private fun guessUsbGatewayIp(phoneIp: String): String? {
        val parts = phoneIp.split('.')
        if (parts.size != 4) return null
        // Standard Android USB RNDIS host gateway is usually .129 or .1
        return "${parts[0]}.${parts[1]}.${parts[2]}.1"
    }

    data class RouteValidation(
        val allowed: Boolean,
        val bindLocalAddress: InetAddress?,
        val routeLabel: String,
        val errorReason: String?
    )
}
