package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.data.MenuCounts
import dev.loosewire.hermeslight.data.Profile
import dev.loosewire.hermeslight.data.ProfileStorage
import dev.loosewire.hermeslight.data.ProfileStore
import dev.loosewire.hermeslight.data.SecretCipher
import dev.loosewire.hermeslight.net.TestHttpServer
import dev.loosewire.hermeslight.net.newHttpClient
import dev.loosewire.hermeslight.ui.countText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MenuCountsTest {
    @Test
    fun `opening during connection renders cache without consuming cooldown before auth settles`() =
        runBlocking {
            Fixture(blockAuth = true).use { fixture ->
                fixture.beginConnection()
                val opening = fixture.openMenu()
                assertCounts(opening, 825, 4, 2)
                assertFalse(opening.menuRefreshing)
                assertEquals(null, opening.menuCounts.lastAttemptEpochMs)
                fixture.authRelease.countDown()
                assertCounts(fixture.updated(), 826, 2, 0)
            }
        }

    @Test
    fun `cached counts render before a blocked refresh and repeated opens share that request`() =
        runBlocking {
            Fixture(blockSessions = true).use { fixture ->
                fixture.start()
                val opening = fixture.openMenu()
                assertCounts(opening, 825, 4, 2)
                assertEquals("825 sessions", countText(opening.menuCounts.sessions, "session"))
                assertTrue(opening.menuRefreshing)
                assertCounts(fixture.openMenu(), 825, 4, 2)
                fixture.release.countDown()
                assertCounts(fixture.finished(), 826, 2, 0)
                assertEquals(1, fixture.requests("/api/sessions"))
            }
        }

    @Test
    fun `refresh is throttled until exactly five minutes after its last attempt`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.start()
                fixture.openMenu()
                fixture.finished()
                fixture.now.addAndGet(299_999)
                assertFalse(fixture.openMenu().menuRefreshing)
                assertEquals(1, fixture.requests("/api/sessions"))
                fixture.now.incrementAndGet()
                fixture.total.set(827)
                assertTrue(fixture.openMenu().menuRefreshing)
                assertCounts(fixture.finished(), 827, 2, 0)
                assertEquals(2, fixture.requests("/api/sessions"))
                assertEquals(2, fixture.requests("/api/profiles"))
                assertEquals(2, fixture.requests("/api/cron/jobs"))
            }
        }

    @Test
    fun `failed refresh retains every cached count and is itself throttled`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.status.set(503)
                fixture.start()
                fixture.openMenu()
                val failed = fixture.finished()
                assertCounts(failed, 825, 4, 2)
                assertNotNull(failed.menuError)
                fixture.saved()
                fixture.restart()
                assertCounts(fixture.openMenu(), 825, 4, 2)
                assertFalse(fixture.state().menuRefreshing)
                assertEquals(1, fixture.requests("/api/sessions"))
                assertEquals(1, fixture.requests("/api/profiles"))
                assertEquals(1, fixture.requests("/api/cron/jobs"))
            }
        }

    @Test
    fun `successful counts and cooldown survive a cold controller start`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.start()
                fixture.openMenu()
                fixture.finished()
                fixture.saved()
                fixture.restart()
                val restored = fixture.openMenu()
                assertCounts(restored, 826, 2, 0)
                assertFalse(restored.menuRefreshing)
                assertEquals(1, fixture.requests("/api/sessions"))
            }
        }

    @Test
    fun `failure of one resource does not discard it or prevent the other count updates`() =
        runBlocking {
            Fixture().use { fixture ->
                fixture.sessionsStatus.set(503)
                fixture.start()
                fixture.openMenu()
                val partial = fixture.finished()
                assertCounts(partial, 825, 2, 0)
                assertTrue(partial.menuError.orEmpty().startsWith("Sessions refresh failed"))
            }
        }

    @Test
    fun `unknown counts have no unavailable placeholder while known zero is displayed`() {
        assertEquals("", countText(null, "session"))
        assertEquals("0 jobs", countText(0, "job"))
        assertEquals("1 bot", countText(1, "bot"))
        assertEquals("4 bots", countText(4, "bot"))
    }

    @Test
    fun `legacy cache is immediately eligible and clock rollback cannot strand a count`() {
        assertTrue(MenuCounts().shouldRefresh(0))
        val cached = MenuCounts(sessions = 825, lastAttemptEpochMs = 1_000_000)
        assertFalse(cached.shouldRefresh(1_299_999))
        assertTrue(cached.shouldRefresh(1_300_000))
        assertTrue(cached.shouldRefresh(999_999))
    }

    private fun assertCounts(
        state: AppState,
        sessions: Int,
        bots: Int,
        cron: Int,
    ) {
        assertEquals(sessions, state.menuCounts.sessions)
        assertEquals(bots, state.menuCounts.bots)
        assertEquals(cron, state.menuCounts.cron)
    }

    private class Fixture(
        blockSessions: Boolean = false,
        blockAuth: Boolean = false,
    ) : AutoCloseable {
        val now = AtomicLong(1_000_000)
        val total = AtomicInteger(826)
        val status = AtomicInteger(200)
        val sessionsStatus = AtomicInteger(200)
        val release = CountDownLatch(if (blockSessions) 1 else 0)
        val authRelease = CountDownLatch(if (blockAuth) 1 else 0)
        private val calls = ConcurrentHashMap<String, AtomicInteger>()
        private val server =
            TestHttpServer { request ->
                val path = request.requestURI.path
                calls.computeIfAbsent(path) { AtomicInteger() }.incrementAndGet()
                when (path) {
                    "/api/sessions" -> {
                        check(release.await(2, TimeUnit.SECONDS)) { "Blocked count request was not released" }
                        val query = request.requestURI.query.orEmpty()
                        check(!query.contains("profile="))
                        val code = if (status.get() == 200) sessionsStatus.get() else status.get()
                        request.respondJson(code, """{"sessions":[],"total":${total.get()},"has_more":false}""")
                    }
                    "/api/profiles" ->
                        request.respondJson(status.get(), """{"profiles":[{"name":"default"},{"name":"chef"}]}""")
                    "/api/cron/jobs" -> {
                        val query = request.requestURI.query.orEmpty()
                        check(!query.contains("profile="))
                        request.respondJson(status.get(), "[]")
                    }
                    // Only count REST behavior is under test, not the socket/auth handshake.
                    else -> {
                        check(authRelease.await(2, TimeUnit.SECONDS)) { "Blocked auth request was not released" }
                        request.respondJson(503, "{}")
                    }
                }
            }
        private val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        private val blob = AtomicReference<ByteArray?>()
        private val writes = MutableStateFlow(0)
        private val store =
            ProfileStore(
                object : ProfileStorage {
                    override fun read(): ByteArray? = blob.get()?.copyOf()

                    override fun write(bytes: ByteArray) {
                        blob.set(bytes.copyOf())
                        writes.update { it + 1 }
                    }

                    override fun clear() {
                        blob.set(null)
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
                        token = "fixture",
                        botProfile = "profile:chef",
                        menuCounts = MenuCounts(825, 4, 2),
                    ),
                )
            }
        private var controller = newController()

        private fun newController() = AppController(store, CoroutineScope(SupervisorJob() + dispatcher), newHttpClient(), now::get)

        suspend fun start() {
            withContext(dispatcher) { controller.resume() }
            withTimeout(2_000) { controller.state.first { it.initialized && !it.connecting && it.status.startsWith("error:") } }
        }

        suspend fun openMenu(): AppState =
            withContext(dispatcher) {
                controller.menuShown()
                controller.state.value
            }

        fun state(): AppState = controller.state.value

        suspend fun finished(): AppState = withTimeout(2_000) { controller.state.first { !it.menuRefreshing } }

        suspend fun beginConnection() {
            withContext(dispatcher) { controller.resume() }
            withTimeout(2_000) { controller.state.first { it.connecting } }
        }

        suspend fun updated(): AppState =
            withTimeout(2_000) { controller.state.first { it.menuCounts.sessions == total.get() && !it.menuRefreshing } }

        suspend fun saved() {
            val expected = controller.state.value.menuCounts
            withTimeout(2_000) { writes.first { store.load()?.menuCounts == expected } }
        }

        suspend fun restart() {
            withContext(dispatcher) { controller.close() }
            controller = newController()
            start()
        }

        fun requests(path: String): Int = calls[path]?.get() ?: 0

        override fun close() {
            release.countDown()
            authRelease.countDown()
            runBlocking { withContext(dispatcher) { controller.close() } }
            server.close()
            dispatcher.close()
        }
    }
}
