package com.mediax.downloader.runtime

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * Real network diagnostics, DNS-over-HTTPS (DoH) fallback resolver, retry-with-backoff,
 * and HTTP Range resume helpers for GitHub Releases API connectivity on Android devices.
 *
 * Uses standard verified HTTPS only (never disables TLS certificate validation).
 */
object RuntimeNetworkDiagnostics {

    private const val DOH_CLOUDFLARE_URL = "https://1.1.1.1/dns-query"
    private const val DOH_GOOGLE_URL = "https://8.8.8.8/resolve"

    private val dohBootstrapClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }

    /**
     * OkHttp Dns implementation that tries the device's System DNS first, and if that fails
     * with UnknownHostException (e.g., broken Private DNS or ISP resolver dropping api.github.com),
     * performs a verified DNS-over-HTTPS lookup via Cloudflare (1.1.1.1) or Google (8.8.8.8).
     */
    class ResilientGitHubDns(
        private val onFallbackUsed: ((String) -> Unit)? = null
    ) : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            try {
                val system = Dns.SYSTEM.lookup(hostname)
                if (system.isNotEmpty()) return system
            } catch (systemError: UnknownHostException) {
                val dohIps = resolveViaDoh(hostname)
                if (dohIps.isNotEmpty()) {
                    onFallbackUsed?.invoke("System DNS failed for $hostname; resolved via DoH (${dohIps.first().hostAddress}).")
                    return dohIps
                }
                throw UnknownHostException(
                    "Unable to resolve '$hostname' via System DNS (${systemError.message ?: "no record"}) or DoH fallback (1.1.1.1 / 8.8.8.8)."
                )
            }
            return Dns.SYSTEM.lookup(hostname)
        }
    }

    fun createResilientHttpClient(onDnsFallback: ((String) -> Unit)? = null): OkHttpClient {
        return OkHttpClient.Builder()
            .dns(ResilientGitHubDns(onDnsFallback))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .build()
    }

    fun hasInternetPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.INTERNET
        ) == PackageManager.PERMISSION_GRANTED
    }

    data class DeviceNetworkSnapshot(
        val connected: Boolean,
        val validated: Boolean,
        val transport: String
    )

    fun snapshotNetwork(context: Context): DeviceNetworkSnapshot {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return DeviceNetworkSnapshot(false, false, "Unavailable")
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val network = cm.activeNetwork
                    ?: return DeviceNetworkSnapshot(false, false, "No active network")
                val caps = cm.getNetworkCapabilities(network)
                    ?: return DeviceNetworkSnapshot(false, false, "Unknown")
                val transport = buildList {
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("Wi-Fi")
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("Cellular")
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("Ethernet")
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) add("VPN")
                }.joinToString(" + ").ifBlank { "Other" }
                val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                DeviceNetworkSnapshot(connected = hasInternet, validated = validated, transport = transport)
            } else {
                @Suppress("DEPRECATION")
                val info = cm.activeNetworkInfo
                val connected = info?.isConnected == true
                @Suppress("DEPRECATION")
                val typeName = info?.typeName ?: "None"
                DeviceNetworkSnapshot(connected = connected, validated = connected, transport = typeName)
            }
        } catch (_: Exception) {
            DeviceNetworkSnapshot(false, false, "Permission/Query error")
        }
    }

    fun resolveViaDoh(hostname: String): List<InetAddress> {
        val endpoints = listOf(
            "$DOH_CLOUDFLARE_URL?name=$hostname&type=A",
            "$DOH_GOOGLE_URL?name=$hostname&type=A"
        )
        for (url in endpoints) {
            val resolved = runCatching { queryDohJson(url) }.getOrNull().orEmpty()
            if (resolved.isNotEmpty()) return resolved
        }
        return emptyList()
    }

    private fun queryDohJson(url: String): List<InetAddress> {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/dns-json")
            .header("User-Agent", "MediaX-Android-Runtime")
            .build()
        dohBootstrapClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val body = resp.body?.string().orEmpty()
            val json = JSONObject(body)
            val answers = json.optJSONArray("Answer") ?: return emptyList()
            val results = mutableListOf<InetAddress>()
            for (i in 0 until answers.length()) {
                val obj = answers.optJSONObject(i) ?: continue
                if (obj.optInt("type", -1) != 1) continue // Type A IPv4
                val ip = obj.optString("data").trim()
                if (ip.isNotBlank() && isValidIpv4(ip)) {
                    runCatching { InetAddress.getByName(ip) }.getOrNull()?.let { results.add(it) }
                }
            }
            return results
        }
    }

    private fun isValidIpv4(ip: String): Boolean {
        val parts = ip.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            val n = part.toIntOrNull()
            n != null && n in 0..255
        }
    }

    fun checkGitHubConnection(
        context: Context,
        httpClient: OkHttpClient,
        releaseApiUrl: String,
        host: String = "api.github.com"
    ): GitHubConnectionReport {
        val now = System.currentTimeMillis()
        val hasPerm = hasInternetPermission(context)
        val net = snapshotNetwork(context)

        var sysDnsOk = false
        var sysAddrs: List<String> = emptyList()
        var sysDnsErr: String? = null
        try {
            val found = Dns.SYSTEM.lookup(host)
            sysDnsOk = found.isNotEmpty()
            sysAddrs = found.mapNotNull { it.hostAddress }.distinct()
        } catch (e: Exception) {
            sysDnsErr = e.message ?: e::class.java.simpleName
        }

        var dohAttempted = false
        var dohOk = false
        var dohAddrs: List<String> = emptyList()
        var dohErr: String? = null
        if (!sysDnsOk && net.connected) {
            dohAttempted = true
            try {
                val found = resolveViaDoh(host)
                dohOk = found.isNotEmpty()
                dohAddrs = found.mapNotNull { it.hostAddress }.distinct()
                if (!dohOk) dohErr = "DoH returned no A records for $host"
            } catch (e: Exception) {
                dohErr = e.message ?: e::class.java.simpleName
            }
        }

        var httpsOk = false
        var statusCode: Int? = null
        var tlsProto: String? = null
        var rateLimit: String? = null
        var latencyMs = 0L
        var latestTag: String? = null
        var errorSummary: String? = null

        if (!hasPerm) {
            errorSummary = "android.permission.INTERNET is missing from the manifest."
        } else if (!net.connected) {
            errorSummary = "No active internet connection detected (${net.transport})."
        } else {
            val start = System.currentTimeMillis()
            try {
                val req = Request.Builder()
                    .url(releaseApiUrl)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "MediaX-Android-Runtime")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    latencyMs = System.currentTimeMillis() - start
                    statusCode = resp.code
                    tlsProto = resp.handshake?.tlsVersion?.javaName
                    rateLimit = resp.header("X-RateLimit-Remaining")
                    if (resp.isSuccessful) {
                        httpsOk = true
                        val body = resp.body?.string().orEmpty()
                        latestTag = runCatching { JSONObject(body).optString("tag_name") }
                            .getOrNull()
                            ?.takeIf { it.isNotBlank() }
                    } else {
                        errorSummary = when (resp.code) {
                            403 -> "GitHub API returned HTTP 403 (rate limit or blocked; remaining=${rateLimit ?: "0"})."
                            429 -> "GitHub API rate limit exceeded (HTTP 429)."
                            else -> "GitHub API returned HTTP ${resp.code} ${resp.message}."
                        }
                    }
                }
            } catch (e: Exception) {
                latencyMs = System.currentTimeMillis() - start
                errorSummary = formatNetworkError(e)
            }
        }

        val recommendation = when {
            !hasPerm -> "Add <uses-permission android:name=\"android.permission.INTERNET\" /> to AndroidManifest.xml."
            !net.connected -> "Connect to Wi-Fi or mobile data and retry Check GitHub Connection."
            httpsOk && !sysDnsOk && dohOk -> "System DNS failed for $host, but DoH fallback succeeded. Check Android Private DNS settings or ISP DNS."
            httpsOk -> "GitHub API reachable over ${tlsProto ?: "HTTPS"} in ${latencyMs}ms."
            !sysDnsOk && !dohOk -> "Both System DNS and DoH failed for $host. Verify internet access, disable restrictive VPN/Private DNS, or retry later."
            statusCode == 403 || statusCode == 429 -> "Wait for GitHub API rate limit reset before retrying."
            else -> "Verify network connectivity, system clock (for TLS), and retry."
        }

        return GitHubConnectionReport(
            checkedAtMs = now,
            hasInternetPermission = hasPerm,
            isNetworkConnected = net.connected,
            hasValidatedInternet = net.validated,
            activeTransport = net.transport,
            systemDnsResolved = sysDnsOk,
            systemDnsAddresses = sysAddrs,
            systemDnsError = sysDnsErr,
            dohFallbackAttempted = dohAttempted,
            dohFallbackResolved = dohOk,
            dohAddresses = dohAddrs,
            dohError = dohErr,
            httpsReachable = httpsOk,
            httpStatusCode = statusCode,
            tlsProtocol = tlsProto,
            rateLimitRemaining = rateLimit,
            latencyMs = latencyMs,
            latestYtDlpVersion = latestTag,
            errorSummary = errorSummary,
            recommendation = recommendation
        )
    }

    suspend fun <T> retryWithBackoff(
        maxAttempts: Int = 3,
        initialDelayMs: Long = 800L,
        onRetry: ((attempt: Int, delayMs: Long, error: Throwable) -> Unit)? = null,
        block: suspend (attempt: Int) -> T
    ): T {
        var lastError: Throwable? = null
        var currentDelay = initialDelayMs
        for (attempt in 1..maxAttempts) {
            try {
                return block(attempt)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastError = e
                val retryable = isTransientError(e)
                if (!retryable || attempt == maxAttempts) {
                    throw e
                }
                onRetry?.invoke(attempt, currentDelay, e)
                delay(currentDelay)
                currentDelay = (currentDelay * 2L).coerceAtMost(8_000L)
            }
        }
        throw lastError ?: IOException("Operation failed after $maxAttempts attempts.")
    }

    fun isTransientError(error: Throwable): Boolean {
        return when (error) {
            is UnknownHostException,
            is SocketTimeoutException,
            is IOException -> {
                if (error is SSLException) false else true
            }
            is HttpStatusException -> error.code == 408 || error.code == 429 || error.code in 500..599
            else -> false
        }
    }

    fun parseContentRangeTotal(contentRange: String?): Long? {
        if (contentRange.isNullOrBlank()) return null
        // Format: "bytes 0-99/1234" or "bytes */1234"
        val slash = contentRange.substringAfterLast('/', missingDelimiterValue = "").trim()
        if (slash.isBlank() || slash == "*") return null
        return slash.toLongOrNull()
    }

    fun formatNetworkError(error: Throwable): String {
        return when (error) {
            is UnknownHostException -> "DNS resolution failed: ${error.message ?: "Unable to resolve host"}"
            is SocketTimeoutException -> "Connection timed out: ${error.message ?: "server did not respond"}"
            is SSLException -> "HTTPS/TLS error: ${error.message ?: "certificate/handshake failure"}"
            is HttpStatusException -> "HTTP ${error.code}: ${error.message}"
            is IOException -> "Network I/O error: ${error.message ?: error::class.java.simpleName}"
            else -> error.message ?: error::class.java.simpleName
        }
    }
}

class HttpStatusException(val code: Int, message: String) : IOException(message)
