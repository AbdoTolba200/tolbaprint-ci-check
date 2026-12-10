package com.mtolba.printerhubpro.harness

import android.content.Context
import android.os.Looper
import com.mtolba.printerhubpro.FlutterFrontendActivity
import com.mtolba.printerhubpro.flutter.FlutterUiBridgeContract
import com.mtolba.printerhubpro.repo.PrinterRepository
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.embedding.engine.FlutterEngineCache
import io.flutter.embedding.engine.dart.DartExecutor
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.StandardMethodCodec
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.mockito.Mockito
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController

/**
 * Boots the REAL [FlutterFrontendActivity] under Robolectric and drives its REAL MethodChannel handler.
 *
 * Read against AbdoTolba200/TolbaPrint at 94f7779d. Line numbers below are that sha's; the branch moves fast, so
 * re-read them before trusting one.
 *
 * Nothing here reads source text, and nothing here stands in for the thing under test: the activity, the handler,
 * the repository and the database are the production ones. Only the Flutter engine is a mock, because the engine is
 * what the JVM cannot have (it loads libflutter.so).
 *
 * How the activity is booted, in the order tried:
 *
 *  1. CACHED ENGINE. A mock [FlutterEngine] goes into [FlutterEngineCache] and the activity is launched with
 *     [FlutterActivity.CachedEngineIntentBuilder]. This is the route Flutter documents for add-to-app hosts, and it
 *     is how this app already ships (`implementation project(':flutter')`). FlutterActivity's own onCreate then takes
 *     the engine from the cache instead of constructing one, and calls the app's
 *     `configureFlutterEngine(engine)` override, which is where the bridge channel is registered.
 *     If the engine were built by the framework instead, that path loads libflutter.so and the JVM run dies with
 *     UnsatisfiedLinkError. That failure is caught and reported, never hidden.
 *
 *  2. ATTACH-ONLY. If (1) fails, the activity is attached without running onCreate (onCreate is what builds the
 *     engine and the FlutterView), and `configureFlutterEngine(engine)` is called directly. It needs
 *     ActivityController's attach step, whose signature differs across Robolectric versions, so it is found by
 *     reflection over the declared methods named "attach".
 *
 * If both fail, [start] throws an IllegalStateException carrying both causes: at that point the activity genuinely
 * cannot be constructed in this environment, and the answer is a production seam, not a cleverer mock.
 *
 * Calls: [invoke] encodes the arguments with [StandardMethodCodec] exactly as the engine would, hands the bytes to
 * the recorded BinaryMessageHandler, and decodes the reply bytes with the same codec. So arguments reach the handler
 * decoded the way Dart's map is decoded, and the reply is what Dart would actually receive.
 *
 * WHAT THIS CANNOT DO - three limits, and why the fixtures are shaped the way they are
 *
 * 1. The JVM has no libflutter.so. Anything that lets FlutterActivity build its own engine dies with
 *    UnsatisfiedLinkError, which is why route 1 supplies a cached engine and route 2 never runs onCreate.
 *
 * 2. RustNetBridge is JNI over printer_core. PrinterRepository.getNetworkTrust() calls
 *    RustNetBridge.evaluateNetworkTrust with no runCatching (PrinterRepository.kt:2119-2126), so ANY repository
 *    call that gets past the private-LAN check throws on the JVM. That is why the 51.15 fixture in
 *    FrontendChannelReachTest seeds 203.0.113.9: verifyDevice refuses that address with NOT_ON_PRIVATE_LAN
 *    (PrinterRepository.kt:2207) before any probe, so the branch is exercised without the engine. The test asserts
 *    that precondition explicitly, so a future change cannot quietly turn it into a native run. Any handler whose
 *    path reaches the engine belongs in androidTest, not here.
 *
 * 3. Robolectric 4.13 ships no PdfRenderer shadow - RecoveryReachTest's own header already records this and stops at
 *    PREPARE_FAILED - so anything that counts PDF pages cannot run. Legacy graphics may also fail to produce a real
 *    PNG for CopyDocumentComposer, which is why the copy op is not covered here.
 *
 * The activity's repository is `private val repo by lazy { PrinterRepository(applicationContext) }`, a concrete class
 * with no injection point. Rather than edit production code, the harness installs a Mockito spy over a REAL
 * [PrinterRepository] into the lazy's backing field before the activity ever touches it. A spy is not a fake: every
 * call still runs the real implementation against the real database, so a test can assert both the call
 * (verify) and its effect (the row), and a handler whose body is emptied fails both.
 */
