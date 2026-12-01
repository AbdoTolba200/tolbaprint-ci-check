package com.mtolba.printerhubpro.brain.local

import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

/** One short structured job for the model. Carries no user text beyond what the prompt needs. */
data class LocalTask(
    /** Stable job kind such as "suggest_settings". Used for budgets and metrics only. */
    val kind: String,
    val prompt: String,
    val grammar: String,
    val maxNewTokens: Int = 64,
    val budgetMs: Long = 2500,
) {
    // The prompt can contain the user's own words (on-device free text). Never print it.
    override fun toString(): String = "LocalTask(kind=$kind, redacted)"
}

data class InferMetrics(
    val promptTokens: Int,
    val newTokens: Int,
    val prefillMs: Long,
    val decodeMs: Long,
    val stop: StopReason,
)

sealed interface LocalOutcome {
    /** [complete] is false when generation stopped at the token cap (JSON is probably cut off). */
    data class Output(val text: String, val complete: Boolean, val metrics: InferMetrics) : LocalOutcome {
        override fun toString(): String = "Output(redacted, complete=$complete, $metrics)"
    }

    /** Model is not Ready. A load is started in the background when it makes sense. */
    data class Unavailable(val state: ModelState) : LocalOutcome

    /** Another job is running. The caller falls back immediately; jobs are never queued. */
    object Busy : LocalOutcome

    object TimedOut : LocalOutcome

    data class Error(val detail: String) : LocalOutcome
}

data class LocalModelConfig(
    val contextSize: Int = 4096,
    val threads: Int = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4),
    /** Extra time past the native deadline before the Kotlin side cancels. */
    val graceMs: Long = 400,
    /** How long to wait for a cancelled job to return before declaring the engine stuck. */
    val cancelWaitMs: Long = 1500,
)

/**
 * Owns the model lifecycle and runs one inference at a time.
 *
 * Threading: load and copy run on a dedicated background thread; inference runs on a second
 * dedicated thread. The caller's thread (UI or any coroutine) never blocks on either.
 * Everything fails closed: any problem yields a non-Output [LocalOutcome] and the router uses rules.
 */
/** The one thing the free-text reader needs from the runtime, so it can be tested without a model. */
interface LocalInference {
    suspend fun infer(task: LocalTask): LocalOutcome
}

