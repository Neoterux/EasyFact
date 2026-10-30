/*
 * Copyright (C) 2026 the EasyFact contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.neoterux.easyfact.data.remote

import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * A one-thread HTTP responder on the loopback interface, so a probe test never touches a network.
 *
 * Every request head it reads is recorded, with the number of bytes that followed the head ([RecordedRequest.extraBytes]).
 * [Behaviour] decides what happens after the head is read; [Behaviour.PlainFirst] writes before reading, for a
 * client that speaks a binary protocol first. Threads are daemons and [close] unblocks them.
 */
internal class LoopbackResponder(private val behaviour: Behaviour) : Closeable {

    /** What the responder does with an accepted connection. */
    fun interface Behaviour {
        /** Handles [socket]; [read] reads and records the request head and returns it. */
        fun handle(socket: Socket, read: () -> RecordedRequest)
    }

    /** One request head as it arrived, and the count of bytes that followed it. */
    data class RecordedRequest(val head: String, val extraBytes: Int) {
        val requestLine: String get() = head.lineSequence().first()

        fun header(name: String): String? = head.lineSequence().drop(1)
            .firstOrNull { it.startsWith("$name:", ignoreCase = true) }
            ?.substringAfter(':')?.trim()
    }

    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    private val open = CopyOnWriteArrayList<Socket>()

    /** Every request head read so far, oldest first. */
    val requests = CopyOnWriteArrayList<RecordedRequest>()

    val port: Int get() = server.localPort

    /** A URL on this responder, with [path] as given. */
    fun url(path: String, scheme: String = "http"): URL = URL("$scheme://127.0.0.1:$port$path")

    private val acceptor = thread(isDaemon = true, name = "loopback-responder") {
        while (!server.isClosed) {
            val socket = try {
                server.accept()
            } catch (_: java.io.IOException) {
                break
            }
            open += socket
            thread(isDaemon = true, name = "loopback-connection") {
                try {
                    behaviour.handle(socket) { readHead(socket) }
                } catch (_: java.io.IOException) {
                    // The client went away; nothing to record.
                } finally {
                    if (behaviour !== NEVER_CLOSES) socket.close()
                }
            }
        }
    }

    private fun readHead(socket: Socket): RecordedRequest {
        val input = socket.getInputStream()
        val buffer = StringBuilder()
        while (!buffer.endsWith("\r\n\r\n")) {
            val next = input.read()
            if (next < 0) break
            buffer.append(next.toChar())
        }
        val request = RecordedRequest(buffer.toString().trimEnd(), input.available())
        requests += request
        return request
    }

    override fun close() {
        server.close()
        open.forEach { runCatching { it.close() } }
        acceptor.join(2_000)
    }

    companion object {
        private val NEVER_CLOSES = Behaviour { _, read -> read(); Thread.sleep(60_000) }

        /** Reads the head, writes [raw] verbatim and closes. */
        fun canned(raw: String): LoopbackResponder = LoopbackResponder { socket, read ->
            read()
            socket.getOutputStream().apply {
                write(raw.toByteArray(Charsets.ISO_8859_1))
                flush()
            }
        }

        /** As [canned], after waiting [delayMillis] milliseconds. */
        fun delayed(delayMillis: Long, raw: String): LoopbackResponder = LoopbackResponder { socket, read ->
            read()
            Thread.sleep(delayMillis)
            socket.getOutputStream().apply {
                write(raw.toByteArray(Charsets.ISO_8859_1))
                flush()
            }
        }

        /** Reads the head and never answers, until closed. */
        fun silent(): LoopbackResponder = LoopbackResponder(NEVER_CLOSES)

        /** Writes [raw] at once without reading, then closes: what a plain server says to a TLS client. */
        fun plainFirst(raw: String): LoopbackResponder = LoopbackResponder { socket, _ ->
            socket.getOutputStream().apply {
                write(raw.toByteArray(Charsets.ISO_8859_1))
                flush()
            }
            Thread.sleep(200)
        }

        /** A syntactically complete response with `Connection: close`; [headers] are written after the status line. */
        fun response(status: String, vararg headers: String): String =
            "HTTP/1.1 $status\r\n" + headers.joinToString("") { "$it\r\n" } + "Content-Length: 0\r\nConnection: close\r\n\r\n"
    }
}
