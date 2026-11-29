package com.example.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.model.TtsProviderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI

data class NetworkPreflightOutcome(
    val ok: Boolean,
    val isOffline: Boolean,
    val isSlow: Boolean,
    val reason: String = ""
)

object NetworkPreflightHelper {

    const val MIN_DOWNSTREAM_KBPS = 150
    const val PROBE_TIMEOUT_MS = 2800

    fun evaluateNetworkPreflight(
        hasInternetCapability: Boolean,
        isValidated: Boolean,
        downstreamKbps: Int,
        probeSucceeded: Boolean,
        probeLatencyMs: Long,
        providerName: String
    ): NetworkPreflightOutcome {
        if (!hasInternetCapability || (!isValidated && !probeSucceeded)) {
            return NetworkPreflightOutcome(
                ok = false,
                isOffline = true,
                isSlow = false,
                reason = "Walang internet connection para sa $providerName. Puwedeng gamitin ang offline Phone Voice para sa buong video."
            )
        }
        if (downstreamKbps in 1 until MIN_DOWNSTREAM_KBPS) {
            return NetworkPreflightOutcome(
                ok = false,
                isOffline = false,
                isSlow = true,
                reason = "Mabagal ang internet (${downstreamKbps} kbps) para sa $providerName. Puwedeng lumipat sa offline Phone Voice para sa buong video."
            )
        }
        if (!probeSucceeded || probeLatencyMs > PROBE_TIMEOUT_MS) {
            return NetworkPreflightOutcome(
                ok = false,
                isOffline = false,
                isSlow = true,
                reason = "Mabagal o hindi maabot ang $providerName server (${probeLatencyMs}ms). Puwedeng gumamit ng Phone Voice para sa buong video."
            )
        }
        return NetworkPreflightOutcome(ok = true, isOffline = false, isSlow = false)
    }

    suspend fun checkProviderConnectivity(
        context: Context,
        providerType: TtsProviderType,
        ttsBaseUrl: String
    ): NetworkPreflightOutcome = withContext(Dispatchers.IO) {
        if (providerType == TtsProviderType.PHONE_VOICE) {
            return@withContext NetworkPreflightOutcome(ok = true, isOffline = false, isSlow = false)
        }

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNetwork = cm?.activeNetwork
        val caps = activeNetwork?.let { cm.getNetworkCapabilities(it) }

        val hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val isValidated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        val downstreamKbps = caps?.linkDownstreamBandwidthKbps ?: 0

        if (!hasInternet) {
            return@withContext evaluateNetworkPreflight(
                hasInternetCapability = false,
                isValidated = false,
                downstreamKbps = downstreamKbps,
                probeSucceeded = false,
                probeLatencyMs = 0L,
                providerName = providerType.displayName
            )
        }

        val targetHost = when (providerType) {
            TtsProviderType.ELEVEN_LABS -> runCatching { URI(ttsBaseUrl).host }.getOrNull().orEmpty()
                .ifBlank { "api.elevenlabs.io" }
            TtsProviderType.EDGE_VOICE -> "speech.platform.bing.com"
            TtsProviderType.PHONE_VOICE -> ""
        }

        val startNs = System.nanoTime()
        var probeOk = false
        if (targetHost.isNotBlank()) {
            probeOk = runCatching {
                val addrs = SharedHttpClients.dns.lookup(targetHost)
                val firstAddr = addrs.firstOrNull() ?: return@runCatching false
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(firstAddr, 443), PROBE_TIMEOUT_MS)
                }
                true
            }.getOrDefault(false)
        }
        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)

        evaluateNetworkPreflight(
            hasInternetCapability = hasInternet,
            isValidated = isValidated,
            downstreamKbps = downstreamKbps,
            probeSucceeded = probeOk,
            probeLatencyMs = elapsedMs,
            providerName = providerType.displayName
        )
    }
}
