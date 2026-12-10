package dev.loosewire.hermeslight

import com.thelightphone.sdk.PickedContent
import dev.loosewire.hermeslight.data.AuthMode
import dev.loosewire.hermeslight.data.MenuCounts
import dev.loosewire.hermeslight.data.MessageWindow
import dev.loosewire.hermeslight.data.Prefs
import dev.loosewire.hermeslight.data.Profile
import dev.loosewire.hermeslight.data.ProfileStore
import dev.loosewire.hermeslight.data.SessionPage
import dev.loosewire.hermeslight.data.SessionSummary
import dev.loosewire.hermeslight.data.StartupMode
import dev.loosewire.hermeslight.data.TranscriptMessage
import dev.loosewire.hermeslight.net.Api
import dev.loosewire.hermeslight.net.ApiException
import dev.loosewire.hermeslight.net.AttachmentUpload
import dev.loosewire.hermeslight.net.Auth
import dev.loosewire.hermeslight.net.AuthProvider
import dev.loosewire.hermeslight.net.DashboardFile
import dev.loosewire.hermeslight.net.Endpoint
import dev.loosewire.hermeslight.net.Gateway
import dev.loosewire.hermeslight.net.GatewayConnection
import dev.loosewire.hermeslight.net.GatewayEvent
import dev.loosewire.hermeslight.net.GatewayRpcException
import dev.loosewire.hermeslight.net.GatewayState
import dev.loosewire.hermeslight.net.ProbeResult
import dev.loosewire.hermeslight.net.RpcFailureKind
import dev.loosewire.hermeslight.net.SessionFence
import dev.loosewire.hermeslight.net.SessionResolver
import dev.loosewire.hermeslight.net.SessionRuntime
import dev.loosewire.hermeslight.net.SignInResult
import dev.loosewire.hermeslight.net.UsageFetch
import dev.loosewire.hermeslight.net.WsAuthParam
import dev.loosewire.hermeslight.net.defaultHttpClient
import dev.loosewire.hermeslight.net.isSessionNotFound
import dev.loosewire.hermeslight.net.refreshLiveCredential
import dev.loosewire.hermeslight.ui.DEFAULT_ENDPOINT
import dev.loosewire.hermeslight.ui.PromptActionsUi
import dev.loosewire.hermeslight.ui.SessionActionUi
import dev.loosewire.hermeslight.ui.UsageUi
import dev.loosewire.hermeslight.ui.cachedUsage
import dev.loosewire.hermeslight.voice.Listener
import dev.loosewire.hermeslight.voice.WavAudio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

internal data class BotSource(
    val id: String,
    val name: String,
    val source: String?,
    val profile: String?,
    val description: String? = null,
    val model: String? = null,
    val gatewayRunning: Boolean = false,
)

/** One session-authority fence in the form `session.mutate` needs: both counters non-null. */
private data class ModelFence(
    val revision: Int,
    val generation: Int,
)

/** The exact pick awaiting the owner's guarded-model token; only the token retry reuses it. */
private data class PendingModelSwitch(
    val scope: ModelRequestScope,
    val target: ModelOption,
    val token: String,
    val fence: ModelFence,
)

internal data class AppState(
    val initialized: Boolean = false,
    val configured: Boolean = false,
    val profileVersion: Int = 0,
    val endpoint: String = DEFAULT_ENDPOINT,
    val status: String = "connecting…",
    val operationError: String? = null,
    val sessionErrors: Map<String, String> = emptyMap(),
    val connecting: Boolean = false,
    val authProviders: List<AuthProvider> = emptyList(),
    val passwordMode: Boolean = false,
    val username: String = "",
    val connectionProfile: String? = null,
    val tokenPresent: Boolean = false,
    val prefs: Prefs = Prefs(),
    val startupRoute: Route? = null,
    val startupLoading: Boolean = false,
    val sessions: List<SessionSummary> = emptyList(),
    val sessionsLoading: Boolean = false,
    val sessionsHaveMore: Boolean = false,
    /** Per-profile totals from the aggregate; absent totals never invent a load-more row. */
    val sessionsBotTotals: Map<String, Int> = emptyMap(),
    /** True when the aggregate was refused or unsupported and the single-profile list answered. */
    val sessionsFallback: Boolean = false,
    val sessionsFallbackProfile: String? = null,
    val sessionsRefreshRevision: Int = 0,
    val sessionsQuery: String = "",
    val sessionsSearch: SessionPage? = null,
    val sessionsSearchLoading: Boolean = false,
    val historyAction: SessionActionUi? = null,
    val historyBusy: Boolean = false,
    val historyError: String? = null,
    val bots: List<BotSource> = emptyList(),
    val menuSessions: List<SessionSummary> = emptyList(),
    val menuCounts: MenuCounts = MenuCounts(),
    val menuRefreshing: Boolean = false,
    val menuCronSummary: String = "Create and manage scheduled jobs on the desktop.",
    val menuError: String? = null,
    val botsLoading: Boolean = false,
    val selectedBot: String? = null,
    val openingBot: String? = null,
    val botErrors: Map<String, String> = emptyMap(),
    val selectedSession: String? = null,
    val createdSession: String? = null,
    val creatingSession: Boolean = false,
    val messages: List<TranscriptMessage> = emptyList(),
    val threadLoading: Boolean = false,
    val threadHasOlder: Boolean = false,
    val threadHasNewer: Boolean = false,
    val liveSessions: Set<String> = emptySet(),
    val desktopNotices: Map<String, List<DesktopNotice>> = emptyMap(),
    val conversations: Map<String, Conversation> = emptyMap(),
    val sessionsRequired: Boolean = false,
    val voiceFeedback: String? = null,
    val attachmentFeedback: String? = null,
    val voiceState: Listener.State = Listener.State.Idle,
    val diagnosticsSending: Boolean = false,
    val diagnosticsFeedback: String? = null,
    /** Model picker for the open thread; session-scoped and only changed by server acks. */
    val modelSelector: ModelSelectorState = ModelSelectorState(),
    /** Open actions sheet for one failed prompt row; null keeps every transcript mounted. */
    val promptActions: PromptActionsUi? = null,
    /** Settings' cached quota document plus the latest refresh outcome; never polled. */
    val usage: UsageUi = UsageUi(),
)

