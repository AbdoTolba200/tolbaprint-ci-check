package com.mtolba.printerhubpro.core

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.mtolba.printerhubpro.model.PrinterDevice
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Real mDNS/Bonjour discovery via android.net.nsd.NsdManager (API 16+; project minSdk 24).
 * No new dependencies and no manifest changes: NsdManager discovery/resolveService needs
 * NO runtime permission on any supported API level, including Android 14 (API 34 /
 * UPSIDE_DOWN_CAKE) — verified against the official NsdManager docs, so this file is the
 * only change required for the permission story.
 *
 * Honesty rule (core project value): an mDNS advertisement only proves a service was
 * ANNOUNCED on the local network. Results keep reachabilityTruth=UNKNOWN and
 * onlineTruth=UNKNOWN; a later probe must confirm before anything is shown online.
 *
 * NsdManager -> coroutine bridge and cancellation safety:
 * - One NsdDiscoveryListener per service type; onServiceFound only enqueues into a
 *   ConcurrentLinkedQueue (deduped by name+type), it never touches coroutines.
 * - Resolution is strictly sequential: the platform resolver historically supports a
 *   single concurrent resolveService (later calls fail with FAILURE_ALREADY_ACTIVE), so
 *   found services are resolved one at a time inside a bounded withTimeoutOrNull budget.
 * - Every NsdManager callback resume path is guarded with continuation.isActive (same
 *   pattern as discoverWifiDirect in AndroidDiscoveryTools) so a late callback after a
 *   timeout or coroutine cancellation can never resume a finished continuation.
 * - NsdManager offers no cancellation handle for an in-flight resolve; when the budget
 *   expires the daemon call simply finishes on its own and its result is discarded.
 *   stopDiscovery in the finally block is best-effort and non-suspending, so it is safe
 *   under cancellation.
 */
object MdnsDiscovery {

    const val DEFAULT_TIMEOUT_MS = 4000

    private const val RESOLVE_ATTEMPT_MS = 1200

    /**
     * Discover printers via mDNS. Never throws (except coroutine cancellation, which is
     * always rethrown); any failure logs to DiagnosticsEngine and yields an empty list.
     */
    suspend fun discoverMdns(context: Context, timeoutMs: Int = DEFAULT_TIMEOUT_MS): List<PrinterDevice> {
        val traceId = "MDNS_${System.currentTimeMillis()}"
        return try {
            discoverInternal(context.applicationContext, timeoutMs, traceId)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            DiagnosticsEngine.log(
                traceId,
                "mdns",
                "mDNS discovery crashed",
                mapOf("error" to (error.message ?: error.javaClass.simpleName))
            )
            emptyList()
        }
    }

    private suspend fun discoverInternal(context: Context, timeoutMs: Int, traceId: String): List<PrinterDevice> {
        val budgetMs = timeoutMs.coerceIn(2000, 8000)
        val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
        if (nsdManager == null) {
            DiagnosticsEngine.log(traceId, "mdns", "NsdManager unavailable on this device")
            return emptyList()
        }

        val found = ConcurrentLinkedQueue<NsdServiceInfo>()
        val seen = ConcurrentHashMap.newKeySet<String>()
        val listeners = mutableListOf<Pair<String, NsdManager.DiscoveryListener>>()

        try {
            val serviceTypes = MdnsParsing.PRINT_SERVICE_TYPES + MdnsParsing.INFORMATIONAL_SERVICE_TYPES
            serviceTypes.forEach { type ->
                val listener = startDiscovery(nsdManager, type, found, seen, traceId)
                if (listener != null) listeners += type to listener
            }

            // Phase 1: collect advertisements for half the budget. Phase 2 resolves the
            // queue within the remaining budget, keeping the overall hard deadline.
            val discoveryWindowMs = budgetMs / 2
            val resolveBudgetMs = budgetMs - discoveryWindowMs
            delay(discoveryWindowMs.toLong())

            if (found.isEmpty()) {
                DiagnosticsEngine.log(traceId, "mdns", "No mDNS printer services found", mapOf("types" to serviceTypes.size.toString()))
                return emptyList()
            }

            val resolved = mutableListOf<MdnsResolvedService>()
            withTimeoutOrNull(resolveBudgetMs.toLong()) {
                found.forEach { info ->
                    val one = resolveService(nsdManager, info, RESOLVE_ATTEMPT_MS, traceId)
                    if (one != null) resolved += one
                }
            }
            // withTimeoutOrNull may cut the loop mid-way; everything already resolved is kept.
            DiagnosticsEngine.log(
                traceId,
                "mdns",
                "Resolved mDNS services",
                mapOf("found" to found.size.toString(), "resolved" to resolved.size.toString())
            )

            return MdnsParsing.mergeByServiceName(resolved)
                .filter { it.hostAddress.isNotBlank() }
                .map { MdnsParsing.toPrinterDevice(it) }
        } finally {
            listeners.forEach { (type, listener) ->
                runCatching { nsdManager.stopServiceDiscovery(listener) }
                    .onFailure { error ->
                        DiagnosticsEngine.log(
                            traceId,
                            "mdns",
                            "stopDiscovery failed",
                            mapOf("type" to type, "error" to (error.message ?: error.javaClass.simpleName))
                        )
                    }
            }
        }
    }

