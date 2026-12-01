package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.Prefs
import dev.loosewire.hermeslight.data.Profile
import dev.loosewire.hermeslight.data.ProfileStorage
import dev.loosewire.hermeslight.data.ProfileStore
import dev.loosewire.hermeslight.data.SecretCipher
import dev.loosewire.hermeslight.data.StartupMode
import dev.loosewire.hermeslight.net.TestHttpServer
import dev.loosewire.hermeslight.net.TestWebSocketServer
import dev.loosewire.hermeslight.net.newHttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConnectionRecoveryTest {
    @Test
    fun `initial rejected handshake stays recoverable and network recovery re-reads token`() = exerciseRecovery { onNetworkAvailable() }

    @Test
    fun `manual reconnect recovers initial rejected handshake without editing setup`() = exerciseRecovery { reconnect() }

    @Test
    fun `HTTP 401 rejection is recoverable without restarting the controller`() = exerciseRecovery(401) { onNetworkAvailable() }

    private fun exerciseRecovery(
        rejectionCode: Int = 403,
        recover: AppController.() -> Unit,
    ) = runBlocking {
        val probes = AtomicInteger()
        val dials = AtomicInteger()
        val socketTokens = mutableListOf<String?>()
        TestWebSocketServer { socket, _ ->
            socket.sendText("""{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{}}}""")
            while (socket.awaitText() != null) Unit
        }.use { socket ->
            TestHttpServer { request ->
                when (request.requestURI.path) {
                    "/api/status" -> {
                        probes.incrementAndGet()
                        request.respondJson(200, """{"auth_required":false}""")
                    }
                    "/" -> request.respondHtml(200, """<script>window.__HERMES_SESSION_TOKEN__ = "token-${probes.get()}";</script>""")
                    "/api/sessions" -> request.respondJson(200, """{"sessions":[],"total":0,"has_more":false}""")
                    "/api/profiles" -> request.respondJson(200, """{"profiles":[]}""")
                    else -> request.respondJson(200, "{}")
                }
            }.use { server ->
                val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
                val client =
                    newHttpClient()
                        .newBuilder()
                        .addInterceptor { chain ->
                            val request = chain.request()
                            if (request.header("Upgrade") != "websocket") {
                                chain.proceed(request)
                            } else {
                                synchronized(socketTokens) { socketTokens.add(request.url.queryParameter("token")) }
                                if (dials.incrementAndGet() == 1) {
                                    Response
                                        .Builder()
                                        .request(request)
                                        .protocol(Protocol.HTTP_1_1)
                                        .code(rejectionCode)
                                        .message("Rejected")
                                        .body("".toResponseBody())
                                        .build()
                                } else {
                                    val url =
                                        request.url
                                            .newBuilder()
                                            .port(socket.baseUrl.toHttpUrl().port)
                                            .build()
                                    chain.proceed(request.newBuilder().url(url).build())
                                }
                            }
                        }.build()
                val store =
                    ProfileStore(
                        object : ProfileStorage {
                            private var bytes: ByteArray? = null

                            override fun read(): ByteArray? = bytes

                            override fun write(bytes: ByteArray) {
                                this.bytes = bytes.copyOf()
                            }

                            override fun clear() {
                                bytes = null
                            }
                        },
                        object : SecretCipher {
                            override fun encrypt(plain: ByteArray): ByteArray = plain.copyOf()

                            override fun decrypt(encrypted: ByteArray): ByteArray = encrypted.copyOf()
                        },
                    ).also {
                        it.save(
                            Profile(
                                endpoint = server.baseUrl,
                                token = "old",
                                prefs = Prefs(startupDestination = StartupMode.SessionsList.value),
                            ),
                        )
                    }
                val controller = AppController(store, CoroutineScope(SupervisorJob() + dispatcher), client)
                try {
                    withContext(dispatcher) { controller.resume() }
                    val rejected = withTimeout(2_000) { controller.state.first { it.status == "sign-in rejected — retrying" } }
                    assertTrue(rejected.connecting)
                    withContext(dispatcher) { controller.recover() }
                    val connected = withTimeout(2_000) { controller.state.first { it.status == "connected" && !it.connecting } }
                    assertTrue(connected.configured)
                    assertEquals(2, probes.get())
                    assertEquals(listOf("token-1", "token-2"), synchronized(socketTokens) { socketTokens.toList() })
                } finally {
                    withContext(dispatcher) { controller.close() }
                    dispatcher.close()
                }
            }
        }
    }
}
