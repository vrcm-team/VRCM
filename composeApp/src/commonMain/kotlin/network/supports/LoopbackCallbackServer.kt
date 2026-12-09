package io.github.vrcmteam.vrcm.network.supports

import io.ktor.http.parseQueryString
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.ServerSocket
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readUTF8Line
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/** What the login flow decided about one browser request that reached the callback path. */
internal sealed interface CallbackDecision<out T> {
    /** The genuine callback: stop listening, show [page], and hand [value] to the flow. */
    data class Accept<T>(val value: T, val page: String) : CallbackDecision<T>

    /** The provider reported a failure (for example the user cancelled): stop listening and throw [error]. */
    data class Reject(val error: Throwable, val page: String) : CallbackDecision<Nothing>

    /** Not this login's callback (wrong state, missing fields): leave the login pending. */
    data object Ignore : CallbackDecision<Nothing>
}

/**
 * A one-shot HTTP server on 127.0.0.1 that receives the browser redirect of a third-party login.
 * Only the loopback interface is bound, so other devices on the network cannot reach it.
 * Requests for other paths or hosts and malformed requests are dropped without consuming the pending login.
 */
internal class LoopbackCallbackServer private constructor(
    private val selector: SelectorManager,
    private val server: ServerSocket,
) : AutoCloseable {
    val port: Int = (server.localAddress as InetSocketAddress).port

    /** The Host header a genuine redirect to this server carries. */
    val authority: String = "$LOOPBACK_HOST:$port"

    /**
     * Accepts connections until [decide] returns [CallbackDecision.Accept] or [CallbackDecision.Reject]
     * for a GET request to [path]. Each connection gets a few seconds to send its request line and headers.
     * With [returnUrl] the browser is redirected there (back into the app) instead of showing the result page.
     */
    suspend fun <T> receive(
        path: String,
        returnUrl: String?,
        decide: (Map<String, String>) -> CallbackDecision<T>,
    ): T {
        while (true) {
            val socket = server.accept()
            try {
                val query = readCallbackQueryOrNull(socket, path) ?: continue
                when (val decision = decide(query)) {
                    is CallbackDecision.Accept -> {
                        reply(socket, decision.page, returnUrl)
                        return decision.value
                    }
                    is CallbackDecision.Reject -> {
                        reply(socket, decision.page, returnUrl)
                        throw decision.error
                    }
                    CallbackDecision.Ignore -> Unit
                }
            } finally {
                socket.close()
            }
        }
    }

    /** Unrelated clients must not end the login, so any read failure only drops that connection. */
    private suspend fun readCallbackQueryOrNull(socket: Socket, path: String): Map<String, String>? = try {
        withTimeoutOrNull(REQUEST_TIMEOUT) { readCallbackQuery(socket.openReadChannel(), path) }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        null
    }

    /** Returns the query of a well-formed `GET [path]` request addressed to this server, otherwise null. */
    private suspend fun readCallbackQuery(input: ByteReadChannel, path: String): Map<String, String>? {
        val requestLine = input.readUTF8Line(MAX_HEADER_BYTES) ?: return null
        var headerBytes = requestLine.length
        var host: String? = null
        while (true) {
            val line = input.readUTF8Line(MAX_HEADER_BYTES) ?: return null
            if (line.isEmpty()) break
            headerBytes += line.length
            if (headerBytes > MAX_HEADER_BYTES) return null
            val name = line.substringBefore(':', missingDelimiterValue = "")
            if (name.equals("Host", ignoreCase = true)) {
                if (host != null) return null
                host = line.substringAfter(':').trim()
            }
        }
        if (!host.equals(authority, ignoreCase = true)) return null
        val parts = requestLine.split(' ')
        if (parts.size != 3 || parts[0] != "GET") return null
        val target = parts[1]
        if (!target.startsWith('/') || target.startsWith("//")) return null
        if (target.substringBefore('?') != path) return null
        val parameters = parseQueryString(target.substringAfter('?', missingDelimiterValue = ""))
        // A repeated key is ambiguous; treat the request as not ours.
        return parameters.entries().associate { (key, values) -> key to (values.singleOrNull() ?: return null) }
    }

    /** The login result does not depend on the browser reading the page, so write failures are ignored. */
    private suspend fun reply(socket: Socket, message: String, returnUrl: String?) = try {
        if (returnUrl == null) writePage(socket, message) else writeRedirect(socket, returnUrl)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
    }

    /** A server redirect continues the provider's redirect chain, so the browser may open the app without a tap. */
    private suspend fun writeRedirect(socket: Socket, location: String) {
        socket.openWriteChannel(autoFlush = true).writeStringUtf8(
            "HTTP/1.1 302 Found\r\n" +
                "Location: $location\r\n" +
                "Content-Length: 0\r\n" +
                "Cache-Control: no-store\r\n" +
                "Referrer-Policy: no-referrer\r\n" +
                "Connection: close\r\n\r\n"
        )
    }

    private suspend fun writePage(socket: Socket, message: String) {
        val body = """<!DOCTYPE html><html><head><meta charset="utf-8">""" +
            """<meta name="viewport" content="width=device-width,initial-scale=1"><title>VRCM</title></head>""" +
            """<body style="font-family:-apple-system,system-ui,sans-serif;text-align:center;padding:48px 24px">""" +
            "<p>${message.escapeHtml()}</p></body></html>"
        val length = body.encodeToByteArray().size
        socket.openWriteChannel(autoFlush = true).writeStringUtf8(
            "HTTP/1.1 200 OK\r\n" +
                "Content-Type: text/html; charset=utf-8\r\n" +
                "Content-Length: $length\r\n" +
                "Cache-Control: no-store\r\n" +
                "Referrer-Policy: no-referrer\r\n" +
                "Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'\r\n" +
                "Connection: close\r\n\r\n" +
                body
        )
    }

    override fun close() {
        server.close()
        selector.close()
    }

    companion object {
        private const val LOOPBACK_HOST = "127.0.0.1"
        private const val MAX_HEADER_BYTES = 8192
        private val REQUEST_TIMEOUT = 5.seconds

        /** Binds a free port on the loopback interface. */
        suspend fun start(): LoopbackCallbackServer {
            val selector = SelectorManager(Dispatchers.IO)
            return try {
                LoopbackCallbackServer(selector, aSocket(selector).tcp().bind(LOOPBACK_HOST, 0))
            } catch (error: Throwable) {
                selector.close()
                throw error
            }
        }
    }
}

private fun String.escapeHtml(): String =
    replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
