package com.homehub.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap

/**
 * Foreground-only listener for nearby Host servers (UDP port 8889 + hotspot HTTP gateway fallback).
 * Debounces by server IP so dismissed/already-shown invitations never spam the user.
 */
object ServerInvitationWatcher {

    data class DiscoveredServer(
        val name: String,
        val ip: String,
        val port: Int,
        val avatarId: Int = -1
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var udpJob: Job? = null
    private var fallbackJob: Job? = null
    private var udpSocket: DatagramSocket? = null

    private val dismissedIps = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var activePromptIp: String? = null
    @Volatile private var isRunning = false

    fun markDismissed(ip: String) {
        if (ip.isNotBlank()) dismissedIps.add(ip)
        if (activePromptIp == ip) activePromptIp = null
    }

    fun clearActivePrompt() {
        activePromptIp = null
    }

    fun resetDismissed() {
        dismissedIps.clear()
        activePromptIp = null
    }

    fun start(
        canShow: () -> Boolean,
        onServerFound: (DiscoveredServer) -> Unit
    ) {
        if (isRunning) return
        isRunning = true

        suspend fun tryNotify(server: DiscoveredServer) {
            if (!isRunning || !canShow()) return
            if (PhoneServerService.isRunning || ClientSessionManager.isConnected) return
            if (server.ip.isBlank() || dismissedIps.contains(server.ip)) return
            if (activePromptIp != null) return
            activePromptIp = server.ip
            withContext(Dispatchers.Main) {
                if (isRunning && canShow() && !PhoneServerService.isRunning && !ClientSessionManager.isConnected) {
                    onServerFound(server)
                } else {
                    activePromptIp = null
                }
            }
        }

        udpJob = scope.launch {
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket(DiscoveryHost.ANNOUNCE_PORT).apply {
                    broadcast = true
                    reuseAddress = true
                    soTimeout = 2000
                }
                udpSocket = socket
                val buf = ByteArray(1024)
                while (isActive && isRunning) {
                    if (!canShow() || PhoneServerService.isRunning || ClientSessionManager.isConnected) {
                        delay(1500L)
                        continue
                    }
                    try {
                        val packet = DatagramPacket(buf, buf.size)
                        socket.receive(packet)
                        val msg = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                        if (msg.startsWith("GUTURGU_ONLINE|")) {
                            val parts = msg.split("|")
                            if (parts.size >= 4) {
                                val name = parts[1].trim().ifBlank { "Gutur Gu Server" }
                                val ip = parts[2].trim()
                                val port = parts[3].trim().toIntOrNull() ?: 8080
                                val avatarId = parts.getOrNull(4)?.trim()?.toIntOrNull() ?: -1
                                tryNotify(DiscoveredServer(name, ip, port, avatarId))
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                        // Normal timeout, loop continues
                    } catch (_: Exception) {
                        if (!isRunning) break
                        delay(1000L)
                    }
                }
            } catch (_: Exception) {
                // Port bind failed; fallbackJob still covers discovery
            } finally {
                runCatching { socket?.close() }
                if (udpSocket === socket) udpSocket = null
            }
        }

        // Fallback for Android Hotspots that block Host -> Client UDP broadcasts
        fallbackJob = scope.launch {
            delay(2500L)
            while (isActive && isRunning) {
                if (canShow() && !PhoneServerService.isRunning && !ClientSessionManager.isConnected && activePromptIp == null) {
                    val host = DiscoveryClient.discoverHostSync(1400L)
                    if (host != null && !dismissedIps.contains(host.ip)) {
                        tryNotify(DiscoveredServer("Nearby Host", host.ip, host.port))
                    }
                }
                delay(6000L)
            }
        }
    }

    fun stop() {
        isRunning = false
        runCatching { udpSocket?.close() }
        udpSocket = null
        udpJob?.cancel()
        udpJob = null
        fallbackJob?.cancel()
        fallbackJob = null
    }
}
