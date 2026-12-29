package app.phonedive

import android.content.Context
import java.net.InetSocketAddress
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Turns a TLS failure into something the user can act on, and records the chain the phone actually
 * received. A wrong clock, an old ROM root store and a VPN or proxy in the middle all look the same
 * in the raw Java text, but the chain names the difference.
 */
object Tls {
    private const val TAG = "PhoneDive"
    @Volatile private var loggedHost = ""

    fun isTrustFailure(t: Throwable?): Boolean {
        var cur = t
        var depth = 0
        while (cur != null && depth++ < 8) {
            if (cur is SSLPeerUnverifiedException || cur is CertificateException) return true
            val m = cur.message.orEmpty()
            if (cur is SSLException && (m.contains("Trust anchor", true) || m.contains("certification path", true) ||
                    m.contains("certificate", true))) return true
            cur = cur.cause
        }
        return false
    }

    /** The Arabic message for the overlay when the certificate could not be trusted, else null. */
    fun untrustedMessage(context: Context, t: Throwable?): String? =
        if (isTrustFailure(t)) Strings.of(context, Prefs(context)).getString(R.string.error_untrusted_cert) else null

    /** Logs the certificate chain for [host] once, so the issuer that is missing becomes visible. */
    fun logChain(host: String, port: Int = 443) {
        if (loggedHost == host) return
        loggedHost = host
        Thread({
            runCatching {
                // This socket only reads the chain for the log; it is never used for the real connection.
                // The recording trust manager exists only in a debug build, so nothing that accepts any
                // certificate is reachable from a shipped connection.
                if (BuildConfig.DEBUG) {
                    val recorder = object : X509TrustManager {
                        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                    }
                    val ctx = SSLContext.getInstance("TLS")
                    ctx.init(null, arrayOf<TrustManager>(recorder), null)
                    val socket = ctx.socketFactory.createSocket() as SSLSocket
                    socket.connect(InetSocketAddress(host, port), 8000)
                    socket.startHandshake()
                    socket.session.peerCertificates.forEachIndexed { i, cert ->
                        val x = cert as X509Certificate
                        L.w(TAG, "tls $host chain[$i] subject=${x.subjectX500Principal.name} " +
                            "issuer=${x.issuerX500Principal.name} until=${x.notAfter}")
                    }
                    runCatching { socket.close() }
                }
            }.onFailure { e ->
                L.w(TAG, "tls $host chain unreadable: ${e.javaClass.simpleName} ${e.message}")
            }
        }, "PhoneDive-TLS").start()
    }
}