/** One foreground connection owner shared by the SDK screen stack. No network work in Compose. */
internal class AppController(
    private val store: ProfileStore,
    private val scope: CoroutineScope,
    private val client: OkHttpClient = defaultHttpClient(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutable = MutableStateFlow(AppState())
    val state = mutable.asStateFlow()
    val diagnostics = DiagnosticsBuffer()
    private var diagnosticsSender: DiagnosticsSender? = null
    private var diagnosticsOwner: Pair<String, String?>? = null

    @Volatile
    private var profile: Profile? = null
    private var foreground = false
    private var startupPending = true
    private var connectionJob: Job? = null
    private var sessionsJob: Job? = null
    private var threadJob: Job? = null
    private var creationJob: Job? = null
    private var botsJob: Job? = null
    private var botOpenJob: Job? = null
    private var botOpenRevision = 0
    private var menuJob: Job? = null
    private var menuVisible = false
    private var usageJob: Job? = null
    private var settingsVisible = false
    private var positionSaveJob: Job? = null
    private var sessionsOffset = 0
    private val botSessionOffsets = mutableMapOf<String, Int>()
    private var botPageJob: Job? = null

    private var connectionEpoch = 0
    private var historyJob: Job? = null
    private var sessionsSearchJob: Job? = null
    private var historyEpoch = 0
    private var sessionListRevision = 0L
    private var nextPromptId = 0L
    private val eventRevisions = mutableMapOf<String, Long>()
    private val activityRevisions = mutableMapOf<String, Long>()
    private val queuedChecks = mutableMapOf<String, Job>()

    /** Latest canonical prompt/replay fence per stored session, learned from resume/session.info. */
    private val executionGenerations = mutableMapOf<String, Int>()
    private val refreshJobs = mutableMapOf<String, Job>()
    private var attentionJob: Job? = null
    private var missingApprovalSessions = mutableSetOf<String>()
    private var threadVisible = false
    private val activityWatchdog =
        SessionActivityWatchdog(scope) {
            val epoch = connectionEpoch
            try {
                reconcileRunning(epoch)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (epoch == connectionEpoch) operationFailure(error)
            }
        }
    private var modelJob: Job? = null
    private var pendingModelSwitch: PendingModelSwitch? = null
    private var modelFence: ModelFence? = null
    private var modelFenceSession: String? = null
    private var modelFenceEpoch = -1
    private var confirmedSessionModel: ModelOption? = null
    private var confirmedSessionModelSession: String? = null
    private val resolutionApi = Api(client, tokenProvider = { profile?.takeIf { it.authMode == AuthMode.TOKEN }?.token })
    private val sessionResolver =
        SessionResolver(
            resolutionApi,
            current = { foreground },
            onAdopt = { source, tip -> adoptSession(source, tip, invalidateRuntime = true) },
        )
    private val api =
        Api(
            client,
            tokenProvider = { profile?.takeIf { it.authMode == AuthMode.TOKEN }?.token },
            recoverSession = { endpoint, id, selected ->
                val epoch = connectionEpoch
                val tip = sessionResolver.resolve(endpoint, id, selected)
                check(epoch == connectionEpoch && foreground) { "Connection changed while resolving session $id" }
                tip
            },
            canonicalSession = ::storedId,
        )

    suspend fun readFile(path: String): DashboardFile {
        val saved = profile ?: error("Not connected to the dashboard")
        return api.readFile(Endpoint.parse(saved.endpoint), path)
    }

    private val history =
        SessionManagement(
            state = { mutable.value },
            update = { transform -> mutable.update(transform) },
            rename = { id, title ->
                val saved = profile ?: error("Not connected to the dashboard")
                api.renameSession(Endpoint.parse(saved.endpoint), id, title)
            },
            delete = { id ->
                val saved = profile ?: error("Not connected to the dashboard")
                api.deleteSession(Endpoint.parse(saved.endpoint), id)
            },
            searchRequest = ::searchChats,
            onChanged = { sessionListRevision += 1 },
            onDeleted = ::sessionDeleted,
            current = { historyEpoch == connectionEpoch },
        )
    private var sessionRuntime: SessionRuntime? = null
    private val sessionAliases = mutableMapOf<String, String>()
    private val sessionProfiles = mutableMapOf<String, String?>()
    private val auth = Auth(client)
    private val saveMutex = Mutex()
    private var handshake: CompletableDeferred<Unit>? = null
    private var voice: Listener? = null
    private var voiceTelemetry: Job? = null
    private val mutableVoiceLevel = MutableStateFlow(0f)
    val voiceLevel = mutableVoiceLevel.asStateFlow()
    private val mutableVoicePartial = MutableStateFlow("")
    val voicePartial = mutableVoicePartial.asStateFlow()
    private val gateway =
        Gateway(
            scope,
            object : Gateway.Listener {
                override fun onState(state: GatewayState) {
                    diagnostics.connection(state)
                    mutable.update { it.copy(status = connectionLabel(state)) }
                    when (state) {
                        GatewayState.Connected -> {
                            attentionJob?.cancel()
                            missingApprovalSessions = mutableSetOf()
                            if (handshake != null) {
                                handshake?.complete(Unit)
                            } else {
                                mutable.value.selectedSession?.let(::refreshLatest)
                                resumeQueuedChecks()
                                refreshAttention()
                            }
                        }
                        is GatewayState.Unsupported -> {
                            handshake?.completeExceptionally(IllegalStateException(state.message))
                        }
                        else -> Unit
                    }
                }

                override fun onEvent(event: GatewayEvent) {
                    receive(event)
                }
            },
            client,
            diagnostics = diagnostics,
        )
    private val botSessions = BotSessions(scope) { method, params -> gateway.request(method, params) }

    fun resume() {
        if (foreground) return
        foreground = true
        if (!mutable.value.initialized) {
            connectionJob =
                scope.launch {
                    try {
                        profile = withContext(Dispatchers.IO) { store.load() }
                        val saved = profile
                        mutable.update {
                            it.copy(
                                initialized = true,
                                configured = saved != null,
                                endpoint = saved?.endpoint ?: DEFAULT_ENDPOINT,
                                selectedSession = saved?.selectedSessionId,
                                selectedBot = saved?.botProfile,
                                menuCounts = saved?.menuCounts ?: MenuCounts(),
                                passwordMode = saved?.authMode == AuthMode.PASSWORD,
                                username = saved?.username.orEmpty(),
                                connectionProfile = saved?.let(::selectedProfile),
                                tokenPresent = !saved?.token.isNullOrBlank(),
                                prefs = saved?.prefs ?: Prefs(),
                                usage = cachedUsage(saved?.prefs),
                            )
                        }
                        if (saved == null) {
                            mutable.update { it.copy(status = "not connected — set up dashboard") }
                        } else {
                            connectProfile(saved)
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        mutable.update {
                            it.copy(
                                initialized = true,
                                status = "error: unable to read encrypted profile",
                                operationError = "Unable to read encrypted profile; reconnect in Setup",
                            )
                        }
                    }
                }
        } else {
            profile?.let { saved ->
                connectionJob = scope.launch { connectProfile(saved) }
            }
        }
    }

    fun reconnect() {
        if (!foreground) return
        if (connectionJob?.isActive == true || mutable.value.configured) {
            gateway.reconnect()
        } else {
            profile?.let { saved -> connectionJob = scope.launch { connectProfile(saved) } }
        }
    }

    fun onNetworkAvailable() {
        gateway.onNetworkAvailable()
    }

    fun threadShown() {
        threadVisible = true
        activityWatchdog.focus(mutable.value.selectedSession)
        val canRestore = !startupPending || mutable.value.prefs.startupMode == StartupMode.LastUsedSession
        if (foreground && canRestore && !mutable.value.startupLoading && threadJob?.isActive != true) {
            mutable.value.selectedSession?.let(::refreshLatest)
        }
    }

    fun threadHidden() {
        threadVisible = false
        activityWatchdog.focus(null)
    }

    fun pause() {
        cancelVoice()
        foreground = false
        activityWatchdog.focus(null)
        connectionJob?.cancel()
        sessionsJob?.cancel()
        threadJob?.cancel()
        creationJob?.cancel()
        botsJob?.cancel()
        botsHidden()
        mutable.update { it.copy(menuRefreshing = false) }
        menuJob?.cancel()
        historyJob?.cancel()
        sessionsSearchJob?.cancel()
        history.invalidate()
        refreshJobs.values.forEach { it.cancel() }
        refreshJobs.clear()
        queuedChecks.values.forEach { it.cancel() }
        queuedChecks.clear()
        attentionJob?.cancel()
        modelJob?.cancel()
        pendingModelSwitch = null
        gateway.onForeground(false)
        mutable.update {
            it.copy(
                connecting = false,
                sessionsLoading = false,
                sessionsSearchLoading = false,
                threadLoading = false,
                botsLoading = false,
                historyAction = null,
                historyBusy = false,
                historyError = null,
                modelSelector = it.modelSelector.copy(loading = false, saving = false, confirmation = null),
            )
        }
        usageJob?.cancel()
        settingsVisible = false
        mutable.update { it.copy(usage = it.usage.copy(refreshing = false)) }
    }

    fun close() {
        pause()
        gateway.disconnect()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
        scope.cancel()
    }

    fun connect(
        rawEndpoint: String,
        password: String,
        token: String,
        username: String,
        passwordMode: Boolean,
    ) {
        cancelVoice()
        connectionJob?.cancel()
        sessionsJob?.cancel()
        threadJob?.cancel()
        creationJob?.cancel()
        botsJob?.cancel()
        botsHidden()
        mutable.update { it.copy(menuRefreshing = false) }
        menuJob?.cancel()
        historyJob?.cancel()
        sessionsSearchJob?.cancel()
        history.invalidate()
        mutable.update {
            it.copy(
                sessionsLoading = false,
                threadLoading = false,
                botsLoading = false,
                sessionsQuery = "",
                sessionsSearch = null,
                sessionsSearchLoading = false,
                historyAction = null,
                historyBusy = false,
                historyError = null,
            )
        }
        connectionJob =
            scope.launch {
                val candidate =
                    try {
                        val target = Endpoint.parse(rawEndpoint)
                        val endpoint = target.baseUrl
                        // Carry the stored credential across a port/scheme change on the SAME host.
                        // Without this, editing only the address dropped the token, the connect failed,
                        // and the failed connect never persisted — so the old endpoint stayed saved.
                        val carried =
                            profile?.takeIf {
                                Endpoint.parseOrNull(it.endpoint)?.host == target.host
                            }
                        val previous =
                            profile?.takeIf { it.endpoint == endpoint }
                                ?: Profile(
                                    endpoint,
                                    // A different dashboard cannot inherit this one's usage cache.
                                    prefs =
                                        (profile?.prefs ?: Prefs())
                                            .copy(
                                                lastSessionId = null,
                                                lastSessionProfile = null,
                                                usageJson = null,
                                                usageFetchedAt = 0L,
                                            ),
                                )
                        previous.copy(
                            authMode = if (passwordMode) AuthMode.PASSWORD else AuthMode.TOKEN,
                            token = if (passwordMode) null else token.trim().takeIf { it.isNotEmpty() } ?: carried?.token,
                            username =
                                if (passwordMode) {
                                    username.trim().takeIf { it.isNotEmpty() } ?: carried?.username
                                } else {
                                    null
                                },
                            password = if (passwordMode) password.takeIf { it.isNotEmpty() } ?: carried?.password else null,
                        )
                    } catch (error: IllegalArgumentException) {
                        mutable.update { it.copy(status = "error: ${error.message}", connecting = false) }
                        return@launch
                    }
                connectProfile(candidate, persist = true)
            }
    }

    private suspend fun connectProfile(
        candidate: Profile,
        persist: Boolean = false,
    ) {
        val epoch = ++connectionEpoch
        botSessions.clear()
        menuJob?.cancel()
        mutable.update { it.copy(menuRefreshing = false) }
        botsHidden()
        activityWatchdog.focus(null)
        diagnosticsSender = null
        diagnosticsOwner = null
        historyJob?.cancel()
        sessionsSearchJob?.cancel()
        history.invalidate()
        queuedChecks.values.forEach { it.cancel() }
        queuedChecks.clear()
        gateway.disconnect()
        sessionRuntime = null
        modelJob?.cancel()
        pendingModelSwitch = null
        modelFence = null
        modelFenceSession = null
        modelFenceEpoch = -1
        confirmedSessionModel = null
        confirmedSessionModelSession = null
        if (persist) {
            sessionAliases.clear()
            sessionProfiles.clear()
            sessionResolver.clear()
        }
        mutable.update {
            it.copy(
                connecting = true,
                status = "connecting…",
                operationError = null,
                sessionErrors = emptyMap(),
                botErrors = emptyMap(),
                sessionsSearch = null,
                sessionsSearchLoading = false,
                modelSelector = ModelSelectorState(),
            )
        }
        // REST can repair the visible tail even while the socket/auth handshake is still settling.
        val restoreLast = mutable.value.prefs.startupMode == StartupMode.LastUsedSession
        if (!persist && (!startupPending || restoreLast)) mutable.value.selectedSession?.let(::refreshLatest)
        try {
            run {
                val endpoint = Endpoint.parse(candidate.endpoint)
                var authenticated = candidate
                val credential =
                    withTimeout(25_000) {
                        val probe = auth.probe(endpoint)
                        mutable.update {
                            it.copy(
                                authProviders = (probe as? ProbeResult.Gated)?.providers.orEmpty(),
                                passwordMode = probe is ProbeResult.Gated,
                            )
                        }
                        when (probe) {
                            is ProbeResult.Failed -> error(probe.error.message)
                            is ProbeResult.Open -> {
                                val token = if (persist) candidate.token ?: probe.token else probe.token ?: candidate.token
                                if (token.isNullOrBlank()) error("Dashboard did not provide a token; paste one in Setup")
                                authenticated =
                                    candidate.copy(
                                        authMode = AuthMode.TOKEN,
                                        token = token,
                                        password = null,
                                        username = null,
                                        provider = null,
                                    )
                                WsAuthParam.TOKEN to token
                            }
                            is ProbeResult.Gated -> {
                                if (candidate.authMode != AuthMode.PASSWORD || candidate.password.isNullOrEmpty()) {
                                    error("Password required — select Sign in in Setup")
                                }
                                val provider =
                                    probe.providers.firstOrNull { it.supportsPassword }?.name
                                        ?: error("Dashboard has no supported password sign-in provider")
                                val login = auth.signIn(endpoint, candidate.username.orEmpty(), candidate.password, provider)
                                authenticated = candidate.copy(authMode = AuthMode.PASSWORD, token = null, provider = provider)
                                when (login) {
                                    is SignInResult.Failed -> error(login.error.message)
                                    is SignInResult.Success -> WsAuthParam.TICKET to login.ticket
                                }
                            }
                        }
                    }
                handshake = CompletableDeferred()
                var firstCredential: String? = credential.second
                gateway.onForeground(true)
                gateway.connect(
                    GatewayConnection(endpoint, credential.first, credential.second) {
                        val first = firstCredential
                        if (first != null) {
                            firstCredential = null
                            first
                        } else {
                            val saved =
                                if (persist && handshake != null) {
                                    authenticated
                                } else {
                                    withContext(Dispatchers.IO) { store.load() }
                                        ?.takeIf { it.endpoint == candidate.endpoint } ?: authenticated
                                }
                            refreshLiveCredential(auth, endpoint, credential.first, saved).also { refreshed ->
                                if (credential.first == WsAuthParam.TOKEN) {
                                    authenticated = authenticated.copy(token = refreshed)
                                    profile = profile?.takeIf { it.endpoint == candidate.endpoint }?.copy(token = refreshed)
                                }
                            }
                        }
                    },
                )
                handshake?.await()
                authenticated =
                    if (persist) {
                        authenticated
                    } else {
                        authenticated.copy(
                            selectedSessionId = profile?.selectedSessionId,
                            readPositions = profile?.readPositions.orEmpty(),
                            readOffsets = profile?.readOffsets.orEmpty(),
                            menuCounts = profile?.menuCounts ?: authenticated.menuCounts,
                        )
                    }
                authenticated =
                    authenticated.copy(
                        prefs = profile?.takeIf { it.endpoint == authenticated.endpoint }?.prefs ?: authenticated.prefs,
                    )
                if (persist) withContext(Dispatchers.IO) { saveMutex.withLock { store.save(authenticated) } }
                profile = authenticated
                sessionRuntime =
                    SessionRuntime(
                        resolve = { session ->
                            val selected = sessionProfile(session)
                            val id = sessionResolver.resolve(endpoint, session, selected)
                            check(epoch == connectionEpoch) { "Connection changed before the prompt was sent" }
                            sessionProfiles[id] = selected
                            id
                        },
                        resumeSession = { tip ->
                            check(epoch == connectionEpoch) { "Connection changed before the session was resumed" }
                            retrySession404(tip, firstTarget = tip) { target, owner ->
                                gateway.resumeSession(
                                    target,
                                    owner,
                                    onSnapshot = { snapshot ->
                                        if (epoch == connectionEpoch) {
                                            val stored = storedId(target)
                                            (snapshot["execution_generation"] as? JsonPrimitive)
                                                ?.content
                                                ?.toIntOrNull()
                                                ?.let { executionGenerations[stored] = it }
                                            adoptModelSnapshot(stored, snapshot)
                                            adoptResumeMessages(stored, snapshot)
                                        }
                                    },
                                ) { event ->
                                    check(epoch == connectionEpoch) { "Connection changed while recovering a decision" }
                                    receive(event, storedId(target))
                                }
                            }
                        },
                        request = { params ->
                            check(epoch == connectionEpoch) { "Connection changed before the prompt was sent" }
                            sessionRequest("prompt.submit", params)
                        },
                    ).also { runtime -> sessionAliases.forEach { (source, tip) -> runtime.adopt(source, tip) } }
                mutable.update {
                    it.copy(
                        configured = true,
                        profileVersion = it.profileVersion + if (persist) 1 else 0,
                        endpoint = authenticated.endpoint,
                        connectionProfile = selectedProfile(authenticated),
                        tokenPresent = !authenticated.token.isNullOrBlank(),
                        prefs = authenticated.prefs,
                        selectedBot = authenticated.botProfile,
                        selectedSession = if (persist) authenticated.selectedSessionId else it.selectedSession,
                        sessionsQuery = "",
                        sessionsSearch = null,
                        sessionsSearchLoading = false,
                        historyAction = null,
                        historyBusy = false,
                        historyError = null,
                        menuSessions = if (persist) emptyList() else it.menuSessions,
                        menuCounts = authenticated.menuCounts,
                        menuCronSummary =
                            if (it.endpoint == authenticated.endpoint) {
                                it.menuCronSummary
                            } else {
                                "Create and manage scheduled jobs on the desktop."
                            },
                        menuError = null,
                        sessions = if (persist) emptyList() else it.sessions,
                        messages = if (persist) emptyList() else it.messages,
                        desktopNotices = if (persist) emptyMap() else it.desktopNotices,
                        liveSessions = if (persist) emptySet() else it.liveSessions,
                        conversations = if (persist) emptyMap() else it.conversations,
                        sessionsRequired = false,
                        usage = if (it.endpoint == authenticated.endpoint) it.usage else cachedUsage(authenticated.prefs),
                    )
                }
                if (threadVisible) activityWatchdog.focus(mutable.value.selectedSession)
                val starting = startupPending
                if (starting) {
                    applyStartup(authenticated)
                } else {
                    mutable.value.selectedSession?.let { openSession(it) }
                }
                loadSessions(reset = true, clearError = !starting)
                loadBots(clearError = !starting)
                refreshAttention()
                resumeQueuedChecks()
            }
        } catch (error: CancellationException) {
            if (error is kotlinx.coroutines.TimeoutCancellationException) {
                gateway.disconnect()
                diagnostics.error("connection")
                mutable.update { it.copy(status = "error: dashboard unreachable — connection timed out within 25 seconds") }
            } else {
                throw error
            }
        } catch (error: Exception) {
            gateway.disconnect()
            diagnostics.error("connection")
            mutable.update { it.copy(status = "error: ${error.message ?: "dashboard unreachable — check address"}") }
        } finally {
            if (epoch == connectionEpoch) {
                handshake = null
                mutable.update { it.copy(connecting = false) }
                if (foreground && menuVisible && currentCoroutineContext().isActive) loadMenu()
                if (foreground && settingsVisible && currentCoroutineContext().isActive) loadUsage()
            }
        }
    }

    fun setStartup(
        mode: StartupMode,
        botProfile: String? = null,
    ) {
        if (mode == StartupMode.BotProfileSession && botProfile.isNullOrBlank()) return
        val prefs =
            mutable.value.prefs.copy(
                startupDestination = mode.value,
                startupBotProfile = botProfile ?: mutable.value.prefs.startupBotProfile,
            )
        mutable.update { it.copy(prefs = prefs) }
        persist { it.copy(prefs = prefs) }
    }

    fun startupShown() {
        mutable.update { it.copy(startupRoute = null) }
    }

    private fun finishStartup(route: Route) {
        mutable.update { it.copy(startupRoute = route, startupLoading = false) }
    }

    /** Only a new controller applies startup; normal foreground reconnects keep the current page. */
    private suspend fun applyStartup(saved: Profile) {
        startupPending = false
        mutable.update { it.copy(startupLoading = true) }
        try {
            when (saved.prefs.startupMode) {
                StartupMode.NewSession -> {
                    selectBot(null)
                    launchSessionCreation(startup = true, onOpened = {})
                }
                StartupMode.BotProfileSession -> {
                    val name = saved.prefs.startupBotProfile
                    val endpoint = Endpoint.parse(saved.endpoint)
                    val profiles = api.profiles(endpoint)
                    if (name == null || profiles.none { it.name == name }) {
                        mutable.update { it.copy(operationError = "Startup bot is no longer available — choose one in Settings") }
                        selectBot(null)
                        finishStartup(Route.Sessions)
                        return
                    }
                    val id = botSessions.resolve(name)
                    selectBot("profile:$name", sessionId = id)
                    sessionProfiles[id] = name
                    sessionResolver.registerBotChat(id)
                    openSession(id)
                    finishStartup(Route.Thread)
                }
                StartupMode.LastUsedSession -> {
                    val id = saved.prefs.lastSessionId ?: saved.selectedSessionId
                    val name =
                        if (saved.prefs.lastSessionId != null) saved.prefs.lastSessionProfile else selectedProfile(saved)
                    if (id == null) {
                        selectBot(null)
                        finishStartup(Route.Sessions)
                    } else {
                        val exists =
                            try {
                                api.session(Endpoint.parse(saved.endpoint), id, name)
                                true
                            } catch (error: ApiException) {
                                if (error.httpCode != 404) throw error
                                false
                            }
                        if (exists) {
                            selectBot(name?.let { "profile:$it" })
                            sessionProfiles[id] = name
                            openSession(id)
                            finishStartup(Route.Thread)
                        } else {
                            selectBot(null)
                            finishStartup(Route.Sessions)
                        }
                    }
                }
                StartupMode.SessionsList -> {
                    // Retain the last thread for highlighting, but show the app-wide Sessions list.
                    saved.selectedSessionId?.let { sessionProfiles[it] = selectedProfile(saved) }
                    persist { it.copy(botProfile = null) }
                    mutable.update { it.copy(selectedBot = null, connectionProfile = null) }
                    finishStartup(Route.Sessions)
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            operationFailure(error)
            finishStartup(Route.Sessions)
        } finally {
            // Creation owns its asynchronous completion. Never retry an interrupted startup create.
            if (mutable.value.startupLoading && creationJob?.isActive != true) finishStartup(Route.Sessions)
        }
    }

    private fun rememberLastSession(id: String) {
        val prefs = mutable.value.prefs.copy(lastSessionId = id, lastSessionProfile = sessionProfile(id))
        mutable.update { it.copy(prefs = prefs) }
        persist { it.copy(selectedSessionId = id, prefs = prefs) }
    }

    fun menuShown() {
        menuVisible = true
        loadMenu()
    }

    fun menuHidden() {
        menuVisible = false
    }

    /** Settings renders its cached document immediately; this only starts the one refresh. */
    fun settingsShown() {
        settingsVisible = true
        loadUsage()
    }

    fun settingsHidden() {
        settingsVisible = false
        usageJob?.cancel()
        usageJob = null
        mutable.update { it.copy(usage = it.usage.copy(refreshing = false)) }
    }

    fun refreshUsage() = loadUsage()

    /**
     * One authenticated quota read, never a poll. Success persists the raw document beside its
     * fetch time; failure keeps whatever is already on screen and only names the cause.
     */
    private fun loadUsage() {
        if (!foreground || mutable.value.connecting) return
        val saved = profile ?: return
        if (usageJob?.isActive == true) return
        val epoch = connectionEpoch
        mutable.update { it.copy(usage = it.usage.copy(refreshing = true)) }
        usageJob =
            scope.launch {
                try {
                    val result = api.quotaUsage(Endpoint.parse(saved.endpoint))
                    if (epoch != connectionEpoch || !settingsVisible) return@launch
                    when (result) {
                        is UsageFetch.Loaded -> {
                            val fetchedAt = clock()
                            val prefs =
                                mutable.value.prefs.copy(
                                    usageJson = result.payload,
                                    usageFetchedAt = fetchedAt,
                                )
                            mutable.update {
                                it.copy(
                                    prefs = prefs,
                                    usage = UsageUi(document = result.document, fetchedAt = fetchedAt),
                                )
                            }
                            persist { it.copy(prefs = prefs) }
                        }
                        is UsageFetch.Failed ->
                            mutable.update { it.copy(usage = it.usage.copy(failure = result.line)) }
                    }
                } finally {
                    if (epoch == connectionEpoch) {
                        mutable.update { it.copy(usage = it.usage.copy(refreshing = false)) }
                    }
                }
            }
    }

    private fun loadMenu() {
        if (!foreground || mutable.value.connecting) return
        val saved = profile ?: return
        if (menuJob?.isActive == true) return
        val now = clock()
        if (!saved.menuCounts.shouldRefresh(now)) return
        val epoch = connectionEpoch
        val revision = sessionListRevision
        updateMenuCounts { it.copy(lastAttemptEpochMs = now) }
        mutable.update { it.copy(menuRefreshing = true, menuError = null) }
        menuJob =
            scope.launch {
                try {
                    val endpoint = Endpoint.parse(saved.endpoint)
                    try {
                        val page = api.sessions(endpoint, limit = 3)
                        if (epoch != connectionEpoch) return@launch
                        if (revision == sessionListRevision) {
                            mutable.update { it.copy(menuSessions = page.sessions) }
                            val count = page.total.takeIf { total -> total > 0 || page.sessions.isEmpty() }
                            if (count != null) updateMenuCounts { it.copy(sessions = count) }
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        if (epoch == connectionEpoch) {
                            mutable.update { it.copy(menuError = "Chats refresh failed — ${error.message ?: "unavailable"}") }
                        }
                    }
                    try {
                        val jobs = api.cronJobs(endpoint)
                        if (epoch != connectionEpoch) return@launch
                        mutable.update {
                            it.copy(
                                menuCronSummary =
                                    if (jobs.isEmpty()) {
                                        "No scheduled jobs. Create and manage jobs on the desktop."
                                    } else {
                                        jobs.joinToString("\n") { job ->
                                            job.name + (job.state?.let { state -> " · $state" } ?: "")
                                        }
                                    },
                            )
                        }
                        updateMenuCounts { it.copy(cron = jobs.size) }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        if (epoch == connectionEpoch) {
                            mutable.update { it.copy(menuError = "Cron refresh failed — ${error.message ?: "unavailable"}") }
                        }
                    }
                    try {
                        val profiles = api.profiles(endpoint)
                        if (epoch != connectionEpoch) return@launch
                        updateMenuCounts { it.copy(bots = profiles.size) }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        if (epoch == connectionEpoch) {
                            mutable.update { it.copy(menuError = "Bots refresh failed — ${error.message ?: "unavailable"}") }
                        }
                    }
                } finally {
                    if (epoch == connectionEpoch) mutable.update { it.copy(menuRefreshing = false) }
                }
            }
    }

    private fun updateMenuCounts(transform: (MenuCounts) -> MenuCounts) {
        mutable.update { it.copy(menuCounts = transform(it.menuCounts)) }
        persist { it.copy(menuCounts = mutable.value.menuCounts) }
    }

    fun loadSessions(reset: Boolean = false) = loadSessions(reset, clearError = true)

    private fun loadSessions(
        reset: Boolean,
        clearError: Boolean,
    ) {
        val saved = profile ?: return
        if (mutable.value.sessionsLoading && !reset) return
        if (!reset && !mutable.value.sessionsFallback) return
        sessionsJob?.cancel()
        botPageJob?.cancel()
        val epoch = connectionEpoch
        val revision = sessionListRevision
        if (reset) {
            sessionsOffset = 0
            botSessionOffsets.clear()
        }
        val offset = sessionsOffset
        val fallbackProfile =
            mutable.value.selectedBot
                ?.takeIf { it.startsWith("profile:") }
                ?.removePrefix("profile:")
                ?.takeIf { it.isNotBlank() }
        mutable.update {
            it.copy(
                sessionsLoading = true,
                sessionsHaveMore = if (reset) false else it.sessionsHaveMore,
                operationError = if (clearError) null else it.operationError,
            )
        }
        sessionsJob =
            scope.launch {
                try {
                    val endpoint = Endpoint.parse(saved.endpoint)
                    val loaded =
                        if (reset) {
                            loadChatFirstPage(endpoint, fallbackProfile)
                        } else {
                            loadChatFallbackPage(endpoint, fallbackProfile, offset)
                        }
                    if (epoch != connectionEpoch || revision != sessionListRevision) return@launch
                    diagnostics.page("history")
                    if (reset) {
                        botSessionOffsets.clear()
                        loaded.rows.groupingBy { it.profile.orEmpty() }.eachCount().forEach { (key, count) ->
                            botSessionOffsets[key] = count
                        }
                        if (loaded.fallback) sessionsOffset = loaded.rows.size
                    } else {
                        sessionsOffset = offset + loaded.rows.size
                    }
                    mutable.update {
                        it.copy(
                            sessions = mergeSessionPage(if (reset) emptyList() else it.sessions, loaded.rows),
                            sessionsBotTotals = loaded.totals,
                            sessionsFallback = loaded.fallback,
                            sessionsFallbackProfile = loaded.fallbackProfile,
                            sessionsRefreshRevision = it.sessionsRefreshRevision + if (reset) 1 else 0,
                            sessionsHaveMore = loaded.hasMore,
                        )
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (epoch == connectionEpoch && revision == sessionListRevision) operationFailure(error)
                } finally {
                    if (epoch == connectionEpoch && currentCoroutineContext().isActive) {
                        mutable.update { it.copy(sessionsLoading = false) }
                    }
                }
            }
    }

    private data class ChatPageLoad(
        val rows: List<SessionSummary>,
        val totals: Map<String, Int>,
        val fallback: Boolean,
        val fallbackProfile: String?,
        val hasMore: Boolean,
    )

    /**
     * The aggregate answers every bot's first page in one request. Any ordinary failure (route
     * missing, refused, unexpected shape) falls back to the single-profile list rather than showing
     * an error; only a second failure surfaces as a load error.
     */
    private suspend fun loadChatFirstPage(
        endpoint: Endpoint,
        fallbackProfile: String?,
    ): ChatPageLoad =
        try {
            val page = api.crossProfileSessions(endpoint, limit = Api.CHAT_PAGE_SIZE)
            ChatPageLoad(
                rows = page.sessions,
                totals = page.profileTotals,
                fallback = false,
                fallbackProfile = null,
                hasMore = false,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            loadChatFallbackPage(endpoint, fallbackProfile, offset = 0)
        }

    private suspend fun loadChatFallbackPage(
        endpoint: Endpoint,
        profile: String?,
        offset: Int,
    ): ChatPageLoad {
        val page = api.sessions(endpoint, offset = offset, profile = profile)
        return ChatPageLoad(
            rows = page.sessions,
            totals = emptyMap(),
            fallback = true,
            fallbackProfile = profile ?: page.sessions.firstNotNullOfOrNull { it.profile?.takeIf(String::isNotBlank) },
            hasMore = page.hasMore,
        )
    }

    /**
     * Loads one bot's next page. The request names that bot's profile, so no other bot's rows move;
     * only the requested profile's deduplicated rows are merged into the list.
     */
    fun loadMoreBot(botProfile: String) {
        val saved = profile ?: return
        if (botProfile.isBlank() || botPageJob?.isActive == true) return
        val epoch = connectionEpoch
        val fallback = mutable.value.sessionsFallback
        val offset = if (fallback) sessionsOffset else botSessionOffsets[botProfile] ?: 0
        mutable.update { it.copy(sessionsLoading = true) }
        botPageJob =
            scope.launch {
                try {
                    val endpoint = Endpoint.parse(saved.endpoint)
                    val rows: List<SessionSummary>
                    val hasMore: Boolean
                    if (fallback) {
                        val page = api.sessions(endpoint, offset = offset, profile = botProfile.ifBlank { null })
                        rows = page.sessions
                        hasMore = page.hasMore
                        sessionsOffset = offset + page.sessions.size
                    } else {
                        val page =
                            api.crossProfileSessions(
                                endpoint,
                                limit = Api.CHAT_PAGE_SIZE,
                                offset = offset,
                                profile = botProfile,
                            )
                        rows = page.sessions
                        hasMore = page.hasMore
                        botSessionOffsets[botProfile] = offset + page.sessions.size
                    }
                    if (epoch != connectionEpoch) return@launch
                    diagnostics.page("history")
                    mutable.update {
                        val loadedAfter = it.sessions.count { row -> row.profile == botProfile }
                        val totals =
                            when {
                                rows.isEmpty() || !hasMore -> it.sessionsBotTotals + (botProfile to loadedAfter)
                                else -> it.sessionsBotTotals
                            }
                        it.copy(
                            sessions = mergeSessionPage(it.sessions, rows),
                            sessionsBotTotals = totals,
                            sessionsHaveMore = if (fallback) hasMore else it.sessionsHaveMore,
                        )
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (epoch == connectionEpoch) operationFailure(error)
                } finally {
                    if (epoch == connectionEpoch && currentCoroutineContext().isActive) {
                        mutable.update { it.copy(sessionsLoading = false) }
                    }
                }
            }
    }

    fun createSession(
        title: String? = null,
        onOpened: (String) -> Unit = {},
    ) {
        launchSessionCreation(title = title, onOpened = onOpened)
    }

    /** New chat from a focused bot header: select that profile, then create there. */
    fun createChatSession(
        profileKey: String?,
        onOpened: (String) -> Unit = {},
    ) {
        val key = profileKey?.trim()?.takeIf { it.isNotEmpty() }
        if (key != null) {
            val source = "profile:$key"
            if (mutable.value.selectedBot != source) {
                persist { it.copy(botProfile = source) }
                mutable.update { it.copy(selectedBot = source, connectionProfile = key) }
            }
        }
        createSession(onOpened = onOpened)
    }

    /** Expanding a bot records its profile key in the phone's expanded set; absent means collapsed. */
    fun toggleChatBot(botProfile: String) {
        if (botProfile.isBlank()) return
        val current = mutable.value.prefs
        val expanded =
            if (botProfile in current.chatExpandedBots) {
                current.chatExpandedBots - botProfile
            } else {
                current.chatExpandedBots + botProfile
            }
        val prefs = current.copy(chatExpandedBots = expanded)
        persist { it.copy(prefs = prefs) }
        mutable.update { it.copy(prefs = prefs) }
    }

    /** Drops a completed order-mode sequence into the phone's persisted bot order. */
    fun saveChatBotOrder(order: List<String>) {
        if (mutable.value.sessionsFallback) return
        val prefs = mutable.value.prefs.copy(chatBotOrder = order.filter { it.isNotBlank() })
        persist { it.copy(prefs = prefs) }
        mutable.update { it.copy(prefs = prefs) }
    }

    private fun launchSessionCreation(
        title: String? = null,
        recoverySession: String? = null,
        promptId: String? = null,
        onOpened: (String) -> Unit,
        startup: Boolean = false,
    ) {
        if (creationJob?.isActive == true) return
        val runtime = sessionRuntime
        val saved = profile
        if (runtime == null || saved == null) {
            if (startup) finishStartup(Route.Sessions)
            mutable.update { it.copy(operationError = "Not connected to the dashboard — session was not created") }
            return
        }
        val epoch = connectionEpoch
        creationJob =
            scope.launch {
                val creation =
                    SessionCreation(
                        state = { mutable.value },
                        update = { transform -> mutable.update(transform) },
                        runtime = runtime,
                        create = {
                            createVerifiedSession(title, saved, epoch)
                        },
                        opened = { id ->
                            sessionProfiles[id] = selectedProfile(saved)
                            cancelVoice()
                            threadJob?.cancel()
                            sessionListRevision++
                            updateMenuCounts { it.copy(sessions = it.sessions?.plus(1)) }
                            rememberLastSession(id)
                            loadSessions(reset = true, clearError = false)
                            if (startup) finishStartup(Route.Thread)
                            onOpened(id)
                        },
                        submit = { session, text -> submitForRecovery(session, text) },
                        verified = ::verifiedWindow,
                    )
                try {
                    if (recoverySession != null && promptId != null) {
                        creation.recover(recoverySession, promptId)
                    } else {
                        creation.start()
                    }
                } finally {
                    if (startup && mutable.value.startupLoading) finishStartup(Route.Sessions)
                }
            }
    }

    fun openSession(sessionId: String) {
        val id = storedId(sessionId)
        cancelVoice()
        val saved = profile ?: return
        sessionProfile(id)
        // The chat's own profile becomes the selected bot before the thread opens, so the composer,
        // model picker and New chat cannot act on the bot that happened to be selected before.
        val owner =
            (
                mutable.value.sessions
                    .firstOrNull { it.id == id }
                    ?.profile
                    ?: mutable.value.menuSessions
                        .firstOrNull { it.id == id }
                        ?.profile
                    ?: mutable.value.sessionsSearch
                        ?.sessions
                        ?.firstOrNull { it.id == id }
                        ?.profile
            )?.takeIf { it.isNotBlank() }
        if (owner != null) {
            sessionProfiles[id] = owner
            val source = "profile:$owner"
            if (mutable.value.selectedBot != source) {
                persist { it.copy(botProfile = source) }
                mutable.update { it.copy(selectedBot = source, connectionProfile = owner) }
            }
        }
        val runtime = sessionRuntime
        val epoch = connectionEpoch
        threadJob?.cancel()
        refreshJobs.values.forEach { it.cancel() }
        refreshJobs.clear()
        modelJob?.cancel()
        pendingModelSwitch = null
        modelFence = null
        modelFenceSession = null
        modelFenceEpoch = -1
        confirmedSessionModel = null
        confirmedSessionModelSession = null
        val summaryModel =
            (
                mutable.value.sessions
                    .firstOrNull { it.id == id }
                    ?.model
                    ?: mutable.value.menuSessions
                        .firstOrNull { it.id == id }
                        ?.model
            )?.let { ModelConfig.parseModelId(it) }
        if (summaryModel != null) {
            confirmedSessionModel = summaryModel
            confirmedSessionModelSession = id
        }
        mutable.update {
            it.copy(
                selectedSession = id,
                messages = if (it.selectedSession == id) it.messages else emptyList(),
                threadHasOlder = if (it.selectedSession == id) it.threadHasOlder else false,
                threadHasNewer = if (it.selectedSession == id) it.threadHasNewer else false,
                sessionsRequired = false,
                threadLoading = true,
                operationError = null,
                modelSelector =
                    ModelSelectorState(
                        current = summaryModel,
                        options = it.modelSelector.options,
                        loading = true,
                    ),
            )
        }
        if (threadVisible && foreground) activityWatchdog.focus(id)
        rememberLastSession(id)
        threadJob =
            scope.launch {
                try {
                    val target = transcript(saved, epoch).open(id, null)
                    if (epoch != connectionEpoch || mutable.value.selectedSession != target) return@launch
                    checkNotNull(runtime) { "Not connected to the dashboard — session was not resumed" }.resume(target)
                    if (epoch == connectionEpoch && mutable.value.selectedSession == target) {
                        loadModels(force = true)
                    }
                    reconcileRunning(epoch)
                    refreshAttention()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (epoch != connectionEpoch) return@launch
                    operationFailure(error, mutable.value.selectedSession?.takeIf { it == storedId(id) } ?: id)
                } finally {
                    if (currentCoroutineContext().isActive) {
                        val loadingModels = modelJob?.isActive == true
                        mutable.update {
                            it.copy(
                                threadLoading = false,
                                modelSelector =
                                    if (loadingModels) it.modelSelector else it.modelSelector.copy(loading = false),
                            )
                        }
                    }
                }
            }
    }

    private fun transcript(
        saved: Profile,
        epoch: Int,
    ): ThreadTranscript {
        val endpoint = Endpoint.parse(saved.endpoint)
        return ThreadTranscript(
            state = { mutable.value },
            update = { transform -> mutable.update(transform) },
            latest = { id ->
                val page = api.messages(endpoint, id, profile = sessionProfile(id))
                diagnostics.page("transcript")
                MessageWindow(page.messages, page.hasOlder, page.hasNewer, page.total)
            },
            around = { id, row ->
                api.messagesAround(endpoint, id, row, profile = sessionProfile(id)).also {
                    diagnostics.page("transcript")
                }
            },
            current = { epoch == connectionEpoch && foreground },
            resolve = { id -> sessionResolver.resolve(endpoint, id, sessionProfile(id)) },
            onAdopt = { source, tip -> adoptSession(source, tip) },
            canonical = ::storedId,
            resolvedWindow = ::verifiedWindow,
        )
    }

    fun loadOlder() = loadThreadPage(older = true)

    fun loadNewer() = loadThreadPage(older = false)

    private fun loadThreadPage(older: Boolean) {
        val saved = profile ?: return
        val epoch = connectionEpoch
        val session = mutable.value.selectedSession ?: return
        if (mutable.value.threadLoading) return
        threadJob =
            scope.launch {
                try {
                    transcript(saved, epoch).page(older)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (epoch == connectionEpoch) operationFailure(error, session)
                }
            }
    }

    fun loadBots() = loadBots(clearError = true)

    fun loadStartupBots() = loadBots()

    private fun loadBots(clearError: Boolean) {
        val saved = profile ?: return
        if (mutable.value.botsLoading) return
        val epoch = connectionEpoch
        botsJob =
            scope.launch {
                mutable.update { it.copy(botsLoading = true, operationError = if (clearError) null else it.operationError) }
                try {
                    val endpoint = Endpoint.parse(saved.endpoint)
                    val profiles = api.profiles(endpoint)
                    if (epoch != connectionEpoch) return@launch
                    mutable.update { it.copy(bots = profileBots(profiles)) }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (epoch == connectionEpoch) operationFailure(error)
                } finally {
                    if (epoch == connectionEpoch && currentCoroutineContext().isActive) {
                        mutable.update { it.copy(botsLoading = false) }
                    }
                }
            }
    }

    fun botsHidden() {
        botOpenRevision++
        botOpenJob?.cancel()
        mutable.update { it.copy(openingBot = null) }
    }

    fun openBot(
        source: String,
        onOpened: () -> Unit,
    ) {
        if (creationJob?.isActive == true || (mutable.value.openingBot == source && botOpenJob?.isActive == true)) return
        val saved = profile ?: return
        val botProfile =
            mutable.value.bots
                .firstOrNull { it.id == source }
                ?.profile ?: return
        // A pending/failed bot open must not turn the retained thread into a bot-labelled draft.
        botsHidden()
        val revision = botOpenRevision
        val epoch = connectionEpoch
        mutable.update { it.copy(openingBot = source, operationError = null, botErrors = it.botErrors - source) }
        botOpenJob =
            scope.launch {
                try {
                    val endpoint = Endpoint.parse(saved.endpoint)
                    val profiles = api.profiles(endpoint)
                    if (epoch != connectionEpoch || revision != botOpenRevision) throw CancellationException()
                    check(profiles.any { it.name == botProfile }) { "Bot is no longer available — refresh Bots" }
                    mutable.update { it.copy(bots = profileBots(profiles)) }
                    val id = botSessions.resolve(botProfile)
                    if (epoch != connectionEpoch || revision != botOpenRevision) throw CancellationException()
                    selectBot(source, cancelBotOpen = false, sessionId = id)
                    sessionProfiles[id] = botProfile
                    sessionResolver.registerBotChat(id)
                    openSession(id)
                    onOpened()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (epoch == connectionEpoch && revision == botOpenRevision) {
                        operationFailure(error)
                        val message = error.message ?: "could not resolve this bot's chat"
                        val rowError =
                            if (message.startsWith("could not ")) message else "could not resolve this bot's chat: $message"
                        mutable.update { it.copy(botErrors = it.botErrors + (source to rowError)) }
                    }
                } finally {
                    if (revision == botOpenRevision) mutable.update { it.copy(openingBot = null) }
                }
            }
    }

    fun showSessions() {
        selectBot(null)
        loadSessions(reset = true)
    }

    /**
     * Opening a bot from the roster selects it and opens Chats. The aggregate still draws every
     * bot; the selected profile is what New chat and a dashboard without the aggregate fall back to.
     */
    fun openBotSessions(source: String) {
        if (mutable.value.bots.none { it.id == source }) return
        selectBot(source)
        loadSessions(reset = true)
    }

    private fun selectBot(
        source: String?,
        cancelBotOpen: Boolean = true,
        sessionId: String? = null,
    ) {
        if (cancelBotOpen) botsHidden()
        sessionsJob?.cancel()
        cancelVoice()
        threadJob?.cancel()
        historyJob?.cancel()
        sessionsSearchJob?.cancel()
        modelJob?.cancel()
        pendingModelSwitch = null
        modelFence = null
        modelFenceSession = null
        modelFenceEpoch = -1
        confirmedSessionModel = null
        confirmedSessionModelSession = null
        history.invalidate()
        persist { it.copy(botProfile = source, selectedSessionId = sessionId) }
        mutable.update {
            it.copy(
                selectedBot = source,
                connectionProfile = source?.removePrefix("profile:"),
                selectedSession = sessionId,
                sessions = emptyList(),
                sessionsLoading = false,
                sessionsHaveMore = false,
                sessionsBotTotals = emptyMap(),
                sessionsFallback = false,
                sessionsFallbackProfile = null,
                messages = emptyList(),
                sessionsQuery = "",
                sessionsSearch = null,
                sessionsSearchLoading = false,
                historyAction = null,
                historyBusy = false,
                historyError = null,
                modelSelector = ModelSelectorState(),
            )
        }
    }

    /**
     * Loads the model catalog for the open thread: `GET api/config` supplies the profile default
     * and provider models, `GET api/model/options` optionally adds authenticated provider models.
     * Results are discarded when the selected session, connection or dashboard profile moved on.
     */
    fun loadModels() {
        loadModels(force = false)
    }

    private fun loadModels(force: Boolean) {
        val saved = profile ?: return
        val session = mutable.value.selectedSession ?: return
        if (mutable.value.modelSelector.saving) return
        if (mutable.value.modelSelector.loading && !force) return
        val requestScope = ModelRequestScope(session, connectionEpoch, sessionProfile(session))
        val endpoint = Endpoint.parse(saved.endpoint)
        modelJob?.cancel()
        pendingModelSwitch = null
        mutable.update { it.copy(modelSelector = it.modelSelector.loadStarted()) }
        modelJob =
            scope.launch {
                try {
                    val config = api.config(endpoint, requestScope.profileId)
                    val enriched =
                        try {
                            api.modelOptions(endpoint, requestScope.profileId)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            null
                        }
                    if (!modelScopeOwned(requestScope)) return@launch
                    val fromConfig = ModelConfig.parseConfig(config)
                    val catalog =
                        ModelCatalog(
                            current = fromConfig.current,
                            options =
                                ModelConfig.merge(
                                    fromConfig.options,
                                    enriched?.let(ModelConfig::parseOptions).orEmpty(),
                                ),
                        )
                    val sessionCurrent =
                        confirmedSessionModel.takeIf { confirmedSessionModelSession == requestScope.sessionId }
                    mutable.update { state ->
                        state.copy(modelSelector = state.modelSelector.modelsLoaded(catalog, sessionCurrent))
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (modelScopeOwned(requestScope)) {
                        mutable.update { state ->
                            state.copy(
                                modelSelector =
                                    state.modelSelector.modelsFailed(
                                        error.message ?: "Model list unavailable — reconnect and try again",
                                    ),
                            )
                        }
                    }
                }
            }
    }

    /**
     * Switches the open session's model through the session authority. The label moves only after
     * `session.mutate operation=model` accepts the pick; a guarded model becomes an explicit
     * [ModelSelectorState.confirmation] answered by [confirmModel], never an automatic accept.
     */
    fun selectModel(option: ModelOption) {
        val saved = profile ?: return
        val session = mutable.value.selectedSession ?: return
        val runtime = sessionRuntime ?: return
        if (mutable.value.modelSelector.saving) return
        if (confirmedSessionModelSession == session &&
            confirmedSessionModel?.sameModelAs(option) == true
        ) {
            pendingModelSwitch = null
            mutable.update { it.copy(modelSelector = it.modelSelector.dismissed()) }
            return
        }
        val requestScope = ModelRequestScope(session, connectionEpoch, sessionProfile(session))
        val endpoint = Endpoint.parse(saved.endpoint)
        modelJob?.cancel()
        pendingModelSwitch = null
        mutable.update { it.copy(modelSelector = it.modelSelector.switchStarted()) }
        modelJob =
            scope.launch {
                try {
                    val runtimeId = runtime.resume(session)
                    if (!modelScopeOwned(requestScope)) return@launch
                    val fence = modelFenceFor(requestScope, endpoint)
                    if (!modelScopeOwned(requestScope)) return@launch
                    val result =
                        sessionRequest(
                            "session.mutate",
                            modelMutationParams(runtimeId, option, fence),
                        ) as? JsonObject
                    if (!modelScopeOwned(requestScope)) return@launch
                    settleModelFence(requestScope.sessionId, result)
                    when (val reply = ModelConfig.parseSwitch(result, option)) {
                        is ModelSwitchReply.Applied -> {
                            confirmedSessionModel = reply.option
                            confirmedSessionModelSession = requestScope.sessionId
                            mutable.update { state ->
                                state.copy(modelSelector = state.modelSelector.switchApplied(reply.option))
                            }
                        }

                        is ModelSwitchReply.ConfirmationRequired -> {
                            val token = reply.token
                            if (token == null) {
                                mutable.update { state ->
                                    state.copy(
                                        modelSelector =
                                            state.modelSelector.switchFailed(
                                                "Dashboard asked for confirmation but sent no token — pick the model again.",
                                            ),
                                    )
                                }
                            } else {
                                pendingModelSwitch =
                                    PendingModelSwitch(requestScope, option, token, fence)
                                mutable.update { state ->
                                    state.copy(
                                        modelSelector = state.modelSelector.switchConfirmationRequired(reply.message),
                                    )
                                }
                            }
                        }

                        is ModelSwitchReply.Refused ->
                            mutable.update { state ->
                                state.copy(modelSelector = state.modelSelector.switchFailed(reply.message))
                            }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (modelScopeOwned(requestScope)) {
                        mutable.update { state ->
                            state.copy(
                                modelSelector =
                                    state.modelSelector.switchFailed(error.message ?: "Model switch failed"),
                            )
                        }
                    }
                }
            }
    }

    /** Retries the exact guarded pick with the dashboard's one-time token; never re-picks. */
    fun confirmModel() {
        val saved = profile ?: return
        val session = mutable.value.selectedSession ?: return
        val pending = pendingModelSwitch ?: return
        val runtime = sessionRuntime ?: return
        if (mutable.value.modelSelector.confirmation == null || mutable.value.modelSelector.saving) return
        if (!modelScopeOwned(pending.scope)) {
            dismissModels()
            return
        }
        pendingModelSwitch = null
        mutable.update { it.copy(modelSelector = it.modelSelector.switchStarted()) }
        modelJob?.cancel()
        modelJob =
            scope.launch {
                try {
                    val runtimeId = runtime.resume(session)
                    if (!modelScopeOwned(pending.scope)) return@launch
                    val result =
                        sessionRequest(
                            "session.mutate",
                            modelMutationParams(
                                runtimeId,
                                pending.target,
                                pending.fence,
                                confirm = pending.token,
                            ),
                        ) as? JsonObject
                    if (!modelScopeOwned(pending.scope)) return@launch
                    settleModelFence(pending.scope.sessionId, result)
                    when (val reply = ModelConfig.parseSwitch(result, pending.target)) {
                        is ModelSwitchReply.Applied -> {
                            confirmedSessionModel = reply.option
                            confirmedSessionModelSession = pending.scope.sessionId
                            mutable.update { state ->
                                state.copy(modelSelector = state.modelSelector.switchApplied(reply.option))
                            }
                        }

                        is ModelSwitchReply.ConfirmationRequired ->
                            mutable.update { state ->
                                state.copy(
                                    modelSelector =
                                        state.modelSelector.switchFailed(
                                            "Model not switched: the session changed before the confirmation landed " +
                                                "— pick the model again.",
                                        ),
                                )
                            }

                        is ModelSwitchReply.Refused ->
                            mutable.update { state ->
                                state.copy(modelSelector = state.modelSelector.switchFailed(reply.message))
                            }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (modelScopeOwned(pending.scope)) {
                        mutable.update { state ->
                            state.copy(
                                modelSelector =
                                    state.modelSelector.switchFailed(error.message ?: "Model switch failed"),
                            )
                        }
                    }
                }
            }
    }

    /** Closes the picker: drops an unanswered confirmation, never cancels a sent mutation. */
    fun dismissModels() {
        pendingModelSwitch = null
        mutable.update { it.copy(modelSelector = it.modelSelector.dismissed()) }
    }

    private fun modelScopeOwned(requestScope: ModelRequestScope): Boolean {
        if (profile == null) return false
        return requestScope.owns(
            mutable.value.selectedSession,
            connectionEpoch,
            mutable.value.selectedSession?.let(::sessionProfile),
        )
    }

    private suspend fun modelFenceFor(
        requestScope: ModelRequestScope,
        endpoint: Endpoint,
    ): ModelFence {
        val held = modelFence
        if (held != null && modelFenceSession == requestScope.sessionId && modelFenceEpoch == connectionEpoch) {
            return held
        }
        val snapshot = api.sessionFence(endpoint, requestScope.sessionId)
        val generation =
            snapshot.generation
                ?: throw IllegalStateException(
                    "Dashboard did not return the session generation — switch the model on the desktop or reopen this thread",
                )
        return ModelFence(snapshot.revision, generation).also {
            modelFence = it
            modelFenceSession = requestScope.sessionId
            modelFenceEpoch = connectionEpoch
        }
    }

    private fun modelMutationParams(
        runtimeId: String,
        option: ModelOption,
        fence: ModelFence,
        confirm: String? = null,
    ): JsonObject =
        buildJsonObject {
            put("session_id", runtimeId)
            put("request_id", UUID.randomUUID().toString())
            put("expected_revision", fence.revision)
            put("expected_generation", fence.generation)
            put("operation", "model")
            put(
                "payload",
                buildJsonObject {
                    put("model", option.model)
                    if (option.provider.isNotBlank()) put("provider", option.provider)
                    confirm?.let { put("confirm", it) }
                },
            )
        }

    /** The answer carries the counters the next edit must quote; absent ones force a fresh read. */
    private fun settleModelFence(
        session: String,
        result: JsonObject?,
    ) {
        if (modelFenceSession != session) return
        val revision = jsonInt(result?.get("revision"))
        val generation = jsonInt(result?.get("execution_generation"))
        if (revision != null && generation != null) {
            modelFence = ModelFence(revision, generation)
            modelFenceSession = session
            modelFenceEpoch = connectionEpoch
        } else {
            modelFence = null
            modelFenceSession = null
            modelFenceEpoch = -1
        }
    }

    private fun adoptModelSnapshot(
        storedSession: String,
        snapshot: JsonObject,
    ) {
        if (storedSession != mutable.value.selectedSession) return
        val parsed = ModelConfig.parseSnapshot(snapshot)
        parsed.model?.let { option ->
            val changed = confirmedSessionModel?.sameModelAs(option) != true
            confirmedSessionModel = option
            confirmedSessionModelSession = storedSession
            if (changed && (parsed.revision == null || parsed.generation == null)) {
                modelFence = null
                modelFenceSession = null
                modelFenceEpoch = -1
            }
            if (changed && pendingModelSwitch?.scope?.sessionId == storedSession) pendingModelSwitch = null
            mutable.update { state ->
                if (state.selectedSession == storedSession) {
                    state.copy(
                        modelSelector =
                            if (changed && state.modelSelector.confirmation != null) {
                                state.modelSelector.sessionModel(option).copy(confirmation = null)
                            } else {
                                state.modelSelector.sessionModel(option)
                            },
                    )
                } else {
                    state
                }
            }
        }
        val revision = parsed.revision
        val generation = parsed.generation
        if (revision != null && generation != null) {
            modelFence = ModelFence(revision, generation)
            modelFenceSession = storedSession
            modelFenceEpoch = connectionEpoch
        }
    }

    private fun adoptModelEvent(
        event: GatewayEvent.SessionInfo,
        storedSession: String?,
    ) {
        if (storedSession == null || storedSession != mutable.value.selectedSession) return
        ModelConfig.parseModelId(event.model, event.provider)?.let { option ->
            val changed = confirmedSessionModel?.sameModelAs(option) != true
            confirmedSessionModel = option
            confirmedSessionModelSession = storedSession
            if (changed && (event.revision == null || event.executionGeneration == null)) {
                modelFence = null
                modelFenceSession = null
                modelFenceEpoch = -1
            }
            if (changed && pendingModelSwitch?.scope?.sessionId == storedSession) pendingModelSwitch = null
            mutable.update { state ->
                if (state.selectedSession == storedSession) {
                    state.copy(
                        modelSelector =
                            if (changed && state.modelSelector.confirmation != null) {
                                state.modelSelector.sessionModel(option).copy(confirmation = null)
                            } else {
                                state.modelSelector.sessionModel(option)
                            },
                    )
                } else {
                    state
                }
            }
        }
        val revision = event.revision
        val generation = event.executionGeneration
        if (revision != null && generation != null) {
            modelFence = ModelFence(revision, generation)
            modelFenceSession = storedSession
            modelFenceEpoch = connectionEpoch
        }
    }

    private fun jsonInt(element: JsonElement?): Int? = (element as? JsonPrimitive)?.content?.toIntOrNull()

    fun rememberPosition(
        sessionId: String,
        rowId: Int,
        offset: Int,
    ) {
        if (rowId <= 0) return
        val saved = profile ?: return
        profile =
            saved.copy(
                readPositions = saved.readPositions + (sessionId to rowId),
                readOffsets = saved.readOffsets + (sessionId to offset),
            )
        positionSaveJob?.cancel()
        positionSaveJob =
            scope.launch {
                delay(250)
                saveProfile()
            }
    }

    private fun persist(transform: (Profile) -> Profile) {
        val saved = profile ?: return
        profile = transform(saved)
        scope.launch { saveProfile() }
    }

    private suspend fun saveProfile() {
        withContext(Dispatchers.IO) {
            try {
                saveMutex.withLock { profile?.let(store::save) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutable.update { it.copy(operationError = "Unable to save encrypted profile") }
            }
        }
    }

    private fun operationFailure(
        error: Exception,
        session: String? = null,
    ) {
        diagnostics.error("dashboard")
        val message = error.message ?: "Dashboard request failed"
        mutable.update {
            if (session == null) it.copy(operationError = message) else it.withSessionError(storedId(session), message)
        }
    }

    fun consumeSessionsRequest() {
        mutable.update { it.copy(sessionsRequired = false) }
    }

    /** Foreground reconnect already owns a first-page load; stack returns need their own. */
    fun sessionsShown() {
        if (!foreground || connectionJob?.isActive == true) return
        loadSessions(reset = true)
        val query = mutable.value.sessionsQuery
        if (query.isNotEmpty()) searchSessions(query)
    }

    /** Server search across bots: the aggregate in aggregate mode, the single profile in fallback. */
    private suspend fun searchChats(query: String): SessionPage {
        val saved = profile ?: error("Not connected to the dashboard")
        val endpoint = Endpoint.parse(saved.endpoint)
        if (mutable.value.sessionsFallback) {
            return api.searchSessions(endpoint, query, profile = mutable.value.sessionsFallbackProfile)
        }
        val page = api.crossProfileSessions(endpoint, limit = Api.CHAT_PAGE_SIZE, search = query)
        return SessionPage(
            sessions = page.sessions,
            total = page.sessions.size,
            limit = Api.CHAT_PAGE_SIZE,
            offset = 0,
            hasMore = page.hasMore,
        )
    }

    fun searchSessions(query: String) {
        sessionsSearchJob?.cancel()
        history.search(query)
        if (query.trim().length < 2) return
        sessionsSearchJob =
            scope.launch {
                delay(250)
                history.loadSearch(query)
            }
    }

    fun showSessionActions(id: String) {
        history.showActions(id)
    }

    fun beginSessionRename() {
        history.beginRename()
    }

    fun beginSessionDelete() {
        history.beginDelete()
    }

    fun dismissSessionActions() {
        history.dismiss()
    }

    fun renameSession(title: String) {
        launchHistory { history.renameSession(title) }
    }

    fun confirmSessionDelete() {
        launchHistory { history.confirmSessionDelete() }
    }

    private fun launchHistory(block: suspend () -> Unit) {
        if (historyJob?.isActive == true) return
        historyEpoch = connectionEpoch
        historyJob =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                block()
            }
    }

    private fun sessionDeleted(
        id: String,
        selected: Boolean,
        loaded: Boolean,
    ) {
        if (loaded && sessionsOffset > 0) sessionsOffset -= 1
        refreshJobs.remove(id)?.cancel()
        queuedChecks.remove(id)?.cancel()
        eventRevisions.remove(id)
        activityRevisions.remove(id)
        sessionProfiles.remove(id)
        if (selected) {
            activityWatchdog.focus(null)
            cancelVoice()
            threadJob?.cancel()
        }
        val prefs =
            mutable.value.prefs.let {
                if (it.lastSessionId == id) it.copy(lastSessionId = null, lastSessionProfile = null) else it
            }
        mutable.update { it.copy(prefs = prefs) }
        persist { saved ->
            saved.copy(
                selectedSessionId = saved.selectedSessionId?.takeUnless { it == id },
                readPositions = saved.readPositions - id,
                readOffsets = saved.readOffsets - id,
                menuCounts = mutable.value.menuCounts,
                prefs = prefs,
            )
        }
    }

    fun voicePermissionDenied() {
        diagnostics.error("voice")
        mutable.update { it.copy(voiceFeedback = "Microphone permission not granted — enable in LightOS Settings") }
    }

    fun startVoice(onTranscript: ((String) -> Unit)? = null) {
        cancelVoice()
        val saved = profile
        val session = mutable.value.selectedSession
        if (saved == null || (session == null && onTranscript == null)) {
            diagnostics.error("voice")
            mutable.update { it.copy(voiceFeedback = "transcription needs the dashboard") }
            return
        }
        val endpoint = Endpoint.parse(saved.endpoint)
        voice =
            Listener(
                scope = scope,
                transcribe = { pcm -> api.transcribe(endpoint, WavAudio.dataUrl(pcm)) },
                onState = { state ->
                    diagnostics.voice(state)
                    val line =
                        when (state) {
                            Listener.State.Idle -> null
                            Listener.State.Listening, Listener.State.Transcribing -> null
                            Listener.State.NoSpeech -> "no speech"
                            Listener.State.TextKept -> "last window failed — text kept"
                            Listener.State.Error -> "transcription needs the dashboard"
                        }
                    mutable.update { it.copy(voiceState = state, voiceFeedback = line) }
                },
                onResult = { transcript ->
                    val callback = onTranscript
                    if (callback != null) {
                        callback(transcript)
                    } else {
                        session?.let { id ->
                            val previous =
                                mutable.value.conversations[id]
                                    ?.composer
                                    .orEmpty()
                            val text = if (previous.isBlank()) transcript else "${previous.trimEnd()} $transcript"
                            editDraft(id, text)
                        }
                    }
                },
            ).also { listener ->
                voiceTelemetry =
                    scope.launch {
                        launch { listener.level.collect { mutableVoiceLevel.value = it } }
                        if (onTranscript == null) launch { listener.partial.collect { mutableVoicePartial.value = it } }
                    }
                listener.start()
            }
    }

    /** Release finishes dictation into the draft; sending always requires a separate action. */
    fun releaseVoice() {
        voice?.release()
    }

    fun cancelVoice() {
        voice?.cancel()
        voice = null
        voiceTelemetry?.cancel()
        voiceTelemetry = null
        mutableVoiceLevel.value = 0f
        mutableVoicePartial.value = ""
        diagnostics.voice(Listener.State.Idle)
        mutable.update { it.copy(voiceState = Listener.State.Idle, voiceFeedback = null) }
    }

    fun editDraft(
        session: String,
        text: String,
    ) {
        updateConversation(session) { it.copy(composer = text) }
    }

    fun attachmentPickerFailed(message: String) {
        diagnostics.error("attachment")
        mutable.update { it.copy(attachmentFeedback = message) }
    }

    /**
     * Opens the failed-row actions sheet. The gate is re-read from the conversation when the sheet
     * opens and again on every confirmed action, so a late status change can never delete a row
     * that is no longer provably never-started.
     */
    fun showPromptActions(
        session: String,
        promptId: String,
    ) {
        val target = storedId(session)
        val prompt =
            mutable.value.conversations[target]
                ?.prompts
                ?.firstOrNull { it.id == promptId } ?: return
        val row = promptRow(prompt)
        mutable.update {
            it.copy(
                promptActions =
                    PromptActionsUi(
                        sessionId = target,
                        promptId = prompt.id,
                        body = row,
                        deletable = prompt.deletable,
                        withheldReason = prompt.dismissalWithheldReason(),
                        retryable =
                            prompt.status == PromptStatus.FAILED &&
                                prompt.rejectionCode != SESSION_CONFLICT_CODE &&
                                !prompt.recovering,
                    ),
            )
        }
    }

    fun closePromptActions() {
        mutable.update { if (it.promptActions == null) it else it.copy(promptActions = null) }
    }

    /** The row text exactly as the transcript renders it, with the leading bullet. */
    private fun promptRow(prompt: PendingPrompt): String {
        val conversation = Conversation(prompts = listOf(prompt))
        val rendered = conversation.liveRows().firstOrNull { it.id == "prompt:${prompt.id}" }
        return rendered?.body ?: prompt.text
    }

    fun attach(
        session: String,
        content: PickedContent,
        photo: Boolean,
    ) {
        attach(
            session,
            ComposerAttachment(
                id = UUID.randomUUID().toString(),
                name = content.name,
                mimeType = content.mimeType,
                photo = photo,
                open = content::openStream,
            ),
        )
    }

    /** Picker-free attach seam: a test (or a future source) supplies the item directly. */
    internal fun attach(
        session: String,
        item: ComposerAttachment,
    ) {
        mutable.update { it.copy(attachmentFeedback = null) }
        updateConversation(session) { it.attach(item) }
        uploadAttachment(session, item)
    }

    fun removeAttachment(
        session: String,
        id: String,
    ) {
        updateConversation(session) { it.removeAttachment(id) }
    }

    private fun uploadAttachment(
        session: String,
        item: ComposerAttachment,
    ) {
        val saved = profile
        if (saved == null) {
            updateConversation(session) { it.uploadResult(item.id, error = "Not connected to the dashboard") }
            return
        }
        val epoch = connectionEpoch
        val attachmentUpload = AttachmentUpload(client, tokenProvider = { saved.takeIf { it.authMode == AuthMode.TOKEN }?.token })
        val selected = sessionProfile(session)
        scope.launch {
            try {
                val path =
                    withContext(Dispatchers.IO) {
                        attachmentUpload.upload(Endpoint.parse(saved.endpoint), selected, item.photo, item.name, item.mimeType, item.open)
                    }
                check(epoch == connectionEpoch) { "Dashboard connection changed — attach again" }
                updateConversation(session) { it.uploadResult(item.id, path = path) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                updateConversation(session) { it.uploadResult(item.id, error = error.message ?: "Attachment upload failed") }
            }
        }
    }

    private fun updateConversation(
        session: String,
        transform: (Conversation) -> Conversation,
    ) {
        val target = storedId(session)
        mutable.update {
            it.copy(conversations = it.conversations + (target to transform(it.conversations[target] ?: Conversation())))
        }
    }

    /** Unit-test seam: the same stored-id mutation path with the transform supplied by the test. */
    internal fun testTransformConversation(
        session: String,
        transform: (Conversation) -> Conversation,
    ) = updateConversation(session, transform)

    fun sendDiagnostics(version: String) {
        if (mutable.value.diagnosticsSending) return
        val saved = profile
        val runtime = sessionRuntime
        if (saved == null || runtime == null || !foreground) {
            mutable.update { it.copy(diagnosticsFeedback = "could not send") }
            return
        }
        val epoch = connectionEpoch
        val owner = saved.endpoint to saved.botProfile
        if (diagnosticsOwner != owner) {
            diagnosticsOwner = owner
            diagnosticsSender = null
        }
        val sender =
            diagnosticsSender ?: DiagnosticsSender(
                find = {
                    mutable.value.sessions
                        .firstOrNull {
                            it.title == DIAGNOSTICS_SESSION_TITLE && it.profile == selectedProfile(saved)
                        }?.id
                },
                create = { title ->
                    check(epoch == connectionEpoch && foreground) { "Connection changed" }
                    val id = createVerifiedSession(title, saved, epoch)
                    runtime.registerCreated(id)
                    mutable.update {
                        val opened = it.openCreatedSession(id)
                        verifiedWindow(id)?.let(opened::reconcileTranscript) ?: opened
                    }
                    id
                },
                submit = { session, report ->
                    check(epoch == connectionEpoch && foreground) { "Connection changed" }
                    val receipt = CompletableDeferred<Boolean>()
                    submitPrompt(session, report, emptyList()) { receipt.complete(it) }
                    receipt.await()
                },
            ).also { diagnosticsSender = it }
        val report = diagnostics.report(version, saved.endpoint)
        mutable.update { it.copy(diagnosticsSending = true, diagnosticsFeedback = null) }
        scope.launch {
            var sent = false
            try {
                sent = sender.send(report)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                diagnostics.error("diagnostics")
            } finally {
                mutable.update {
                    it.copy(diagnosticsSending = false, diagnosticsFeedback = if (sent) "sent" else "could not send")
                }
            }
        }
    }

    /** Recovery owns attachments that lost their upload path; it binds them like a resend. */
    private fun submitForRecovery(
        session: String,
        text: String,
    ) {
        val attachments =
            mutable.value.conversations[session]
                ?.attachments
                .orEmpty()
        submitPrompt(session, text, attachments, rebind = attachments.isNotEmpty())
    }

    fun submit(
        session: String,
        text: String,
    ) {
        val attachments =
            mutable.value.conversations[session]
                ?.attachments
                .orEmpty()
        if (attachments.any { !it.ready }) return
        submitPrompt(session, text, attachments)
    }

    private fun submitPrompt(
        session: String,
        text: String,
        attachments: List<ComposerAttachment>,
        /** A Retry of a row whose attachments were already owned uploads a missing path again. */
        rebind: Boolean = false,
        onSubmitted: (Boolean) -> Unit = {},
    ) {
        val saved = profile
        val runtime = sessionRuntime
        if ((text.isBlank() && attachments.isEmpty()) || saved == null || runtime == null) {
            onSubmitted(false)
            return
        }
        val epoch = connectionEpoch
        val needsBaseline = mutable.value.selectedSession != session || mutable.value.threadHasNewer
        val id = "phone-${++nextPromptId}"
        val baseline =
            if (needsBaseline) {
                Int.MAX_VALUE
            } else {
                mutable.value.messages
                    .lastOrNull()
                    ?.rowId ?: 0
            }
        updateConversation(session) { current ->
            val submitted = current.submit(id, text, baseline, attachments, rebind = rebind)
            val next =
                submitted.copy(
                    prompts = submitted.prompts.map { if (it.id == id) it.copy(status = PromptStatus.PREPARING) else it },
                )
            if (current.composer.isNotBlank() && current.composer.trim() != text.trim()) {
                next.copy(composer = current.composer)
            } else {
                next
            }
        }
        scope.launch {
            var accepted = false
            try {
                val latestBaseline =
                    if (needsBaseline) {
                        api
                            .messages(Endpoint.parse(saved.endpoint), session, profile = sessionProfile(session))
                            .messages
                            .lastOrNull()
                            ?.rowId ?: 0
                    } else {
                        baseline
                    }
                runtime.resume(session)
                val active = reconcileRunning(epoch)
                val queued = session in active
                updateConversation(session) { current ->
                    current.copy(
                        prompts =
                            current.prompts.map {
                                if (it.id == id) {
                                    it.copy(
                                        baselineRowId = latestBaseline,
                                        queued = queued,
                                        status = if (queued) PromptStatus.QUEUED else PromptStatus.PENDING,
                                    )
                                } else {
                                    it
                                }
                            },
                    )
                }
                val result = submitAttached(runtime, session, text, queued, attachments, id, uploadable = rebind)
                if (epoch != connectionEpoch) {
                    throw GatewayRpcException("Dashboard connection changed — reconcile before resending", RpcFailureKind.CONNECTION_LOST)
                }
                updateConversation(session) { it.submitResult(id, result) }
                accepted =
                    mutable.value.conversations[session]
                        ?.prompts
                        ?.firstOrNull { it.id == id }
                        ?.status != PromptStatus.FAILED
                startQueuedCheck(session, id, runtime, saved, epoch)
            } catch (error: CancellationException) {
                throw error
            } catch (error: GatewayRpcException) {
                updateConversation(session) {
                    if (error.kind == RpcFailureKind.TIMEOUT || error.kind == RpcFailureKind.CONNECTION_LOST) {
                        it.submitUnknown(id, error.message)
                    } else {
                        it.submitResult(id, null, error.message ?: "Prompt rejected", rejectionCode = error.code)
                    }
                }
            } catch (error: AttachmentBindException) {
                updateConversation(session) { it.bindFailed(id, error.message ?: "attachment was not sent") }
            } catch (error: Exception) {
                updateConversation(session) { it.submitResult(id, null, error.message ?: "Prompt was not sent") }
            } finally {
                onSubmitted(accepted)
            }
        }
    }

    private suspend fun submitAttached(
        runtime: SessionRuntime,
        session: String,
        text: String,
        queued: Boolean,
        attachments: List<ComposerAttachment>,
        promptId: String,
        /** A resend/retry uploads any missing path before binding; a live send already uploaded. */
        uploadable: Boolean = false,
        /** Binding already done for this resend; a refreshed runtime id still binds again. */
        prepared: AttachmentBinding? = null,
    ): JsonElement? {
        // A refreshed runtime id must not rebind from scratch when the bind already succeeded for
        // it: SessionRuntime.submit invokes prepare once per attempt, so cache the binding here.
        var cached = prepared
        return runtime.submit(
            session,
            text,
            queued,
            prepare =
                if (attachments.isEmpty() && prepared == null) {
                    null
                } else {
                    { target ->
                        val binding = cached
                        if (binding != null && binding.target == target) {
                            binding.wire
                        } else {
                            val current = binding?.attachments ?: attachments
                            val fresh = bindAttachments(session, target, promptId, text, current, uploadable)
                            cached = fresh
                            fresh.wire
                        }
                    }
                },
        )
    }

    /**
     * Binds a row's attachments to [target] and records the exact wire text. On a resend a missing
     * upload path is retried from the live source; any failure raises [AttachmentBindException] so
     * the caller stops instead of submitting text-only.
     */
    private suspend fun bindAttachments(
        session: String,
        target: String,
        promptId: String,
        text: String,
        attachments: List<ComposerAttachment>,
        uploadable: Boolean,
    ): AttachmentBinding {
        val epoch = connectionEpoch
        var preparedTarget = target
        val missing = attachments.filter { it.path == null }.map { it.id }.toSet()
        if (missing.isNotEmpty()) updateConversation(session) { it.attachmentsUploading(promptId, missing) }
        val resolved = mutableMapOf<String, String>()
        // The bind names the item its refusal actually came from; firstItemName is only the
        // fallback when the failing request's path could not be traced back to an item.
        val refused = AtomicReference<String?>(null)
        val prepared =
            try {
                try {
                    bindOnce(session, target, promptId, text, attachments, uploadable, resolved, refused)
                } catch (error: GatewayRpcException) {
                    // A reaped runtime answers the owner-routed bind with the canonical
                    // missing-session rejection. Like submit: recover once with a fresh resume,
                    // never twice, and never fall back to a text-only send.
                    if (!error.isSessionNotFound()) throw error
                    val runtime = sessionRuntime ?: throw error
                    runtime.forgetRuntime(session)
                    val resumed = runtime.resume(session)
                    preparedTarget = resumed
                    check(connectionEpoch == epoch) { "Dashboard connection changed — prompt was not sent" }
                    // Paths obtained before the refusal stay bound: attempt two must not re-upload.
                    val rebound = attachments.map { item -> resolved[item.id]?.let { item.copy(path = it) } ?: item }
                    refused.set(null)
                    try {
                        bindOnce(session, resumed, promptId, text, rebound, uploadable, resolved, refused)
                    } catch (again: GatewayRpcException) {
                        // Same item, real reason: a bind failure, never a text-only send.
                        throw AttachmentBindException(
                            "${refused.get() ?: firstItemName(attachments)}: ${again.message ?: "attachment was not sent"}",
                            again,
                        )
                    }
                }
            } catch (error: AttachmentBindException) {
                updateConversation(session) { it.attachmentsUploadFailure(promptId, error.message ?: "attachment was not sent") }
                throw error
            }
        updateConversation(session) {
            it.copy(
                prompts =
                    it.prompts.map { prompt ->
                        if (prompt.id == promptId) {
                            prompt.copy(wireText = prepared, attachments = prompt.attachments.map { item -> item.copy(uploading = false) })
                        } else {
                            prompt
                        }
                    },
            )
        }
        // Report the id the wire was actually bound to: after a recovery, [target] is stale and a
        // caller caching this binding must cache the resumed target, not the dead one.
        return AttachmentBinding(
            target = preparedTarget,
            wire = prepared,
            attachments = attachments.map { item -> resolved[item.id]?.let { item.copy(path = it, uploading = false) } ?: item },
        )
    }

    /** One bind pass against [target]; recovery may call this again with a resumed runtime id. */
    private suspend fun bindOnce(
        session: String,
        target: String,
        promptId: String,
        text: String,
        attachments: List<ComposerAttachment>,
        uploadable: Boolean,
        resolved: MutableMap<String, String>,
        /** Set to the item a bind refusal actually names, so the row error is readable. */
        refused: AtomicReference<String?>,
    ): String =
        prepareAttachments(
            session = target,
            text = text,
            attachments = attachments,
            upload = if (uploadable) { item -> uploadForRebind(session, item) } else null,
            onPath = { attachmentId, path ->
                resolved[attachmentId] = path
                updateConversation(session) { it.attachmentPath(promptId, attachmentId, path) }
            },
            // Attachment verbs carry the owner as a routing envelope like every other
            // session command; the bind must reach the authority that owns the runtime.
            request = { method, params ->
                try {
                    sessionRequest(method, params)
                } catch (error: GatewayRpcException) {
                    if (error.isSessionNotFound()) {
                        val path = (params["path"] as? JsonPrimitive)?.content
                        val name = attachments.firstOrNull { it.path == path }?.name
                        name?.let { candidate -> refused.compareAndSet(null, candidate) }
                    }
                    throw error
                }
            },
        )

    /** The failing bind names the item the row keeps, so the row error is readable. */
    private fun firstItemName(attachments: List<ComposerAttachment>): String = attachments.firstOrNull()?.name ?: "attachment"

    /** Uploads one already-owned attachment again for a resend; the caller keeps its source. */
    private suspend fun uploadForRebind(
        session: String,
        item: ComposerAttachment,
    ): String {
        val saved = profile ?: throw AttachmentBindException("${item.name}: not connected to the dashboard")
        val epoch = connectionEpoch
        val upload = AttachmentUpload(client, tokenProvider = { saved.takeIf { it.authMode == AuthMode.TOKEN }?.token })
        val path =
            withContext(Dispatchers.IO) {
                upload.upload(Endpoint.parse(saved.endpoint), sessionProfile(session), item.photo, item.name, item.mimeType, item.open)
            }
        check(epoch == connectionEpoch) { "Dashboard connection changed — attach again" }
        return path
    }

    private fun resumeQueuedChecks() {
        val runtime = sessionRuntime ?: return
        val saved = profile ?: return
        for ((session, conversation) in mutable.value.conversations) {
            for (prompt in conversation.prompts) {
                startQueuedCheck(session, prompt.id, runtime, saved, connectionEpoch)
            }
        }
    }

    private fun startQueuedCheck(
        session: String,
        id: String,
        runtime: SessionRuntime,
        saved: Profile,
        epoch: Int,
    ) {
        if (!foreground || queuedChecks[id]?.isActive == true) return
        val prompt =
            mutable.value.conversations[session]
                ?.prompts
                ?.firstOrNull { it.id == id } ?: return
        if (prompt.status != PromptStatus.QUEUED &&
            !(prompt.promoted && (prompt.status == PromptStatus.PENDING || prompt.status == PromptStatus.ACCEPTED))
        ) {
            return
        }
        var latestBinding: AttachmentBinding? = null
        queuedChecks[id] =
            scope.launch {
                try {
                    QueuedPromptDelivery(
                        conversation = { mutable.value.conversations[session] ?: Conversation() },
                        update = { transform -> updateConversation(session, transform) },
                        poll = {
                            check(epoch == connectionEpoch && foreground) { "Dashboard connection changed — reconcile before resending" }
                            val revision = eventRevisions[session] ?: 0L
                            val active = reconcileRunning(epoch)
                            val page = api.messages(Endpoint.parse(saved.endpoint), session, profile = sessionProfile(session))
                            check(epoch == connectionEpoch) { "Dashboard connection changed — reconcile before resending" }
                            if (revision != (eventRevisions[session] ?: 0L)) {
                                null
                            } else {
                                updateConversation(session) { it.reconcile(page.messages) }
                                session in active
                            }
                        },
                        cancel = { prompt ->
                            check(epoch == connectionEpoch && foreground) { "Dashboard connection changed — reconcile before resending" }
                            val params = prompt.cancelParams(runtime.runtimeId(session))
                            if (params == null) {
                                false
                            } else {
                                val result = sessionRequest("prompt.cancel", params) as? JsonObject
                                val status = (result?.get("status") as? JsonPrimitive)?.content?.lowercase()
                                val outcome = (result?.get("outcome") as? JsonPrimitive)?.content?.lowercase()
                                check(epoch == connectionEpoch) { "Dashboard connection changed — reconcile before resending" }
                                status in CANCELLED_STATUSES || outcome in CANCELLED_STATUSES
                            }
                        },
                        prepare = { row ->
                            if (row.attachments.isNotEmpty()) {
                                check(epoch == connectionEpoch && foreground) {
                                    "Dashboard connection changed — prompt was not sent"
                                }
                                val binding =
                                    bindAttachments(
                                        session = session,
                                        target = runtime.resume(session),
                                        promptId = id,
                                        text = row.text,
                                        attachments = row.attachments,
                                        uploadable = true,
                                    )
                                check(epoch == connectionEpoch) {
                                    throw GatewayRpcException(
                                        "Dashboard connection changed — prompt was not sent",
                                        RpcFailureKind.CONNECTION_LOST,
                                    )
                                }
                                latestBinding = binding
                            }
                        },
                        submit = { row ->
                            check(epoch == connectionEpoch && foreground) { "Dashboard connection changed — prompt was not sent" }
                            val result =
                                submitAttached(
                                    runtime = runtime,
                                    session = session,
                                    text = row.text,
                                    queued = false,
                                    attachments = row.attachments,
                                    promptId = id,
                                    prepared = latestBinding,
                                )
                            if (epoch != connectionEpoch) {
                                throw GatewayRpcException(
                                    "Dashboard connection changed — reconcile before resending",
                                    RpcFailureKind.CONNECTION_LOST,
                                )
                            }
                            result
                        },
                    ).confirm(id)
                } finally {
                    if (queuedChecks[id] === currentCoroutineContext()[Job]) queuedChecks.remove(id)
                }
            }
    }

    /** Resolve stable request ids against current hoisted state, never a stale list index. */
    fun activate(
        session: String,
        action: String,
        onSessionCreated: (String) -> Unit = {},
    ) {
        val conversation = mutable.value.conversations[session] ?: Conversation(running = session in mutable.value.liveSessions)
        when {
            action == "retry-transcript" -> openSession(session)
            action == "new-chat" -> createSession(onOpened = onSessionCreated)
            action == "stop" -> stop(session)
            action.startsWith("dismissFailed:") -> {
                val id = action.removePrefix("dismissFailed:")
                // deleteFailedPrompt re-checks the gate, so a stale sheet can never remove a row
                // whose status changed while the sheet was open.
                updateConversation(session) { it.deleteFailedPrompt(id) }
            }
            action.startsWith("new-chat:") ->
                launchSessionCreation(
                    recoverySession = session,
                    promptId = action.removePrefix("new-chat:"),
                    onOpened = onSessionCreated,
                )
            action.startsWith("retry:") -> {
                val id = action.removePrefix("retry:")
                val prompt =
                    conversation.prompts.firstOrNull {
                        it.id == id && it.status == PromptStatus.FAILED && it.rejectionCode != SESSION_CONFLICT_CODE
                    } ?: return
                updateConversation(session) { it.copy(prompts = it.prompts.filterNot { row -> row.id == id }) }
                submitPrompt(session, prompt.text, prompt.attachments, rebind = true)
            }
            action.startsWith("cancel:") -> cancelQueued(session, action.removePrefix("cancel:"))
            action.startsWith("clarify:tool:") -> activateToolClarify(session, action)
            else -> {
                for (approval in conversation.approvals) {
                    for (choice in approval.allowedChoices()) {
                        if (action == "approval:${approval.rowKey()}:$choice") {
                            respondApproval(session, approval, choice)
                            return
                        }
                    }
                }
                for (clarify in conversation.clarifications) {
                    if (clarify.status != DecisionStatus.PENDING) continue
                    val key = clarify.rowKey()
                    if (action == "clarify:$key:send") {
                        respondClarify(session, clarify)
                        return
                    }
                    for (question in clarify.questions()) {
                        if (question.secure && action == "clarify:$key:${question.id}:cancel") {
                            updateConversation(session) {
                                it.copy(
                                    clarifications =
                                        it.clarifications.map { row ->
                                            if (row.rowKey() != key) {
                                                row
                                            } else {
                                                row.copy(
                                                    error = null,
                                                    freeText = row.freeText - question.id,
                                                    selectedChoices = row.selectedChoices - question.id,
                                                )
                                            }
                                        },
                                )
                            }
                            return
                        }
                        if (question.secure) continue
                        for ((index, choice) in question.choices.withIndex()) {
                            if (action != "clarify:$key:${question.id}:$index") continue
                            val selected = clarify.toggleChoice(question.id, choice)
                            updateConversation(session) {
                                it.copy(clarifications = it.clarifications.map { row -> if (row.rowKey() == key) selected else row })
                            }
                            if (clarify.questions().size == 1 && !question.multiSelect) respondClarify(session, selected)
                            return
                        }
                    }
                }
            }
        }
    }

    private fun stop(session: String) {
        val runtime = sessionRuntime ?: return
        val epoch = connectionEpoch
        val delivery =
            StopDelivery(
                conversation = {
                    mutable.value.conversations[session]
                        ?: Conversation(running = session in mutable.value.liveSessions)
                },
                update = { transform -> updateConversation(session, transform) },
                resume = { stored -> runtime.resume(stored) },
                interrupt = { id ->
                    check(epoch == connectionEpoch) { "Dashboard connection changed before the turn was stopped" }
                    val generation = executionGenerations[storedId(id)]
                    sessionRequest(
                        "session.interrupt",
                        buildJsonObject {
                            put("session_id", id)
                            generation?.let { put("execution_generation", it) }
                        },
                    )
                },
                pollRunning = {
                    check(epoch == connectionEpoch) { "Dashboard connection changed before live state was checked" }
                    val result = gateway.request("session.active_list", buildJsonObject {})
                    check(epoch == connectionEpoch) { "Dashboard connection changed before live state was checked" }
                    session in activeSessionIds(result, ::storedId)
                },
                clearRunning = {
                    if (epoch == connectionEpoch) mutable.update { it.copy(liveSessions = it.liveSessions - session) }
                },
                waitForSettle = { delay(STOP_SETTLE_MILLIS) },
            )
        // The delivery accepts the tap synchronously, so a second tap sees `stopping` and returns.
        scope.launch(start = CoroutineStart.UNDISPATCHED) { delivery.stop(session) }
    }

    private fun cancelQueued(
        session: String,
        id: String,
    ) {
        val prompt =
            mutable.value.conversations[session]
                ?.prompts
                ?.firstOrNull { it.id == id } ?: return
        if (prompt.status != PromptStatus.QUEUED) return
        val params = prompt.cancelParams(runtimeId(session)) ?: return
        updateConversation(session) { it.cancelQueued(id) }
        scope.launch {
            try {
                val result = sessionRequest("prompt.cancel", params) as? JsonObject
                val status = (result?.get("status") as? JsonPrimitive)?.content?.lowercase()
                val outcome = (result?.get("outcome") as? JsonPrimitive)?.content?.lowercase()
                val cancelled = status in CANCELLED_STATUSES || outcome in CANCELLED_STATUSES
                updateConversation(session) {
                    it.cancelQueuedResult(id, if (cancelled) null else "Cancellation not confirmed — reconcile with gateway")
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                updateConversation(session) { it.cancelQueuedResult(id, error.message ?: "Cancellation failed") }
            } finally {
                if (currentCoroutineContext().isActive) resumeQueuedChecks()
            }
        }
    }

    private fun respondApproval(
        session: String,
        approval: ApprovalDecision,
        choice: String,
    ) {
        val id = approval.request.requestId
        val normalized = choice.trim().lowercase()
        // Canonical owners ask with a JSON-RPC request and expect the answer on the same id:
        // `ApprovalResult {choice}` carries no session/prompt fences because the id is the fence.
        val directId = id?.takeIf(gateway::hasServerRequest)
        if (directId != null && normalized in approval.allowedChoices()) {
            updateConversation(session) { it.markApprovalSending(id, normalized) }
            scope.launch {
                try {
                    val delivered =
                        gateway.respondToRequest(
                            directId,
                            buildJsonObject { put("choice", normalized) },
                        )
                    if (!delivered) error("Approval response could not be delivered")
                    mutable.update { it.settleApproval(session, id) }
                    refreshAttention()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    updateConversation(session) { it.markApprovalError(id, error.message ?: "Approval response failed") }
                }
            }
            return
        }
        val params = approval.respondParams(choice, runtimeId(approval.request.sessionId ?: session))
        if (params == null) {
            // A terminal or already-sending decision ignores the press. A still-pending one that
            // holds no answer fences must say so: the authority refuses a fence-less frame, so
            // sending one is a press that can never land. Opening the chat resumes the session,
            // which is what recovers the fences.
            if (approval.status == DecisionStatus.PENDING) {
                updateConversation(session) {
                    it.markApprovalError(id, "Answer unavailable — reopen this chat to reload the approval")
                }
            }
            return
        }
        updateConversation(session) { it.markApprovalSending(id, choice) }
        scope.launch {
            try {
                val result = sessionRequest("approval.respond", params) as? JsonObject
                val resolved = (result?.get("resolved") as? JsonPrimitive)?.content?.toIntOrNull()
                val status = (result?.get("status") as? JsonPrimitive)?.content
                when {
                    resolved != null && resolved > 0 || status == "resolved" || status == "already_resolved" ->
                        mutable.update { it.settleApproval(session, id) }
                    resolved == 0 -> Unit // Confirm absence with the authoritative pending query.
                    else -> error("Approval response was not accepted")
                }
                refreshAttention()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                updateConversation(session) { it.markApprovalError(id, error.message ?: "Approval response failed") }
            }
        }
    }

    private fun activateToolClarify(
        session: String,
        action: String,
    ) {
        val snapshot = mutable.value
        if (snapshot.selectedSession != session) return
        for (message in snapshot.messages) {
            val requests = message.toolClarifications
            for (request in requests) {
                val key = request.key(message.rowId)
                if (!action.startsWith("$key:")) continue
                val local = snapshot.conversations[session]?.toolClarifyAnswers.orEmpty()
                if (request.effectiveStatus(local[key]) != DecisionStatus.PENDING ||
                    request.promptId == null || request.executionGeneration == null
                ) {
                    return
                }
                val command = action.removePrefix("$key:")
                val choice = command.toIntOrNull()?.let { request.choices.getOrNull(it) }
                if (choice != null && !request.secure) {
                    val previous = local[key]
                    val selected =
                        if (request.multiSelect) {
                            val current = previous?.selected.orEmpty()
                            if (choice in current) current - choice else current + choice
                        } else {
                            listOf(choice)
                        }
                    updateConversation(session) {
                        it.copy(
                            toolClarifyAnswers =
                                it.toolClarifyAnswers +
                                    (
                                        key to
                                            ToolClarifyAnswer(
                                                DecisionStatus.PENDING,
                                                request.selectedAnswer(selected),
                                                selected = selected,
                                            )
                                    ),
                        )
                    }
                    if (requests.count { it.status == DecisionStatus.PENDING } == 1 && !request.multiSelect) {
                        sendToolCard(session, message.rowId)
                    }
                } else if (command == "done" || command == "send") {
                    sendToolCard(session, message.rowId)
                } else if (command == "cancel" && request.secure) {
                    updateConversation(session) { it.copy(toolClarifyAnswers = it.toolClarifyAnswers - key) }
                }
                return
            }
        }
    }

    /** Only canonical, currently answerable entries may open an editor. */
    internal fun questionEntries(
        session: String,
        action: String,
    ): List<QuestionEntry> {
        val snapshot = mutable.value
        if (snapshot.selectedSession != session) return emptyList()
        val conversation = snapshot.conversations[session] ?: Conversation()
        for (message in snapshot.messages) {
            val pending =
                message.toolClarifications.filter {
                    it.effectiveStatus(conversation.toolClarifyAnswers[it.key(message.rowId)]) == DecisionStatus.PENDING &&
                        it.promptId != null && it.executionGeneration != null
                }
            val target = pending.firstOrNull { action == "${it.key(message.rowId)}:${if (it.secure) "enter" else "type"}" }
            if (target != null) {
                val entries =
                    if (target.secure) {
                        pending.filter {
                            it == target || it.secure ||
                                conversation.toolClarifyAnswers[it.key(message.rowId)]?.label.isNullOrBlank()
                        }
                    } else {
                        listOf(target)
                    }
                return entries.map { QuestionEntry("${it.key(message.rowId)}:type", it.question, it.secure) }
            }
        }
        for (decision in conversation.clarifications) {
            if (decision.status != DecisionStatus.PENDING || decision.request.promptId == null ||
                (decision.executionGeneration ?: decision.request.executionGeneration) == null
            ) {
                continue
            }
            val prefix = "clarify:${decision.rowKey()}"
            val questions = decision.questions().filter { it.id !in decision.lockedAnswers }
            val target = questions.firstOrNull { action == "$prefix:${it.id}:${if (it.secure) "enter" else "type"}" } ?: continue
            val entries =
                if (target.secure) {
                    questions.filter { it == target || it.secure || decision.answerFor(it.id).isNullOrBlank() }
                } else {
                    listOf(target)
                }
            return entries.map { QuestionEntry("$prefix:${it.id}:type", it.question, it.secure) }
        }
        return emptyList()
    }

    /** Editor values bypass composer, pending prompts, drafts, and transcript state. */
    internal fun answerQuestionEntries(
        session: String,
        answers: Map<String, String>,
    ) {
        val snapshot = mutable.value
        if (snapshot.selectedSession != session || answers.isEmpty()) return
        for (message in snapshot.messages) {
            val entries = message.toolClarifications
            val supplied = entries.mapNotNull { entry -> answers["${entry.key(message.rowId)}:type"]?.let { entry.index to it } }.toMap()
            if (supplied.isEmpty()) continue
            val local = snapshot.conversations[session]?.toolClarifyAnswers.orEmpty()
            if (entries.filter { it.index in supplied }.any {
                    it.effectiveStatus(local[it.key(message.rowId)]) != DecisionStatus.PENDING ||
                        it.promptId == null || it.executionGeneration == null
                }
            ) {
                return
            }
            for (entry in entries) {
                val value = supplied[entry.index] ?: continue
                if (entry.secure) continue
                val key = entry.key(message.rowId)
                updateConversation(session) {
                    it.copy(toolClarifyAnswers = it.toolClarifyAnswers + (key to ToolClarifyAnswer(DecisionStatus.PENDING, value)))
                }
            }
            if (entries.any { it.secure && it.index in supplied } || entries.count { it.status == DecisionStatus.PENDING } == 1) {
                sendToolCard(session, message.rowId, supplied)
            }
            return
        }
        val conversation = snapshot.conversations[session] ?: return
        for (decision in conversation.clarifications) {
            if (decision.status != DecisionStatus.PENDING || decision.request.promptId == null ||
                (decision.executionGeneration ?: decision.request.executionGeneration) == null
            ) {
                continue
            }
            val prefix = "clarify:${decision.rowKey()}"
            val supplied =
                decision
                    .questions()
                    .mapNotNull { question ->
                        answers["$prefix:${question.id}:type"]?.let { question.id to it }
                    }.toMap()
            if (supplied.isEmpty()) continue
            var updated = decision
            for ((id, value) in supplied) updated = updated.withAnswer(id, value)
            updateConversation(session) {
                it.copy(clarifications = it.clarifications.map { row -> if (row.rowKey() == decision.rowKey()) updated else row })
            }
            if (decision.questions().any { it.secure && it.id in supplied } || decision.questions().size == 1) {
                respondClarify(session, updated, supplied)
            }
            return
        }
    }

    private fun sendToolCard(
        session: String,
        rowId: Int,
        supplied: Map<Int, String> = emptyMap(),
    ) {
        val requests =
            mutable.value.messages
                .firstOrNull { it.rowId == rowId }
                ?.toolClarifications ?: return
        val epoch = connectionEpoch
        val answers =
            requests
                .mapNotNull { request ->
                    val value =
                        supplied[request.index] ?: mutable.value.conversations[session]
                            ?.toolClarifyAnswers
                            ?.get(request.key(rowId))
                            ?.label
                    value?.takeIf { !request.secure || request.index in supplied }?.let { request.index to it }
                }.toMap()
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            answerToolCard(
                requests = requests,
                answers = answers,
                session = runtimeId(session),
                current = { index ->
                    mutable.value.conversations[session]
                        ?.toolClarifyAnswers
                        ?.get("clarify:tool:$rowId:$index")
                },
                update = { index, answer ->
                    if (epoch == connectionEpoch) {
                        updateConversation(session) {
                            it.copy(toolClarifyAnswers = it.toolClarifyAnswers + ("clarify:tool:$rowId:$index" to answer))
                        }
                    }
                },
                send = { gateway.request("clarify.respond", it.withAuthorityProfile(sessionProfile(session))) },
            )
        }
    }

    private fun respondClarify(
        session: String,
        clarify: ClarifyDecision,
        supplied: Map<String, String> = emptyMap(),
    ) {
        val answers = clarify.answerMap() + supplied
        val target = clarify.request.sessionId ?: session
        val directId = clarify.request.clarifyId?.takeIf(gateway::hasServerRequest)
        if (directId != null) {
            val unanswered = clarify.questions().filter { it.id !in clarify.lockedAnswers }
            if (unanswered.isEmpty() || unanswered.any { answers[it.id].isNullOrBlank() }) return
            val key = clarify.rowKey()
            val shown =
                clarify
                    .questions()
                    .mapNotNull { question ->
                        answers[question.id]?.let { question.id to if (question.secure) "•••• sent" else it }
                    }.toMap()
            updateConversation(session) {
                it.copy(
                    clarifications =
                        it.clarifications.map { row ->
                            if (row.rowKey() == key) row.copy(status = DecisionStatus.SENDING, settledAnswers = shown) else row
                        },
                )
            }
            val epoch = connectionEpoch
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    val payload =
                        buildJsonObject {
                            put(
                                "answers",
                                buildJsonObject {
                                    unanswered.forEach { question ->
                                        put(question.id, answers.getValue(question.id))
                                    }
                                },
                            )
                        }
                    if (!gateway.respondToRequest(directId, payload)) error("Answer could not be delivered")
                    if (epoch != connectionEpoch) return@launch
                    updateConversation(session) {
                        it.copy(
                            clarifications =
                                it.clarifications.map { row ->
                                    if (row.rowKey() == key) {
                                        row.copy(
                                            status = DecisionStatus.SETTLED,
                                            settledAnswers = shown,
                                            selectedChoices = emptyMap(),
                                            freeText = emptyMap(),
                                            error = null,
                                        )
                                    } else {
                                        row
                                    }
                                },
                        )
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (epoch == connectionEpoch) {
                        updateConversation(session) {
                            it.copy(
                                clarifications =
                                    it.clarifications.map { row ->
                                        if (row.rowKey() == key) row.copy(status = DecisionStatus.PENDING, error = error.message) else row
                                    },
                            )
                        }
                    }
                }
            }
            return
        }
        val calls = clarify.responseCalls(runtimeId(target), answers)
        val call = calls.singleOrNull() ?: return
        val epoch = connectionEpoch
        val key = clarify.rowKey()
        val shown =
            clarify
                .questions()
                .mapNotNull { question ->
                    answers[question.id]?.let { question.id to if (question.secure) "•••• sent" else it }
                }.toMap()
        updateConversation(session) {
            it.copy(
                clarifications =
                    it.clarifications.map { row ->
                        if (row.rowKey() ==
                            key
                        ) {
                            row.copy(status = DecisionStatus.SENDING, settledAnswers = shown)
                        } else {
                            row
                        }
                    },
            )
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val result = gateway.request(call.method, call.params.withAuthorityProfile(sessionProfile(target))) as? JsonObject
                val status = (result?.get("status") as? JsonPrimitive)?.content?.lowercase()
                if (status in setOf("error", "failed", "rejected")) error("Answer was not accepted")
                if (epoch != connectionEpoch) return@launch
                updateConversation(session) {
                    it.copy(
                        clarifications =
                            it.clarifications.map { row ->
                                if (row.rowKey() != key || row.status != DecisionStatus.SENDING ||
                                    row.request.promptId != clarify.request.promptId ||
                                    row.executionGeneration != clarify.executionGeneration
                                ) {
                                    row
                                } else {
                                    row.copy(
                                        status =
                                            if (status in
                                                setOf("timed_out", "expired", "undelivered")
                                            ) {
                                                DecisionStatus.EXPIRED
                                            } else {
                                                DecisionStatus.SETTLED
                                            },
                                        settledAnswers = shown,
                                        selectedChoices = emptyMap(),
                                        freeText = emptyMap(),
                                        error = null,
                                    )
                                }
                            },
                    )
                }
            } catch (error: Exception) {
                if (epoch == connectionEpoch) {
                    updateConversation(session) {
                        it.copy(
                            clarifications =
                                it.clarifications.map { row ->
                                    if (row.rowKey() != key || row.status != DecisionStatus.SENDING ||
                                        row.request.promptId != clarify.request.promptId ||
                                        row.executionGeneration != clarify.executionGeneration
                                    ) {
                                        row
                                    } else {
                                        row.copy(
                                            status = DecisionStatus.PENDING,
                                            settledAnswers = emptyMap(),
                                            error =
                                                if (clarify.questions().any { question -> question.secure }) {
                                                    "Secure answer failed — try again"
                                                } else {
                                                    error.message
                                                        ?: "Answer failed"
                                                },
                                        )
                                    }
                                },
                        )
                    }
                }
                if (error is CancellationException) throw error
            }
        }
    }

    /** A valid snapshot may clear stale flags; newer gateway activity always wins the race. */
    private suspend fun reconcileRunning(epoch: Int): Set<String> {
        val revisions = activityRevisions.toMap()
        val active = activeSessionIds(gateway.request("session.active_list", buildJsonObject {}), ::storedId)
        check(epoch == connectionEpoch) { "Dashboard connection changed before live state was checked" }
        val changed = activityRevisions.keys.filter { activityRevisions[it] != revisions[it] }.toSet()
        mutable.update { it.reconcileActivity(active, changed) }
        return mutable.value.liveSessions
    }

    private fun refreshAttention() {
        attentionJob?.cancel()
        val epoch = connectionEpoch
        val missing = missingApprovalSessions
        attentionJob =
            scope.launch {
                try {
                    val revisions = activityRevisions.toMap()
                    val result = gateway.request("session.active_list", buildJsonObject {})
                    if (epoch != connectionEpoch || missing !== missingApprovalSessions) return@launch
                    val active = activeSessionIds(result, ::storedId)
                    val changed = activityRevisions.keys.filter { activityRevisions[it] != revisions[it] }.toSet()
                    mutable.update { it.reconcileActivity(active, changed) }
                    // Include idle runtime sessions too: a waiting decision is not transcript activity.
                    val known = activeSessionIds(result, ::storedId, includeIdle = true)
                    val sessions =
                        (sequenceOf(mutable.value.selectedSession).filterNotNull() + known.asSequence())
                            .filter { it != GLOBAL_NOTICE }
                            .map { it to runtimeId(it) }
                            .distinctBy { it.second }
                            .filter { it.second !in missing }
                            .take(10)
                    for ((session, runtimeSession) in sessions) {
                        val revision = eventRevisions[session] ?: 0L
                        try {
                            val snapshot =
                                gateway.request(
                                    "approval.pending",
                                    buildJsonObject {
                                        put("session_id", runtimeSession)
                                        sessionProfile(session)?.let { put("profile", it) }
                                    },
                                )
                            if (epoch != connectionEpoch || missing !== missingApprovalSessions) return@launch
                            if (revision != (eventRevisions[session] ?: 0L)) continue
                            val events = pendingApprovals(session, snapshot)
                            mutable.update { it.reconcileApprovals(session, events) }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            if (epoch != connectionEpoch || missing !== missingApprovalSessions) return@launch
                            if (error is GatewayRpcException && error.isApprovalSnapshotUnavailable()) {
                                // Gateway already debug-logs RPC failures; absence is not a banner.
                                missing.add(runtimeSession)
                                if (revision == (eventRevisions[session] ?: 0L)) {
                                    mutable.update { it.reconcileApprovals(session, emptyList()) }
                                }
                            } else {
                                operationFailure(error, session)
                            }
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (epoch == connectionEpoch && missing === missingApprovalSessions) operationFailure(error)
                }
            }
    }

    /** Refresh REST independently of socket state; newer live replies survive transcript reconcile. */
    private fun refreshLatest(session: String) {
        val saved = profile ?: return
        if (!foreground) return
        refreshJobs[session]?.cancel()
        val epoch = connectionEpoch
        val loadingEmpty = mutable.value.selectedSession == session && mutable.value.messages.isEmpty()
        if (loadingEmpty) mutable.update { it.copy(threadLoading = true) }
        refreshJobs[session] =
            scope.launch {
                var target = session
                try {
                    target = transcript(saved, epoch).open(session, null)
                    if (epoch != connectionEpoch || mutable.value.selectedSession != target) return@launch
                    reconcileRunning(epoch)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (epoch == connectionEpoch) operationFailure(error, target)
                } finally {
                    if (refreshJobs[session] === currentCoroutineContext()[Job]) refreshJobs.remove(session)
                    if (loadingEmpty && epoch == connectionEpoch && currentCoroutineContext().isActive) {
                        mutable.update { if (it.selectedSession == target) it.copy(threadLoading = false) else it }
                    }
                }
            }
    }

    private fun verifiedWindow(id: String): MessageWindow? =
        sessionResolver.verifiedMessages(id)?.let { MessageWindow(it.messages, it.hasOlder, it.hasNewer, it.total) }

    private suspend fun createVerifiedSession(
        title: String?,
        saved: Profile,
        epoch: Int,
    ): String {
        check(epoch == connectionEpoch && foreground) { "Connection changed — session was not created" }
        val createdAt = clock()
        var storedHint: String? = null
        val provisionalId = gateway.createSession(title, selectedProfile(saved)) { _, stored -> storedHint = stored }
        check(epoch == connectionEpoch && foreground) { "Connection changed — session creation outcome unknown" }
        sessionProfiles[provisionalId] = selectedProfile(saved)
        sessionResolver.register(provisionalId, createdAt, selectedProfile(saved), storedHint)
        val id = sessionResolver.create(Endpoint.parse(saved.endpoint), provisionalId, selectedProfile(saved))
        check(epoch == connectionEpoch && foreground) { "Connection changed — session creation outcome unknown" }
        check(sessionResolver.verifiedMessages(id) != null) {
            val where = selectedProfile(saved)?.let { " on profile $it" }.orEmpty()
            "Session $id was created but is not readable$where — reopen from Chats or create again"
        }
        return id
    }

    private fun adoptSession(
        source: String,
        tip: String,
        invalidateRuntime: Boolean = false,
    ) {
        if (source == tip) return
        sessionProfiles[tip] = sessionProfile(source)
        if (invalidateRuntime) sessionRuntime?.forgetRuntime(source)
        sessionAliases.replaceAll { _, target -> if (target == source) tip else target }
        sessionAliases[source] = tip
        sessionRuntime?.adopt(source, tip)
        mutable.update { it.adoptThreadSession(source, tip) }
        eventRevisions[tip] = maxOf(eventRevisions.remove(source) ?: 0L, eventRevisions[tip] ?: 0L)
        activityRevisions[tip] = maxOf(activityRevisions.remove(source) ?: 0L, activityRevisions[tip] ?: 0L)
        if (threadVisible && foreground && mutable.value.selectedSession == tip) activityWatchdog.focus(tip)
        if (mutable.value.prefs.lastSessionId == source) rememberLastSession(tip)
    }

    /** A definite session 404 is safe to retry; transport-unknown outcomes are never replayed. */
    private suspend fun <T> retrySession404(
        id: String,
        firstTarget: String = storedId(id),
        call: suspend (target: String, owner: String?) -> T,
    ): T {
        val source = storedId(id)
        val owner = sessionProfile(source)
        try {
            return call(firstTarget, owner)
        } catch (error: GatewayRpcException) {
            if (error.kind != RpcFailureKind.REJECTED || error.code != 404) throw error
        }
        val saved = profile ?: error("Not connected to the dashboard")
        val epoch = connectionEpoch
        val target = sessionResolver.resolve(Endpoint.parse(saved.endpoint), source, owner)
        check(epoch == connectionEpoch && foreground) { "Connection changed while resolving session $source" }
        sessionRuntime?.forgetRuntime(source)
        return try {
            call(target, owner)
        } catch (error: GatewayRpcException) {
            if (error.kind != RpcFailureKind.REJECTED || error.code != 404) throw error
            throw GatewayRpcException(
                "Session $target not found on the dashboard (404) — reopen from Chats or create a new chat",
                error.kind,
                error.code,
                error,
            )
        }
    }

    private suspend fun sessionRequest(
        method: String,
        params: JsonObject,
        routeProfile: Boolean = true,
    ): JsonElement? {
        val id = (params["session_id"] as? JsonPrimitive)?.content ?: return gateway.request(method, params)
        return retrySession404(id) { target, owner ->
            val runtime = runtimeId(target)
            val routed = if (runtime == id) params else JsonObject(params + ("session_id" to JsonPrimitive(runtime)))
            gateway.request(method, if (routeProfile) routed.withAuthorityProfile(owner) else routed)
        }
    }

    private fun runtimeId(session: String): String = sessionRuntime?.runtimeId(session) ?: session

    private fun storedId(session: String): String {
        val stored = sessionRuntime?.storedId(session) ?: session
        return sessionAliases[stored] ?: stored
    }

    /** Bind a session to its own profile; switching the visible bot cannot retarget old work. */
    private fun sessionProfile(session: String): String? {
        val id = storedId(session)
        val state = mutable.value
        val known =
            (
                state.sessions.firstOrNull { it.id == id }
                    ?: state.menuSessions.firstOrNull { it.id == id }
                    ?: state.sessionsSearch?.sessions?.firstOrNull { it.id == id }
            )?.profile?.takeIf { it.isNotBlank() }
        if (known != null) {
            sessionProfiles[id] = known
            return known
        }
        if (sessionProfiles.containsKey(id)) return sessionProfiles[id]
        val selected = profile?.let(::selectedProfile)
        sessionProfiles[id] = selected
        return selected
    }

    /**
     * A canonical resume carries the transcript projection itself (no REST bootstrap): the
     * display rows when the owner sends them, otherwise the stored rows. Tool detail that only
     * the REST projection carried is left for the paging read; the thread's own rows are never
     * invented here.
     */
    private fun adoptResumeMessages(
        storedSession: String,
        snapshot: JsonObject,
    ) {
        val selected = mutable.value.selectedSession ?: return
        if (storedId(selected) != storedSession) return
        val rows =
            (snapshot["display_messages"] as? kotlinx.serialization.json.JsonArray)
                ?: (snapshot["messages"] as? kotlinx.serialization.json.JsonArray)
                ?: return
        val mapped =
            rows.mapIndexedNotNull { index, element ->
                val row = element as? JsonObject ?: return@mapIndexedNotNull null
                val role = (row["role"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
                val text = (row["text"] as? JsonPrimitive)?.content.orEmpty()
                if (text.isBlank() && role == "assistant") return@mapIndexedNotNull null
                TranscriptMessage(
                    rowId = (row["row_id"] as? JsonPrimitive)?.content?.toIntOrNull() ?: index,
                    role = role,
                    text = text,
                    reasoning = (row["reasoning"] as? JsonPrimitive)?.content,
                    type = (row["type"] as? JsonPrimitive)?.content,
                    toolCallId = (row["tool_call_id"] as? JsonPrimitive)?.content,
                    timestampEpochMs = (row["timestamp"] as? JsonPrimitive)?.content?.toLongOrNull(),
                    displayKind = (row["display_kind"] as? JsonPrimitive)?.content,
                    toolName = (row["name"] as? JsonPrimitive)?.content,
                )
            }
        if (mapped.isEmpty()) return
        mutable.update {
            if (it.selectedSession == selected) {
                it.copy(messages = mapped, threadHasOlder = false, threadHasNewer = false)
            } else {
                it
            }
        }
    }

    private fun receive(
        event: GatewayEvent,
        session: String? = event.sessionId?.let(::storedId),
    ) {
        if (event is GatewayEvent.Failure) diagnostics.error("gateway")
        if (event is GatewayEvent.SessionInfo) {
            adoptModelEvent(event, session)
            event.executionGeneration?.let { generation ->
                session?.let { executionGenerations[storedId(it)] = generation }
            }
        }
        if (menuVisible && event is GatewayEvent.Change) {
            if (event.type == "cron.changed" || event.type == "sessions.changed") loadMenu()
            if (event.type == "sessions.changed") loadBots()
        }
        session?.let { eventRevisions[it] = (eventRevisions[it] ?: 0L) + 1 }
        if (event.isTurnActivity()) {
            session?.let {
                activityRevisions[it] = (activityRevisions[it] ?: 0L) + 1
                activityWatchdog.turnEvent(it)
            }
        }
        mutable.update { reduceGatewayEvent(it, event, session) }
        val terminal =
            event is GatewayEvent.Done || event is GatewayEvent.MessageDone ||
                event is GatewayEvent.MessageComplete || event is GatewayEvent.Failure
        if (terminal && session == mutable.value.selectedSession) {
            session?.let(::refreshLatest)
        }
        val waiting =
            mutable.value.desktopNotices[session]
                .orEmpty()
                .any { !it.clarification }
        if (event is GatewayEvent.ApprovalPending || event is GatewayEvent.ApprovalReceived ||
            waiting && (event is GatewayEvent.Done || event is GatewayEvent.Failure)
        ) {
            refreshAttention()
        }
    }
}

private val CANCELLED_STATUSES = setOf("cancelled", "canceled")

/** The default authority already owns unscoped calls; do not add a key to their legacy wire. */
private fun JsonObject.withAuthorityProfile(owner: String?): JsonObject =
    if (owner == null || owner == "default") this else JsonObject(this + ("profile" to JsonPrimitive(owner)))

private fun GatewayRpcException.isApprovalSnapshotUnavailable(): Boolean =
    kind == RpcFailureKind.REJECTED &&
        code == 4001 &&
        when (message) {
            "Dashboard rejected approval.pending (code 4001): not_found",
            "Dashboard rejected approval.pending (code 4001): session not found",
            -> true
            else -> false
        }

private fun selectedProfile(profile: Profile): String? = profile.botProfile?.takeIf { it.startsWith("profile:") }?.removePrefix("profile:")
