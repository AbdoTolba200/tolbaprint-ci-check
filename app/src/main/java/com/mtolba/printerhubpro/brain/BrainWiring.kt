package com.mtolba.printerhubpro.brain

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.mtolba.printerhubpro.brain.cloud.CloudProvider
import com.mtolba.printerhubpro.brain.cloud.ConsentAwareMemoryStore
import com.mtolba.printerhubpro.brain.local.BrainTaskCodec
import com.mtolba.printerhubpro.brain.local.LocalModelFactory
import com.mtolba.printerhubpro.brain.local.LocalModelProvider
import com.mtolba.printerhubpro.brain.local.LocalModelRuntime
import com.mtolba.printerhubpro.brain.local.LocalTextInterpreter
import com.mtolba.printerhubpro.brain.local.ModelState
import com.mtolba.printerhubpro.brain.memory.BrainMemoryFactory
import com.mtolba.printerhubpro.repo.PrinterRepository

/** What the print flow needs: the router, and the history source for [com.mtolba.printerhubpro.printing.PrintFlowController.suggestSettings]. */
class BrainHandles(val router: BrainRouter, val history: PrintHistorySource)

/** The on-device model pieces (Team 2) as the router wants them. */
class LocalModelHandles(
    val runtime: LocalModelRuntime,
    val provider: DecisionProvider,
    val text: LocalTextProvider
) {
    fun ready(): Boolean = runtime.state.value == ModelState.Ready
}

/**
 * Builds the router once per owner (hold the result in a `by lazy`). Order inside the router stays
 * rules, then on-device model, then cloud. With no [local] provider (no -PenableLlm build, or no
 * model on the device) the router goes rules, then cloud, and silently falls back to rules.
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
        /** On-device provider, or null. Build it only when -PenableLlm is on. */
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

    /**
     * Builds the on-device model runtime once, starts loading it in the background and frees it on memory
     * pressure. Safe in a build without -PenableLlm or without a packaged model: the runtime then never reaches
     * Ready, [LocalModelHandles.ready] stays false, and the router answers from rules (and cloud when allowed).
     * Call once per process (BrainUiAdapter.install does).
     */
    fun localModel(context: Context): LocalModelHandles {
        val app = context.applicationContext
        val runtime = LocalModelFactory.create(app)
        runtime.startLoad()
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
                    runtime.unloadIfIdle()
                }
            }

            override fun onLowMemory() {
                runtime.unloadIfIdle()
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit
        })
        return LocalModelHandles(runtime, LocalModelProvider(runtime, BrainTaskCodec()), LocalTextInterpreter(runtime))
    }

    private fun isOnline(context: Context): Boolean = try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (e: RuntimeException) {
        false
    }
}
