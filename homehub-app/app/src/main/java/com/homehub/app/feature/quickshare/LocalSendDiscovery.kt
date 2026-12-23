package com.homehub.app.feature.quickshare

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * LocalSend v2.2 Multicast UDP Discovery (224.0.0.167:53317) with LAN broadcast fallback
 * for Hotspot / multicast-blocked routers.
 */
class LocalSendDiscovery(
    private val context: Context,
    private val port: Int = 53317,
    private val onDevicesChanged: (List<QuickShareDevice>) -> Unit
) {

    companion object {
        private const val TAG = "LocalSendDiscovery"
        private const val MULTICAST_GROUP = "224.0.0.167"
        private const val MULTICAST_PORT = 53317
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newCachedThreadPool()
    private val running = AtomicBoolean(false)
    private val devices = ConcurrentHashMap<String, QuickShareDevice>()

    private var multicastSocket: MulticastSocket? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    @Volatile
    private var alias: String = Build.MODEL

    @Volatile
    private var fingerprint: String = ""

    @Volatile
    private var isReceivingOn: Boolean = true

    fun updateIdentity(newAlias: String, newFingerprint: String, receivingOn: Boolean) {
        alias = newAlias.ifBlank { Build.MODEL }
        fingerprint = newFingerprint
        isReceivingOn = receivingOn
    }

    fun start(initialAlias: String, initialFingerprint: String, receivingOn: Boolean) {
        updateIdentity(initialAlias, initialFingerprint, receivingOn)
        if (running.getAndSet(true)) return

        runCatching {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            multicastLock = wm?.createMulticastLock("GuturGuQuickShare")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }

        executor.execute { listenMulticast() }
        executor.execute { periodicAnnounceLoop() }
    }

    fun announceNow() {
        executor.execute { sendAnnouncement(announce = true) }
    }

    fun registerExternalDevice(device: QuickShareDevice) {
        if (device.fingerprint == fingerprint) return
        devices[device.fingerprint] = device
        notifyUi()
    }

    fun stop() {
        running.set(false)
        runCatching { multicastSocket?.close() }
        multicastSocket = null
        runCatching { multicastLock?.release() }
        multicastLock = null
        devices.clear()
    }

    private fun listenMulticast() {
        try {
            val socket = MulticastSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(MULTICAST_PORT))
                soTimeout = 1500
            }
            multicastSocket = socket
            runCatching {
                val group = InetAddress.getByName(MULTICAST_GROUP)
                socket.joinGroup(group)
            }.onFailure {
                Log.w(TAG, "Multicast joinGroup failed (using broadcast fallback)", it)
            }

            val buf = ByteArray(4096)
            while (running.get() && !socket.isClosed) {
                try {
                    val packet = DatagramPacket(buf, buf.size)
                    socket.receive(packet)
                    val senderIp = packet.address?.hostAddress ?: continue
                    val raw = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    handlePacket(raw, senderIp)
                } catch (_: Exception) {
                    // socket timeout slice
                }
            }
        } catch (e: Exception) {
            if (running.get()) {
                Log.w(TAG, "Discovery listener failed on port $MULTICAST_PORT", e)
            }
        }
    }

    private fun handlePacket(raw: String, senderIp: String) {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return
        if (json.optString("app") != "guturgu") return
        val fp = json.optString("fingerprint")
        if (fp.isBlank() || fp == fingerprint) return

        val device = QuickShareDevice(
            alias = json.optString("alias").ifBlank { senderIp },
            version = json.optString("version", "2.2"),
            deviceModel = json.optString("deviceModel").ifBlank { "Device" },
            deviceType = json.optString("deviceType", "mobile"),
            fingerprint = fp,
            ip = senderIp,
            port = json.optInt("port", port),
            protocol = json.optString("protocol", "https"),
            lastSeenMs = System.currentTimeMillis()
        )
        devices[fp] = device
        notifyUi()

        if (json.optBoolean("announce", false) && isReceivingOn) {
            executor.execute { sendAnnouncement(announce = false) }
        }
    }

    private fun periodicAnnounceLoop() {
        while (running.get()) {
            sendAnnouncement(announce = true)
            pruneStaleDevices()
            try {
                Thread.sleep(3000L)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    private fun pruneStaleDevices() {
        val now = System.currentTimeMillis()
        var removed = false
        val it = devices.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (now - entry.value.lastSeenMs > 12_000L) {
                it.remove()
                removed = true
            }
        }
        if (removed) notifyUi()
    }

    private fun sendAnnouncement(announce: Boolean) {
        val payload = JSONObject().apply {
            put("app", "guturgu")
            put("alias", alias)
            put("version", "2.2")
            put("deviceModel", Build.MODEL.orEmpty().ifBlank { "Android" })
            put("deviceType", "mobile")
            put("fingerprint", fingerprint)
            put("port", port)
            put("protocol", "https")
            put("download", false)
            put("announce", announce)
        }.toString().toByteArray(Charsets.UTF_8)

        var sock: DatagramSocket? = null
        try {
            sock = DatagramSocket().apply { broadcast = true }
            // 1. LocalSend Multicast
            runCatching {
                val mAddr = InetAddress.getByName(MULTICAST_GROUP)
                sock.send(DatagramPacket(payload, payload.size, mAddr, MULTICAST_PORT))
            }
            // 2. Fallback LAN Broadcasts (Hotspot / multicast-blocked routers)
            val bcastTargets = linkedSetOf<InetAddress>()
            runCatching { bcastTargets.add(InetAddress.getByName("255.255.255.255")) }
            runCatching {
                for (ni in NetworkInterface.getNetworkInterfaces()) {
                    if (!ni.isUp || ni.isLoopback) continue
                    for (ia in ni.interfaceAddresses) {
                        ia.broadcast?.let { bcastTargets.add(it) }
                    }
                }
            }
            for (target in bcastTargets) {
                runCatching {
                    sock.send(DatagramPacket(payload, payload.size, target, MULTICAST_PORT))
                }
            }
        } catch (_: Exception) {
        } finally {
            runCatching { sock?.close() }
        }
    }

    private fun notifyUi() {
        val list = devices.values.sortedBy { it.alias.lowercase() }
        mainHandler.post { onDevicesChanged(list) }
    }
}
