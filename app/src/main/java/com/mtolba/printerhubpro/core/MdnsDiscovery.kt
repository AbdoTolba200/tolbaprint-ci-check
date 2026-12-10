package com.mtolba.printerhubpro.core

import android.content.Context
import android.net.nsd.NsdManager
import android.net.wifi.WifiManager
import android.net.nsd.NsdServiceInfo
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.nativecore.DiscoveryChannelUnavailable
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import java.util.concurrent.ConcurrentHashMap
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
 * What is left here, and why: only the NsdManager half, which is Android's. The plan (which
 * types, how the budget splits), the dedupe, the order announcements are resolved in, the merge
 * by instance name and what a record says are the engine's
 * (`native/printer_core/src/discovery/mdns.rs`). This file starts and stops the listeners, holds
 * the `NsdServiceInfo` objects the platform needs back for `resolveService`, and hands raw
 * records to the engine.
 *
 * NsdManager -> coroutine bridge and cancellation safety:
 * - One NsdDiscoveryListener per service type; onServiceFound only asks the engine whether the
 *   announcement is new and keeps the `NsdServiceInfo` under the index it answers with. It
 *   never touches coroutines.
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
        } catch (error: DiscoveryChannelUnavailable) {
            // Not a crash and not "nothing found": the channel did not run. It goes up to the
            // chain's safeDiscover, which shows it as a discovery notice.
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

    /**
     * The engine listens first. mDNS is protocol work, so the query, the records and the name
     * compression are the engine's (discovery/mdns_wire.rs); NsdManager is the fallback for the one
     * case where the engine cannot listen at all, which on a phone means another mDNS daemon holds
     * port 5353 and the reuse flags were refused.
     *
     * "Could not listen" and "heard nothing" are different answers here, as everywhere else: the
     * fallback runs only on the first, and the log line says which happened. The multicast lock is
     * Android's and is taken here, around the engine's run, exactly as SsdpDiscovery does.
     */
    private suspend fun discoverInternal(context: Context, timeoutMs: Int, traceId: String): List<PrinterDevice> {
        val plan = RustNetBridge.mdnsPlan(timeoutMs)
        val multicastLock = acquireMulticastLock(context)
        try {
            val heard = RustNetBridge.mdnsDiscover(
                serviceTypes = plan.serviceTypes,
                timeoutMs = plan.discoveryWindowMs,
                interfaceAddress = ""
            )
            if (heard.listened) {
                DiagnosticsEngine.log(
                    traceId,
                    "mdns",
                    "The engine listened for mDNS",
                    mapOf(
                        "services" to heard.services.size.toString(),
                        "ok" to heard.ok.toString(),
                        "reason" to heard.reason
                    )
                )
                // §51.29: what the listener heard is an advertisement, not a verdict. A record
                // carries one service type and its TXT pairs and none of the protocol answers the
                // merged type carries, so the record is handed over as what it is - the type and the
                // pairs become the merged type's own fields, and the protocol flags stay false
                // because nothing observed them.
                return heard.services.map { record ->
                    MdnsParsing.toPrinterDevice(
                        RustNetBridge.MdnsService(
                            serviceName = record.serviceName,
                            hostAddress = record.hostAddress,
                            port = record.port,
                            serviceTypes = listOf(record.serviceType),
                            txtRecords = record.txt.joinToString("\n") { (key, value) -> "$key=$value" }
                        )
                    )
                }
            }
            DiagnosticsEngine.log(
                traceId,
                "mdns",
                "The engine could not listen; falling back to NsdManager",
                mapOf("reason" to heard.reason)
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            DiagnosticsEngine.log(
                traceId,
                "mdns",
                "The engine's mDNS listener failed; falling back to NsdManager",
                mapOf("error" to (error.message ?: error.javaClass.simpleName))
            )
        } finally {
            runCatching { multicastLock?.release() }
        }
        return discoverWithNsdManager(context, plan, traceId)
    }

    private fun acquireMulticastLock(context: Context): WifiManager.MulticastLock? = runCatching {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        wifi?.createMulticastLock("tolbaprint-mdns")?.apply {
            setReferenceCounted(false)
            acquire()
        }
    }.getOrNull()

    private suspend fun discoverWithNsdManager(
        context: Context,
        plan: RustNetBridge.MdnsPlan,
        traceId: String
    ): List<PrinterDevice> {
        val nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
        if (nsdManager == null) {
            DiagnosticsEngine.log(traceId, "mdns", "NsdManager unavailable on this device")
            return emptyList()
        }

        val runId = RustNetBridge.mdnsBegin()
        // The platform objects, under the index the engine gave each new announcement. The lock
        // keeps "ask the engine, then store" and "take the next index, then read" from
        // interleaving across the platform's callback threads.
        val infos = ConcurrentHashMap<Int, NsdServiceInfo>()
        val lock = Any()
        val listeners = mutableListOf<Pair<String, NsdManager.DiscoveryListener>>()

        try {
            plan.serviceTypes.forEach { type ->
                val listener = startDiscovery(nsdManager, type, runId, infos, lock, traceId)
                if (listener != null) listeners += type to listener
            }

            // Phase 1: collect advertisements for the engine's discovery window. Phase 2 resolves
            // them within the remaining budget, keeping the overall hard deadline.
            delay(plan.discoveryWindowMs.toLong())

            val foundCount = RustNetBridge.mdnsFoundCount(runId)
            if (foundCount == 0) {
                DiagnosticsEngine.log(traceId, "mdns", "No mDNS printer services found", mapOf("types" to plan.serviceTypes.size.toString()))
                return emptyList()
            }

            withTimeoutOrNull(plan.resolveBudgetMs.toLong()) {
                while (true) {
                    val info = synchronized(lock) {
                        val index = RustNetBridge.mdnsNextToResolve(runId)
                        if (index < 0) null else infos[index]
                    } ?: break
                    resolveService(nsdManager, info, runId, plan.resolveAttemptMs, traceId)
                }
            }
            // withTimeoutOrNull may cut the loop mid-way; everything already resolved is kept.
            val services = RustNetBridge.mdnsFinish(runId)
            DiagnosticsEngine.log(
                traceId,
                "mdns",
                "Resolved mDNS services",
                mapOf("found" to foundCount.toString(), "services" to services.size.toString())
            )
            return services.map { MdnsParsing.toPrinterDevice(it) }
        } finally {
            // Frees the engine's run on every exit (cancellation and errors too), so the next
            // discovery is not refused. Late callbacks from the stopped listeners carry this id
            // and the engine ignores them once it has ended.
            RustNetBridge.mdnsEnd(runId)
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
        runId: Long,
        infos: ConcurrentHashMap<Int, NsdServiceInfo>,
        lock: Any,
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
                synchronized(lock) {
                    val index = RustNetBridge.mdnsOffer(runId, serviceInfo.serviceName, serviceInfo.serviceType)
                    if (index >= 0) {
                        infos[index] = serviceInfo
                        android.util.Log.d("MdnsDiscovery", "mDNS service found: ${serviceInfo.serviceName} (#$index)")
                    }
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
        runId: Long,
        timeoutMs: Int,
        traceId: String
    ) {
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
            return
        }
        runCatching { resolvedInfo.handToEngine(runId) }.onFailure { error ->
            DiagnosticsEngine.log(
                traceId,
                "mdns",
                "Failed to read resolved service",
                mapOf("service" to info.serviceName, "error" to (error.message ?: error.javaClass.simpleName))
            )
        }
    }

    /** Reads the platform's fields as they are and gives them to the engine; nothing is decided here. */
    private fun NsdServiceInfo.handToEngine(runId: Long) {
        val host = runCatching { host?.hostAddress }.getOrNull().orEmpty()
        val attributes = runCatching { attributes }.getOrElse { emptyMap() }
            .map { (key, value) -> key to value?.toString(Charsets.UTF_8)?.trim().orEmpty() }
        RustNetBridge.mdnsResolved(
            runId = runId,
            serviceName = runCatching { serviceName }.getOrNull().orEmpty(),
            serviceType = runCatching { serviceType }.getOrNull().orEmpty(),
            hostAddress = host,
            port = runCatching { port }.getOrDefault(0),
            txt = attributes
        )
    }
}
