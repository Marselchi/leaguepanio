package com.lolremote.data.network

import okhttp3.OkHttpClient
import java.net.Inet4Address
import java.net.InetAddress
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSession
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

object PinnedTls {
    fun sha256Hex(cert: X509Certificate): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        return digest.joinToString("") { "%02X".format(it) }
    }

    fun isLocalLanHost(host: String): Boolean {
        if (host.equals("lolremote.local", ignoreCase = true)) return true
        val addr = runCatching { InetAddress.getByName(host) }.getOrNull() as? Inet4Address
            ?: return false
        return addr.isSiteLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress
    }

    fun createPinnedClient(expectedFingerprint: String): OkHttpClient {
        val normalizedFp = expectedFingerprint.trim().uppercase()

        val trustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) {
                throw CertificateException("Client certificates not supported")
            }

            override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
                if (chain.isEmpty()) {
                    throw CertificateException("Empty server certificate chain")
                }
                val actualFp = sha256Hex(chain[0])
                if (!actualFp.equals(normalizedFp, ignoreCase = true)) {
                    throw CertificateException(
                        "TLS certificate fingerprint mismatch! Expected $normalizedFp, got $actualFp"
                    )
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
        }

        val hostnameVerifier = HostnameVerifier { hostname: String, session: SSLSession ->
            if (!isLocalLanHost(hostname)) return@HostnameVerifier false
            val leaf = session.peerCertificates.firstOrNull() as? X509Certificate
                ?: return@HostnameVerifier false
            sha256Hex(leaf).equals(normalizedFp, ignoreCase = true)
        }

        return OkHttpClient.Builder()
            .sslSocketFactory(sslContext.socketFactory, trustManager)
            .hostnameVerifier(hostnameVerifier)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .pingInterval(10, TimeUnit.SECONDS)
            .build()
    }
}
