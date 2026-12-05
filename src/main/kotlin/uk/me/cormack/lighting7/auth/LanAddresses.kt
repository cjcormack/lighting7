package uk.me.cormack.lighting7.auth

import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * macOS exposes a fleet of pseudo-interfaces (Apple wireless link, IPv6 tunnels, Parallels /
 * VMware / Docker bridges, AP-mode shims). They look like normal UP+MULTICAST adapters to Java,
 * but an address on one is unreachable from a phone on the LAN.
 */
private val VIRTUAL_INTERFACE_PREFIXES = listOf(
    "awdl", "llw", "anpi", "gif", "stf", "ap",
    "bridge", "vmenet", "vmnet", "vboxnet", "utun",
)

/**
 * Every site-local IPv4 address on a real (non-virtual) NIC: the addresses a phone on one of the
 * desk's LANs can reach it at. Wired and Wi-Fi on different subnets give one each.
 */
internal fun lanAddresses(): List<InetAddress> =
    NetworkInterface.getNetworkInterfaces()
        .toList()
        .filter { iface ->
            runCatching {
                iface.isUp &&
                    !iface.isLoopback &&
                    !iface.isPointToPoint &&
                    iface.supportsMulticast() &&
                    VIRTUAL_INTERFACE_PREFIXES.none { iface.name.startsWith(it) }
            }.getOrDefault(false)
        }
        .flatMap { iface -> iface.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .filter {
            !it.isLoopbackAddress &&
                !it.isLinkLocalAddress &&
                !it.isAnyLocalAddress &&
                it.isSiteLocalAddress
        }
        .distinct()

/**
 * [lanAddresses] with the default route's address first, when it is one of them: on a desk with
 * a wired show LAN and Wi-Fi, the phone is most likely on the network that reaches the internet.
 */
internal fun lanAddressesByRoute(): List<InetAddress> = preferRouted(lanAddresses(), defaultRouteAddress())

/** [addresses] with [routed] moved to the front if it is among them, otherwise unchanged. */
internal fun preferRouted(addresses: List<InetAddress>, routed: InetAddress?): List<InetAddress> =
    if (routed == null || routed !in addresses) addresses else listOf(routed) + (addresses - routed)

/**
 * The local address of the interface holding the default route, or null with no route (an offline
 * show LAN). Connecting a UDP socket only looks the route up; nothing is sent.
 */
private fun defaultRouteAddress(): InetAddress? = runCatching {
    DatagramSocket().use { socket ->
        socket.connect(InetAddress.getByAddress(byteArrayOf(1, 1, 1, 1)), 53)
        socket.localAddress?.takeUnless { it.isAnyLocalAddress }
    }
}.getOrNull()
