package com.homehub.app.feature.quickshare

import android.content.Context
import android.util.Log
import okhttp3.OkHttpClient
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Generates and persists a self-signed X.509 certificate + KeyStore for LocalSend v2.2 TLS
 * without requiring BouncyCastle.
 */
object TlsCertManager {

    private const val TAG = "TlsCertManager"
    private const val KEYSTORE_FILE = "quickshare_tls.p12"
    private const val KEY_ALIAS = "guturgu_quickshare"
    private const val PREFS_NAME = "quickshare_tls_prefs"
    private const val KEY_STORE_PASS = "store_pass"
    private const val KEY_FINGERPRINT = "cert_fingerprint"

    @Volatile
    private var cachedFingerprint: String? = null

    @Volatile
    private var cachedSslContext: SSLContext? = null

    @Synchronized
    fun ensureInitialized(context: Context): String {
        cachedFingerprint?.let { return it }

        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val pass = prefs.getString(KEY_STORE_PASS, null) ?: run {
            val generated = BigInteger(128, SecureRandom()).toString(36)
            prefs.edit().putString(KEY_STORE_PASS, generated).apply()
            generated
        }

        val ksFile = File(appCtx.filesDir, KEYSTORE_FILE)
        val keyStore = KeyStore.getInstance("PKCS12")

        if (ksFile.exists()) {
            try {
                FileInputStream(ksFile).use { keyStore.load(it, pass.toCharArray()) }
                val cert = keyStore.getCertificate(KEY_ALIAS) as? X509Certificate
                if (cert != null) {
                    val fp = prefs.getString(KEY_FINGERPRINT, null) ?: computeSha256(cert.encoded).also {
                        prefs.edit().putString(KEY_FINGERPRINT, it).apply()
                    }
                    cachedFingerprint = fp
                    cachedSslContext = buildServerSslContext(keyStore, pass.toCharArray())
                    return fp
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed loading existing keystore, regenerating", e)
            }
        }

        val keyPair = KeyPairGenerator.getInstance("RSA").apply {
            initialize(2048, SecureRandom())
        }.generateKeyPair()

        val cert = generateSelfSignedX509(keyPair)
        keyStore.load(null, null)
        keyStore.setKeyEntry(KEY_ALIAS, keyPair.private, pass.toCharArray(), arrayOf(cert))
        FileOutputStream(ksFile).use { keyStore.store(it, pass.toCharArray()) }

        val fp = computeSha256(cert.encoded)
        prefs.edit().putString(KEY_FINGERPRINT, fp).apply()
        cachedFingerprint = fp
        cachedSslContext = buildServerSslContext(keyStore, pass.toCharArray())
        return fp
    }

    fun getServerSslContext(context: Context): SSLContext {
        ensureInitialized(context)
        return cachedSslContext!!
    }

    fun getFingerprint(context: Context): String = ensureInitialized(context)

    fun createTrustAllOkHttpClient(): OkHttpClient {
        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })
        val ssl = SSLContext.getInstance("TLS").apply {
            init(null, trustAll, SecureRandom())
        }
        return OkHttpClient.Builder()
            .sslSocketFactory(ssl.socketFactory, trustAll[0] as X509TrustManager)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    private fun buildServerSslContext(keyStore: KeyStore, pass: CharArray): SSLContext {
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(keyStore, pass)
        return SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, null, SecureRandom())
        }
    }

    private fun computeSha256(encoded: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(encoded)
        return digest.joinToString("") { "%02X".format(it) }
    }

    // Minimal pure-Kotlin ASN.1 DER builder for a self-signed X.509 v3 certificate (SHA256withRSA)
    private fun generateSelfSignedX509(keyPair: KeyPair): X509Certificate {
        val now = System.currentTimeMillis()
        val notBefore = Date(now - 86_400_000L)
        val notAfter = Date(now + 10L * 365 * 86_400_000L)

        val serial = BigInteger(64, SecureRandom()).abs().let { if (it == BigInteger.ZERO) BigInteger.ONE else it }
        val sigAlgOid = derOid(byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)) // 1.2.840.113549.1.1.11
        val sigAlgSeq = derSeq(sigAlgOid + derNull())

        val cnOid = derOid(byteArrayOf(0x55, 0x04, 0x03)) // 2.5.4.3
        val rdn = derSet(derSeq(cnOid + derUtf8String("GuturGu QuickShare")))
        val nameSeq = derSeq(rdn)

        val validity = derSeq(derUtcTime(notBefore) + derUtcTime(notAfter))
        val version = derExplicit(0, derInteger(BigInteger.valueOf(2)))
        val spki = keyPair.public.encoded // already a valid SubjectPublicKeyInfo DER SEQUENCE

        val tbsCert = derSeq(
            version +
                derInteger(serial) +
                sigAlgSeq +
                nameSeq +
                validity +
                nameSeq +
                spki
        )

        val sig = Signature.getInstance("SHA256withRSA").apply {
            initSign(keyPair.private)
            update(tbsCert)
        }.sign()

        val certBytes = derSeq(
            tbsCert +
                sigAlgSeq +
                derBitString(sig)
        )
        return CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(certBytes)) as X509Certificate
    }

    private fun derTag(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = content.size
        when {
            len < 128 -> out.write(len)
            len < 256 -> {
                out.write(0x81)
                out.write(len)
            }
            else -> {
                out.write(0x82)
                out.write((len shr 8) and 0xFF)
                out.write(len and 0xFF)
            }
        }
        out.write(content)
        return out.toByteArray()
    }

    private fun derSeq(content: ByteArray) = derTag(0x30, content)
    private fun derSet(content: ByteArray) = derTag(0x31, content)
    private fun derExplicit(num: Int, content: ByteArray) = derTag(0xA0 or num, content)
    private fun derOid(bytes: ByteArray) = derTag(0x06, bytes)
    private fun derNull() = byteArrayOf(0x05, 0x00)
    private fun derUtf8String(s: String) = derTag(0x0C, s.toByteArray(Charsets.UTF_8))

    private fun derInteger(v: BigInteger): ByteArray {
        var bytes = v.toByteArray()
        if (bytes.isEmpty()) bytes = byteArrayOf(0)
        return derTag(0x02, bytes)
    }

    private fun derBitString(bytes: ByteArray): ByteArray {
        val content = ByteArray(bytes.size + 1)
        content[0] = 0x00
        System.arraycopy(bytes, 0, content, 1, bytes.size)
        return derTag(0x03, content)
    }

    private fun derUtcTime(date: Date): ByteArray {
        val sdf = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return derTag(0x17, sdf.format(date).toByteArray(Charsets.US_ASCII))
    }
}
