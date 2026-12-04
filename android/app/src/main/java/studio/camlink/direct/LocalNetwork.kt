package studio.camlink.direct

import java.net.Inet4Address
import java.net.NetworkInterface

/** Finds the usable LAN IPv4 address for links entered into OBS on another device. */
object LocalNetwork {
    fun ipv4Address(): String? {
        return runCatching {
            NetworkInterface.getNetworkInterfaces()
                .toList()
                .asSequence()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList().asSequence() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()
    }
}
