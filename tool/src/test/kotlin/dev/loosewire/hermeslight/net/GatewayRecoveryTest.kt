/*
 * Copyright 2026 LooseWireDev
 *
 * Part of Hermes Light. Tests for heartbeat, sign-in retry ladders, and lifecycle recovery.
 */
package dev.loosewire.hermeslight.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GatewayRecoveryTest {
    @Test
    fun `manual disconnect also cancels the sign-in retry ladder`() =
        runBlocking {
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                TestWebSocketServer { ws, _ ->
                    ws.sendClose(4403, "rejected")
                    ws.pause(50)
                }.use { server ->
                    val listener = Recorder()
                    val gateway = Gateway(scope, listener, newHttpClient(), config(authDelays = listOf(300)))
                    gateway.connect(connection(server))
                    listener.awaitState { it is GatewayState.AuthFailed }
                    gateway.disconnect()
                    gateway.onNetworkAvailable()
                    gateway.onForeground(false)
                    gateway.onForeground(true)
                    Thread.sleep(350)
                    assertEquals(1, server.connectionCount)
                }
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `heartbeat and REST timeouts are configured on shared and isolated clients`() {
        for (client in listOf(defaultHttpClient(), newHttpClient())) {
            assertEquals(20_000L, client.pingIntervalMillis.toLong())
            assertEquals(10_000L, client.connectTimeoutMillis.toLong())
            assertEquals(20_000L, client.readTimeoutMillis.toLong())
            assertEquals(20_000L, client.writeTimeoutMillis.toLong())
        }
    }

    @Test
    fun `sign-in ladder is 30 60 120 then 300 repeating and saturates safely`() {
        val config = GatewayConfig()
        assertEquals(
            listOf(30_000L, 60_000L, 120_000L, 300_000L, 300_000L, 300_000L),
            (1..6).map { authRetryDelayMillis(config, it) },
        )
        assertEquals(300_000L, authRetryDelayMillis(config, Int.MAX_VALUE))
    }

    @Test
    fun `sign-in rejection follows the slow ladder and re-runs the provider each dial`() =
        runBlocking {
            val dials = AtomicInteger()
            val server =
                TestWebSocketServer(connections = 6) { ws, index ->
                    ws.sendClose(if (index % 2 == 0) 4403 else 4401, "rejected")
                    ws.pause(50)
                }
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                server.use {
                    val listener = Recorder()
                    val gateway = Gateway(scope, listener, newHttpClient(), config())
                    gateway.connect(
                        connection(server) {
                            dials.incrementAndGet()
                            "credential-$dials"
                        },
                    )

                    val failures =
                        (1..6).map {
                            listener.awaitState { state -> state is GatewayState.AuthFailed } as GatewayState.AuthFailed
                        }

                    assertEquals(listOf(20L, 40L, 60L, 80L, 80L, 80L), failures.map { it.delayMillis })
                    assertEquals((1..6).toList(), failures.map { it.attempt })
                    // Stop the parked retry so the assertion cannot race a seventh dial.
                    gateway.disconnect()
                    assertEquals(6, dials.get())
                    assertTrue(failures.all { it.message.contains("rejected") })
                }
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `a completed handshake resets the sign-in ladder`() =
        runBlocking {
            val server =
                TestWebSocketServer(connections = 3) { ws, index ->
                    when (index) {
                        1 -> {
                            ws.sendClose(4401, "auth: rejected")
                            ws.pause(50)
                        }

                        2 -> {
                            ws.sendText(READY_FRAME)
                            ws.awaitText()
                            ws.pause(50)
                        }

                        else -> {
                            ws.sendClose(4401, "auth: rejected")
                            ws.pause(50)
                        }
                    }
                }
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                server.use {
                    val listener = Recorder()
                    val gateway = Gateway(scope, listener, newHttpClient(), config())
                    gateway.connect(connection(server))

                    val first = listener.awaitState { it is GatewayState.AuthFailed } as GatewayState.AuthFailed
                    assertEquals(TEST_DELAY, first.delayMillis)
                    listener.awaitState { it == GatewayState.Connected }
                    listener.awaitState { it is GatewayState.Reconnecting }

                    val afterReset = listener.awaitState { it is GatewayState.AuthFailed } as GatewayState.AuthFailed
                    assertEquals(TEST_DELAY, afterReset.delayMillis)
                    assertEquals(1, afterReset.attempt)
                }
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `a null credential is a failed dial and never falls back to the stale one`() =
        runBlocking {
            val attempts = AtomicInteger()
            val server =
                TestWebSocketServer(connections = 3) { ws, index ->
                    if (index == 1) {
                        ws.sendText(READY_FRAME)
                        ws.stayOpen()
                    } else {
                        ws.pause(50)
                    }
                }
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                server.use {
                    val listener = Recorder()
                    val gateway = Gateway(scope, listener, newHttpClient(), config())
                    gateway.connect(
                        connection(server) {
                            when (attempts.incrementAndGet()) {
                                1, 2 -> null
                                else -> "refreshed-credential"
                            }
                        },
                    )

                    // An unreachable provider is a transport failure, not a rejected sign-in.
                    repeat(2) {
                        assertTrue(listener.awaitState { it is GatewayState.Reconnecting } is GatewayState.Reconnecting)
                    }
                    assertEquals(0, server.connectionCount, "a null credential must never open a socket")
                    listener.awaitState(timeoutMillis = 2_000) { it == GatewayState.Connected }
                    assertEquals(3, attempts.get())
                    assertEquals(1, server.connectionCount)
                }
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `foregrounding after a sign-in rejection retries immediately`() =
        runBlocking {
            val dials = AtomicInteger()
            val server =
                TestWebSocketServer(connections = 2) { ws, index ->
                    if (index == 1) {
                        ws.sendClose(4401, "auth: rejected")
                        ws.pause(50)
                    } else {
                        ws.sendText(READY_FRAME)
                        ws.stayOpen()
                    }
                }
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                server.use {
                    val listener = Recorder()
                    val gateway = Gateway(scope, listener, newHttpClient(), config(authDelays = listOf(FAR_FUTURE)))
                    gateway.connect(
                        connection(server) {
                            dials.incrementAndGet()
                            "credential-$dials"
                        },
                    )
                    listener.awaitState { it is GatewayState.AuthFailed }

                    gateway.onForeground(false)
                    gateway.onForeground(true)

                    listener.awaitState(timeoutMillis = 2_000) { it == GatewayState.Connected }
                    assertEquals(2, dials.get())
                    Thread.sleep(300)
                    assertEquals(2, server.connectionCount, "the parked ladder timer must not dial again")
                }
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `network availability redials a rejected target and resets its ladder`() =
        runBlocking {
            val dials = AtomicInteger()
            val server =
                TestWebSocketServer(connections = 2) { ws, index ->
                    if (index == 1) {
                        ws.sendClose(4401, "auth: rejected")
                        ws.pause(50)
                    } else {
                        ws.sendText(READY_FRAME)
                        ws.stayOpen()
                    }
                }
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                server.use {
                    val listener = Recorder()
                    val gateway = Gateway(scope, listener, newHttpClient(), config(authDelays = listOf(FAR_FUTURE)))
                    gateway.connect(
                        connection(server) {
                            dials.incrementAndGet()
                            "credential-$dials"
                        },
                    )
                    listener.awaitState { it is GatewayState.AuthFailed }

                    gateway.onNetworkAvailable()

                    listener.awaitState(timeoutMillis = 2_000) { it == GatewayState.Connected }
                    assertEquals(2, dials.get())
                }
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `network availability never duplicates a connected dial`() =
        runBlocking {
            val server =
                TestWebSocketServer(connections = 1) { ws, _ ->
                    ws.sendText(READY_FRAME)
                    ws.stayOpen()
                }
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                server.use {
                    val listener = Recorder()
                    val gateway = Gateway(scope, listener, newHttpClient(), config())
                    gateway.connect(connection(server))
                    listener.awaitState { it == GatewayState.Connected }

                    gateway.onNetworkAvailable()
                    gateway.onNetworkAvailable()

                    Thread.sleep(300)
                    assertEquals(1, server.connectionCount)
                }
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `manual disconnect survives timers foreground and network`() =
        runBlocking {
            val server =
                TestWebSocketServer(connections = 3) { ws, index ->
                    ws.sendText(READY_FRAME)
                    if (index == 1) {
                        ws.awaitText(1_000)
                        ws.pause(50)
                    } else {
                        ws.stayOpen()
                    }
                }
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                server.use {
                    val listener = Recorder()
                    val gateway = Gateway(scope, listener, newHttpClient(), config(initial = 500, max = 500))
                    gateway.connect(connection(server))
                    listener.awaitState { it == GatewayState.Connected }
                    // The scripted server closes after its read timeout, arming a transport retry.
                    listener.awaitState(timeoutMillis = 5_000) { it is GatewayState.Reconnecting }

                    gateway.disconnect()
                    gateway.onNetworkAvailable()
                    gateway.onForeground(false)
                    gateway.onForeground(true)

                    Thread.sleep(700)
                    assertEquals(1, server.connectionCount, "a manual stop must survive every automatic trigger")

                    // An explicit reconnect is the only thing that clears it.
                    gateway.reconnect()
                    listener.awaitState(timeoutMillis = 2_000) { it == GatewayState.Connected }
                    assertEquals(2, server.connectionCount)
                }
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `transport backoff stays bounded and resets after a handshake`() =
        runBlocking {
            val server =
                TestWebSocketServer(connections = 6) { ws, index ->
                    when (index) {
                        5 -> {
                            ws.sendText(READY_FRAME)
                            ws.awaitText()
                            ws.pause(50)
                        }

                        6 -> {
                            ws.sendText(READY_FRAME)
                            ws.stayOpen()
                        }

                        else -> ws.pause(20)
                    }
                }
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                server.use {
                    val listener = Recorder()
                    val gateway = Gateway(scope, listener, newHttpClient(), config(initial = 20, max = 60))
                    gateway.connect(connection(server))

                    val delays =
                        (1..4).map {
                            (listener.awaitState { it is GatewayState.Reconnecting } as GatewayState.Reconnecting).delayMillis
                        }
                    assertEquals(listOf(20L, 40L, 60L, 60L), delays)
                    listener.awaitState { it == GatewayState.Connected }

                    val afterReset =
                        listener.awaitState { it is GatewayState.Reconnecting } as GatewayState.Reconnecting
                    assertEquals(20L, afterReset.delayMillis)
                    assertEquals(1, afterReset.attempt)
                    listener.awaitState { it == GatewayState.Connected }
                    Unit
                }
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `a missed heartbeat pong fails the socket and recovers`() =
        runBlocking {
            val server =
                TestWebSocketServer(connections = 2) { ws, index ->
                    if (index == 1) {
                        ws.sendText(READY_FRAME)
                        ws.awaitText()
                        // Never read again: the client's pings go unanswered.
                        ws.pause(3_000)
                    } else {
                        ws.sendText(READY_FRAME)
                        ws.stayOpen()
                    }
                }
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            try {
                server.use {
                    val listener = Recorder()
                    val client = newHttpClient().newBuilder().pingInterval(100, TimeUnit.MILLISECONDS).build()
                    val gateway = Gateway(scope, listener, client, config())
                    gateway.connect(connection(server))
                    listener.awaitState { it == GatewayState.Connected }

                    listener.awaitState(timeoutMillis = 3_000) { it is GatewayState.Reconnecting }
                    listener.awaitState(timeoutMillis = 3_000) { it == GatewayState.Connected }
                    assertEquals(2, server.connectionCount)
                }
            } finally {
                scope.cancel()
            }
        }

    private class Recorder : Gateway.Listener {
        private val states = LinkedBlockingQueue<GatewayState>()

        fun awaitState(
            timeoutMillis: Long = 3_000,
            predicate: (GatewayState) -> Boolean,
        ): GatewayState {
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
            val seen = mutableListOf<GatewayState>()
            while (System.nanoTime() < deadline) {
                val next = states.poll(50, TimeUnit.MILLISECONDS) ?: continue
                seen += next
                if (predicate(next)) return next
            }
            error("the gateway never reached the expected state; saw $seen")
        }

        override fun onState(state: GatewayState) {
            states.put(state)
        }

        override fun onEvent(event: GatewayEvent) = Unit
    }

    private companion object {
        const val READY_FRAME = """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{}}}"""
        const val TEST_DELAY = 20L
        const val FAR_FUTURE = 30_000L

        fun config(
            initial: Long = 20L,
            max: Long = 60L,
            authDelays: List<Long> = listOf(20L, 40L, 60L, 80L),
        ) = GatewayConfig(
            initialBackoffMillis = initial,
            maxBackoffMillis = max,
            handshakeTimeoutMillis = 2_000L,
            authRetryDelaysMillis = authDelays,
        )

        fun connection(
            server: TestWebSocketServer,
            provider: (suspend () -> String?)? = null,
        ) = GatewayConnection(
            endpoint = Endpoint.parse(server.baseUrl),
            authParam = WsAuthParam.TOKEN,
            credential = "test-credential",
            credentialProvider = provider,
        )
    }
}
