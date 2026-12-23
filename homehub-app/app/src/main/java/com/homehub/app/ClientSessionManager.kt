package com.homehub.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

/**
 * ClientSessionManager — Application-wide singleton for client connection state
 * and a single shared OkHttpClient with connection pooling.
 * Survives Activity transitions (PlayerActivity / PhotoViewerActivity) and app restarts.
 */
object ClientSessionManager {
    private const val PREFS_NAME = "client_session"

    @Volatile var hostIp: String? = null
    @Volatile var hostPort: Int = 0
    @Volatile var pin: String? = null
    @Volatile var isConnected: Boolean = false
    @Volatile var serverName: String = ""
    @Volatile var sessionMode: String = "indefinite"
    @Volatile var sessionRemainingMs: Long = -1L
    @Volatile var canView: Boolean = true
    @Volatile var canStream: Boolean = true
    @Volatile var canDownload: Boolean = true
    @Volatile var canUpload: Boolean = true
    @Volatile var canDelete: Boolean = false

    @Volatile var onSessionExpired: (() -> Unit)? = null
    @Volatile var onServerDisconnected: (() -> Unit)? = null
    @Volatile var disconnectedDueToOffline: Boolean = false
    @Volatile var onStatusUpdated: (() -> Unit)? = null
    @Volatile var onPermissionDenied: ((String) -> Unit)? = null
    @Volatile private var appContext: Context? = null

    fun bindContext(context: Context) {
        if (appContext == null) appContext = context.applicationContext
    }

    fun activeWifiNetwork(context: Context? = appContext): android.net.Network? {
        val ctx = context ?: return null
        return try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            @Suppress("DEPRECATION")
            cm.allNetworks.firstOrNull { net ->
                val caps = cm.getNetworkCapabilities(net)
                caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Bind the process network to Wi-Fi so native C sockets (LibVLC) and MediaMetadataRetriever
     * route to the local hotspot/LAN server even when Mobile Data is active.
     */
    fun bindProcessToWifiIfNeeded(context: Context) {
        bindContext(context)
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val wifiNet = activeWifiNetwork(context)
            if (wifiNet != null) {
                cm.bindProcessToNetwork(wifiNet)
            }
        } catch (_: Exception) {
        }
    }

    val wifiSocketFactory: SocketFactory = object : SocketFactory() {
        private fun activeWifiFactory(): SocketFactory {
            return activeWifiNetwork()?.socketFactory ?: getDefault()
        }

        override fun createSocket(): Socket = activeWifiFactory().createSocket()
        override fun createSocket(host: String?, port: Int): Socket = activeWifiFactory().createSocket(host, port)
        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
            activeWifiFactory().createSocket(host, port, localHost, localPort)
        override fun createSocket(host: InetAddress?, port: Int): Socket = activeWifiFactory().createSocket(host, port)
        override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
            activeWifiFactory().createSocket(address, port, localAddress, localPort)
    }

    /** Single shared OkHttpClient with connection pooling + Wi-Fi binding + automatic X-Session-Pin header. */
    val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .socketFactory(wifiSocketFactory)
            .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val original = chain.request()
                val activePin = pin
                val req = if (!activePin.isNullOrBlank() && original.header("X-Session-Pin") == null) {
                    original.newBuilder().addHeader("X-Session-Pin", activePin).build()
                } else {
                    original
                }
                chain.proceed(req)
            }
            .build()
    }

    fun saveConnection(context: Context, ip: String, port: Int, sessionPin: String, name: String) {
        hostIp = ip
        hostPort = port
        pin = sessionPin
        serverName = name
        isConnected = true
        bindProcessToWifiIfNeeded(context)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString("ip", ip)
            .putInt("port", port)
            .putString("pin", sessionPin)
            .putString("name", name)
            .apply()
    }

    fun restoreFromPrefs(context: Context): Boolean {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedIp = p.getString("ip", null)
        val savedPort = p.getInt("port", 0)
        val savedPin = p.getString("pin", null)
        val savedName = p.getString("name", "") ?: ""
        return if (!savedIp.isNullOrBlank() && savedPort > 0 && !savedPin.isNullOrBlank()) {
            hostIp = savedIp
            hostPort = savedPort
            pin = savedPin
            serverName = savedName
            canView = p.getBoolean("canView", true)
            canStream = p.getBoolean("canStream", true)
            canDownload = p.getBoolean("canDownload", true)
            canUpload = p.getBoolean("canUpload", true)
            canDelete = p.getBoolean("canDelete", false)
            isConnected = true
            bindProcessToWifiIfNeeded(context)
            true
        } else {
            isConnected = false
            false
        }
    }

    fun savePermissions(context: Context, view: Boolean, stream: Boolean, download: Boolean, upload: Boolean, delete: Boolean) {
        canView = view
        canStream = stream
        canDownload = download
        canUpload = upload
        canDelete = delete
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("canView", view)
            .putBoolean("canStream", stream)
            .putBoolean("canDownload", download)
            .putBoolean("canUpload", upload)
            .putBoolean("canDelete", delete)
            .apply()
    }

    fun markOfflineKeepCredentials(context: Context) {
        isConnected = false
        disconnectedDueToOffline = true
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.bindProcessToNetwork(null)
        } catch (_: Exception) {
        }
    }

    fun clear(context: Context, markOffline: Boolean = false) {
        hostIp = null
        hostPort = 0
        pin = null
        isConnected = false
        disconnectedDueToOffline = markOffline
        serverName = ""
        sessionMode = "indefinite"
        sessionRemainingMs = -1L
        canView = true
        canStream = true
        canDownload = true
        canUpload = true
        canDelete = false
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences("client", Context.MODE_PRIVATE).edit().clear().apply()
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.bindProcessToNetwork(null)
        } catch (_: Exception) {
        }
    }

    fun formatRemaining(): String {
        val ms = sessionRemainingMs
        if (ms < 0L || sessionMode.equals("indefinite", ignoreCase = true)) return "∞"
        val totalSecs = (ms / 1000L).coerceAtLeast(0L)
        val hrs = totalSecs / 3600L
        val mins = (totalSecs % 3600L) / 60L
        val secs = totalSecs % 60L
        return if (hrs > 0L) "%d:%02d:%02d".format(hrs, mins, secs) else "%02d:%02d".format(mins, secs)
    }
}
