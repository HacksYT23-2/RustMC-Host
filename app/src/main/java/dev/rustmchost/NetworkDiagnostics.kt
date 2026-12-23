package dev.rustmchost

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.URL
import java.util.Collections

data class NetworkDiagnosticReport(
    val transport: String,
    val localAddresses: List<String>,
    val publicAddress: String?,
    val natSummary: String,
    val portSummary: String,
    val limitations: String
) {
    fun asText(): String = buildString {
        append("NETWORK CONNECTION\n")
        append("Connection: ").append(transport).append("\n")
        append("Local addresses: ").append(
            if (localAddresses.isEmpty()) "No usable address found" else localAddresses.joinToString()
        ).append("\n")
        append("Outbound public IP: ").append(publicAddress ?: "Could not determine").append("\n\n")
        append("NAT / INTERNET ANALYSIS\n").append(natSummary).append("\n\n")
        append("Minecraft port: ").append(portSummary).append("\n\n")
        append(limitations)
    }
}

object NetworkDiagnostics {
    fun collect(context: Context, port: Int, serverRunning: Boolean): NetworkDiagnosticReport {
        val transport = activeTransport(context)
        val local = localAddresses()
        val publicIp = fetchPublicIp()
        val hasSharedAddress = local.any { isCarrierGradeNat(it) }
        val hasPrivateAddress = local.any { isPrivateAddress(it) }
        val hasPublicAddress = local.any { isPublicIpv4(it) || isPublicIpv6(it) }

        val nat = when {
            hasSharedAddress ->
                "A local address in 100.64.0.0/10 was detected. This is commonly used for carrier-grade NAT, which can prevent direct inbound hosting."
            hasPublicAddress ->
                "A globally routable address appears on a local interface. Direct inbound access may be possible, subject to firewall rules."
            hasPrivateAddress && publicIp != null ->
                "The device has a private LAN address and a separate public outbound IP. A router or upstream NAT is in the path. This alone cannot distinguish ordinary home-router NAT from carrier-grade NAT."
            hasPrivateAddress ->
                "A private LAN address was detected. The device is likely behind a router or upstream NAT."
            else ->
                "The address topology could not be classified. Check the network details with your router or mobile carrier."
        }

        val portSummary = if (serverRunning) {
            "Profile process marker is active on configured port $port. The app skipped a bind test because the server itself may already own the port."
        } else {
            try {
                ServerSocket().use { socket ->
                    socket.reuseAddress = true
                    socket.bind(java.net.InetSocketAddress(port))
                }
                "Port $port can be bound locally. This does not prove the router forwards it."
            } catch (_: Exception) {
                "Port $port could not be bound locally. Another process may be using it, or Android may restrict the operation."
            }
        }

        return NetworkDiagnosticReport(
            transport = transport,
            localAddresses = local.mapNotNull { address -> address.hostAddress },
            publicAddress = publicIp,
            natSummary = nat,
            portSummary = portSummary,
            limitations = "IMPORTANT\nThis is an outbound network and local port diagnostic, not an external Minecraft connectivity test. A separate device on another network must attempt to join before you can confirm inbound reachability. UPnP mapping is not configured automatically. VPNs, firewalls, mobile carrier policies and router settings can change the result."
        )
    }

    private fun activeTransport(context: Context): String {
        return try {
            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = manager.activeNetwork ?: return "Disconnected / unavailable"
            val capabilities = manager.getNetworkCapabilities(network) ?: return "Unknown"
            when {
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "Bluetooth"
                else -> "Other / unknown"
            }
        } catch (_: SecurityException) {
            "Unavailable (network-state permission missing)"
        } catch (_: Exception) {
            "Unavailable"
        }
    }

    private fun localAddresses(): List<InetAddress> {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
            Collections.list(interfaces)
                .filter { it.isUp && !it.isLoopback }
                .flatMap { Collections.list(it.inetAddresses) }
                .filterNot { it.isLoopbackAddress || it.isLinkLocalAddress || it.isMulticastAddress }
                .distinctBy { it.hostAddress }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun fetchPublicIp(): String? {
        var connection: HttpURLConnection? = null
        return try {
            connection = URL("https://api.ipify.org").openConnection() as HttpURLConnection
            connection.connectTimeout = 8000
            connection.readTimeout = 8000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", "RustMC-Host-Network-Diagnostics")
            if (connection.responseCode !in 200..299) throw IOException("Public IP lookup failed")
            connection.inputStream.bufferedReader().use { it.readText().trim().take(64) }
                .takeIf { it.matches(Regex("[0-9a-fA-F:.]{2,64}")) }
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun isCarrierGradeNat(address: InetAddress): Boolean {
        val bytes = (address as? Inet4Address)?.address ?: return false
        val first = bytes[0].toInt() and 0xff
        val second = bytes[1].toInt() and 0xff
        return first == 100 && second in 64..127
    }

    private fun isPrivateAddress(address: InetAddress): Boolean {
        if (address.isSiteLocalAddress) return true
        val bytes = (address as? Inet6Address)?.address ?: return false
        return (bytes[0].toInt() and 0xfe) == 0xfc
    }

    private fun isPublicIpv4(address: InetAddress): Boolean =
        address is Inet4Address && !address.isSiteLocalAddress &&
            !address.isLoopbackAddress && !address.isLinkLocalAddress

    private fun isPublicIpv6(address: InetAddress): Boolean {
        if (address !is Inet6Address) return false
        val first = address.address[0].toInt() and 0xff
        val isUniqueLocal = (first and 0xfe) == 0xfc
        return !isUniqueLocal && !address.isSiteLocalAddress &&
            !address.isLoopbackAddress && !address.isLinkLocalAddress
    }
}

internal fun MainActivity.showNetworkDiagnostics() {
    val progress = android.app.AlertDialog.Builder(this)
        .setTitle("Network diagnostics")
        .setMessage("Checking local addresses and outbound public IP…")
        .setNegativeButton("Cancel", null)
        .create()
    progress.show()
    Thread {
        val report = try {
            NetworkDiagnostics.collect(
                this,
                port.toIntOrNull() ?: 25565,
                profileRuntimeState(this, activeProfileId) in listOf("RUNNING", "RESTARTING")
            ).asText()
        } catch (e: Exception) {
            "Network diagnostic failed: ${e.message}"
        }
        runOnUiThread {
            if (!isFinishing) {
                progress.dismiss()
                android.app.AlertDialog.Builder(this)
                    .setTitle("Network & NAT diagnostics")
                    .setMessage(report)
                    .setPositiveButton("Done", null)
                    .show()
            }
        }
    }.start()
}
