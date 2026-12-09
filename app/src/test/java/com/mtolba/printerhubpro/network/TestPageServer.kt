package com.mtolba.printerhubpro.network

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * A page server for the tests in this package.
 *
 * It exists because `com.sun.net.httpserver` does not: that class lives in the JDK's `jdk.httpserver`
 * module, which is not on Android's unit-test compile classpath, so a test that imports it fails to
 * compile and takes the whole source set with it - the job then reports "0 tests executed" rather than
 * naming the import. This serves the same three things those tests need and nothing more: a path that
 * answers with a status and a body, a path that stalls before answering, and a port a test can point a
 * URL at.
 *
 * The call sites keep the shape they had, so what each test proves is unchanged:
 *
 *     val server = TestPageServer.create(InetSocketAddress("127.0.0.1", 0))
 *     server.createContext("/printer") { exchange ->
 *         val bytes = body.toByteArray()
 *         exchange.sendResponseHeaders(200, bytes.size.toLong())
 *         exchange.responseBody.use { it.write(bytes) }
 *     }
 *     server.start()
 *     ... "http://127.0.0.1:${server.address.port}/printer" ...
 *     server.stop(0)
 *
 * One request per connection, `Connection: close`, which is what these tests' HttpURLConnection clients
 * do anyway. `executor` is kept as an assignable property only so a call site that sets it to null still
 * reads the same; every connection gets its own thread.
 */
class TestPageServer private constructor(private val socket: ServerSocket) : Closeable {

    /** What a handler writes to: the status line and headers first, then the body, then close. */
    class Exchange(private val out: OutputStream) {
        private var sentHeaders = false

        fun sendResponseHeaders(status: Int, responseLength: Long) {
            if (sentHeaders) return
            sentHeaders = true
            val text = "HTTP/1.1 $status ${reason(status)}\r\n" +
                "Content-Length: ${if (responseLength < 0) 0 else responseLength}\r\n" +
                "Content-Type: text/html; charset=utf-8\r\n" +
                "Connection: close\r\n\r\n"
            out.write(text.toByteArray())
            out.flush()
        }

        val responseBody: OutputStream
            get() = out

        private fun reason(status: Int): String = when (status) {
            200 -> "OK"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            500 -> "Internal Server Error"
            else -> "Status"
        }
    }

    private val contexts = linkedMapOf<String, (Exchange) -> Unit>()
    private var running = false

    /**
     * How many requests this server actually parsed. A test asserts it is above zero wherever it expects
     * a fetch: a server that opens and serves nothing, with a code path under test that also did nothing,
     * is a pass for the wrong reason.
     */
    @Volatile
    var servedRequests: Int = 0
        private set

    /** Kept so a call site that clears it still compiles; every connection is served on its own thread. */
    var executor: Any? = null

    val address: InetSocketAddress
        get() = InetSocketAddress(socket.inetAddress, socket.localPort)

    fun createContext(path: String, handler: (Exchange) -> Unit) {
        contexts[path] = handler
    }

    fun start() {
        if (running) return
        running = true
        thread(isDaemon = true, name = "test-page-server") {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (_: Exception) {
                    return@thread
                }
                thread(isDaemon = true, name = "test-page-conn") { serve(client) }
            }
        }
    }

    private fun serve(client: Socket) {
        try {
            client.use { connection ->
                val path = requestPath(connection.getInputStream()) ?: return
                servedRequests += 1
                val handler = contexts[path] ?: contexts["/"] ?: return
                handler(Exchange(connection.getOutputStream()))
                connection.getOutputStream().flush()
            }
        } catch (_: Exception) {
            // A test's client closing early is not a failure of the server.
        }
    }

    /** The path of the request line, with any query string dropped, or null when nothing was read. */
    private fun requestPath(input: InputStream): String? {
        val head = ByteArrayOutputStream()
        var previous = -1
        while (true) {
            val next = input.read()
            if (next < 0) break
            head.write(next)
            if (previous == '\r'.code && next == '\n'.code) break
            previous = next
        }
        val line = head.toString("UTF-8")
        val requestLine = line.substringBefore("\r\n").trim()
        if (requestLine.isEmpty()) return null
        val target = requestLine.split(' ').getOrNull(1) ?: return null
        return target.substringBefore('?')
    }

    fun stop(delaySeconds: Int) {
        running = false
        try {
            socket.close()
        } catch (_: Exception) {
            // already closed
        }
    }

    override fun close() = stop(0)

    companion object {
        /** A server bound to [bind], on a free port, not yet started. */
        fun create(bind: InetSocketAddress): TestPageServer =
            TestPageServer(ServerSocket(bind.port, 50, bind.address ?: InetAddress.getByName("127.0.0.1")))
    }
}