class FrontendChannelHarness private constructor(
    val activity: FlutterFrontendActivity,
    /** The repository the activity is using: a spy over a real one, so calls can be verified. */
    val repo: PrinterRepository,
    private val handlers: MutableMap<String, BinaryMessenger.BinaryMessageHandler>,
    /**
     * The handler this harness's own messenger recorded when it booted the activity.
     *
     * [invoke] refuses to call any other one. A reply from a handler this harness did not install is a
     * reply from a repository it never stubbed, and that does not read as a wiring fault - it reads as
     * the code under test answering wrongly, which is how one run of this suite passed and the next
     * answered flutter_bridge_error on the same code.
     */
    private val installedHandler: BinaryMessenger.BinaryMessageHandler
) {

    sealed class Reply {
        data class Success(val value: Any?) : Reply()
        data class Error(val code: String, val message: String?, val details: Any?) : Reply()

        /** The handler answered notImplemented: the method name matched no branch. */
        object NotImplemented : Reply()
    }

    private val codec = StandardMethodCodec.INSTANCE

    /**
     * Invoke one bridge method exactly as Dart would and wait for the reply.
     *
     * respondAsync hops to Dispatchers.IO and comes back to the main looper, so the main looper is pumped while
     * waiting. Without that pump the reply is posted but never delivered and every test would time out.
     */
    fun invoke(method: String, arguments: Any? = null, timeoutMs: Long = 15_000): Reply {
        val handler = handlers[FlutterUiBridgeContract.CHANNEL]
            ?: error("the activity registered no handler on ${FlutterUiBridgeContract.CHANNEL}")
        check(handler === installedHandler) {
            "a different handler answers on ${FlutterUiBridgeContract.CHANNEL}: this harness installed " +
                "$installedHandler when it booted the activity and the channel holds $handler now. " +
                "That handler closes over another repository, so this call would run against one this " +
                "test never stubbed and its reply would be a real answer to a question nobody asked."
        }
        val message = codec.encodeMethodCall(MethodCall(method, arguments)).also { it.rewind() }
        val latch = CountDownLatch(1)
        var raw: ByteBuffer? = null
        handler.onMessage(message) { reply ->
            raw = reply
            latch.countDown()
        }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (!latch.await(10, TimeUnit.MILLISECONDS)) {
            shadowOf(Looper.getMainLooper()).idle()
            check(System.nanoTime() < deadline) {
                "no reply to $method within ${timeoutMs}ms - the handler ran but never answered"
            }
        }
        shadowOf(Looper.getMainLooper()).idle()
        val buffer = raw
        // notImplemented is delivered as a null reply.
        if (buffer == null || buffer.capacity() == 0) return Reply.NotImplemented
        buffer.rewind()
        return try {
            Reply.Success(codec.decodeEnvelope(buffer))
        } catch (e: io.flutter.plugin.common.FlutterException) {
            Reply.Error(e.code, e.message, e.details)
        }
    }

    companion object {
        private const val CACHED_ENGINE_ID = "frontend-channel-harness"

        /**
         * Boot the activity with a spy over a real repository.
         *
         * @param context the Robolectric target context (InstrumentationRegistry.getInstrumentation().targetContext)
         */
        fun start(context: Context): FrontendChannelHarness {
            // The engine cache is process-wide and outlives the test that filled it. An entry left
            // behind by an earlier harness would be handed to this activity, and its messenger would
            // answer with the handler that earlier harness installed - a handler closed over a
            // repository this test never stubbed.
            FlutterEngineCache.getInstance().remove(CACHED_ENGINE_ID)
            val handlers = LinkedHashMap<String, BinaryMessenger.BinaryMessageHandler>()
            val messenger = RecordingMessenger(handlers)
            // Deep stubs so the engine's control surfaces are mocks too, without naming their nested types here.
            val engine = mock<FlutterEngine>(defaultAnswer = Mockito.RETURNS_DEEP_STUBS)
            val executor = mock<DartExecutor>()
            whenever(engine.dartExecutor).thenReturn(executor)
            whenever(executor.binaryMessenger).thenReturn(messenger)

            val real = PrinterRepository(context)
            val spy = Mockito.spy(real)

            val failure = StringBuilder()
            val activity = try {
                startWithCachedEngine(context, engine, spy)
            } catch (first: Throwable) {
                failure.append("cached-engine route: ").append(first).append('\n')
                handlers.clear()
                try {
                    startAttachOnly(engine, spy)
                } catch (second: Throwable) {
                    failure.append("attach-only route: ").append(second).append('\n')
                    throw IllegalStateException(
                        "FlutterFrontendActivity could not be booted under Robolectric, so no channel test can run.\n" +
                            failure +
                            "This is a real limit of the JVM environment, not a test bug. Report it; do not weaken the test.",
                        second
                    )
                }
            }
            val handler = handlers[FlutterUiBridgeContract.CHANNEL]
                ?: error("the activity ran but registered no handler on ${FlutterUiBridgeContract.CHANNEL}")
            // The activity must be using the repository installed above. Without this, a lazy that was
            // read before installRepo, or a second activity, would answer every call with a real
            // repository and the only symptom would be wrong replies inside individual tests.
            val installedRepo = repositoryOf(activity)
            check(installedRepo === spy) {
                "the activity's repository is not the one this harness installed: installed $spy, the " +
                    "activity holds $installedRepo. Every stubbed call would have run against " +
                    "$installedRepo instead, so the reply this test asserts is not the one it set up."
            }
            return FrontendChannelHarness(activity, spy, handlers, handler)
        }

        fun stop() {
            FlutterEngineCache.getInstance().remove(CACHED_ENGINE_ID)
        }

        /** Route 1: launch with a cached engine so FlutterActivity never builds a native one. */
        private fun startWithCachedEngine(
            context: Context,
            engine: FlutterEngine,
            repo: PrinterRepository
        ): FlutterFrontendActivity {
            FlutterEngineCache.getInstance().put(CACHED_ENGINE_ID, engine)
            val intent = FlutterActivity
                .CachedEngineIntentBuilder(FlutterFrontendActivity::class.java, CACHED_ENGINE_ID)
                .destroyEngineWithActivity(false)
                .build(context)
            val controller = Robolectric.buildActivity(FlutterFrontendActivity::class.java, intent)
            // The repository is swapped before onCreate, because configureFlutterEngine (called from onCreate)
            // hands it to BrainUiAdapter.install and every handler uses it from that point on.
            installRepo(controller.get(), repo)
            return controller.create().get()
        }

        /** Route 2: attach without onCreate, then configure the engine directly. */
        private fun startAttachOnly(engine: FlutterEngine, repo: PrinterRepository): FlutterFrontendActivity {
            val controller = Robolectric.buildActivity(FlutterFrontendActivity::class.java)
            attach(controller)
            val activity = controller.get()
            installRepo(activity, repo)
            activity.configureFlutterEngine(engine)
            return activity
        }

        /**
         * Run ActivityController's attach step without running onCreate. Its name and arity are not stable across
         * Robolectric versions, so the method is located by name and invoked with nulls.
         */
        private fun attach(controller: ActivityController<*>) {
            val candidates = ActivityController::class.java.declaredMethods
                .filter { it.name == "attach" }
                .sortedBy { it.parameterCount }
            require(candidates.isNotEmpty()) { "this Robolectric's ActivityController has no attach method" }
            val method = candidates.first()
            method.isAccessible = true
            method.invoke(controller, *arrayOfNulls<Any?>(method.parameterCount))
        }

        /**
         * Replace `private val repo by lazy { ... }` with the given repository. Kotlin stores the lazy in the
         * backing field `repo$delegate`; setting it before the lazy is first read means the activity only ever sees
         * the spy.
         */
        private fun installRepo(activity: FlutterFrontendActivity, repo: PrinterRepository) {
            val field = FlutterFrontendActivity::class.java.getDeclaredField("repo\$delegate")
            field.isAccessible = true
            field.set(activity, lazyOf(repo))
        }

        /**
         * The repository the activity is actually using, read the same way [installRepo] writes it.
         *
         * Reading the delegate resolves the lazy, which is safe here and only here: the activity has been
         * created and every handler is installed, so nothing can change which repository it uses after
         * this point.
         */
        private fun repositoryOf(activity: FlutterFrontendActivity): PrinterRepository {
            val field = FlutterFrontendActivity::class.java.getDeclaredField("repo\$delegate")
            field.isAccessible = true
            return (field.get(activity) as Lazy<*>).value as PrinterRepository
        }
    }

    /** A BinaryMessenger that keeps whatever handler MethodChannel.setMethodCallHandler installs. */
    private class RecordingMessenger(
        private val handlers: MutableMap<String, BinaryMessenger.BinaryMessageHandler>
    ) : BinaryMessenger {
        override fun send(channel: String, message: ByteBuffer?) = Unit
        override fun send(channel: String, message: ByteBuffer?, callback: BinaryMessenger.BinaryReply?) = Unit
        override fun setMessageHandler(channel: String, handler: BinaryMessenger.BinaryMessageHandler?) {
            if (handler == null) handlers.remove(channel) else handlers[channel] = handler
        }
    }
}
