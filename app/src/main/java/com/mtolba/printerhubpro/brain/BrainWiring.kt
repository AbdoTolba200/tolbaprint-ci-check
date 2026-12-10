package com.mtolba.printerhubpro.brain

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.mtolba.printerhubpro.brain.cloud.CloudProvider
import com.mtolba.printerhubpro.brain.cloud.ConsentAwareMemoryStore
import com.mtolba.printerhubpro.brain.memory.BrainMemoryFactory
import com.mtolba.printerhubpro.repo.PrinterRepository

/** What the print flow needs: the router, and the history source for [com.mtolba.printerhubpro.printing.PrintFlowController.suggestSettings]. */
class BrainHandles(val router: BrainRouter, val history: PrintHistorySource)

/**
 * Builds the router once per owner (hold the result in a `by lazy`). Order inside the router stays
 * rules, then the local provider, then cloud. There is no on-device model in this build, so [local]
 * and [localText] are null and the router goes rules, then cloud, and silently falls back to rules.
 *
 * The router-level gate below is a placeholder that rejects everything. Every real call passes its
 * own gate built from the live printer state (see PrintFlowController.suggestSettings), so nothing
 * can reach the UI through the default.
 */
object BrainWiring {
    fun create(
        context: Context,
        repo: PrinterRepository,
        /** AppSettings.aiEnabled at call time. Read live, not captured. */
        aiEnabled: () -> Boolean,
        /** AppSettings.aiProviderId at call time. Read live, not captured. */
        aiProviderId: () -> String,
        /** Local provider, or null. Nothing supplies one today; a local source can take this slot. */
        local: DecisionProvider? = null,
        /** True when the on-device model is loaded and can answer now. Ignored when [local] is null. */
        localReady: () -> Boolean = { false },
        /** On-device reader for the user's typed request. There is no cloud counterpart. */
        localText: LocalTextProvider? = null,
        budgets: Budgets = Budgets()
    ): BrainHandles {
        val app = context.applicationContext
        val env = object : RouterEnv {
            override fun nowMs(): Long = System.currentTimeMillis()
            override fun networkAvailable(): Boolean = isOnline(app)
            override fun localModelReady(): Boolean = local != null && localReady()
        }
        val gateway = repo.createCloudGateway(
            isEnabled = aiEnabled,
            activeProviderId = { aiProviderId().trim() },
            isOnline = { env.networkAvailable() }
        )
        val handles = BrainMemoryFactory.get(app)
        val memory = ConsentAwareMemoryStore(handles.memory, repo.cloudConsent)
        val router = BrainRouter(
            rules = RulesProvider(),
            local = local,
            cloud = CloudProvider(gateway),
            gate = SuggestionGate { _, _ -> null },
            consent = repo.cloudConsent,
            memory = memory,
            env = env,
            budgets = budgets,
            localText = localText,
            // The cloud is never asked to classify a document: the file's kind is decided on the device.
            cloudEligible = setOf(TaskType.SUGGEST_SETTINGS, TaskType.EXPLAIN_FAULT)
        )
        return BrainHandles(router, handles.memory)
    }

    private fun isOnline(context: Context): Boolean = try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (e: RuntimeException) {
        false
    }
}
