package com.homehub.app

import android.os.Handler
import android.os.Looper
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.Executors

/**
 * DiscoveryClient — sends a UDP broadcast "GUTURGU_DISCOVER" on port 8888
 * and waits for "GUTURGU_HERE:<ip>:<port>" from the host.
 */
object DiscoveryClient {
    data class Host(val ip: String, val port: Int)

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun discoverHost(timeoutMs: Long = 3000L, onResult: (Host?) -> Unit) {
        executor.execute {
            val host = discoverHostSync(timeoutMs)
            mainHandler.post { onResult(host) }
        }
    }

    fun discoverHostSync(timeoutMs: Long = 3000L): Host? {
        var socket: DatagramSocket? = null
        return try {
            socket = DatagramSocket().apply {
                broadcast = true
                soTimeout = timeoutMs.coerceAtMost(1200L).toInt()
            }
            val msg = "GUTURGU_DISCOVER".toByteArray(Charsets.UTF_8)
            // Send to global broadcast AND all interface subnet broadcasts (essential for Android Hotspot)
            val targets = linkedSetOf<InetAddress>()
            try {
                targets.add(InetAddress.getByName("255.255.255.255"))
            } catch (_: Exception) { }
            try {
                for (ni in java.net.NetworkInterface.getNetworkInterfaces()) {
                    if (!ni.isUp || ni.isLoopback) continue
                    for (ia in ni.interfaceAddresses) {
                        ia.broadcast?.let { targets.add(it) }
                    }
                }
            } catch (_: Exception) { }
            targets.forEach { target ->
                try {
                    socket.send(DatagramPacket(msg, msg.size, target, 8888))
                } catch (_: Exception) { }
            }

            val buf = ByteArray(1024)
            val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(1200L)
            while (System.currentTimeMillis() < deadline) {
                val packet = DatagramPacket(buf, buf.size)
                socket.receive(packet)
                val response = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                if (response.startsWith("GUTURGU_HERE:")) {
                    val parts = response.split(":")
                    if (parts.size >= 3) {
                        return Host(parts[1], parts[2].toIntOrNull() ?: 8080)
                    }
                }
            }
            probeHotspotGatewayHttp()
        } catch (_: Exception) {
            probeHotspotGatewayHttp()
        } finally {
            try { socket?.close() } catch (_: Exception) { }
        }
    }

    /** Fallback when UDP broadcast is filtered on a mobile hotspot or router: probe .1 first, then parallel /24 HTTP sweep on port 8080. */
    private fun probeHotspotGatewayHttp(): Host? {
        try {
            val localIps = hashSetOf<String>()
            val prefixes = linkedSetOf<String>()
            for (ni in java.net.NetworkInterface.getNetworkInterfaces()) {
                if (!ni.isUp || ni.isLoopback) continue
                val niName = ni.name.lowercase()
                if (niName.startsWith("rmnet") || niName.startsWith("ccmni") || niName.startsWith("dummy")) continue
                for (addr in ni.inetAddresses) {
                    if (addr is java.net.Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        localIps.add(ip)
                        val prefix = ip.substringBeforeLast('.', "")
                        if (prefix.isNotBlank() && (prefix.startsWith("192.168.") || prefix.startsWith("10.") || prefix.startsWith("172."))) {
                            prefixes.add(prefix)
                        }
                    }
                }
            }
            // Fast path: check .1 gateway first
            for (prefix in prefixes) {
                val gwIp = "$prefix.1"
                if (gwIp !in localIps && isGuturGuHost(gwIp, 8080, 600)) {
                    return Host(gwIp, 8080)
                }
            }
            // Full /24 TCP+HTTP sweep so devices are found even when router/Fire OS blocks UDP broadcast
            val found = java.util.concurrent.atomic.AtomicReference<Host?>(null)
            val pool = Executors.newFixedThreadPool(32)
            try {
                val futures = mutableListOf<java.util.concurrent.Future<*>>()
                for (prefix in prefixes) {
                    for (lastOctet in 2..254) {
                        val candidateIp = "$prefix.$lastOctet"
                        if (candidateIp in localIps) continue
                        futures.add(pool.submit {
                            if (found.get() == null && isGuturGuHost(candidateIp, 8080, 280)) {
                                found.compareAndSet(null, Host(candidateIp, 8080))
                            }
                        })
                    }
                }
                for (f in futures) {
                    if (found.get() != null) break
                    try { f.get() } catch (_: Exception) { }
                }
            } finally {
                pool.shutdownNow()
            }
            return found.get()
        } catch (_: Exception) { }
        return null
    }

    private fun isGuturGuHost(ip: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            val conn = (java.net.URL("http://$ip:$port/api/session/status").openConnection() as java.net.HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                requestMethod = "GET"
            }
            val code = conn.responseCode
            val body = if (code == 200) conn.inputStream.bufferedReader().use { it.readText() } else ""
            conn.disconnect()
            code == 200 && (body.contains("\"mode\"") || body.contains("\"active\""))
        } catch (_: Exception) {
            false
        }
    }
}