class LocalModelRuntime(
    private val installer: ModelInstaller,
    private val engineFactory: () -> LlmEngine,
    private val config: LocalModelConfig = LocalModelConfig(),
) : LocalInference {
    private val lock = Any()
    private val _state = MutableStateFlow<ModelState>(ModelState.Absent)
    val state: StateFlow<ModelState> = _state

    private val loadExecutor: ExecutorService = Executors.newSingleThreadExecutor(daemon("tolba-llm-load"))
    private val inferExecutor: ExecutorService = Executors.newSingleThreadExecutor(daemon("tolba-llm-infer"))
    private val scope = CoroutineScope(SupervisorJob() + inferExecutor.asCoroutineDispatcher())
    private val inferMutex = Mutex()

    private var engine: LlmEngine? = null
    private var notPackaged = false
    private var closed = false

    @Volatile
    var lastLoadMs: Long = -1
        private set

    /** Starts copy + verify + load on the background thread. Idempotent. */
    fun startLoad() {
        synchronized(lock) {
            if (closed || notPackaged) return
            when (val s = _state.value) {
                ModelState.Loading, ModelState.Ready -> return
                is ModelState.Failed -> if (!s.retryable) return
                ModelState.Absent -> Unit
            }
            _state.value = ModelState.Loading
        }
        loadExecutor.execute { doLoad() }
    }

    /** Explicit retry after a retryable failure. */
    fun retry() {
        synchronized(lock) {
            val s = _state.value
            if (s is ModelState.Failed && s.retryable) _state.value = ModelState.Absent
        }
        startLoad()
    }

    private fun doLoad() {
        try {
            when (val r = installer.ensureInstalled()) {
                InstallResult.NotPackaged -> {
                    synchronized(lock) { notPackaged = true }
                    _state.value = ModelState.Absent
                }
                is InstallResult.Failure -> _state.value = ModelState.Failed(r.reason, r.detail)
                is InstallResult.Installed -> loadEngine(r)
            }
        } catch (e: UnsatisfiedLinkError) {
            _state.value = ModelState.Failed(FailReason.NATIVE_UNAVAILABLE, "native library missing")
        } catch (e: OutOfMemoryError) {
            _state.value = ModelState.Failed(FailReason.OUT_OF_MEMORY, "")
        } catch (e: Throwable) {
            _state.value = ModelState.Failed(FailReason.LOAD_FAILED, e.javaClass.simpleName)
        }
    }

    private fun loadEngine(r: InstallResult.Installed) {
        val e = engineFactory()
        try {
            val ms = e.load(r.file.absolutePath, config.contextSize.coerceAtMost(4096), config.threads)
            synchronized(lock) {
                if (closed) {
                    e.close()
                    return
                }
                engine = e
                lastLoadMs = ms
                _state.value = ModelState.Ready
            }
        } catch (t: Throwable) {
            runCatching { e.close() }
            throw if (t is LlmException) LlmLoadFailed(t) else t
        }
    }

    private class LlmLoadFailed(cause: Throwable) : RuntimeException(cause.javaClass.simpleName)

    /** Runs one job under its time budget. Never throws except [CancellationException]. */
    override suspend fun infer(task: LocalTask): LocalOutcome {
        val eng: LlmEngine? = synchronized(lock) { if (_state.value == ModelState.Ready) engine else null }
        if (eng == null) {
            startLoad()
            return LocalOutcome.Unavailable(_state.value)
        }
        if (!inferMutex.tryLock()) return LocalOutcome.Busy
        // unloadIfIdle may have freed the engine between the read above and the lock: look again under the lock.
        val stillLive = synchronized(lock) { _state.value == ModelState.Ready && engine === eng }
        if (!stillLive) {
            inferMutex.unlock()
            return LocalOutcome.Unavailable(_state.value)
        }
        val req = GenerationRequest(
            prompt = task.prompt,
            grammar = task.grammar,
            maxNewTokens = task.maxNewTokens.coerceIn(1, 256),
            budgetMs = task.budgetMs.coerceIn(100, 10_000),
        )
        // The job owns the mutex: if the caller goes away, the engine is still never used twice at once.
        val job = scope.async {
            try {
                Result.success(eng.generate(req))
            } catch (t: Throwable) {
                Result.failure(t)
            } finally {
                inferMutex.unlock()
                recoverIfStuck(eng)
            }
        }
        try {
            val res = withTimeoutOrNull(req.budgetMs + config.graceMs) { job.await() }
            if (res == null) {
                eng.cancel()
                val late = withTimeoutOrNull(config.cancelWaitMs) { job.await() }
                if (late == null) markStuck()
                return LocalOutcome.TimedOut
            }
            return res.fold(
                onSuccess = { toOutcome(it) },
                onFailure = { LocalOutcome.Error(it.javaClass.simpleName) },
            )
        } catch (c: CancellationException) {
            eng.cancel()
            throw c
        }
    }

    private fun toOutcome(g: GenerationResult): LocalOutcome {
        val m = InferMetrics(g.promptTokens, g.newTokens, g.prefillMs, g.decodeMs, g.stop)
        return when (g.stop) {
            StopReason.EOG, StopReason.JSON_CLOSED -> LocalOutcome.Output(g.text, true, m)
            StopReason.MAX_TOKENS -> LocalOutcome.Output(g.text, false, m)
            StopReason.DEADLINE, StopReason.CANCELLED -> LocalOutcome.TimedOut
            StopReason.CONTEXT_FULL, StopReason.ERROR -> LocalOutcome.Error(g.stop.name)
        }
    }

    /** A job that overran and was marked stuck has now returned, so the engine is usable again. */
    private fun recoverIfStuck(e: LlmEngine) {
        synchronized(lock) {
            val s = _state.value
            if (!closed && engine === e && s is ModelState.Failed && s.reason == FailReason.INFERENCE_STUCK) {
                _state.value = ModelState.Ready
            }
        }
    }

    private fun markStuck() {
        synchronized(lock) { _state.value = ModelState.Failed(FailReason.INFERENCE_STUCK, "") }
    }

    /**
     * Frees the model (about 0.7 GB mapped plus context) when idle, for example from
     * onTrimMemory. Returns false when a job is running. State goes back to Absent; the next
     * infer() starts a reload.
     */
    fun unloadIfIdle(): Boolean {
        if (!inferMutex.tryLock()) return false
        try {
            val e: LlmEngine?
            synchronized(lock) {
                e = engine
                engine = null
                if (_state.value == ModelState.Ready) _state.value = ModelState.Absent
            }
            e?.close()
            return true
        } finally {
            inferMutex.unlock()
        }
    }

    fun close() {
        val e: LlmEngine?
        synchronized(lock) {
            closed = true
            e = engine
            engine = null
            _state.value = ModelState.Absent
        }
        e?.cancel()
        scope.cancel()
        // Runs after any in-flight generate() on the single inference thread.
        inferExecutor.execute { runCatching { e?.close() } }
        inferExecutor.shutdown()
        loadExecutor.shutdown()
    }

    private fun daemon(name: String) = ThreadFactory { r -> Thread(r, name).apply { isDaemon = true } }
}