    private fun startDiscovery(
        nsdManager: NsdManager,
        serviceType: String,
        found: ConcurrentLinkedQueue<NsdServiceInfo>,
        seen: MutableSet<String>,
        traceId: String
    ): NsdManager.DiscoveryListener? {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                android.util.Log.d("MdnsDiscovery", "mDNS discovery started: $serviceType")
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                DiagnosticsEngine.log(
                    traceId,
                    "mdns",
                    "Start discovery failed",
                    mapOf("type" to serviceType, "code" to errorCode.toString())
                )
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                val key = "${serviceInfo.serviceName}|${MdnsParsing.normalizeServiceType(serviceInfo.serviceType)}"
                if (seen.add(key)) {
                    found.add(serviceInfo)
                    android.util.Log.d("MdnsDiscovery", "mDNS service found: ${serviceInfo.serviceName} ($key)")
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                // Collection window only; a lost advertisement still resolved earlier stays
                // recorded — reachability is decided by probes, not by loss events here.
            }

            override fun onDiscoveryStopped(serviceType: String) {
                android.util.Log.d("MdnsDiscovery", "mDNS discovery stopped: $serviceType")
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                android.util.Log.w("MdnsDiscovery", "stopDiscovery failed for $serviceType: $errorCode")
            }
        }
        val started = runCatching {
            nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
            true
        }.getOrElse { error ->
            DiagnosticsEngine.log(
                traceId,
                "mdns",
                "discoverServices threw",
                mapOf("type" to serviceType, "error" to (error.message ?: error.javaClass.simpleName))
            )
            false
        }
        return if (started) listener else null
    }

    private suspend fun resolveService(
        nsdManager: NsdManager,
        info: NsdServiceInfo,
        timeoutMs: Int,
        traceId: String
    ): MdnsResolvedService? {
        val resolvedInfo = withTimeoutOrNull(timeoutMs.toLong()) {
            suspendCancellableCoroutine<NsdServiceInfo?> { continuation ->
                val resolveListener = object : NsdManager.ResolveListener {
                    override fun onResolveFailed(failedInfo: NsdServiceInfo, errorCode: Int) {
                        if (continuation.isActive) continuation.resume(null)
                    }

                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        if (continuation.isActive) continuation.resume(resolved)
                    }
                }
                val started = runCatching {
                    nsdManager.resolveService(info, resolveListener)
                    true
                }.getOrElse { error ->
                    DiagnosticsEngine.log(
                        traceId,
                        "mdns",
                        "resolveService threw",
                        mapOf("service" to info.serviceName, "error" to (error.message ?: error.javaClass.simpleName))
                    )
                    false
                }
                if (!started && continuation.isActive) continuation.resume(null)
            }
        }
        if (resolvedInfo == null) {
            // Timeout / failed start both land here; the single-slot platform resolver may
            // still be busy with a stale resolve, the next attempt then fails fast and is
            // skipped — honest degradation, never a crash.
            DiagnosticsEngine.log(
                traceId,
                "mdns",
                "mDNS resolve did not complete",
                mapOf("service" to info.serviceName)
            )
            return null
        }
        return runCatching { resolvedInfo.toResolvedService() }.getOrElse { error ->
            DiagnosticsEngine.log(
                traceId,
                "mdns",
                "Failed to read resolved service",
                mapOf("service" to info.serviceName, "error" to (error.message ?: error.javaClass.simpleName))
            )
            null
        }
    }

    private fun NsdServiceInfo.toResolvedService(): MdnsResolvedService {
        val host = runCatching { host?.hostAddress }.getOrNull().orEmpty()
        val attributes = runCatching { attributes }.getOrElse { emptyMap() }
            .mapValues { (_, value) -> value?.toString(Charsets.UTF_8)?.trim().orEmpty() }
        return MdnsResolvedService(
            serviceName = runCatching { serviceName }.getOrNull().orEmpty(),
            serviceType = MdnsParsing.normalizeServiceType(runCatching { serviceType }.getOrNull().orEmpty()),
            hostAddress = host,
            port = runCatching { port }.getOrDefault(0),
            txtAttributes = attributes
        )
    }
}
