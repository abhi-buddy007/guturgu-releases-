package com.homehub.app

import android.content.Context
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import kotlin.concurrent.thread

/**
 * DiscoveryHost — UDP broadcast responder on port 8888 + periodic SERVER_ONLINE announcer on port 8889.
 * Works reliably inside Android Wi-Fi Hotspot (ap0 / swlan0 / wlan1) AND router Wi-Fi,
 * without relying on NsdManager/mDNS which fails on hotspot interfaces.
 */
class DiscoveryHost(
    private val httpPort: Int,
    private val context: Context? = null
) {
    private var socket: DatagramSocket? = null
    @Volatile private var running = false
    private var workerThread: Thread? = null
    private var announceThread: Thread? = null

    fun start() {
        if (running) return
        running = true
        workerThread = thread(name = "DiscoveryHost", isDaemon = true) {
            try {
                socket = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    bind(java.net.InetSocketAddress(8888))
                }
                val buf = ByteArray(1024)
                while (running) {
                    try {
                        val packet = DatagramPacket(buf, buf.size)
                        socket?.receive(packet)
                        val msg = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                        if (msg == "GUTURGU_DISCOVER") {
                            val hostIp = getHostIpForPeer(packet.address?.hostAddress) ?: continue
                            val response = "GUTURGU_HERE:$hostIp:$httpPort"
                            val respBytes = response.toByteArray(Charsets.UTF_8)
                            socket?.send(
                                DatagramPacket(respBytes, respBytes.size, packet.address, packet.port)
                            )
                        }
                    } catch (_: Exception) {
                        if (!running) break
                    }
                }
            } catch (_: Exception) {
                // Socket closed or network unavailable
            }
        }
        announceThread = thread(name = "DiscoveryAnnounce", isDaemon = true) {
            var announceSocket: DatagramSocket? = null
            try {
                announceSocket = DatagramSocket().apply { broadcast = true }
                while (running) {
                    try {
                        val hostIp = getHostIp()
                        if (!hostIp.isNullOrBlank()) {
                            val profileName = context?.let { ProfileSetupActivity.getUserName(it) }
                                ?.replace("|", " ")?.replace("\n", " ")?.replace("\r", " ")
                                ?.trim()?.take(30).orEmpty()
                            val avatarId = if (context != null && profileName.isNotBlank()) {
                                ProfileSetupActivity.getAvatarIndex(context)
                            } else -1
                            val rawFallback = android.os.Build.MODEL?.replace("|", " ")?.trim().orEmpty()
                            val hostName = when {
                                profileName.isNotBlank() -> profileName
                                rawFallback.isNotBlank() -> rawFallback
                                else -> "Gutur Gu Host"
                            }
                            val payload = "GUTURGU_ONLINE|$hostName|$hostIp|$httpPort|$avatarId"
                            val bytes = payload.toByteArray(Charsets.UTF_8)
                            val targets = linkedSetOf<InetAddress>()
                            runCatching { targets.add(InetAddress.getByName("255.255.255.255")) }
                            runCatching {
                                for (ni in NetworkInterface.getNetworkInterfaces()) {
                                    if (!ni.isUp || ni.isLoopback) continue
                                    val name = ni.name.lowercase()
                                    if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("dummy")) continue
                                    for (ia in ni.interfaceAddresses) {
                                        ia.broadcast?.let { targets.add(it) }
                                    }
                                }
                            }
                            targets.forEach { target ->
                                runCatching {
                                    announceSocket.send(DatagramPacket(bytes, bytes.size, target, ANNOUNCE_PORT))
                                }
                            }
                        }
                    } catch (_: Exception) { }
                    try {
                        Thread.sleep(5000L)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            } catch (_: Exception) {
            } finally {
                runCatching { announceSocket?.close() }
            }
        }
    }

    fun stop() {
        running = false
        try { socket?.close() } catch (_: Exception) { }
        socket = null
        workerThread?.interrupt()
        workerThread = null
        announceThread?.interrupt()
        announceThread = null
    }

    companion object {
        const val ANNOUNCE_PORT = 8889
        fun getHostIpForPeer(peerIp: String?): String? {
            val candidates = getAllCandidateIps()
            if (!peerIp.isNullOrBlank()) {
                val prefix = peerIp.substringBeforeLast('.', "")
                if (prefix.isNotBlank()) {
                    candidates.firstOrNull { it.startsWith("$prefix.") }?.let { return it }
                }
            }
            return candidates.firstOrNull { it.endsWith(".1") }
                ?: candidates.firstOrNull { it.startsWith("192.168.") || it.startsWith("10.") }
                ?: candidates.firstOrNull()
        }

        private fun getAllCandidateIps(): List<String> {
            val candidates = mutableListOf<String>()
            try {
                for (ni in NetworkInterface.getNetworkInterfaces()) {
                    if (!ni.isUp || ni.isLoopback) continue
                    val name = ni.name.lowercase()
                    if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("dummy")) continue
                    for (addr in ni.inetAddresses) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            addr.hostAddress?.let { candidates.add(it) }
                        }
                    }
                }
            } catch (_: Exception) { }
            return candidates
        }

        fun getHostIp(): String? {
            val candidates = getAllCandidateIps()
            // Hotspot gateways typically end in .1 (e.g. 192.168.43.1, 192.168.232.1, 10.x.x.1)
            return candidates.firstOrNull { it.endsWith(".1") }
                ?: candidates.firstOrNull { it.startsWith("192.168.") || it.startsWith("10.") }
                ?: candidates.firstOrNull()
        }
    }
}
